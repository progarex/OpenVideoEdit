package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(markerClass = [UnstableApi::class])
class SequenceAudioRangeProcessorTest {
    @Test
    fun exactRangeAcrossChunksPreservesStereoSamplesAndStopsAtExclusiveEnd() {
        val processor = processor(100, 250, 2)
        assertEquals(150L, processor.getDurationAfterProcessorApplied(250))
        val result = mutableListOf<Short>()
        for (frames in listOf(0 until 4, 4 until 9, 9 until 16)) {
            val input = ByteBuffer.allocateDirect(frames.count() * 4).order(ByteOrder.nativeOrder())
            for (frame in frames) input.putShort(frame.toShort()).putShort((-frame).toShort())
            input.flip()
            processor.queueInput(input)
            assertFalse(input.hasRemaining())
            val output = processor.output.order(ByteOrder.nativeOrder())
            while (output.hasRemaining()) result += output.short
        }
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
        assertEquals((5 until 12).flatMap { listOf(it.toShort(), (-it).toShort()) }, result)
    }

    @Test
    fun incompleteSourceCannotBeAcknowledgedAsComplete() {
        val processor = processor(0, 1_000, 1)
        processor.queueInput(ByteBuffer.allocateDirect(2))
        processor.output
        assertThrows(IllegalStateException::class.java) { processor.queueEndOfStream() }
    }

    @Test
    fun incompletePcmFrameFailsExplicitly() {
        val processor = processor(0, 1_000, 2)
        assertThrows(IllegalArgumentException::class.java) { processor.queueInput(ByteBuffer.allocateDirect(3)) }
    }

    @Test
    fun flushResetsRangeCountersForReuse() {
        val processor = processor(0, 100, 1)
        repeat(2) {
            processor.queueInput(ByteBuffer.allocateDirect(10))
            assertEquals(10, processor.output.remaining())
            processor.queueEndOfStream()
            assertTrue(processor.isEnded)
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
    }

    @Test
    fun unsupportedPcmConfigurationIsRejected() {
        val processor = SequenceAudioRangeProcessor(0, 1_000)
        assertThrows(AudioProcessor.UnhandledAudioFormatException::class.java) {
            processor.configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT))
        }
    }

    private fun processor(start: Long, end: Long, channels: Int): SequenceAudioRangeProcessor =
        SequenceAudioRangeProcessor(start, end).apply {
            configure(AudioProcessor.AudioFormat(48_000, channels, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
}
