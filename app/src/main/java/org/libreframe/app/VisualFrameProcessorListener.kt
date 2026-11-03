package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.UnstableApi

/** Java-default listener methods must be forwarded explicitly; Kotlin `by` does not forward them. */
@OptIn(markerClass = [UnstableApi::class])
internal class VisualFrameProcessorListener(
    private val listener: VideoFrameProcessor.Listener,
    private val registered: (Int, Format, List<Effect>) -> Unit,
    private val outputObserved: (Long) -> Unit,
) : VideoFrameProcessor.Listener {
    override fun onInputStreamRegistered(inputType: Int, format: Format, effects: List<Effect>) =
        registered(inputType, format, effects)

    override fun onOutputSizeChanged(width: Int, height: Int) = listener.onOutputSizeChanged(width, height)
    override fun onOutputFrameRateChanged(frameRate: Float) = listener.onOutputFrameRateChanged(frameRate)
    override fun onOutputFrameAvailableForRendering(timeUs: Long, isRedrawnFrame: Boolean) {
        outputObserved(timeUs)
        listener.onOutputFrameAvailableForRendering(timeUs, isRedrawnFrame)
    }
    override fun onError(exception: VideoFrameProcessingException) = listener.onError(exception)
    override fun onEnded() = listener.onEnded()
}
