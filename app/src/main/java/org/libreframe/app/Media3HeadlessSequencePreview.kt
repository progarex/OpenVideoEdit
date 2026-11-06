package org.libreframe.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoGraph
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import java.io.IOException
import java.util.ArrayDeque
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal class SequencePreviewDiagnosticTrace(
    private val detailedInfoLogging: Boolean = false,
    private val logInfo: (String) -> Unit = { Log.i("CortoPreviewClock", it) },
) {
    private val entries = ArrayDeque<String>()

    @Synchronized
    fun record(entry: String) {
        val suffix = " [truncated]"
        val bounded = (if (entry.length > 1024) entry.take(1024 - suffix.length) + suffix else entry)
            .replace('\r', ' ').replace('\n', ' ')
        if (entries.size == 48) entries.removeFirst()
        entries.addLast(bounded)
        if (detailedInfoLogging) logInfo(bounded)
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList()
}

/** Paused, exact-seek surface-frame feasibility; not a continuous or realtime playback benchmark. */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class Media3HeadlessSequencePreview(
    private val context: Context,
    private val detailedInfoLogging: Boolean = false,
    private val boundaryObserver: ((SequencePreviewBoundaryEvent) -> Unit)? = null,
) {
    private data class Target(val index: Int, val requestMs: Long, val nativeUs: Long, val decodeAnchorMs: Long)
    private data class GraphFrame(val nativeUs: Long, val generation: Int)

    fun capture(
        approval: RenderApproval,
        workspace: RenderWorkspace,
        isCancelled: () -> Boolean,
        onFrame: (SequencePresentedFrame) -> Unit,
    ): SequencePreviewReceipt {
        require(approval.confirmed)
        check(Looper.myLooper() != Looper.getMainLooper()) { "Headless capture requires a worker thread." }
        approval.plan.layeredVideoProof?.let { proof ->
            proof.requireMatches(approval.plan)
            return PlatformLayeredVideoRenderer(context).captureFrames(proof.nativePlan, isCancelled) { frame ->
                require(frame.sourcePresentationTimesByRoleUs == proof.mapping.frame(frame.frameIndex).inputs.associate {
                    it.roleId to it.sourceTimeUs
                })
                onFrame(nativePresentedFrame(frame))
            }
        }
        approval.plan.videoOverlayProof?.let { proof ->
            proof.requireMatches(approval.plan)
            return PlatformVideoOverlayRenderer(context).captureFrames(proof.nativePlan, isCancelled) { frame ->
                require(frame.sourcePresentationTimesUs == proof.mapping.frame(frame.frameIndex).inputs.associate {
                    it.role.name to it.sourceTimeUs
                })
                onFrame(nativePresentedFrame(frame))
            }
        }
        approval.plan.transitionProof?.let { proof ->
            proof.requireMatches(approval.plan)
            return PlatformDissolveRenderer(context).captureFrames(proof.nativePlan, isCancelled) { frame ->
                require(frame.sourcePresentationTimesUs == proof.mapping.frame(frame.frameIndex).inputs.associate {
                    it.sourceId to it.sourceTimeUs
                })
                val rgba = java.nio.ByteBuffer.allocateDirect(frame.argb.size * 4)
                frame.argb.forEach { pixel ->
                    rgba.put((pixel ushr 16).toByte()); rgba.put((pixel ushr 8).toByte())
                    rgba.put(pixel.toByte()); rgba.put((pixel ushr 24).toByte())
                }
                rgba.flip()
                onFrame(SequencePresentedFrame(frame.projectTimeUs * 1000, frame.width, frame.height,
                    frame.width * 4, 4, rgba))
            }
        }
        return captureTargets(approval.plan, workspace, isCancelled, onFrame, (0 until approval.plan.schedule.frameCount).toList())
    }

    fun captureFrame(
        plan: SequenceRenderPlan, frameIndex: Int, isCancelled: () -> Boolean,
        compareClipId: String? = null,
    ): VisualPreviewFrame {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Headless capture requires a worker thread." }
        require(frameIndex in 0 until plan.schedule.frameCount) { "Preview frame index is outside the accepted schedule." }
        require(compareClipId == null || plan.project.sequence.clips.any { it.id == compareClipId }) { "Compare clip is missing." }
        plan.layeredVideoProof?.let { proof ->
            require(compareClipId == null) { "LAYERED_VIDEO_COMPARE_UNSUPPORTED: Compare cannot bypass the complete graph." }
            proof.requireMatches(plan)
            val frame = PlatformLayeredVideoRenderer(context).captureFrame(proof.nativePlan, frameIndex, isCancelled)
            require(frame.sourcePresentationTimesByRoleUs == proof.mapping.frame(frameIndex).inputs.associate {
                it.roleId to it.sourceTimeUs
            } && frame.projectTimeUs == proof.mapping.frame(frameIndex).projectTimeUs)
            checkExportCancellation(isCancelled)
            return VisualPreviewFrame(Bitmap.createBitmap(frame.argb, frame.width, frame.height, Bitmap.Config.ARGB_8888),
                frame.projectTimeUs, frameIndex, plan.projectRevision)
        }
        plan.videoOverlayProof?.let { proof ->
            require(compareClipId == null) { "VIDEO_OVERLAY_COMPARE_UNSUPPORTED: Compare cannot bypass the approved PiP graph." }
            proof.requireMatches(plan)
            val frame = PlatformVideoOverlayRenderer(context).captureFrame(proof.nativePlan, frameIndex, isCancelled)
            require(frame.sourcePresentationTimesUs == proof.mapping.frame(frameIndex).inputs.associate {
                it.role.name to it.sourceTimeUs
            } && frame.projectTimeUs == proof.mapping.frame(frameIndex).projectTimeUs)
            checkExportCancellation(isCancelled)
            return VisualPreviewFrame(Bitmap.createBitmap(frame.argb, frame.width, frame.height, Bitmap.Config.ARGB_8888),
                frame.projectTimeUs, frameIndex, plan.projectRevision)
        }
        plan.transitionProof?.let { proof ->
            require(compareClipId == null) { "TRANSITION_COMPARE_UNSUPPORTED: Compare cannot bypass or misrepresent the approved blend." }
            proof.requireMatches(plan)
            val frame = PlatformDissolveRenderer(context).captureFrame(proof.nativePlan, frameIndex, isCancelled)
            require(frame.sourcePresentationTimesUs == proof.mapping.frame(frameIndex).inputs.associate {
                it.sourceId to it.sourceTimeUs
            } && frame.projectTimeUs == proof.mapping.frame(frameIndex).projectTimeUs)
            checkExportCancellation(isCancelled)
            return VisualPreviewFrame(Bitmap.createBitmap(frame.argb, frame.width, frame.height, Bitmap.Config.ARGB_8888),
                frame.projectTimeUs, frameIndex, plan.projectRevision)
        }
        require(plan.project.sequence.crossDissolve == null) { "TRANSITION_DISPATCH_REQUIRED: Missing native preview proof." }
        require(plan.project.sequence.videoOverlay == null) { "VIDEO_OVERLAY_DISPATCH_REQUIRED: Missing native preview proof." }
        val workspace = renderWorkspace(UUID.randomUUID().toString(), plan.project)
        var captured: VisualPreviewFrame? = null
        var captureFailure: Throwable? = null
        var initializingTimeline = frameIndex != 0
        try {
            // Still-only preview is not an audible/export approval; clipping must not hide valid video.
            captureTargets(plan, workspace, isCancelled, { frame ->
                // A fresh CompositionPlayer has millisecond placeholder child durations. Present
                // the real graph origin before seeking into a clipped child, as full capture does.
                if (initializingTimeline) {
                    initializingTimeline = false
                    return@captureTargets
                }

                require(captured == null) { "Single-target preview presented more than one image." }
                val pixels = IntArray(frame.width * frame.height)
                val rgba = frame.rgba
                val origin = rgba.position()
                for (y in 0 until frame.height) for (x in 0 until frame.width) {
                    val offset = origin + y * frame.rowStride + x * frame.pixelStride
                    val r = rgba.get(offset).toInt() and 255
                    val g = rgba.get(offset + 1).toInt() and 255
                    val b = rgba.get(offset + 2).toInt() and 255
                    pixels[y * frame.width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
                val bitmap = Bitmap.createBitmap(pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
                captured = VisualPreviewFrame(bitmap, frame.actualPresentationTimeNs / 1000L, frameIndex, plan.projectRevision)
            }, if (frameIndex == 0) listOf(0) else listOf(0, frameIndex), compareClipId)
            checkExportCancellation(isCancelled)
            return requireNotNull(captured) { "Single-target preview did not present an actual source image." }
        } catch (error: Throwable) {
            captureFailure = error
            captured?.bitmap?.recycle()
            throw error
        } finally {
            try { RenderWorkspaceFiles(context, workspace).cleanup() } catch (error: Throwable) {
                captured?.bitmap?.recycle()
                captureFailure?.let(error::addSuppressed)
                throw error
            }
        }
    }

    private fun nativePresentedFrame(frame: PlatformDissolvePreview): SequencePresentedFrame {
        val rgba = java.nio.ByteBuffer.allocateDirect(frame.argb.size * 4)
        frame.argb.forEach { pixel ->
            rgba.put((pixel ushr 16).toByte()); rgba.put((pixel ushr 8).toByte())
            rgba.put(pixel.toByte()); rgba.put((pixel ushr 24).toByte())
        }
        rgba.flip()
        return SequencePresentedFrame(frame.projectTimeUs * 1000, frame.width, frame.height, frame.width * 4, 4, rgba)
    }

    private fun captureTargets(
        plan: SequenceRenderPlan, workspace: RenderWorkspace, isCancelled: () -> Boolean,
        onFrame: (SequencePresentedFrame) -> Unit, requiredIndices: List<Int>, compareClipId: String? = null,
    ): SequencePreviewReceipt {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Headless capture requires a worker thread." }
        require(plan.layeredVideoProof == null && !plan.project.requiresLayeredVideoRender) {
            "LAYERED_VIDEO_DISPATCH_REQUIRED: Legacy Media3 preview cannot drop the layered graph."
        }
        require(plan.transitionProof == null && plan.project.sequence.crossDissolve == null) {
            "TRANSITION_DISPATCH_REQUIRED: Legacy Media3 preview cannot drop a transition."
        }
        require(plan.videoOverlayProof == null && plan.project.sequence.videoOverlay == null) {
            "VIDEO_OVERLAY_DISPATCH_REQUIRED: Legacy Media3 preview cannot drop PiP."
        }
        return SequenceRenderSession.acquire().use { lease ->
          lease.withOwner {
            verifiedTitleRaster(plan, isCancelled)?.close()
            verifyCaptionRasters(plan, isCancelled)
            SequenceRenderSession.pin(workspace.jobId)
            val sourcePinStore = ExportJobStore(context)
            val sourcePinId = "render-preview-${workspace.jobId}"
            var sourcePinned = false
            val nativeResourcesReleased = AtomicBoolean(true)
            try {
                sourcePinStore.pinSourceUris(sourcePinId, plan.project.renderSourceUris)
                sourcePinned = true
                RenderWorkspaceFiles(context, workspace).prepareForPreview(plan, isCancelled).useAcknowledgedPreviewResource(
                    nativeResourcesReleased::get, { SequenceRenderSession.retainPoisonedResources(listOf(it)) },
                ) { sources ->
                    SequenceEngineThread("CortoSequencePreview", workspaceId = workspace.jobId).useAcknowledgedPreviewResource(
                        nativeResourcesReleased::get, { SequenceRenderSession.retainPoisonedResources(listOf(it)) },
                    ) { engine ->
                        val schedule = plan.schedule
                        val done = CountDownLatch(1)
                        val failure = AtomicReference<Throwable?>()
                        val first = requiredIndices.first()
                        val target = AtomicReference(Target(0, schedule.pausedSeekPositionMs(first),
                            schedule.frame(first).projectTimeUs, schedule.pausedSeekPositionMs(schedule.pausedDecodeAnchorIndex(first))))
                        val progress = AtomicReference("preparing paused target=0")
                        val presented = mutableListOf<Long>()
                        val observedThrough = AtomicInteger(-1)
                        val graphLock = Any()
                        val graphFlushLock = Any()
                        val callbackEpoch = SequencePreviewCallbackEpoch()
                        val pending = ArrayDeque<GraphFrame>()
                        val rendered = ArrayDeque<GraphFrame>()
                        val trace = SequencePreviewDiagnosticTrace(detailedInfoLogging)
                        val startedAtMs = SystemClock.elapsedRealtime()
                        var traceCount = 0L
                        var flushCount = 0
                        var inputCount = 0
                        var outputCount = 0
                        var imageCount = 0
                        var graphGeneration = 0
                        var ready = false
                        var advanceQueued = false
                        var player: CompositionPlayer? = null
                        var actualGraph: VideoGraph? = null
                        var repeatRenderQueued = false
                        val initialDeadlineArmed = AtomicBoolean()
                        val closingPreview = AtomicBoolean()
                        val graphInputRegistered = AtomicBoolean()
                        val releaseFailure = AtomicReference<PlaybackException?>()
                        val playerPlaybackLooper = AtomicReference<Looper?>()
                        val playbackLooper = AtomicReference<Looper?>()
                        var releasing = false
                        var reader: ImageReader? = null
                        val handler = Handler(engine.looper)
                        var ownerPhase = SequenceOwnerPhase.CAPTURE
                        val stopWasAcknowledged = AtomicBoolean()
                        val releaseWasAcknowledged = AtomicBoolean()

                        fun ownerContext(): SequenceOwnerFailureContext {
                            val playback = playbackLooper.get()
                            return SequenceOwnerFailureContext(ownerPhase, workspace.jobId,
                                playerCreated = player != null, graphCreated = actualGraph != null,
                                inputRegistered = graphInputRegistered.get(), playbackLooperObserved = playback != null,
                                applicationThreadAlive = engine.isAlive,
                                playbackThreadAlive = (playerPlaybackLooper.get() ?: playback)?.thread?.isAlive,
                                stopAcknowledged = stopWasAcknowledged.get(), releaseAcknowledged = releaseWasAcknowledged.get(),
                                cancellationRequested = runCatching(isCancelled).getOrDefault(false))
                        }
                        fun boundary(value: SequencePreviewCancellationBoundary) {
                            boundaryObserver?.invoke(SequencePreviewBoundaryEvent(value, ownerContext(), presented.size))
                        }

                        fun diagnose(event: String) {
                            synchronized(graphLock) {
                                val current = target.get()
                                val mapping = schedule.frame(requiredIndices[current.index])
                                val entry = "#${++traceCount} +${SystemClock.elapsedRealtime() - startedAtMs}ms " +
                                    "$event; target=${current.index} requestMs=${current.requestMs} decodeAnchorMs=${current.decodeAnchorMs} " +
                                    "expectedNativeUs=${current.nativeUs} sourceUs=${mapping.sourceTimeUs} " +
                                    "clip=${mapping.clipId} source=${mapping.sourceId} generation=$graphGeneration " +
                                    "flushes=$flushCount inputs=$inputCount outputs=$outputCount images=$imageCount " +
                                    "pendingCount=${pending.size} pendingHead=${pending.take(8).map { "${it.nativeUs}@${it.generation}" }} " +
                                    "renderedCount=${rendered.size} renderedHead=${rendered.take(8).map { "${it.nativeUs}@${it.generation}" }}"
                                trace.record(entry)
                            }
                        }
                        fun observePlaybackLooper() {
                            val actual = checkNotNull(Looper.myLooper()) { "Native graph callback has no playback looper." }
                            check(actual !== engine.looper && actual !== Looper.getMainLooper()) {
                                "Native graph callback must run on its distinct shared playback looper."
                            }
                            check(actual === playerPlaybackLooper.get()) {
                                "Native graph callback does not use this CompositionPlayer's owned playback looper."
                            }
                            val prior = playbackLooper.get()
                            check(prior == null || prior === actual) { "Native graph callbacks changed shared playback looper identity." }
                            playbackLooper.compareAndSet(null, actual)
                        }
                        fun fail(error: Throwable) {
                            if (failure.get() != null) return
                            diagnose("FAIL ${error.javaClass.simpleName}: ${error.message}")
                            val boundaryTrace = trace.snapshot().joinToString("\n")
                            failure.compareAndSet(null, IOException(
                                "${error.message}\nBounded actual preview boundary trace:\n$boundaryTrace", error,
                            ))
                            done.countDown()
                        }
                        fun armTargetDeadline(current: Target) {
                            handler.postDelayed({
                                if (failure.get() == null && presented.size <= current.index && target.get() == current) {
                                    fail(IOException(
                                        "Paused seek did not present REQUIRED target=${current.index}, requestMs=${current.requestMs}, " +
                                            "expectedNativeUs=${current.nativeUs}; ${progress.get()}",
                                    ))
                                }
                            }, 5_000)
                        }
                        fun presentRetainedRepeat() {
                            val current = target.get()
                            val frameIndex = requiredIndices[current.index]
                            if (failure.get() != null || repeatRenderQueued || presented.size > current.index ||
                                schedule.pausedDecodeAnchorIndex(frameIndex) == frameIndex) return
                            repeatRenderQueued = true
                            handler.post {
                                repeatRenderQueued = false
                                if (failure.get() != null || target.get() != current || presented.size > current.index) return@post
                                val available = synchronized(graphLock) {
                                    pending.firstOrNull()?.let { it.generation == current.index && abs(it.nativeUs - current.nativeUs) <= 1 } == true
                                }
                                if (available) {
                                    try {
                                        diagnose("repeat.present exactNativeUs=${current.nativeUs}")
                                        actualGraph!!.renderOutputFrame(VideoFrameProcessor.RENDER_OUTPUT_FRAME_WITH_PRESENTATION_TIME)
                                    } catch (error: Throwable) { fail(error) }
                                }
                            }
                        }
                        fun advanceAfterActualImage() {
                            if (failure.get() != null || !ready || advanceQueued || presented.size <= target.get().index) return
                            if (presented.size == requiredIndices.size) {
                                done.countDown()
                                return
                            }
                            advanceQueued = true
                            handler.post {
                                advanceQueued = false
                                if (failure.get() == null && ready && presented.size > target.get().index) {
                                    try {
                                        val nextFrame = requiredIndices[presented.size]
                                        val next = Target(presented.size, schedule.pausedSeekPositionMs(nextFrame),
                                            schedule.frame(nextFrame).projectTimeUs,
                                            schedule.pausedSeekPositionMs(schedule.pausedDecodeAnchorIndex(nextFrame)))
                                        val previous = target.get()
                                        val retained = schedule.pausedDecodeAnchorIndex(nextFrame) != nextFrame &&
                                            previous.requestMs == next.decodeAnchorMs
                                        synchronized(graphLock) {
                                            target.set(next)
                                            if (retained) {
                                                graphGeneration = next.index
                                                val queued = pending.map {
                                                    if (abs(it.nativeUs - next.nativeUs) <= 1) it.copy(generation = next.index) else it
                                                }
                                                pending.clear(); pending.addAll(queued)
                                            }
                                        }
                                        progress.set("paused seek target=${next.index}, requestMs=${next.requestMs}, captured=${presented.size}")
                                        if (retained) {
                                            diagnose("repeat.retain sourceOwnerMs=${next.decodeAnchorMs}")
                                            presentRetainedRepeat()
                                        } else {
                                            diagnose("seekTo.begin ready=$ready playerState=${player!!.playbackState}")
                                            player!!.seekTo(next.decodeAnchorMs)
                                            diagnose("seekTo.return positionMs=${player!!.currentPosition}")
                                            boundary(SequencePreviewCancellationBoundary.SEEK_SUBMITTED)
                                        }
                                        armTargetDeadline(next)
                                    } catch (error: Throwable) { fail(error) }
                                }
                            }
                        }

                        try {
                            engine.call {
                                val factory = object : VideoGraph.Factory {
                                    override fun supportsMultipleInputs(): Boolean = false
                                    override fun create(
                                        context: Context,
                                        outputColorInfo: ColorInfo,
                                        debugViewProvider: DebugViewProvider,
                                        listener: VideoGraph.Listener,
                                        listenerExecutor: Executor,
                                        initialTimestampOffsetUs: Long,
                                        renderFramesAutomatically: Boolean,
                                    ): VideoGraph {
                                        observePlaybackLooper()
                                        diagnose("graph.create.begin")
                                        val observedListener = object : VideoGraph.Listener {
                                            override fun onOutputSizeChanged(width: Int, height: Int) {
                                                diagnose("graph.size ${width}x$height")
                                                listener.onOutputSizeChanged(width, height)
                                            }
                                            override fun onOutputFrameRateChanged(frameRate: Float) {
                                                listener.onOutputFrameRateChanged(frameRate)
                                            }
                                            override fun onError(exception: VideoFrameProcessingException) {
                                                diagnose("graph.error ${exception.message}")
                                                listener.onError(exception)
                                            }
                                            override fun onEnded(finalFramePresentationTimeUs: Long) {
                                                if (!callbackEpoch.isCurrentOutput() || closingPreview.get()) {
                                                    diagnose("graph.ended.invalidated nativeUs=$finalFramePresentationTimeUs")
                                                    return
                                                }
                                                listener.onEnded(finalFramePresentationTimeUs)
                                            }
                                            override fun onOutputFrameAvailableForRendering(timeUs: Long, isRedrawnFrame: Boolean) {
                                                if (!callbackEpoch.isCurrentOutput() || closingPreview.get()) {
                                                    diagnose("graph.available.invalidated nativeUs=$timeUs redrawn=$isRedrawnFrame")
                                                    return
                                                }
                                                synchronized(graphLock) {
                                                    outputCount++
                                                    if (pending.size >= 3_001) {
                                                        fail(IOException("Bounded native seek graph queue exceeded."))
                                                    } else if (!isRedrawnFrame) {
                                                        pending.addLast(GraphFrame(timeUs, graphGeneration))
                                                    } else {
                                                        rendered.addLast(GraphFrame(timeUs, graphGeneration))
                                                    }
                                                }
                                                diagnose("graph.available nativeUs=$timeUs redrawn=$isRedrawnFrame")
                                                listener.onOutputFrameAvailableForRendering(timeUs, isRedrawnFrame)
                                                diagnose("graph.available.forwarded nativeUs=$timeUs")
                                                presentRetainedRepeat()
                                            }
                                        }
                                        val delegate = sequenceVideoGraphFactory(plan).create(
                                            context, if (plan.requiresVisualPipeline) ColorInfo.SDR_BT709_LIMITED else outputColorInfo,
                                            debugViewProvider, observedListener, callbackEpoch.executor(listenerExecutor),
                                            initialTimestampOffsetUs, renderFramesAutomatically,
                                        )
                                        diagnose("graph.create.end")
                                        return object : VideoGraph by delegate {
                                            private var inputBackpressured = false

                                            override fun registerInput(inputIndex: Int) {
                                                observePlaybackLooper()
                                                diagnose("graph.registerInput.begin input=$inputIndex automatic=$renderFramesAutomatically offsetUs=$initialTimestampOffsetUs")
                                                boundary(SequencePreviewCancellationBoundary.BEFORE_INPUT_REGISTRATION)
                                                delegate.registerInput(inputIndex)
                                                graphInputRegistered.set(true)
                                                diagnose("graph.registerInput.end input=$inputIndex")
                                            }

                                            override fun registerInputStream(
                                                inputIndex: Int,
                                                inputType: Int,
                                                format: Format,
                                                effects: List<Effect>,
                                                offsetToAddUs: Long,
                                            ) {
                                                observePlaybackLooper()
                                                diagnose("graph.stream input=$inputIndex type=$inputType offsetUs=$offsetToAddUs format=$format")
                                                delegate.registerInputStream(inputIndex, inputType, format, effects, offsetToAddUs)
                                                diagnose("graph.stream.registered input=$inputIndex")
                                            }

                                            override fun registerInputFrame(inputIndex: Int): Boolean {
                                                observePlaybackLooper()
                                                if (closingPreview.get()) return false
                                                val accepted = delegate.registerInputFrame(inputIndex)
                                                if (!accepted && delegate.getPendingInputFrameCount(inputIndex) >= 1) {
                                                    if (!inputBackpressured) {
                                                        diagnose("graph.input.backpressure input=$inputIndex pending=1")
                                                        inputBackpressured = true
                                                    }
                                                    return false
                                                }
                                                inputBackpressured = false
                                                synchronized(graphLock) { if (accepted) inputCount++ }
                                                diagnose("graph.input accepted=$accepted input=$inputIndex count=${delegate.getPendingInputFrameCount(inputIndex)}")
                                                if (accepted && initialDeadlineArmed.compareAndSet(false, true)) handler.post {
                                                    if (target.get().index == 0) {
                                                        diagnose("initial.input.admitted frameDeadlineMs=5000")
                                                        armTargetDeadline(target.get())
                                                    }
                                                }
                                                return accepted
                                            }

                                            override fun flush() {
                                                synchronized(graphFlushLock) {
                                                    diagnose("graph.flush.begin")
                                                    delegate.flush()
                                                    callbackEpoch.acknowledgedFlush()
                                                    synchronized(graphLock) {
                                                        flushCount++
                                                        pending.clear()
                                                        rendered.clear()
                                                        graphGeneration = target.get().index
                                                    }
                                                    diagnose("graph.flush.end")
                                                }
                                            }

                                            override fun renderOutputFrame(renderTimeNs: Long) {
                                                val native = synchronized(graphLock) { pending.pollFirst() }
                                                val current = target.get()
                                                diagnose("graph.render requestedNs=$renderTimeNs nativeUs=${native?.nativeUs} nativeGeneration=${native?.generation}")
                                                if (renderTimeNs == VideoFrameProcessor.DROP_OUTPUT_FRAME) {
                                                    val diagnostic = "nativePtsUs=${native?.nativeUs}, generation=${native?.generation}, " +
                                                        "target=${current.index}, requestMs=${current.requestMs}, " +
                                                        "expectedNativeUs=${current.nativeUs}, " +
                                                        "phaseUs=${native?.let { it.nativeUs - current.nativeUs }}; ${progress.get()}"
                                                    if (native == null) {
                                                        fail(IOException("Unclassified paused-seek graph drop: $diagnostic"))
                                                    } else if (native.generation == current.index &&
                                                        abs(native.nativeUs - current.nativeUs) <= 1 &&
                                                        observedThrough.get() < current.index) {
                                                        fail(IOException("Paused seek dropped REQUIRED target frame: $diagnostic"))
                                                    }
                                                    diagnose("Paused-seek graph discard: $diagnostic")
                                                    delegate.renderOutputFrame(renderTimeNs)
                                                } else {
                                                    if (native == null) {
                                                        fail(IOException("Native render request has no FIFO frame; ${progress.get()}"))
                                                    } else synchronized(graphLock) {
                                                        if (rendered.size >= 16) fail(IOException("Undrained native seek surface queue exceeded."))
                                                        else rendered.addLast(native)
                                                    }
                                                    // This mode preserves the actual native graph frame time, not the seek request.
                                                    delegate.renderOutputFrame(VideoFrameProcessor.RENDER_OUTPUT_FRAME_WITH_PRESENTATION_TIME)
                                                }
                                                diagnose("graph.render.return")
                                            }
                                        }.also { actualGraph = it }
                                    }
                                }
                                val outputWidth = plan.profile.width
                                val outputHeight = plan.profile.height
                                reader = ImageReader.newInstance(outputWidth, outputHeight, PixelFormat.RGBA_8888, 2).also { images ->
                                    images.setOnImageAvailableListener({ available ->
                                        try {
                                            while (true) {
                                                val image = available.acquireNextImage() ?: break
                                                image.use {
                                                    checkExportCancellation(isCancelled)
                                                    val actualNs = image.timestamp
                                                    require(actualNs >= 0 && actualNs % 1000L == 0L)
                                                    val actualUs = actualNs / 1000L
                                                    val current = target.get()
                                                    synchronized(graphLock) { imageCount++ }
                                                    val native = synchronized(graphLock) {
                                                        val frame = rendered.firstOrNull { it.nativeUs == actualUs }
                                                        if (frame != null) rendered.remove(frame)
                                                        frame
                                                    }
                                                    diagnose("image.actual nativeNs=$actualNs graphUs=${native?.nativeUs} graphGeneration=${native?.generation}")
                                                    if (actualUs < current.nativeUs - 1 ||
                                                        (native != null && native.generation < current.index) ||
                                                        (observedThrough.get() >= current.index && abs(actualUs - current.nativeUs) <= 1)) {
                                                        diagnose("Stale/preroll surface nativeUs=$actualUs, generation=${native?.generation}, " +
                                                            "requiredTarget=${current.index}, expectedNativeUs=${current.nativeUs}")
                                                    } else {
                                                        require(native != null && native.generation == current.index) {
                                                            "Actual surface frame lacks matching current native graph render: actualUs=$actualUs; ${progress.get()}"
                                                        }
                                                        require(abs(actualUs - current.nativeUs) <= 1 && presented.size == current.index) {
                                                            "Paused seek missed/duplicated required target=${current.index}: " +
                                                                "requestMs=${current.requestMs}, expectedNativeUs=${current.nativeUs}, actualUs=$actualUs, " +
                                                                "captured=${presented.size}"
                                                        }
                                                        require(image.width == outputWidth && image.height == outputHeight && image.planes.size == 1)
                                                        val plane = image.planes[0]
                                                        require(plane.pixelStride == 4 && plane.rowStride >= image.width * 4)
                                                        onFrame(SequencePresentedFrame(actualNs, image.width, image.height,
                                                            plane.rowStride, plane.pixelStride, plane.buffer))
                                                        presented += actualNs
                                                        observedThrough.set(current.index)
                                                        progress.set("paused target=${current.index} observed actualNativeNs=$actualNs, captured=${presented.size}")
                                                        diagnose("image.accepted captured=${presented.size}")
                                                        boundary(SequencePreviewCancellationBoundary.ACTUAL_FRAME)
                                                    }
                                                }
                                            }
                                            advanceAfterActualImage()
                                        } catch (error: Throwable) { fail(error) }
                                    }, handler)
                                }
                                player = CompositionPlayer.Builder(context).setLooper(engine.looper)
                                    .setMediaSourceFactory(sequenceLocalMediaSourceFactory(sources, plan))
                                    .setLoadControl(sequenceLoadControl()).setVideoGraphFactory(factory)
                                    .experimentalSetLateThresholdToDropInputUs(C.TIME_UNSET).build()
                                nativeResourcesReleased.set(false)
                                // The player owns this looper before any graph/input callback can discover it.
                                playerPlaybackLooper.set(player!!.playbackLooper)
                                boundary(SequencePreviewCancellationBoundary.LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY)
                                player!!.addListener(object : Player.Listener {
                                    override fun onPlayerError(error: PlaybackException) {
                                        if (releasing) releaseFailure.compareAndSet(null, error)
                                        fail(error)
                                    }
                                    override fun onPositionDiscontinuity(
                                        oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
                                    ) {
                                        diagnose("player.discontinuity reason=$reason oldMs=${oldPosition.positionMs} newMs=${newPosition.positionMs}")
                                    }
                                    override fun onRenderedFirstFrame() { diagnose("player.firstFrame") }
                                    override fun onPlaybackStateChanged(playbackState: Int) {
                                        ready = playbackState == Player.STATE_READY
                                        diagnose("player.state=$playbackState ready=$ready")
                                        if (playbackState == Player.STATE_ENDED && presented.size != requiredIndices.size) {
                                            fail(IOException("Paused-seek player ended before every required target appeared; ${progress.get()}"))
                                        } else advanceAfterActualImage()
                                    }
                                })
                                player!!.volume = 0f
                                player!!.setVideoSurface(reader!!.surface, Size(outputWidth, outputHeight))
                                player!!.setComposition(sequenceComposition(plan, sources, compareClipId, includeAudio = false))
                                if (target.get().decodeAnchorMs > 0) player!!.seekTo(target.get().decodeAnchorMs)
                                diagnose("player.prepare.begin")
                                player!!.prepare()
                                diagnose("player.prepare.return initialPreparationUsesSessionBound")
                            }
                            engine.await(done, isCancelled)
                            failure.get()?.let { throw it }
                            require(presented.size == requiredIndices.size)
                            return@withOwner SequencePreviewReceipt(presented.size, Collections.unmodifiableList(presented.toList()))
                        } finally {
                            try {
                                val stopAcknowledged = CountDownLatch(1)
                                engine.call {
                                    ownerPhase = SequenceOwnerPhase.CLOSE_ADMISSION
                                    handler.removeCallbacksAndMessages(null)
                                    releasing = true
                                    closingPreview.set(true)
                                    diagnose("release.admission.closed")
                                    val discardedOutputs = synchronized(graphLock) { pending.size }
                                    ownerPhase = SequenceOwnerPhase.FLUSH_GRAPH
                                    val inputRegistered = graphInputRegistered.get()
                                    val remainingInputs = flushInitializedPreviewInput(inputRegistered,
                                        { actualGraph!!.flush() }, { actualGraph!!.getPendingInputFrameCount(0) })
                                    check(remainingInputs == 0) { "Preview graph flush did not return every admitted native input frame: $remainingInputs." }
                                    if (inputRegistered) {
                                        diagnose("release.graph.flush.acknowledged pendingInputFrames=$remainingInputs discardedOutputFrames=$discardedOutputs")
                                    } else {
                                        diagnose("release.graph.processor.not.registered flushNotApplicable=true discardedOutputFrames=$discardedOutputs")
                                    }
                                    ownerPhase = SequenceOwnerPhase.REQUEST_STOP
                                    player?.stop()
                                    ownerPhase = SequenceOwnerPhase.QUEUE_STOP_BARRIER
                                    val playback = playerPlaybackLooper.get()
                                    if (playback == null) {
                                        check(actualGraph == null && player == null) {
                                            "Native player stop has no proved playback looper; ownership cannot be acknowledged."
                                        }
                                        stopAcknowledged.countDown()
                                    } else {
                                        check(Handler(playback).post { stopAcknowledged.countDown() }) {
                                            "Native playback looper refused the FIFO stop acknowledgement."
                                        }
                                    }
                                    diagnose("release.stop.queued")
                                }
                                ownerPhase = SequenceOwnerPhase.WAIT_STOP_BARRIER
                                check(Looper.myLooper() !== engine.looper && Looper.myLooper() !== playerPlaybackLooper.get()) {
                                    "Native stop acknowledgement cannot block either player looper."
                                }
                                awaitPreviewStopAcknowledgement { timeoutMs ->
                                    stopAcknowledged.await(timeoutMs, TimeUnit.MILLISECONDS)
                                }
                                stopWasAcknowledged.set(true)
                                engine.call {
                                    ownerPhase = SequenceOwnerPhase.RELEASE_PLAYER
                                    diagnose("release.stop.acknowledged sharedPlaybackBarrier=true")
                                    SequencePreviewReleaseDiagnostic.observe(detailedInfoLogging) { player?.release() }
                                    releaseFailure.get()?.let { throw IOException("Native preview release was not acknowledged.", it) }
                                    releaseWasAcknowledged.set(true)
                                    nativeResourcesReleased.set(true)
                                }
                            } catch (error: Throwable) {
                                SequenceRenderSession.poison(error, ownerContext())
                                SequenceRenderSession.retainPoisonedResources(listOfNotNull(player, reader, actualGraph))
                                throw error
                            } finally {
                                try {
                                    ownerPhase = SequenceOwnerPhase.CLOSE_READER
                                    if (nativeResourcesReleased.get()) engine.call { reader?.close() }
                                } catch (error: Throwable) {
                                    // Retain a close error without introducing a new poison decision.
                                    if (SequenceRenderSession.isPoisoned()) SequenceRenderSession.poison(error, ownerContext())
                                    throw error
                                }
                            }
                        }
                    }
                }
            } finally {
                if (!SequenceRenderSession.isPoisoned() && sourcePinned) sourcePinStore.unpinSources(sourcePinId)
                SequenceRenderSession.unpin(workspace.jobId)
            }
          }
        }
    }
}
