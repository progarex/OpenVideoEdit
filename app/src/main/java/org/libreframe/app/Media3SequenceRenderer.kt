package org.libreframe.app

import android.content.ContentUris
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class Media3SequenceRenderer(
    private val context: Context,
    private val visualProbe: VisualEncoderProbe? = null,
) {
    fun execute(
        approval: RenderApproval,
        destination: Uri,
        workspace: RenderWorkspace,
        isCancelled: () -> Boolean,
    ): SequenceRenderReceipt = execute(
        approval, destination, workspace, SequenceRenderTrace.forJob(workspace.jobId), isCancelled,
    )

    fun execute(
        approval: RenderApproval,
        destination: Uri,
        workspace: RenderWorkspace,
        trace: SequenceRenderTrace?,
        isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Render execute requires a worker thread." }
        require(approval.confirmed)
        require(approval.plan.audioMixProof?.analysis?.hasClipping != true) { "AUDIO_CLIPPING: Export is blocked until gains are reduced." }
        return SequenceRenderSession.acquire(trace).use { lease ->
          lease.withOwner {
            val resourceTrace = SequenceRenderSession.currentTrace()
            val cancelled = resourceTrace?.cancellation(isCancelled) ?: isCancelled
            checkExportCancellation(cancelled)
            resourceTrace?.checkpoint(SequenceRenderPhase.ADMISSION)
            verifiedTitleRaster(approval.plan, cancelled)?.close()
            val sourcePinStore = ExportJobStore(context)
            val sourcePinId = "render-engine-${workspace.jobId}"
            var sourcePinned = false
            SequenceRenderSession.pin(workspace.jobId)
            try {
                sourcePinStore.pinSourceUris(sourcePinId, approval.project.sources.map { it.uri }.toSet())
                sourcePinned = true
                val files = RenderWorkspaceFiles(context, workspace, trace = resourceTrace)
                files.prepare(approval, cancelled).use { prepared ->
                    val preparedAudio = if (approval.project.hasAudioEdits)
                        SequenceAudioPreparation.prepare(approval.plan, prepared, files, cancelled) else null
                    require(approval.plan.allSources.none { sameDocument(Uri.parse(it.uri), destination) }) {
                        "Destination aliases an original source."
                    }
                    var ownsDestination = false
                    try {
                        context.contentResolver.openFileDescriptor(destination, "rw")
                            .useSequenceResource(resourceTrace, "destinationDescriptor") { output ->
                            requireNotNull(output) { "Cannot open a fresh seekable destination." }
                            val outputStat = Os.fstat(output.fileDescriptor)
                            prepared.originalDescriptors.forEach { original ->
                                val stat = Os.fstat(original.fileDescriptor)
                                require(stat.st_dev != outputStat.st_dev || stat.st_ino != outputStat.st_ino) {
                                    "Destination aliases an original source; no bytes were written."
                                }
                            }
                            prepared.files.values.forEach { copy ->
                                val stat = Os.stat(copy.path)
                                require(stat.st_dev != outputStat.st_dev || stat.st_ino != outputStat.st_ino)
                            }
                            require(outputStat.st_size == 0L) { "Destination must be fresh and empty." }
                            require(Os.lseek(output.fileDescriptor, 0, OsConstants.SEEK_SET) == 0L)
                            ownsDestination = true
                            checkExportCancellation(cancelled)
                            val muxer = SequenceCappedMuxerFactory(files, approval.plan)
                            encode(approval.plan, prepared, files, muxer, cancelled, preparedAudio)
                            require(muxer.videoFrames == approval.plan.schedule.frameCount)
                            verifySequenceOutput(files.stage, approval.plan, cancelled)
                            val bytes = files.stage.length()
                            require(bytes in 1..SequenceRenderLimits.OUTPUT_BYTES)
                            FileInputStream(files.stage).useSequenceResource(resourceTrace, "workspaceFile") { input ->
                                val buffer = ByteArray(64 * 1024)
                                var offset = 0L
                                while (true) {
                                    checkExportCancellation(cancelled)
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    var written = 0
                                    while (written < count) {
                                        resourceTrace?.checkpoint(SequenceRenderPhase.OUTPUT_COPY)
                                        checkExportCancellation(cancelled)
                                        val amount = Os.pwrite(output.fileDescriptor, buffer, written, count - written, offset + written)
                                        if (amount <= 0) throw IOException("Destination stopped accepting output bytes.")
                                        written += amount
                                        resourceTrace?.wroteDestination(amount)
                                    }
                                    offset += count
                                }
                                require(offset == bytes)
                            }
                            output.fileDescriptor.sync()
                            ParcelFileDescriptor.open(files.stage, ParcelFileDescriptor.MODE_READ_ONLY)
                                .useSequenceResource(resourceTrace, "workspaceFile") { stage ->
                                require(renderFileDigest(stage.fileDescriptor, bytes, cancelled) ==
                                    renderFileDigest(output.fileDescriptor, bytes, cancelled)) {
                                    "Destination readback differs from the verified stage."
                                }
                            }
                            checkExportCancellation(cancelled)
                            return@withOwner SequenceRenderReceipt(bytes, muxer.videoFrames, approval.plan.schedule.durationUs)
                        }
                    } catch (error: Throwable) {
                        if (ownsDestination) {
                            try { deleteDestination(destination) } catch (cleanup: Throwable) {
                                throw IOException(
                                    "${error.message}; partial output cleanup could not be verified at $destination: ${cleanup.message}",
                                    error,
                                ).also { it.addSuppressed(cleanup) }
                            }
                        }
                        throw error
                    }
                }
            } finally {
                if (!SequenceRenderSession.isPoisoned()) {
                    try {
                        if (sourcePinned) sourcePinStore.unpinSources(sourcePinId)
                        SequenceRenderSession.unpin(workspace.jobId)
                    } catch (error: Throwable) {
                        SequenceRenderSession.poison()
                        throw IOException("Render source release was not acknowledged; owned workspace ${workspace.jobId} is retained.", error)
                    }
                }
            }
          }
        }
    }

    fun cleanup(workspace: RenderWorkspace, trace: SequenceRenderTrace? = SequenceRenderTrace.forJob(workspace.jobId)) =
        RenderWorkspaceFiles(context, workspace, trace = trace).cleanup()

    private fun encode(
        plan: SequenceRenderPlan, sources: PreparedRenderSources, files: RenderWorkspaceFiles,
        muxer: SequenceCappedMuxerFactory, isCancelled: () -> Boolean,
        preparedAudio: PreparedSequenceAudio?,
    ) {
        SequenceEngineThread("CortoSequenceExport", files.trace).use { engine ->
            val done = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>()
            var transformer: Transformer? = null
            try {
                engine.call {
                    transformer = Transformer.Builder(context).setLooper(engine.looper)
                        .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setPortraitEncodingEnabled(true)
                        .experimentalSetTrimOptimizationEnabled(false).experimentalSetMaxFramesInEncoder(1)
                        .setVideoFrameProcessorFactory(sequenceFrameProcessorFactory(plan))
                        .setEncoderFactory(StrictSequenceEncoderFactory(context, plan.outputAudioChannels, plan.profile,
                            if (plan.project.hasVisualEdits) plan.schedule else null, visualProbe))
                        .setMuxerFactory(muxer)
                        .setAssetLoaderFactory(sequenceAssetLoaderFactory(context, sources, plan, preparedAudio))
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                failure.set(exportException)
                                done.countDown()
                            }
                            override fun onFallbackApplied(
                                composition: Composition,
                                originalTransformationRequest: androidx.media3.transformer.TransformationRequest,
                                fallbackTransformationRequest: androidx.media3.transformer.TransformationRequest,
                            ) {
                                failure.compareAndSet(null, IOException("Engine fallback was requested; approved profile is immutable."))
                                transformer?.cancel()
                                done.countDown()
                            }
                        }).build()
                    transformer!!.start(sequenceComposition(plan, sources, preparedAudio = preparedAudio), files.stage.absolutePath)
                }
                files.trace?.checkpoint(SequenceRenderPhase.ENCODE)
                engine.await(done, isCancelled)
                failure.get()?.let { throw it }
            } finally {
                try { engine.call { transformer?.cancel() } } catch (error: Throwable) {
                    SequenceRenderSession.poison()
                    throw error
                }
            }
        }
    }

    private fun sameDocument(source: Uri, destination: Uri): Boolean {
        if (source.normalizeScheme() == destination.normalizeScheme()) return true
        if (source.scheme == "file" && destination.scheme == "file" &&
            File(requireNotNull(source.path)).canonicalFile == File(requireNotNull(destination.path)).canonicalFile) return true
        if (DocumentsContract.isDocumentUri(context, source) && DocumentsContract.isDocumentUri(context, destination) &&
            source.authority == destination.authority &&
            DocumentsContract.getDocumentId(source) == DocumentsContract.getDocumentId(destination)) return true
        val a = context.contentResolver.canonicalize(source)
        val b = context.contentResolver.canonicalize(destination)
        return a != null && a == b
    }

    private fun deleteDestination(destination: Uri) {
        if (destination.scheme == "file") {
            val file = File(requireNotNull(destination.path))
            if (!file.delete() || file.exists()) throw IOException("Cannot verify deletion: $destination")
            return
        }
        val document = DocumentsContract.isDocumentUri(context, destination)
        if (document) {
            if (!DocumentsContract.deleteDocument(context.contentResolver, destination)) throw IOException("Deletion refused: $destination")
        } else if (context.contentResolver.delete(destination, null, null) <= 0) throw IOException("Deletion refused: $destination")
        try {
            val media = destination.authority == MediaStore.AUTHORITY
            val column = if (document) DocumentsContract.Document.COLUMN_DOCUMENT_ID else "_id"
            val query = if (media) destination.buildUpon()
                .encodedPath(requireNotNull(destination.encodedPath).substringBeforeLast('/')).build() else destination
            val cursor = context.contentResolver.query(query, arrayOf(column), if (media) "_id=?" else null,
                if (media) arrayOf(ContentUris.parseId(destination).toString()) else null, null)
                ?: throw IOException("Provider refused deletion verification: $destination")
            cursor.use { if (it.moveToFirst()) throw IOException("Partial output still exists: $destination") }
        } catch (_: FileNotFoundException) {
            // Explicit not-found is evidence; generic IO/permission failures are not.
        }
    }
}

internal fun verifySequenceOutput(file: File, plan: SequenceRenderPlan, isCancelled: () -> Boolean) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val channels = plan.outputAudioChannels
        val audioClock = if (channels == 0) null else {
            FileInputStream(file).useSequenceResource(SequenceRenderSession.currentTrace(), "workspaceFile") {
                SequenceAacPresentationClock.inspect(it.channel)
            }.also { it.requireExpectedDuration(plan.schedule.durationUs) }
        }
        require(extractor.trackCount == if (channels == 0) 1 else 2)
        var videoCount = 0
        for (track in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(track)
            if (format.getString(MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H264) {
                videoCount++
                require(format.getInteger(MediaFormat.KEY_WIDTH) == plan.profile.width && format.getInteger(MediaFormat.KEY_HEIGHT) == plan.profile.height)
                require(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)
                require(format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == 1 &&
                    format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == 3 && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == 2)
                renderValidateSps(requireNotNull(format.getByteBuffer("csd-0")), output = true)
                require(abs(format.getLong(MediaFormat.KEY_DURATION) - plan.schedule.durationUs) <= 1)
                selectRenderTrackFromStart(extractor, track)
                var index = 0
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    require(index < plan.schedule.frameCount &&
                        abs(extractor.sampleTime - plan.schedule.frame(index).projectTimeUs) <= 1)
                    index++
                    if (!extractor.advance()) break
                }
                require(index == plan.schedule.frameCount)
                extractor.unselectTrack(track)
            } else {
                require(channels in 1..2 && format.getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_AAC &&
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels && format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000)
                val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
                require(config.remaining() >= 2 && (config.get().toInt() and 255) ushr 3 == 2)
                val clock = requireNotNull(audioClock)
                val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
                selectRenderTrackFromStart(extractor, track)
                var previous = Long.MIN_VALUE
                var first = Long.MIN_VALUE
                var firstNative = Long.MIN_VALUE
                var count = 0
                var packetDelta = 0L
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    val nativeTime = extractor.sampleTime
                    val time = clock.projectTimeUs(nativeTime, domain)
                    require(time > previous && time >= -64_000 && time < plan.schedule.durationUs) {
                        "Encoded AAC sample is outside the project clock: first=$first, packet=$count, " +
                            "time=$time, previous=$previous, duration=${plan.schedule.durationUs}."
                    }
                    if (count == 0) {
                        first = time
                        firstNative = nativeTime
                    }
                    // Only the final partial/EOS AAC packet may use the encoder's end timestamp.
                    require(count == 0 || abs(packetDelta) <= 48_000) {
                        "Encoded AAC departed from the 1024-sample packet clock: " +
                            "first=$first, packet=${count - 1}, time=$previous, delta=$packetDelta."
                    }
                    packetDelta = (nativeTime - firstNative) * 48_000 - count * 1_024_000_000L
                    previous = time
                    require(++count <= 472)
                    if (!extractor.advance()) break
                }
                require(abs(packetDelta) <= 1_024_000_000L) {
                    "Final AAC packet timestamp differs from its sample clock by more than one packet."
                }
                require(count > 0 && first <= 21_334 && previous + 21_334 >= plan.schedule.durationUs - 21_334) {
                    "Encoded AAC does not cover the approved project clock: " +
                        "first=$first, last=$previous, count=$count, duration=${plan.schedule.durationUs}."
                }
                extractor.unselectTrack(track)
            }
        }
        require(videoCount == 1)
    } finally { extractor.release() }
}
