package org.libreframe.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.view.Surface
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

internal data class PlatformDissolvePreview(
    val frameIndex: Int,
    val projectTimeUs: Long,
    val width: Int,
    val height: Int,
    val argb: IntArray,
    val sourcePresentationTimesUs: Map<String, Long>,
) {
    val sourcePresentationTimesByRoleUs: Map<String, Long> get() = sourcePresentationTimesUs
}

internal data class PlatformDissolveReceipt(
    val videoFrameCount: Int,
    val durationUs: Long,
    val byteCount: Long,
    val sha256: String,
    val resourceSnapshot: PlatformDissolveResourceSnapshot,
)

/** Shared bounded decode/EGL/encoder driver. Public destinations remain service-owned. */
internal class BoundedTwoInputRenderer(context: Context) {
    private val context = context.applicationContext
    private val running = AtomicBoolean()
    @Volatile private var resources = PlatformDissolveResources()

    fun resourceSnapshot(): PlatformDissolveResourceSnapshot = resources.snapshot()

    fun captureFrames(
        plan: NativeTwoInputPlan, isCancelled: () -> Boolean,
        onFrame: (PlatformDissolvePreview) -> Unit,
    ): SequencePreviewReceipt = execute(plan, isCancelled) { operation ->
        operation.prepare()
        val times = mutableListOf<Long>()
        repeat(plan.frameCount) { index ->
            val frame = plan.frame(index)
            val rendered = operation.renderFrame(frame, capturePixels = true)
            val pixels = requireNotNull(rendered.first)
            onFrame(PlatformDissolvePreview(index, frame.projectTimeUs, PlatformDissolvePlan.WIDTH,
                PlatformDissolvePlan.HEIGHT, pixels, rendered.second))
            times += frame.projectTimeUs * 1000
        }
        if (plan.editingGraph) operation.finishEditingGraphProofs()
        operation.verifyOriginals()
        SequencePreviewReceipt(times.size, times)
    }

    fun captureFrame(
        plan: NativeTwoInputPlan, index: Int, isCancelled: () -> Boolean = { false },
    ): PlatformDissolvePreview {
        require(index in 0 until plan.frameCount)
        return execute(plan, isCancelled) { operation ->
            operation.prepare()
            val frame = plan.frame(index)
            val rendered = operation.renderFrame(frame, capturePixels = true)
            val pixels = requireNotNull(rendered.first) {
                "PLATFORM_DISSOLVE_READBACK: The shared GPU compositor did not return pixels."
            }
            require(pixels.size == PlatformDissolvePlan.WIDTH * PlatformDissolvePlan.HEIGHT)
            if (plan.editingGraph) operation.finishEditingGraphProofs()
            operation.verifyOriginals()
            PlatformDissolvePreview(index, frame.projectTimeUs, PlatformDissolvePlan.WIDTH,
                PlatformDissolvePlan.HEIGHT, pixels, rendered.second)
        }
    }

    fun export(
        plan: NativeTwoInputPlan, output: File, isCancelled: () -> Boolean = { false },
    ): PlatformDissolveReceipt = exportInternal(plan, output, isCancelled)

    internal fun exportServiceStage(
        plan: NativeTwoInputPlan, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): PlatformDissolveReceipt {
        require(workspace.sourceIds == plan.sourcePlan.allRenderSources.map { it.sourceId })
        val files = RenderWorkspaceFiles(context, workspace)
        require(!renderPathExists(files.directory)) { "A durable native workspace must be fresh, never resumed." }
        return exportInternal(plan, File(files.directory, "transition-native.mp4"), isCancelled, workspace, true)
    }

    private fun exportInternal(
        plan: NativeTwoInputPlan, output: File, isCancelled: () -> Boolean,
        ownedWorkspace: RenderWorkspace? = null, retainWorkspace: Boolean = false,
    ): PlatformDissolveReceipt {
        if (ownedWorkspace == null) requirePrivateOutput(output)
        val receipt = execute(plan, isCancelled, ownedWorkspace, retainWorkspace) { operation ->
            operation.prepare(forExport = true)
            operation.configureEncoder()
            operation.openOutput(operation.videoDestination(output))
            repeat(plan.frameCount) { index ->
                operation.checkActive()
                val frame = plan.frame(index)
                operation.renderFrame(frame, capturePixels = false)
                operation.drainEncoder(endOfStream = false)
            }
            operation.encoder!!.signalEndOfInputStream()
            operation.drainEncoder(endOfStream = true)
            require(operation.encodedFrames == plan.frameCount) {
                "PLATFORM_DISSOLVE_FRAME_COUNT: Encoder did not emit every canonical frame."
            }
            operation.finishMuxer()
            requireNotNull(operation.outputDescriptor).fileDescriptor.sync()
            operation.verifyOutput()
            if (plan.audioProof != null) operation.finishAudio(output)
            if (plan.editingGraph) operation.finishEditingGraphProofs()
            operation.verifyOriginals()
            val descriptor = requireNotNull(operation.outputDescriptor)
            val bytes = Os.fstat(descriptor.fileDescriptor).st_size
            require(bytes in 1..SequenceRenderLimits.OUTPUT_BYTES)
            val hash = renderFileDigest(descriptor.fileDescriptor, bytes, operation.cancelled)
            operation.outputComplete = true
            PlatformDissolveReceipt(operation.encodedFrames, plan.durationUs, bytes, hash,
                operation.resources.snapshot())
        }
        return receipt.copy(resourceSnapshot = resourceSnapshot())
    }

    private fun requirePrivateOutput(output: File) {
        val cache = context.cacheDir.canonicalFile
        val file = output.absoluteFile
        require(file.canonicalFile == file && file.toPath().startsWith(cache.toPath()) && file != cache &&
            file.parentFile?.isDirectory == true && (!file.exists() || file.isFile && file.length() == 0L)) {
            "PLATFORM_DISSOLVE_DESTINATION: A fresh empty regular file under the internal test cache is required."
        }
    }

    private fun <T> execute(
        plan: NativeTwoInputPlan, isCancelled: () -> Boolean,
        ownedWorkspace: RenderWorkspace? = null, retainWorkspace: Boolean = false,
        action: (Operation) -> T,
    ): T {
        check(running.compareAndSet(false, true)) { "This native dissolve renderer is already running." }
        require(!plan.layeredVideo || plan is PlatformLayeredVideoPlan) {
            "LAYERED_VIDEO_PROFILE: Three-role admission requires the complete layered render proof."
        }
        val ledger = PlatformDissolveResources(plan.layeredVideo)
        resources = ledger
        val stopRequested = AtomicBoolean()
        val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        val cancelled = { stopRequested.get() || isCancelled() || SystemClock.elapsedRealtime() >= deadline }
        val lease = try {
            checkExportCancellation(isCancelled)
            SequenceRenderSession.acquire(ownedWorkspace?.let { SequenceRenderTrace.forJob(it.jobId) })
        } catch (error: Throwable) {
            ledger.finish()
            running.set(false)
            throw error
        }
        PlatformDissolveResources.track(ledger)
        val operation = Operation(plan, ledger, cancelled, lease, ownedWorkspace, retainWorkspace)
        val result = AtomicReference<T>()
        val failure = AtomicReference<Throwable>()
        val complete = CountDownLatch(1)
        val worker = Thread({
            try {
                lease.withOwner {
                    try {
                        operation.checkActive()
                        result.set(action(operation))
                    } catch (error: Throwable) {
                        failure.set(error)
                    } finally {
                        try { operation.close() } catch (error: Throwable) {
                            val earlier = failure.get()
                            if (earlier == null) failure.set(error) else earlier.addSuppressed(error)
                        }
                    }
                }
            } catch (error: Throwable) {
                val earlier = failure.get()
                if (earlier == null) failure.set(error) else earlier.addSuppressed(error)
            } finally {
                complete.countDown()
            }
        }, "Corto-platform-dissolve")
        try {
            worker.start()
            val finished = try {
                awaitOperation(complete, operation, deadline, isCancelled)
            } catch (interrupted: InterruptedException) {
                stopRequested.set(true)
                Thread.currentThread().interrupt()
                false
            }
            if (!finished) {
                stopRequested.set(true)
                // Never release a codec/EGL object from this waiting thread.
                val cleanupDeadline = operation.cleanupStartedAtMs.takeIf { it > 0 }?.plus(5_000)
                    ?: (SystemClock.elapsedRealtime() + 5_000)
                val stopped = awaitWorkerStop(worker, complete, cleanupDeadline)
                if (!stopped) {
                    val error = IOException("PLATFORM_DISSOLVE_STOP: Native worker stop was not acknowledged; sources/workspace retained.")
                    SequenceRenderSession.poison(error)
                    SequenceRenderSession.retainPoisonedResources(listOf(operation, worker, lease))
                    throw error
                }
                lease.close()
                if (!SequenceRenderSession.isPoisoned() && operation.closed) ledger.finish()
                if (isCancelled()) throw CancellationException("PLATFORM_DISSOLVE_CANCELLED: Native owner stopped and released.").apply {
                    failure.get()?.let { initCause(it) }
                }
                throw IOException("PLATFORM_DISSOLVE_TIMEOUT: Bounded operation was cancelled.", failure.get())
            }
            if (!awaitWorkerStop(worker, complete, operation.cleanupStartedAtMs + 5_000)) {
                val error = IOException("PLATFORM_DISSOLVE_STOP: Completed native worker did not terminate; owner retained.")
                SequenceRenderSession.poison(error)
                SequenceRenderSession.retainPoisonedResources(listOf(operation, worker, lease))
                throw error
            }
            lease.close()
            if (!SequenceRenderSession.isPoisoned() && operation.closed) ledger.finish()
            failure.get()?.let { throw it }
            return checkNotNull(result.get())
        } catch (error: Throwable) {
            if (worker.state == Thread.State.NEW) lease.close()
            throw error
        } finally {
            if (!worker.isAlive) running.set(false)
        }
    }

    private fun awaitOperation(
        complete: CountDownLatch, operation: Operation, deadline: Long, isCancelled: () -> Boolean,
    ): Boolean {
        while (true) {
            if (complete.count == 0L) return true
            if (isCancelled()) return false
            val cleanupDeadline = operation.cleanupStartedAtMs.takeIf { it > 0 }?.plus(5_000) ?: deadline
            val remaining = minOf(deadline, cleanupDeadline) - SystemClock.elapsedRealtime()
            if (remaining <= 0) return false
            if (complete.await(minOf(50, remaining), TimeUnit.MILLISECONDS)) return true
        }
    }

    private fun awaitWorkerStop(worker: Thread, complete: CountDownLatch, deadline: Long): Boolean {
        var interrupted = Thread.interrupted()
        try {
            while (true) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) return !worker.isAlive
                try {
                    if (!complete.await(remaining, TimeUnit.MILLISECONDS)) return false
                    worker.join(maxOf(1, deadline - SystemClock.elapsedRealtime()))
                    return !worker.isAlive
                } catch (_: InterruptedException) { interrupted = true }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt() }
    }

    private inner class Operation(
        val plan: NativeTwoInputPlan,
        val resources: PlatformDissolveResources,
        private val operationCancelled: () -> Boolean,
        @Suppress("unused") val lease: SequenceRenderSession.Lease,
        ownedWorkspace: RenderWorkspace?,
        private val retainWorkspace: Boolean,
    ) {
        private val workspace = ownedWorkspace ?: renderWorkspace(UUID.randomUUID().toString(), plan.sourcePlan.project)
        private val files = RenderWorkspaceFiles(context, workspace)
        private val store = ExportJobStore(context)
        private val pinId = "platform-dissolve-${workspace.jobId}"
        private var pinned = false
        private var sourcePinned = false
        private var prepared: PreparedRenderSources? = null
        private val decoders = linkedMapOf<String, Decoder>()
        var gl: DissolveEglCompositor? = null
        var encoder: MediaCodec? = null
        private var encoderStarted = false
        private var encoderSurface: Surface? = null
        private var muxer: MediaMuxer? = null
        private var muxerStarted = false
        private var muxerTrack = -1
        private var encoderFormatSeen = false
        private var encoderEnded = false
        var encodedFrames = 0
        var outputDescriptor: ParcelFileDescriptor? = null
        private var output: File? = null
        private var outputDevice = 0L
        private var outputInode = 0L
        var outputComplete = false
        private var verifier: MediaExtractor? = null
        private val audioOwnership = PlatformDissolveAudioOwnership(resources, ::audioCleanupBoundary)
        private var audioPcm: File? = null
        private var audioPcmDataOffset = 0
        private var audioStage: PlatformDissolveAudio.MuxStage? = null
        private var editingProofsFinalized = false
        private val videoStageFile: File get() = File(files.directory, "dissolve-video-only.mp4")
        private var frameDeadlineMs = Long.MAX_VALUE
        val cancelled = { operationCancelled() || SystemClock.elapsedRealtime() >= frameDeadlineMs }
        @Volatile var cleanupStartedAtMs = 0L
        var closed = false

        private fun audioCleanupBoundary(started: Boolean) {
            cleanupStartedAtMs = if (started) SystemClock.elapsedRealtime() else 0L
        }

        fun checkActive() {
            checkExportCancellation(operationCancelled)
            check(SystemClock.elapsedRealtime() < frameDeadlineMs) {
                "PLATFORM_DISSOLVE_FRAME_TIMEOUT: Exact decode and GPU composition exceeded five seconds."
            }
        }

        fun prepare(forExport: Boolean = false) {
            checkActive()
            plan.requireAudioMatches()
            require(!forExport || plan.sourcePlan.audioMixProof?.analysis?.hasClipping != true) {
                "AUDIO_CLIPPING: Reduce gains before export; no automatic normalization or limiter."
            }
            SequenceRenderSession.pin(workspace.jobId)
            pinned = true
            store.pinSourceUris(pinId, plan.sourcePlan.project.renderSourceUris)
            sourcePinned = true
            prepared = files.prepareForPreview(plan.sourcePlan, cancelled)
            if (forExport && plan.editingGraph) {
                val audio = (plan.audioProof?.pcmProof ?: plan.baseline.audioMixProof)?.let {
                    SequenceAudioPreparation.prepareWithProof(
                        if (it.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE) plan.sourcePlan else plan.baseline, prepared!!, files,
                        it, audioOwnership::observer, cancelled)
                }
                audioOwnership.requireReleased()
                audioPcm = audio?.file
                audioPcmDataOffset = if (audioPcm == null) 0 else 44
                require((audioPcm != null) == (plan.audioProof != null)) {
                    "PLATFORM_DISSOLVE_EDITING_PCM: Prepared output audio differs from the explicit editing proof."
                }
            } else if (forExport && plan.audioProof != null) {
                audioPcm = PlatformDissolveAudio.prepare(requireNotNull(plan.legacyDissolve), prepared!!, files, audioOwnership, cancelled)
            }
            checkActive()
            gl = DissolveEglCompositor(PlatformDissolvePlan.WIDTH, PlatformDissolvePlan.HEIGHT, cancelled, plan.layeredVideo)
            if (plan.editingGraph) {
                val graphics = plan.baseline.project.sequence.graphicAssets.associate {
                    it.id to prepared!!.files.getValue(it.id)
                }
                gl!!.configureEditingGraph(plan.baseline, graphics, plan.overlay)
            }
            val roles = plan.decoderRoles
            require((if (plan.layeredVideo) roles.size in 2..3 else roles.size == 2) &&
                roles.map { it.id }.distinct().size == roles.size) {
                "NATIVE_INPUT_ROLES: Independently owned video roles must fit the explicit native profile."
            }
            roles.forEach { role ->
                val source = role.source
                val decoder = Decoder(role.id, source, prepared!!.files.getValue(source.sourceId))
                decoders[role.id] = decoder
                decoder.initialize()
            }
            resources.compositorSnapshot(gl!!.snapshot())
        }

        fun renderFrame(frame: NativeTwoInputFrame, capturePixels: Boolean): Pair<IntArray?, Map<String, Long>> {
            checkActive()
            frameDeadlineMs = SystemClock.elapsedRealtime() + 5_000
            try {
                val actual = linkedMapOf<String, Long>()
                frame.inputs.forEach { input ->
                    checkActive()
                    actual[input.roleId] = decoders.getValue(input.roleId).decode(input.sourceTimeUs)
                }
                val pixels = if (frame.layeredVideo != null) gl!!.renderLayeredVideo(frame.layeredVideo, capturePixels)
                    else if (frame.videoOverlay != null) gl!!.renderVideoOverlay(frame.videoOverlay, capturePixels)
                    else gl!!.render(requireNotNull(frame.dissolve), capturePixels)
                checkActive()
                resources.compositorSnapshot(gl!!.snapshot())
                return pixels to Collections.unmodifiableMap(actual)
            } finally {
                frameDeadlineMs = Long.MAX_VALUE
            }
        }

        fun configureEncoder() {
            checkActive()
            val format = MediaFormat.createVideoFormat("video/avc", PlatformDissolvePlan.WIDTH, PlatformDissolvePlan.HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, SequenceRenderLimits.VIDEO_BITRATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            encoder = MediaCodec.createEncoderByType("video/avc")
            resources.encoderCreated()
            encoder!!.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoderSurface = encoder!!.createInputSurface()
            gl!!.attachEncoderSurface(encoderSurface!!)
            encoder!!.start()
            encoderStarted = true
        }

        fun videoDestination(requested: File): File = if (plan.audioProof == null) requested else videoStageFile

        fun openOutput(requested: File, createMuxer: Boolean = true) {
            checkActive()
            requirePrivateOutput(requested)
            val descriptor = ParcelFileDescriptor.open(requested,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)
            outputDescriptor = descriptor
            val stat = Os.fstat(descriptor.fileDescriptor)
            require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size == 0L)
            prepared!!.originalDescriptors.forEach {
                val original = Os.fstat(it.fileDescriptor)
                require(original.st_dev != stat.st_dev || original.st_ino != stat.st_ino) {
                    "PLATFORM_DISSOLVE_ALIAS: Output aliases an original; no bytes written."
                }
            }
            prepared!!.files.values.forEach {
                val staged = Os.stat(it.path)
                require(staged.st_dev != stat.st_dev || staged.st_ino != stat.st_ino) {
                    "PLATFORM_DISSOLVE_ALIAS: Output aliases a staged source; no bytes written."
                }
            }
            require(requested.canonicalFile == requested.absoluteFile)
            output = requested.absoluteFile
            outputDevice = stat.st_dev
            outputInode = stat.st_ino
            if (createMuxer) muxer = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        fun drainEncoder(endOfStream: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 5_000
            val info = MediaCodec.BufferInfo()
            while (true) {
                checkActive()
                check(SystemClock.elapsedRealtime() < deadline) { "PLATFORM_DISSOLVE_ENCODER_TIMEOUT: Five-second drain bound exceeded." }
                val slot = encoder!!.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                when {
                    slot == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        require(!encoderFormatSeen) { "PLATFORM_DISSOLVE_ENCODER_FORMAT: Repeated output format changes are unsupported." }
                        val format = encoder!!.outputFormat
                        validateVideoFormat(format, requireColor = true)
                        renderValidateSps(requireNotNull(format.getByteBuffer("csd-0")), output = true)
                        muxerTrack = muxer!!.addTrack(format)
                        muxer!!.start()
                        muxerStarted = true
                        encoderFormatSeen = true
                    }
                    slot >= 0 -> {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                require(muxerStarted && encodedFrames < plan.frameCount)
                                require(abs(info.presentationTimeUs - renderFrameTimeUs(encodedFrames)) <= 1) {
                                    "PLATFORM_DISSOLVE_ENCODER_PTS: Output is not the exact canonical CFR30 clock."
                                }
                                require(info.size <= 4 * 1024 * 1024)
                                checkOutputBudget(info.size.toLong() + 1024 * 1024)
                                val data = requireNotNull(encoder!!.getOutputBuffer(slot)).duplicate()
                                data.position(info.offset)
                                data.limit(info.offset + info.size)
                                muxer!!.writeSampleData(muxerTrack, data, info)
                                encodedFrames++
                                checkOutputBudget(0)
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderEnded = true
                        } finally { encoder!!.releaseOutputBuffer(slot, false) }
                        if (encoderEnded) {
                            require(endOfStream) { "PLATFORM_DISSOLVE_ENCODER_EOS: Encoder ended before all frames were submitted." }
                            return
                        }
                    }
                    slot != MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED ->
                        error("PLATFORM_DISSOLVE_ENCODER_STATUS: Unsupported output status $slot.")
                }
            }
        }

        private fun checkOutputBudget(additional: Long) {
            val length = Os.fstat(outputDescriptor!!.fileDescriptor).st_size
            val sourceBytes = files.directory.listFiles()?.filter { it.absoluteFile != output }?.sumOf { it.length() }
                ?: throw IOException("Cannot inspect owned dissolve workspace.")
            require(length + additional <= SequenceRenderLimits.OUTPUT_BYTES &&
                sourceBytes + length + additional <= SequenceRenderLimits.WORKSPACE_BYTES) {
                "PLATFORM_DISSOLVE_BYTES: Existing output/workspace byte cap exceeded."
            }
        }

        fun finishMuxer() {
            require(encoderEnded && muxerStarted)
            muxer!!.stop()
            muxerStarted = false
            muxer!!.release()
            muxer = null
            checkOutputBudget(0)
        }

        fun verifyOutput() {
            checkActive()
            val extractor = MediaExtractor()
            verifier = extractor
            extractor.setDataSource(outputDescriptor!!.fileDescriptor)
            require(extractor.trackCount == 1) { "PLATFORM_DISSOLVE_OUTPUT_TRACKS: Silent output must contain video only." }
            val format = extractor.getTrackFormat(0)
            validateVideoFormat(format, requireColor = true)
            renderValidateSps(requireNotNull(format.getByteBuffer("csd-0")), output = true)
            require(abs(format.getLong(MediaFormat.KEY_DURATION) - plan.durationUs) <= 1_000) {
                "PLATFORM_DISSOLVE_OUTPUT_DURATION: Muxed duration differs from the unchanged project."
            }
            selectRenderTrackFromStart(extractor, 0)
            var count = 0
            while (extractor.sampleTrackIndex >= 0) {
                checkActive()
                require(count < plan.frameCount && extractor.sampleTrackIndex == 0 &&
                    abs(extractor.sampleTime - renderFrameTimeUs(count)) <= 1_000) {
                    "PLATFORM_DISSOLVE_OUTPUT_PTS: Readback frame count/PTS differ from the canonical output."
                }
                require(extractor.sampleFlags and
                    (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0)
                count++
                if (!extractor.advance()) break
            }
            require(count == plan.frameCount)
            extractor.release()
            verifier = null
        }

        fun verifyOriginals() {
            require(prepared!!.originalDescriptors.size == plan.sourcePlan.allRenderSources.size)
            prepared!!.originalDescriptors.zip(plan.sourcePlan.allRenderSources).forEach { (descriptor, source) ->
                checkActive()
                require(Os.fstat(descriptor.fileDescriptor).st_size == source.byteCount &&
                    renderFileDigest(descriptor.fileDescriptor, source.byteCount, cancelled) == source.sha256) {
                    "PLATFORM_DISSOLVE_SOURCE_CHANGED: Original differs from the baseline source proof."
                }
            }
        }

        fun finishEditingGraphProofs() {
            require(plan.editingGraph)
            if (gl?.snapshot()?.closed != true) {
                finalizeEditingGraph()
                closeVideoNative(intermediate = true)
            }
            verifiedTitleRaster(plan.baseline, cancelled)?.close()
            verifyCaptionRasters(plan.baseline, cancelled)
            plan.baseline.project.sequence.graphicAssets.forEach { asset ->
                checkActive()
                ParcelFileDescriptor.open(prepared!!.files.getValue(asset.id), ParcelFileDescriptor.MODE_READ_ONLY)
                    .useSequenceResource(SequenceRenderSession.currentTrace(), "workspaceFile") { descriptor ->
                        verifiedGraphicRaster(descriptor.fileDescriptor, asset,
                            plan.baseline.graphicProofs.single { it.assetId == asset.id }, cancelled).close()
                    }
            }
        }

        private fun finalizeEditingGraph() {
            if (plan.editingGraph && !editingProofsFinalized) {
                gl!!.verifyEditingGraphProofs()
                editingProofsFinalized = true
                resources.compositorSnapshot(gl!!.snapshot())
            }
        }

        fun finishAudio(destination: File) {
            checkActive()
            finalizeEditingGraph()
            closeVideoNative(intermediate = true)
            try {
                outputDescriptor!!.close()
                outputDescriptor = null
            } catch (error: Throwable) {
                retain(error)
                throw error
            }
            val audioPlan = if (plan.audioProof?.pcmProof?.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE)
                plan.sourcePlan else plan.baseline
            val stage = PlatformDissolveAudio.MuxStage(context, audioPlan, requireNotNull(plan.audioProof),
                plan.frameCount, files, resources, cancelled, ::audioCleanupBoundary)
            audioStage = stage
            val composed = stage.encode(videoStageFile, requireNotNull(audioPcm), audioPcmDataOffset)
            stage.close()
            audioStage = null
            verifySequenceOutput(composed, audioPlan, cancelled)
            val bytes = composed.length()
            require(bytes in 1..SequenceRenderLimits.OUTPUT_BYTES)
            openOutput(destination, createMuxer = false)
            val target = requireNotNull(outputDescriptor)
            ParcelFileDescriptor.open(composed, ParcelFileDescriptor.MODE_READ_ONLY).use { source ->
                val sourceHash = renderFileDigest(source.fileDescriptor, bytes, cancelled)
                val buffer = ByteArray(64 * 1024)
                var offset = 0L
                while (offset < bytes) {
                    checkActive()
                    val count = Os.pread(source.fileDescriptor, buffer, 0,
                        minOf(buffer.size.toLong(), bytes - offset).toInt(), offset)
                    require(count > 0)
                    var written = 0
                    while (written < count) {
                        checkActive()
                        val amount = Os.pwrite(target.fileDescriptor, buffer, written, count - written, offset + written)
                        require(amount > 0)
                        written += amount
                    }
                    offset += count
                    checkOutputBudget(0)
                }
                target.fileDescriptor.sync()
                require(Os.fstat(target.fileDescriptor).st_size == bytes &&
                    renderFileDigest(target.fileDescriptor, bytes, cancelled) == sourceHash) {
                    "PLATFORM_DISSOLVE_AUDIO_READBACK: Fresh final output differs from the verified mux stage."
                }
            }
        }

        private fun closeVideoNative(intermediate: Boolean = false) {
            if (cleanupStartedAtMs == 0L) cleanupStartedAtMs = SystemClock.elapsedRealtime()
            var failure: Throwable? = null
            fun attempt(block: () -> Unit) {
                try { block() } catch (error: Throwable) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
            }
            decoders.values.forEach { decoder -> attempt { decoder.close() } }
            attempt {
                encoder?.let { codec ->
                    try { if (encoderStarted) codec.stop() } finally {
                        codec.release()
                        resources.encoderReleased()
                        encoder = null
                        encoderStarted = false
                    }
                }
            }
            // Input Surface ownership cannot move until every native codec has acknowledged release.
            if (resources.snapshot().activeDecoders != 0 || resources.snapshot().activeEncoders != 0) {
                retain(requireNotNull(failure))
                throw failure!!
            }
            attempt {
                gl?.detachEncoderSurface()
                encoderSurface?.release()
                encoderSurface = null
            }
            attempt {
                muxer?.let {
                    try { if (muxerStarted) it.stop() } finally {
                        it.release()
                        muxer = null
                        muxerStarted = false
                    }
                }
            }
            attempt {
                gl?.close()
                gl?.let { resources.compositorSnapshot(it.snapshot()) }
            }
            attempt { verifier?.release(); verifier = null }
            if (failure != null || SequenceRenderSession.isPoisoned()) {
                gl?.let { resources.compositorSnapshot(it.snapshot()) }
                retain(failure ?: IOException("Native ownership was already uncertain."))
                throw failure ?: IOException("Native ownership was already uncertain; workspace retained.")
            }
            if (intermediate) cleanupStartedAtMs = 0L
        }

        fun close() {
            cleanupStartedAtMs = SystemClock.elapsedRealtime()
            closeVideoNative()
            var failure: Throwable? = null
            fun attempt(block: () -> Unit) {
                try { block() } catch (error: Throwable) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
            }
            attempt { audioStage?.close(); audioStage = null }
            attempt { audioOwnership.requireReleased() }
            if (failure != null || SequenceRenderSession.isPoisoned()) {
                retain(failure ?: IOException("Native audio ownership remains uncertain."))
                throw failure ?: IOException("Native audio ownership remains uncertain; sources retained.")
            }
            attempt { outputDescriptor?.close(); outputDescriptor = null }
            attempt { prepared?.close(); prepared = null }
            if (failure != null || SequenceRenderSession.isPoisoned()) {
                retain(failure ?: IOException("Original descriptor close was not acknowledged."))
                throw failure ?: IOException("Original source ownership is uncertain.")
            }
            if (!outputComplete) attempt { deleteOwnedOutput() }
            if (failure != null) {
                retain(failure!!)
                throw failure!!
            }
            if (pinned) { SequenceRenderSession.unpin(workspace.jobId); pinned = false }
            if (!retainWorkspace || !outputComplete) attempt { files.cleanup() }
            if (sourcePinned) {
                attempt { store.unpinSources(pinId); sourcePinned = false }
            }
            failure?.let { throw it }
            closed = true
        }

        private fun deleteOwnedOutput() {
            val file = output ?: return
            require(file.canonicalFile == file.absoluteFile)
            if (!renderPathExists(file)) return
            val stat = Os.lstat(file.path)
            require(stat.st_dev == outputDevice && stat.st_ino == outputInode && OsConstants.S_ISREG(stat.st_mode)) {
                "PLATFORM_DISSOLVE_CLEANUP: Refusing to remove a changed output identity: $file"
            }
            require(file.delete() && !renderPathExists(file)) {
                "PLATFORM_DISSOLVE_CLEANUP: Partial owned output remains at $file"
            }
        }

        private fun retain(error: Throwable) {
            SequenceRenderSession.poison(error)
            SequenceRenderSession.retainPoisonedResources(listOf(this))
        }

        private inner class Decoder(val roleId: String, val source: SequenceSourceSnapshot, val file: File) {
            private var extractor: MediaExtractor? = null
            private var codec: MediaCodec? = null
            private var started = false
            private var inputEnded = false
            private var queuedSamples = 0
            private var decodedSamples = 0
            private var formatSeen = false
            private var lastLatched: Long? = null
            private var videoTrack = -1

            fun initialize() {
                val reader = MediaExtractor()
                extractor = reader
                reader.setDataSource(file.path)
                require(reader.trackCount == if (source.audioChannels == 0) 1 else 2) {
                    "PLATFORM_DISSOLVE_AUDIO: Source tracks differ from the explicit silent/hard-cut audio policy."
                }
                videoTrack = (0 until reader.trackCount).single {
                    reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
                }
                if (source.audioChannels > 0) {
                    val audio = reader.getTrackFormat((0 until reader.trackCount).single { it != videoTrack })
                    require(audio.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" &&
                        audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == source.audioChannels)
                    validateQualifiedAacFormat(audio, setOf(48_000))
                }
                val format = reader.getTrackFormat(videoTrack)
                validateVideoFormat(format, requireColor = true)
                selectRenderTrackFromStart(reader, videoTrack)
                val surface = gl!!.createInput(roleId)
                val decoder = MediaCodec.createDecoderByType("video/avc")
                codec = decoder
                resources.decoderCreated(roleId)
                decoder.configure(format, surface, null, 0)
                decoder.start()
                started = true
            }

            fun decode(targetUs: Long): Long {
                lastLatched?.let {
                    require(targetUs >= it) { "PLATFORM_DISSOLVE_SOURCE_ORDER: Backward native source request." }
                    if (targetUs == it) return it
                }
                val deadline = SystemClock.elapsedRealtime() + 5_000
                val decoder = requireNotNull(codec)
                val reader = requireNotNull(extractor)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    checkActive()
                    check(SystemClock.elapsedRealtime() < deadline) { "PLATFORM_DISSOLVE_DECODE_TIMEOUT: Exact source frame exceeded five seconds." }
                    if (!inputEnded) {
                        val slot = decoder.dequeueInputBuffer(10_000)
                        if (slot >= 0) {
                            if (reader.sampleTrackIndex < 0) {
                                decoder.queueInputBuffer(slot, 0, 0, source.durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                require(reader.sampleTrackIndex == videoTrack &&
                                    queuedSamples < source.videoPresentationTimesUs.size &&
                                    reader.sampleTime == source.videoPresentationTimesUs[queuedSamples])
                                require(reader.sampleFlags and
                                    (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0)
                                val bytes = requireNotNull(decoder.getInputBuffer(slot)).apply { clear() }
                                val size = reader.sampleSize
                                require(size in 1..minOf(bytes.remaining().toLong(), 4L * 1024 * 1024))
                                require(reader.readSampleData(bytes, 0) == size.toInt())
                                decoder.queueInputBuffer(slot, 0, size.toInt(), reader.sampleTime, 0)
                                queuedSamples++
                                reader.advance()
                            }
                        }
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 10_000)
                    when {
                        slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            require(!formatSeen) { "PLATFORM_DISSOLVE_DECODER_FORMAT: Dynamic decoder format changes are unsupported." }
                            validateVideoFormat(decoder.outputFormat, requireColor = true, decoderOutput = true)
                            formatSeen = true
                        }
                        slot >= 0 -> {
                            var released = false
                            try {
                                require(formatSeen && decodedSamples < source.videoPresentationTimesUs.size &&
                                    info.presentationTimeUs == source.videoPresentationTimesUs[decodedSamples]) {
                                    "PLATFORM_DISSOLVE_SOURCE_PTS: Native decoder departed from the exact approved source PTS."
                                }
                                decodedSamples++
                                require(info.presentationTimeUs <= targetUs) {
                                    "PLATFORM_DISSOLVE_EXACT_FRAME: Decoder passed the requested source timestamp."
                                }
                                if (info.presentationTimeUs == targetUs) {
                                    decoder.releaseOutputBuffer(slot, true)
                                    released = true
                                    val actual = gl!!.latchInput(roleId, targetUs)
                                    require(actual == targetUs) { "PLATFORM_DISSOLVE_SURFACE_PTS: Surface timestamp differs from the exact source proof." }
                                    lastLatched = actual
                                    return actual
                                }
                                require(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                                    "PLATFORM_DISSOLVE_SOURCE_EOS: Requested source frame was not decoded."
                                }
                            } finally { if (!released) decoder.releaseOutputBuffer(slot, false) }
                        }
                        slot != MediaCodec.INFO_TRY_AGAIN_LATER && slot != MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED ->
                            error("PLATFORM_DISSOLVE_DECODER_STATUS: Unsupported output status $slot.")
                    }
                }
            }

            fun close() {
                codec?.let { decoder ->
                    try { if (started) decoder.stop() } finally {
                        decoder.release()
                        codec = null
                        started = false
                        resources.decoderReleased()
                    }
                }
                extractor?.release()
                extractor = null
            }
        }
    }

    private fun validateVideoFormat(format: MediaFormat, requireColor: Boolean, decoderOutput: Boolean = false) {
        val mime = format.getString(MediaFormat.KEY_MIME)
        require((mime == "video/avc" || decoderOutput && mime == "video/raw") &&
            format.getInteger(MediaFormat.KEY_WIDTH) == PlatformDissolvePlan.WIDTH &&
            format.getInteger(MediaFormat.KEY_HEIGHT) == PlatformDissolvePlan.HEIGHT &&
            (!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)) {
            "PLATFORM_DISSOLVE_FORMAT: Native geometry/MIME/rotation is unsupported; no fallback."
        }
        if (requireColor) require(
            format.containsKey(MediaFormat.KEY_COLOR_STANDARD) && format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT709 &&
                format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) && format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == MediaFormat.COLOR_TRANSFER_SDR_VIDEO &&
                format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_LIMITED
        ) { "PLATFORM_DISSOLVE_COLOR: Explicit SDR BT.709 limited-range metadata is required." }
        listOf("crop-left" to 0, "crop-top" to 0, "crop-right" to 1279, "crop-bottom" to 719).forEach { (key, value) ->
            require(!format.containsKey(key) || format.getInteger(key) == value) {
                "PLATFORM_DISSOLVE_CROP: Native crop changes are unsupported."
            }
        }
        require(format.keys.none { it.startsWith("crypto") || it.contains("hdr", true) })
    }
}
