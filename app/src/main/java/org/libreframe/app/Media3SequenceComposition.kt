package org.libreframe.app

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Clock
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.Codec
import androidx.media3.transformer.AssetLoader
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultCodec
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExoPlayerAssetLoader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

internal data class SequenceVideoSpan(
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val visual: ClipVisual,
    val speed: ClipSpeed = ClipSpeed.NORMAL,
) {
    val projectEndUs: Long get() = projectStartUs + (sourceEndUs - sourceStartUs) * speed.denominator / speed.numerator
}

internal fun sequenceVideoSpans(project: EditProject, compareClipId: String? = null): List<SequenceVideoSpan> {
    require(project.sequence.videoOverlay == null) { "VIDEO_OVERLAY_DISPATCH_REQUIRED: Legacy spans cannot flatten PiP." }
    require(project.sequence.crossDissolve == null) { "TRANSITION_DISPATCH_REQUIRED: Legacy spans cannot flatten a transition." }
    require(compareClipId == null || project.sequence.clips.any { it.id == compareClipId }) { "Compare clip is missing." }
    val spans = mutableListOf<SequenceVideoSpan>()
    for (clip in project.sequence.clips) {
        val visual = if (clip.id == compareClipId) clip.visual.resetAdjustments() else clip.visual
        val previous = spans.lastOrNull()
        if (previous != null && previous.sourceId == clip.sourceId &&
            previous.sourceEndUs == clip.sourceStartUs && previous.projectEndUs == clip.projectStartUs &&
            previous.speed == ClipSpeed.NORMAL && clip.speed == ClipSpeed.NORMAL &&
            previous.visual == visual) {
            spans[spans.lastIndex] = previous.copy(sourceEndUs = clip.sourceEndUs)
        } else {
            spans += SequenceVideoSpan(clip.sourceId, clip.sourceStartUs, clip.sourceEndUs, clip.projectStartUs, visual, clip.speed)
        }
    }
    return spans.toList()
}

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceComposition(
    plan: SequenceRenderPlan, sources: PreparedRenderSources, compareClipId: String? = null,
    preparedAudio: PreparedSequenceAudio? = null, includeAudio: Boolean = true,
    trace: SequenceRenderTrace? = SequenceRenderSession.currentTrace(),
): Composition {
    require(plan.layeredVideoProof == null && !plan.project.requiresLayeredVideoRender) {
        "LAYERED_VIDEO_DISPATCH_REQUIRED: Legacy Media3 composition cannot omit a decoder role or dissolve."
    }
    require(plan.videoOverlayProof == null && plan.project.sequence.videoOverlay == null) {
        "VIDEO_OVERLAY_DISPATCH_REQUIRED: Legacy Media3 composition cannot omit PiP."
    }
    require(plan.transitionProof == null && plan.project.sequence.crossDissolve == null) {
        "TRANSITION_DISPATCH_REQUIRED: Legacy Media3 composition cannot omit a transition."
    }
    require(compareClipId == null || plan.project.sequence.clips.any { it.id == compareClipId }) { "Compare clip is missing." }
    val audio = includeAudio && plan.outputAudioChannels != 0
    val sourceProofs = plan.sources.associateBy { it.sourceId }
    // Equal adjacent source spans need no native decoder boundary. In particular, a
    // one-frame split must not strand paused millisecond seeking at the preceding EOS.
    // The accepted graph/schedule stay intact; audio is evaluated independently below.
    val items = sequenceVideoSpans(plan.project, compareClipId).map { clip ->
        val item = MediaItem.Builder().setUri(Uri.fromFile(sources.files.getValue(clip.sourceId)))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(clip.sourceStartUs).setEndPositionUs(clip.sourceEndUs)
                    .setStartsAtKeyFrame(false).build(),
            ).build()
        // The probe already verifies CFR30. An item frame-rate cap adds a separate decoder-side drop policy.
        val proof = sourceProofs.getValue(clip.sourceId)
        val canvas = plan.project.sequence.canvas ?: if (plan.project.hasGraphics) CanvasVisual() else null
        val effect: androidx.media3.common.Effect = if (canvas == null) Presentation.createForWidthAndHeight(
            plan.profile.width, plan.profile.height, Presentation.LAYOUT_SCALE_TO_FIT,
        ) else {
            val sideways = proof.rotationDegrees in setOf(90, 270)
            VisualGlEffect(if (sideways) proof.height else proof.width, if (sideways) proof.width else proof.height,
                canvas, clip.visual)
        }
        val effects = if (plan.project.hasRetime) listOf(SequenceSpeedFrameEffect(plan, clip), effect) else listOf(effect)
        EditedMediaItem.Builder(item).setDurationUs(proof.durationUs)
            .setRemoveAudio(true)
            .setEffects(Effects(emptyList(), effects))
            .apply {
                if (clip.speed != ClipSpeed.NORMAL) setSpeed(object : SpeedProvider {
                    override fun getSpeed(timeUs: Long): Float = clip.speed.numerator.toFloat() / clip.speed.denominator
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                })
            }.build()
    }
    val video = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItems(items).setIsLooping(false).build()
    val sequences = mutableListOf(video)
    if (includeAudio && plan.project.requiresPcmPreparation) {
        require(plan.audioMixProof?.analysis?.hasClipping != true) { "Clipped PCM cannot enter an audible/export composition." }
        requireNotNull(preparedAudio) { "Audio edits require the shared verified PCM preparation; original audio cannot substitute." }
        require(preparedAudio.analysis == plan.audioMixProof?.analysis)
        if (audio) {
            val file = requireNotNull(preparedAudio.file)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file)))
                .setDurationUs(plan.schedule.durationUs).setRemoveVideo(true).build()
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItems(listOf(item)).build()
        }
    } else if (audio) {
        val audioItems = plan.project.sequence.clips.map { clip ->
            val item = MediaItem.Builder().setUri(Uri.fromFile(sources.files.getValue(clip.sourceId)))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionUs(clip.sourceEndUs).build()).build()
            EditedMediaItem.Builder(item).setDurationUs(sourceProofs.getValue(clip.sourceId).durationUs)
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(SequenceAudioRangeProcessor(clip.sourceStartUs, clip.sourceEndUs)), emptyList()))
                .build()
        }
        sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItems(audioItems).build()
    }
    val overlays = mutableListOf<androidx.media3.common.Effect>()
    if (plan.project.hasGraphics) overlays += GraphicGlEffect(plan, sources)
    if (plan.captionTrack != null) overlays += CaptionGlEffect(plan, trace)
    if (plan.project.sequence.staticTitle != null) overlays += StaticTitleGlEffect(plan, trace)
    return Composition.Builder(sequences).setTransmuxAudio(false).setTransmuxVideo(false)
        .setEffects(Effects(emptyList(), overlays))
        .setHdrMode(Composition.HDR_MODE_KEEP_HDR).build()
}

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceLocalMediaSourceFactory(
    sources: PreparedRenderSources, plan: SequenceRenderPlan? = null,
    preparedAudio: PreparedSequenceAudio? = null,
): DefaultMediaSourceFactory {
    val paths = (sources.files.values + listOfNotNull(preparedAudio?.file)).map { it.canonicalFile }.toSet()
    val factory = DataSource.Factory {
        val fileSource = FileDataSource()
        object : DataSource by fileSource {
            override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                require(dataSpec.uri.scheme == "file" &&
                    File(requireNotNull(dataSpec.uri.path)).canonicalFile in paths
                ) { "Engine attempted to open a non-owned source; original/network access refused." }
                return fileSource.open(dataSpec)
            }
        }
    }
    return if (plan?.requiresVisualPipeline == true) DefaultMediaSourceFactory(factory,
        VisualSourceExtractors(sources.files.entries.associate { it.value.canonicalFile to it.key },
            listOfNotNull(preparedAudio?.file).map { it.canonicalFile }.toSet()))
    else DefaultMediaSourceFactory(factory)
}

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
    .setBufferDurationsMs(500, 2_000, 250, 500)
    .setTargetBufferBytes(4 * 1024 * 1024)
    .setPrioritizeTimeOverSizeThresholds(false)
    .build()

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceAssetLoaderFactory(
    context: Context, sources: PreparedRenderSources, plan: SequenceRenderPlan? = null,
    preparedAudio: PreparedSequenceAudio? = null,
): AssetLoader.Factory =
    AssetLoader.Factory { item, looper, listener, settings ->
        ExoPlayerAssetLoader.Factory(
            context, SequenceDecoderFactory(context), Clock.DEFAULT, sequenceLocalMediaSourceFactory(sources, plan, preparedAudio),
            null, null, sequenceLoadControl(),
        ).createAssetLoader(item, looper, listener, settings)
    }

@OptIn(markerClass = [UnstableApi::class])
internal class SequenceDecoderFactory(context: Context) : Codec.DecoderFactory {
    private val delegate = DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(false).build()

    override fun createForAudioDecoding(format: Format, logSessionId: LogSessionId?): Codec =
        delegate.createForAudioDecoding(format, logSessionId)

    override fun createForVideoDecoding(
        format: Format, outputSurface: Surface, requestSdrToneMapping: Boolean, logSessionId: LogSessionId?,
    ): Codec {
        require(!requestSdrToneMapping) { "The SDR-only sequence profile cannot request tone mapping." }
        val codec = delegate.createForVideoDecoding(format, outputSurface, false, logSessionId)
        return object : Codec by codec {
            override fun getOutputFormat(): Format? {
                val output = codec.outputFormat ?: return null
                return if (format.label?.startsWith(VISUAL_SOURCE_LABEL) == true)
                    output.buildUpon().setLabel(format.label).build() else output
            }
            // Bound decoder-to-Surface work independently of the encoder queue.
            override fun getMaxPendingFrameCount(): Int = 1
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class StrictSequenceEncoderFactory(
    private val context: Context, private val audioChannels: Int,
    private val profile: SequenceRenderProfile = SequenceRenderProfile.P720P30_V1,
    private val visualSchedule: SequenceFrameSchedule? = null,
    private val visualProbe: VisualEncoderProbe? = null,
) : Codec.EncoderFactory {
    override fun audioNeedsEncoding(): Boolean = true
    override fun videoNeedsEncoding(): Boolean = true

    override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec = checkedCodec(format, true) {
        require(format.sampleMimeType == MimeTypes.VIDEO_H264 && format.width == profile.width && format.height == profile.height &&
            format.rotationDegrees == 0 && format.frameRate in setOf(30f, Format.NO_VALUE.toFloat()) &&
            sequenceIsSdrColor(format.colorInfo)
        ) { "Engine requested an unapproved video encoding configuration." }
        val requested = MediaFormat.createVideoFormat(MimeTypes.VIDEO_H264, profile.width, profile.height).apply {
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
            setInteger(MediaFormat.KEY_COLOR_FORMAT, if (visualSchedule == null)
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface else MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_BIT_RATE, SequenceRenderLimits.VIDEO_BITRATE)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, 1)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, 3)
            setInteger(MediaFormat.KEY_COLOR_RANGE, 2)
        }
        val codec = chooseEncoder(MimeTypes.VIDEO_H264, requested, exactVisualProbe = visualSchedule != null) {
            it.profileLevels.any { profile ->
                profile.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline &&
                    profile.level >= MediaCodecInfo.CodecProfileLevel.AVCLevel31
            } && (if (visualSchedule == null) MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                else MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) in it.colorFormats
        }
        check(!requested.containsKey(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER) &&
            !requested.containsKey(MediaFormat.KEY_MAX_FPS_TO_ENCODER)) {
            "Offline sequence encoding must not request surface repeats or encoder-side FPS dropping: $requested"
        }
        val effectiveFormat = format.buildUpon().setFrameRate(30f).setAverageBitrate(SequenceRenderLimits.VIDEO_BITRATE).build()
        val encoder: Codec = if (visualSchedule != null) VisualYuvEncoder(
            effectiveFormat, requested, codec, visualSchedule, visualProbe,
        ) else DefaultCodec(
            context, effectiveFormat,
            requested, codec, false, null,
        )
        try {
            check(!requested.containsKey(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER) &&
                !requested.containsKey(MediaFormat.KEY_MAX_FPS_TO_ENCODER)) {
                "Codec configuration introduced unapproved surface-repeat/FPS-cap keys: $requested"
            }
            Log.i("CortoEncoder", "Submitted video MediaFormat: codec=$codec, repeat-previous-frame-after=<unset>, " +
                "max-fps-to-encoder=<unset>, format=$requested")
        } catch (error: Throwable) {
            try { encoder.release() } catch (release: Throwable) { error.addSuppressed(release) }
            throw error
        }
        encoder
    }

    override fun createForAudioEncoding(format: Format, logSessionId: LogSessionId?): Codec = checkedCodec(format, false) {
        require(audioChannels in 1..2 && format.sampleMimeType == MimeTypes.AUDIO_AAC &&
            format.channelCount == audioChannels && format.sampleRate == 48_000
        ) { "Engine requested an unapproved audio encoding configuration." }
        val requested = MediaFormat.createAudioFormat(MimeTypes.AUDIO_AAC, 48_000, audioChannels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, SequenceRenderLimits.AUDIO_BITRATE)
        }
        val codec = chooseEncoder(MimeTypes.AUDIO_AAC, requested) {
            it.profileLevels.any { profile -> profile.profile == MediaCodecInfo.CodecProfileLevel.AACObjectLC }
        }
        SequenceAacCodec.wrap(DefaultCodec(
            context, format.buildUpon().setAverageBitrate(SequenceRenderLimits.AUDIO_BITRATE).build(),
            requested, codec, false, null,
        ))
    }

    private fun checkedCodec(format: Format, video: Boolean, block: () -> Codec): Codec = try {
        block()
    } catch (error: Exception) {
        if (error is ExportException) throw error
        throw ExportException.createForCodec(
            error, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
            ExportException.CodecInfo(format.toString(), video, false, null),
        )
    }

    private fun chooseEncoder(
        mime: String, format: MediaFormat, exactVisualProbe: Boolean = false,
        accepts: (MediaCodecInfo.CodecCapabilities) -> Boolean,
    ): String {
        var exactFailure: Exception? = null
        val selected = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, true) } }
            .sortedBy { !it.isHardwareAccelerated }
            .firstOrNull {
                val capabilities = it.getCapabilitiesForType(mime)
                if (!accepts(capabilities)) false else {
                    val advertised = capabilities.isFormatSupported(format)
                    if (advertised) true else if (!exactVisualProbe) false else {
                        val video = checkNotNull(capabilities.videoCapabilities) {
                            "A native visual-encoder capability probe requires video capability bounds."
                        }
                        Log.i("CortoEncoder", "Exact visual input probe: codec=${it.name} advertised=false " +
                            "widths=${video.supportedWidths} heights=${video.supportedHeights} " +
                            "widthAlignment=${video.widthAlignment} heightAlignment=${video.heightAlignment} requested=$format")
                        var probe: MediaCodec? = null
                        var started = false
                        try {
                            probe = MediaCodec.createByCodecName(it.name)
                            probe.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            probe.start()
                            started = true
                            val actual = probe.inputFormat
                            require(actual.getInteger(MediaFormat.KEY_WIDTH) == format.getInteger(MediaFormat.KEY_WIDTH) &&
                                actual.getInteger(MediaFormat.KEY_HEIGHT) == format.getInteger(MediaFormat.KEY_HEIGHT) &&
                                actual.getInteger(MediaFormat.KEY_COLOR_FORMAT) in setOf(
                                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
                                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                                )) {
                                "Native encoder substituted the exact visual input geometry or YUV layout: $actual"
                            }
                            val slot = probe.dequeueInputBuffer(1_000_000)
                            require(slot >= 0) { "Native exact-profile probe did not expose a writable input image." }
                            checkNotNull(probe.getInputImage(slot)).use { image ->
                                require(image.width == format.getInteger(MediaFormat.KEY_WIDTH) &&
                                    image.height == format.getInteger(MediaFormat.KEY_HEIGHT) && image.planes.size == 3)
                                Log.i("CortoEncoder", "Exact visual input probe accepted: codec=${it.name} input=$actual " +
                                    "planes=${image.planes.map { p -> "${p.rowStride}/${p.pixelStride}" }}")
                            }
                            true
                        } catch (error: Exception) {
                            exactFailure = error
                            Log.e("CortoEncoder", "Exact visual input probe rejected: codec=${it.name} requested=$format", error)
                            false
                        } finally {
                            try { if (started) probe?.stop() } finally { probe?.release() }
                        }
                    }
                }
            }
        if (selected == null) throw IllegalArgumentException(
            "No device encoder supports the exact approved profile; fallback is disabled.", exactFailure,
        )
        return selected.name
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceIsSdrColor(color: ColorInfo?): Boolean = color != null &&
    color.colorSpace == 1 && color.colorTransfer == 3 && color.colorRange == 2 && color.hdrStaticInfo == null &&
    color.lumaBitdepth in setOf(Format.NO_VALUE, 8) && color.chromaBitdepth in setOf(Format.NO_VALUE, 8)

internal class SequenceEngineThread(
    name: String, private val trace: SequenceRenderTrace? = SequenceRenderSession.currentTrace(),
    private val workspaceId: String? = null,
) : Closeable {
    private val thread = HandlerThread(name)
    private val handler: Handler
    init {
        var started = false
        try {
            thread.start()
            started = true
            trace?.acquired("engineOwner")
            handler = Handler(thread.looper)
        } catch (error: Throwable) {
            if (started) {
                thread.quitSafely()
                try {
                    thread.join(30_000)
                    if (thread.isAlive) SequenceRenderSession.poison(error,
                        SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CLOSE, workspaceId,
                            applicationThreadAlive = true)) else trace?.released("engineOwner")
                } catch (close: InterruptedException) {
                    SequenceRenderSession.poison(close,
                        SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CLOSE, workspaceId,
                            applicationThreadAlive = thread.isAlive))
                    Thread.currentThread().interrupt()
                    error.addSuppressed(close)
                }
            }
            throw error
        }
    }
    private var closed = false
    val looper: Looper get() = thread.looper
    val isAlive: Boolean get() = thread.isAlive

    fun <T> call(block: () -> T): T {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Sequence rendering must run on a worker, not the UI thread." }
        val task = FutureTask(block)
        if (!handler.post(task)) throw IOException("Engine Looper refused work.")
        return try {
            task.get(30, TimeUnit.SECONDS)
        } catch (error: ExecutionException) {
            throw requireNotNull(error.cause)
        } catch (error: java.util.concurrent.TimeoutException) {
            SequenceRenderSession.poison(error,
                SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CALL, workspaceId,
                    applicationThreadAlive = thread.isAlive))
            throw IOException("Engine Looper did not acknowledge cleanup/work; workspace ownership must be retained.", error)
        }
    }

    fun await(done: CountDownLatch, isCancelled: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        while (!done.await(25, TimeUnit.MILLISECONDS)) {
            checkExportCancellation(isCancelled)
            if (android.os.SystemClock.elapsedRealtime() > deadline) throw IOException("Bounded media session timed out.")
        }
        checkExportCancellation(isCancelled)
    }

    override fun close() {
        if (closed) return
        thread.quitSafely()
        try { thread.join(30_000) } catch (error: InterruptedException) {
            SequenceRenderSession.poison(error,
                SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CLOSE, workspaceId,
                    applicationThreadAlive = thread.isAlive))
            Thread.currentThread().interrupt()
            throw IOException("Engine thread cleanup was interrupted; workspace ownership must be retained.", error)
        }
        if (thread.isAlive) {
            val error = IOException("Engine thread is still alive; private workspace must not be deleted.")
            SequenceRenderSession.poison(error,
                SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CLOSE, workspaceId,
                    applicationThreadAlive = true))
            throw error
        }
        closed = true
        if (!SequenceRenderSession.isPoisoned()) trace?.released("engineOwner")
    }
}
