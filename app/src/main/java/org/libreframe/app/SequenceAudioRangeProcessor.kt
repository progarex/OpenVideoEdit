package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Decode from source zero to retain AAC history; select only the approved PCM range. */
@OptIn(markerClass = [UnstableApi::class])
internal class SequenceAudioRangeProcessor(
    private val startUs: Long,
    private val endUs: Long,
) : BaseAudioProcessor() {
    private val startFrame = (startUs * 48_000 + 999_999) / 1_000_000
    private val endFrame = (endUs * 48_000 + 999_999) / 1_000_000
    private var framesRead = 0L

    init {
        require(startUs >= 0 && endUs > startUs && endUs <= SequenceRenderLimits.DURATION_US)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.sampleRate != 48_000 || inputAudioFormat.channelCount !in 1..2 ||
            inputAudioFormat.encoding != C.ENCODING_PCM_16BIT
        ) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long =
        (minOf(durationUs, endUs) - startUs).coerceAtLeast(0)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        require(bytesPerFrame > 0 && inputBuffer.remaining() % bytesPerFrame == 0) {
            "Sequence PCM input does not contain complete sample frames."
        }
        check(!hasPendingOutput()) { "Sequence PCM output must be consumed before the next input." }
        val inputFrames = inputBuffer.remaining() / bytesPerFrame
        val first = maxOf(framesRead, startFrame)
        val last = minOf(framesRead + inputFrames, endFrame)
        if (last > first) {
            val selected = inputBuffer.duplicate()
            selected.position(inputBuffer.position() + ((first - framesRead) * bytesPerFrame).toInt())
            selected.limit(selected.position() + ((last - first) * bytesPerFrame).toInt())
            replaceOutputBuffer(selected.remaining()).put(selected).flip()
        }
        framesRead += inputFrames
        inputBuffer.position(inputBuffer.limit())
    }

    override fun onQueueEndOfStream() {
        check(framesRead >= endFrame) {
            "Decoded source PCM ended before the approved range: frames=$framesRead, required=$endFrame."
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        framesRead = 0
    }
}
