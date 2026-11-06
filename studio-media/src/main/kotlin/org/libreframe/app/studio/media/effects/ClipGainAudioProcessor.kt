package org.libreframe.app.studio.media.effects

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.Buffer
import java.nio.ByteBuffer
import org.libreframe.app.studio.domain.model.Clip

/**
 * Applies one clip's gain: `volume x trackGain` (0 when muted) times the linear fade-in / fade-out ramps of [clip].
 * Must run after any speed change so that stream time is timeline time. Volume is read from [LiveParams] per block and
 * ramped from the previous block's value across the block, so dragging a volume slider does not click. Handles 16-bit
 * and float PCM of any rate and channel count; 16-bit output saturates instead of wrapping.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class ClipGainAudioProcessor(
    private val clip: Clip,
    private val live: LiveParams,
    private val trackGain: Float = 1f,
) : BaseAudioProcessor() {

    private val clipDurationUs = clip.durationUs
    private var framePosition = 0L
    private var previousGain = Float.NaN

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException("Clip gain needs 16-bit or float PCM.", inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        val sampleRate = inputAudioFormat.sampleRate
        val offsetUs = streamMetadata.positionOffsetUs
        framePosition = if (sampleRate > 0 && offsetUs > 0L) offsetUs * sampleRate / 1_000_000L else 0L
        previousGain = Float.NaN
    }

    override fun onReset() {
        framePosition = 0L
        previousGain = Float.NaN
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val format = inputAudioFormat
        check(format != AudioFormat.NOT_SET) { "Audio processor must be configured and flushed before queueInput()." }

        val channels = format.channelCount
        val bytesPerFrame = format.bytesPerFrame
        val sampleBytes = bytesPerFrame / channels
        val frames = remaining / bytesPerFrame
        val isFloat = format.encoding == C.ENCODING_PCM_FLOAT
        val output = replaceOutputBuffer(remaining)

        val targetGain = GainRamp.steadyGain(live.params?.volume ?: clip.volume, trackGain, clip.muted)
        val startGain = if (previousGain.isNaN()) targetGain else previousGain
        previousGain = targetGain
        val gainStep = if (frames > 0) (targetGain - startGain) / frames else 0f

        val fadeInUs = clip.fadeInUs
        val fadeOutUs = clip.fadeOutUs
        val hasFade = fadeInUs > 0L || fadeOutUs > 0L
        val microsPerFrame = 1_000_000.0 / format.sampleRate

        var inIndex = inputBuffer.position()
        var outIndex = 0
        for (frame in 0 until frames) {
            var gain = startGain + gainStep * (frame + 1)
            if (hasFade) {
                val positionUs = (framePosition + frame) * microsPerFrame
                gain *= GainRamp.fade(positionUs, clipDurationUs, fadeInUs, fadeOutUs)
            }
            for (channel in 0 until channels) {
                if (isFloat) {
                    output.putFloat(outIndex, inputBuffer.getFloat(inIndex) * gain)
                } else {
                    // Math.round maps NaN to 0, unlike Float.roundToInt which throws.
                    val scaled = Math.round(inputBuffer.getShort(inIndex) * gain)
                    output.putShort(outIndex, scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
                inIndex += sampleBytes
                outIndex += sampleBytes
            }
        }
        val trailingBytes = remaining - frames * bytesPerFrame
        for (i in 0 until trailingBytes) {
            output.put(outIndex + i, inputBuffer.get(inIndex + i))
        }
        outIndex += trailingBytes
        framePosition += frames

        // Buffer-typed receivers keep the bytecode on Buffer.position/flip, which exist on every supported API level.
        val consumed: Buffer = inputBuffer
        consumed.position(consumed.limit())
        val produced: Buffer = output
        produced.position(outIndex)
        produced.flip()
    }
}
