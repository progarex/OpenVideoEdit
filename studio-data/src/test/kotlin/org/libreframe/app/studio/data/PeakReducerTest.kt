package org.libreframe.app.studio.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class PeakReducerTest {
    private fun reducer(
        rate: Int,
        pps: Int,
        channels: Int = 1,
        encoding: PcmEncoding = PcmEncoding.PCM_16,
        durationUs: Long = 0L,
        maxPeaks: Int = PeakReducer.MAX_PEAKS,
        originUs: Long = 0L,
    ) = PeakReducer(pps, durationUs, maxPeaks).also { it.setFormat(rate, channels, encoding, originUs) }

    private fun PeakReducer.pushAll(bytes: ByteArray) = push(bytes, 0, bytes.size)

    @Test
    fun peaksAreAbsoluteFullScaleMaximaPerWindow() {
        val r = reducer(rate = 1000, pps = 100)
        val samples = IntArray(20) { if (it < 10) 1000 else -16384 }
        samples[3] = -2000
        r.pushAll(pcm16(*samples))

        val wave = r.finish()

        assertEquals(100, wave.peaksPerSecond)
        assertArrayEquals(floatArrayOf(2000 / 32768f, 0.5f), wave.peaks, 1e-6f)
    }

    @Test
    fun fullScaleNegativeSampleReachesExactlyOne() {
        val r = reducer(rate = 1000, pps = 100)
        r.pushAll(pcm16(-32768, 0, 0, 0, 0, 0, 0, 0, 0, 0))
        assertArrayEquals(floatArrayOf(1f), r.finish().peaks, 0f)
    }

    @Test
    fun anyChannelCanCarryThePeak() {
        val r = reducer(rate = 1000, pps = 100, channels = 2)
        val samples = IntArray(20) // 10 stereo frames
        samples[9] = -8192 // frame 4, right channel
        samples[12] = 16384 // frame 6, left channel
        r.pushAll(pcm16(*samples))

        assertArrayEquals(floatArrayOf(0.5f), r.finish().peaks, 1e-6f)
    }

    @Test
    fun theResultDoesNotDependOnHowTheBytesAreChunked() {
        val bytes = ByteArray(44_100 * 2 * 2).also { Random(42).nextBytes(it) }
        val expected = reducer(rate = 44_100, pps = 50, channels = 2).also { it.pushAll(bytes) }.finish()
        assertEquals(50, expected.peaks.size)

        for (chunk in intArrayOf(1, 3, 7, 4096)) {
            val r = reducer(rate = 44_100, pps = 50, channels = 2)
            var offset = 0
            while (offset < bytes.size) {
                val length = minOf(chunk, bytes.size - offset)
                r.push(bytes, offset, length)
                offset += length
            }
            assertArrayEquals("chunk size $chunk", expected.peaks, r.finish().peaks, 0f)
        }
    }

    @Test
    fun windowBoundariesUseExactArithmeticForNonDivisibleRates() {
        // 44100 Hz at 40 peaks/s: window 1 starts at frame 1102.5, so frame 1102 is still window 0 and 1103 is window 1.
        val r = reducer(rate = 44_100, pps = 40)
        val samples = IntArray(2_300)
        samples[1102] = 20_000
        samples[1103] = 10_000
        r.pushAll(pcm16(*samples))

        val peaks = r.finish().peaks

        assertEquals(3, peaks.size)
        assertEquals(20_000 / 32768f, peaks[0], 1e-6f)
        assertEquals(10_000 / 32768f, peaks[1], 1e-6f)
        assertEquals(0f, peaks[2], 0f)
    }

    @Test
    fun aPartialFinalWindowIsKept() {
        val r = reducer(rate = 1000, pps = 100)
        r.pushAll(pcm16(*IntArray(15) { 1_000 }))
        assertEquals(2, r.finish().peaks.size)
    }

    @Test
    fun aKnownDurationFixesTheSizeAndDropsLaterAudio() {
        val r = reducer(rate = 8000, pps = 50, durationUs = 1_000_000L)
        r.pushAll(pcm16(*IntArray(12_000) { 3_000 }))

        assertTrue(r.isFull)
        val peaks = r.finish().peaks
        assertEquals(50, peaks.size)
        assertTrue(peaks.all { it == 3_000 / 32768f })
    }

    @Test
    fun aKnownDurationPadsAShortSourceWithSilence() {
        val r = reducer(rate = 8000, pps = 50, durationUs = 1_000_000L)
        r.pushAll(pcm16(*IntArray(4_000) { 16_384 }))

        assertFalse(r.isFull)
        val peaks = r.finish().peaks
        assertEquals(50, peaks.size)
        assertEquals(0.5f, peaks[24], 0f)
        assertEquals(0f, peaks[25], 0f)
        assertEquals(0f, peaks[49], 0f)
    }

    @Test
    fun anUnknownDurationGrowsBeyondTheInitialCapacity() {
        val r = reducer(rate = 8000, pps = 50)
        val samples = IntArray(800_000) // 100 s of silence, then one loud frame
        samples[samples.size - 1] = 16_384
        r.pushAll(pcm16(*samples))

        val peaks = r.finish().peaks

        assertEquals(5_000, peaks.size)
        assertEquals(0.5f, peaks[4_999], 0f)
        assertEquals(0f, peaks[4_998], 0f)
    }

    @Test
    fun theMaximumPeakCountStopsGrowthAndMarksTheReducerFull() {
        val r = reducer(rate = 1000, pps = 100, maxPeaks = 10)
        r.pushAll(pcm16(*IntArray(300) { 100 }))

        assertTrue(r.isFull)
        assertEquals(10, r.finish().peaks.size)
    }

    @Test
    fun anOriginOffsetPlacesTheFirstFrameInTheMatchingWindow() {
        val r = reducer(rate = 1000, pps = 100, durationUs = 1_000_000L, originUs = 500_000L)
        r.pushAll(pcm16(*IntArray(10) { 16_384 }))

        val peaks = r.finish().peaks

        assertEquals(100, peaks.size)
        assertEquals(0f, peaks[49], 0f)
        assertEquals(0.5f, peaks[50], 0f)
        assertEquals(0f, peaks[51], 0f)
    }

    @Test
    fun aLaterFormatChangeContinuesFromThePreviousPosition() {
        val r = reducer(rate = 1000, pps = 100, durationUs = 1_000_000L)
        r.pushAll(pcm16(*IntArray(100))) // 0.1 s of silence
        assertEquals(100_000L, r.positionUs)

        r.setFormat(2000, 1, PcmEncoding.PCM_16)
        r.pushAll(pcm16(*IntArray(200) { 16_384 })) // 0.1 s at the new rate

        val peaks = r.finish().peaks
        assertEquals(0f, peaks[9], 0f)
        assertEquals(0.5f, peaks[10], 0f)
        assertEquals(0.5f, peaks[19], 0f)
        assertEquals(0f, peaks[20], 0f)
        assertEquals(200_000L, r.positionUs)
    }

    @Test
    fun eightBitPcmIsUnsignedAroundOneTwentyEight() {
        val r = reducer(rate = 2, pps = 1, encoding = PcmEncoding.PCM_8)
        r.pushAll(byteArrayOf(128.toByte(), 255.toByte(), 0, 128.toByte()))
        assertArrayEquals(floatArrayOf(127 / 128f, 1f), r.finish().peaks, 1e-6f)
    }

    @Test
    fun twentyFourBitPcmReadsSignedLittleEndian() {
        val r = reducer(rate = 2, pps = 1, encoding = PcmEncoding.PCM_24)
        r.pushAll(byteArrayOf(0, 0, 0x40, 0, 0, 0xC0.toByte()))
        assertArrayEquals(floatArrayOf(0.5f), r.finish().peaks, 1e-6f)
    }

    @Test
    fun thirtyTwoBitPcmReadsSignedLittleEndian() {
        val r = reducer(rate = 2, pps = 1, encoding = PcmEncoding.PCM_32)
        val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0x40000000).putInt(Int.MIN_VALUE)
        r.pushAll(data.array())
        assertArrayEquals(floatArrayOf(1f), r.finish().peaks, 1e-6f)
    }

    @Test
    fun floatPcmIsClampedAndIgnoresNaN() {
        val r = reducer(rate = 2, pps = 1, encoding = PcmEncoding.FLOAT)
        val data = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(2.5f).putFloat(Float.NaN).putFloat(-0.25f).putFloat(0f)
        r.pushAll(data.array())

        assertArrayEquals(floatArrayOf(1f, 0.25f), r.finish().peaks, 0f)
    }

    @Test
    fun bytesBeforeTheFormatIsKnownAreIgnored() {
        val r = PeakReducer(50)
        r.pushAll(pcm16(1, 2, 3, 4))
        assertEquals(0, r.finish().peaks.size)
    }

    @Test
    fun pcmEncodingMapsAndroidCodes() {
        assertEquals(PcmEncoding.PCM_16, PcmEncoding.fromAndroid(null))
        assertEquals(PcmEncoding.PCM_16, PcmEncoding.fromAndroid(2))
        assertEquals(PcmEncoding.PCM_8, PcmEncoding.fromAndroid(3))
        assertEquals(PcmEncoding.FLOAT, PcmEncoding.fromAndroid(4))
        assertEquals(PcmEncoding.PCM_24, PcmEncoding.fromAndroid(21))
        assertEquals(PcmEncoding.PCM_32, PcmEncoding.fromAndroid(22))
        assertNull(PcmEncoding.fromAndroid(99))
    }

    @Test
    fun resolutionDropsOnlyWhenTheWholeWaveformWouldExceedTheLimit() {
        val hour = 3_600_000_000L
        assertEquals(50, PeakReducer.peaksPerSecondFor(0L))
        assertEquals(50, PeakReducer.peaksPerSecondFor(2 * hour))
        assertEquals(33, PeakReducer.peaksPerSecondFor(3 * hour))
        assertEquals(1, PeakReducer.peaksPerSecondFor(1_000 * hour))
    }
}
