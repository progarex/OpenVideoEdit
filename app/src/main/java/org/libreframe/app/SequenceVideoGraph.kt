package org.libreframe.app

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoGraph
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.effect.SingleInputVideoGraph
import java.util.concurrent.Executor

/** Shared decoder-to-surface backpressure, independent of decoder and encoder buffer counters. */
@OptIn(markerClass = [UnstableApi::class])
internal class SequenceVideoFrameProcessorFactory(
    private val delegate: VideoFrameProcessor.Factory = DefaultVideoFrameProcessor.Factory.Builder().build(),
    private val diagnostic: SequenceVideoDiagnostic? = null,
) : VideoFrameProcessor.Factory {
    override fun create(
        context: Context,
        debugViewProvider: DebugViewProvider,
        outputColorInfo: ColorInfo,
        renderFramesAutomatically: Boolean,
        listenerExecutor: Executor,
        listener: VideoFrameProcessor.Listener,
    ): VideoFrameProcessor {
        // Kotlin delegation does not forward these Java-default callbacks. Losing size/stream
        // notifications prevents the downstream graph from initializing its encoder surface.
        val observedListener = if (diagnostic == null) listener else object : VideoFrameProcessor.Listener {
            override fun onInputStreamRegistered(inputType: Int, format: Format, effects: List<Effect>) {
                listener.onInputStreamRegistered(inputType, format, effects)
            }
            override fun onOutputSizeChanged(width: Int, height: Int) {
                listener.onOutputSizeChanged(width, height)
            }
            override fun onOutputFrameRateChanged(frameRate: Float) {
                listener.onOutputFrameRateChanged(frameRate)
            }
            override fun onOutputFrameAvailableForRendering(presentationTimeUs: Long, isRedrawnFrame: Boolean) {
                diagnostic.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.FRAME_READY,
                    timeUs = presentationTimeUs, note = "redrawn=$isRedrawnFrame"))
                listener.onOutputFrameAvailableForRendering(presentationTimeUs, isRedrawnFrame)
            }
            override fun onError(exception: VideoFrameProcessingException) {
                listener.onError(exception)
            }
            override fun onEnded() {
                listener.onEnded()
            }
        }
        val processor = delegate.create(context, debugViewProvider, outputColorInfo, renderFramesAutomatically,
            listenerExecutor, observedListener)
        return object : VideoFrameProcessor by processor {
            override fun registerInputFrame(): Boolean {
                // Refusal retains the decoder buffer. Counting native pending frames prevents
                // SurfaceTexture coalescing even when the decoder's own counter has already advanced.
                val pending = processor.getPendingInputFrameCount()
                val accepted = pending < 1 && processor.registerInputFrame()
                diagnostic?.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.INPUT_ADMISSION,
                    pendingFrames = pending, accepted = accepted))
                return accepted
            }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceFrameProcessorFactory(): VideoFrameProcessor.Factory = SequenceVideoFrameProcessorFactory()

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceVideoGraphFactory(): VideoGraph.Factory =
    SingleInputVideoGraph.Factory(sequenceFrameProcessorFactory())

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceFrameProcessorFactory(plan: SequenceRenderPlan): VideoFrameProcessor.Factory =
    if (plan.requiresVisualPipeline) SequenceVideoFrameProcessorFactory(VisualYuvFrameProcessorFactory(plan))
    else sequenceFrameProcessorFactory()

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceVideoGraphFactory(plan: SequenceRenderPlan): VideoGraph.Factory =
    SingleInputVideoGraph.Factory(sequenceFrameProcessorFactory(plan))
