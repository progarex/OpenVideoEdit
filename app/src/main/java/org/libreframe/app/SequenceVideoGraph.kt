package org.libreframe.app

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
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
) : VideoFrameProcessor.Factory {
    override fun create(
        context: Context,
        debugViewProvider: DebugViewProvider,
        outputColorInfo: ColorInfo,
        renderFramesAutomatically: Boolean,
        listenerExecutor: Executor,
        listener: VideoFrameProcessor.Listener,
    ): VideoFrameProcessor {
        val processor = delegate.create(
            context, debugViewProvider, outputColorInfo, renderFramesAutomatically, listenerExecutor, listener,
        )
        return object : VideoFrameProcessor by processor {
            override fun registerInputFrame(): Boolean {
                // Refusal retains the decoder buffer. Counting native pending frames prevents
                // SurfaceTexture coalescing even when the decoder's own counter has already advanced.
                if (processor.getPendingInputFrameCount() >= 1) return false
                return processor.registerInputFrame()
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
    if (plan.project.hasVisualEdits) SequenceVideoFrameProcessorFactory(VisualYuvFrameProcessorFactory(plan))
    else sequenceFrameProcessorFactory()

@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceVideoGraphFactory(plan: SequenceRenderPlan): VideoGraph.Factory =
    SingleInputVideoGraph.Factory(sequenceFrameProcessorFactory(plan))
