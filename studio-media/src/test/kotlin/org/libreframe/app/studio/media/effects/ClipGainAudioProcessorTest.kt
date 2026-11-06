package org.libreframe.app.studio.media.effects

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.LiveClipParams

class ClipGainAudioProcessorTest {
    private fun clip(
        volume: Float = 1f,
        muted: Boolean = false,
        fadeInUs: Long = 0L,
        fadeOutUs: Long = 0L,
        sourceOutUs: Long = 1_000_000L,
        speed: Float = 1f,
    ) = Clip(
        id = "clip",
        startInTimelineUs = 0L,
        sourceInUs = 0L,
        sourceOutUs = sourceOutUs,
        speed = speed,
        volume = volume,
        muted = muted,
        fadeInUs = fadeInUs,
        fadeOutUs = fadeOutUs,
    )

    private fun processor(
        clip: Clip,
        live: LiveParams = LiveParams(),
        trackGain: Float = 1f,
        sampleRate: Int = 1000,
        channels: Int = 1,
        encoding: Int = C.ENCODING_PCM_16BIT,
        offsetUs: Long = 0L,
    ): ClipGainAudioProcessor {
        val processor = ClipGainAudioProcessor(clip, live, trackGain)
        processor.configure(AudioFormat(sampleRate, channels, encoding))
        processor.flush(StreamMetadata.Builder().setPositionOffsetUs(offsetUs).build())
        return processor
    }

    private fun buffer(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun shorts(vararg values: Int): ByteBuffer {
        val buffer = buffer(values.size * 2)
        for (value in values) buffer.putShort(value.toShort())
        buffer.flip()
        return buffer
    }

    private fun floats(vararg values: Float): ByteBuffer {
        val buffer = buffer(values.size * 4)
        for (value in values) buffer.putFloat(value)
        buffer.flip()
        return buffer
    }

    private fun constantShorts(count: Int, value: Int): ByteBuffer = shorts(*IntArray(count) { value })

    private fun ClipGainAudioProcessor.run(input: ByteBuffer): ShortArray {
        queueInput(input)
        assertEquals("input fully consumed", 0, input.remaining())
        val out = output
        return ShortArray(out.remaining() / 2) { out.getShort(out.position() + it * 2) }
    }

    private fun ClipGainAudioProcessor.runFloats(input: ByteBuffer): FloatArray {
        queueInput(input)
        val out = output
        return FloatArray(out.remaining() / 4) { out.getFloat(out.position() + it * 4) }
    }

    @Test
    fun unityGainWithoutFadesCopiesTheSamples() {
        val samples = intArrayOf(100, -200, 300, 32767, -32768)
        val out = processor(clip()).run(shorts(*samples))
        assertArrayEquals(samples, IntArray(out.size) { out[it].toInt() })
    }

    @Test
    fun mutedClipsProduceSilence() {
        val out = processor(clip(muted = true)).run(shorts(100, -200, 300))
        assertArrayEquals(shortArrayOf(0, 0, 0), out)
    }

    @Test
    fun volumeScalesAndSaturatesInsteadOfWrapping() {
        val out = processor(clip(volume = 2f)).run(shorts(10000, -10000, 20000, -20000))
        assertArrayEquals(shortArrayOf(20000, -20000, Short.MAX_VALUE, Short.MIN_VALUE), out)
    }

    @Test
    fun trackGainComposesWithClipVolume() {
        val out = processor(clip(volume = 0.5f), trackGain = 0.5f).run(shorts(10000, -10000))
        assertArrayEquals(shortArrayOf(2500, -2500), out)
    }

    @Test
    fun fadeInRisesLinearlyFromSilence() {
        val out = processor(clip(fadeInUs = 500_000L)).run(constantShorts(1000, 10_000))
        assertEquals(0, out[0].toInt())
        assertEquals(5000, out[250].toInt())
        assertEquals(10_000, out[500].toInt())
        assertEquals(10_000, out[999].toInt())
        for (i in 0 until 500) assertEquals("sample $i", 20 * i, out[i].toInt())
    }

    @Test
    fun fadeOutFallsLinearlyToSilence() {
        val out = processor(clip(fadeOutUs = 500_000L)).run(constantShorts(1000, 10_000))
        assertEquals(10_000, out[500].toInt())
        assertEquals(5000, out[750].toInt())
        assertEquals(20, out[999].toInt())
        for (i in 500 until 1000) assertEquals("sample $i", 20 * (1000 - i), out[i].toInt())
    }

    @Test
    fun fadeOutIsMeasuredFromTheEndOfTheSpedUpClip() {
        // 2 s of source at 2x lasts 1 s on the timeline, so a 500 ms fade-out starts at the 500 ms mark.
        val out = processor(clip(fadeOutUs = 500_000L, sourceOutUs = 2_000_000L, speed = 2f))
            .run(constantShorts(1000, 10_000))
        assertEquals(10_000, out[500].toInt())
        assertEquals(5000, out[750].toInt())
    }

    @Test
    fun positionOffsetStartsTheFadeMidClipAndFlushRestartsIt() {
        val processor = processor(clip(fadeInUs = 500_000L), offsetUs = 250_000L)
        assertEquals(5000, processor.run(constantShorts(4, 10_000))[0].toInt())

        processor.flush(StreamMetadata.DEFAULT)
        assertEquals(0, processor.run(constantShorts(4, 10_000))[0].toInt())
    }

    @Test
    fun consecutiveBlocksContinueTheFadeWhereThePreviousBlockStopped() {
        val processor = processor(clip(fadeInUs = 500_000L))
        val first = processor.run(constantShorts(250, 10_000))
        val second = processor.run(constantShorts(250, 10_000))
        assertEquals(20 * 249, first[249].toInt())
        assertEquals(20 * 250, second[0].toInt())
    }

    @Test
    fun liveVolumeOverridesTheClipAndRampsAcrossTheBlock() {
        val live = LiveParams()
        val processor = processor(clip(), live)
        assertEquals(10_000, processor.run(constantShorts(100, 10_000))[0].toInt())

        live.params = LiveClipParams(volume = 0f)
        val out = processor.run(constantShorts(100, 10_000))
        assertEquals(9900, out[0].toInt())
        assertEquals(5000, out[49].toInt())
        assertEquals(0, out[99].toInt())
        for (i in 1 until out.size) assertTrue(out[i] <= out[i - 1])
    }

    @Test
    fun liveVolumeAppliesImmediatelyWhenItIsTheFirstBlock() {
        val live = LiveParams().apply { params = LiveClipParams(volume = 0.5f) }
        val out = processor(clip(volume = 1f), live).run(shorts(10_000, 10_000))
        assertArrayEquals(shortArrayOf(5000, 5000), out)
    }

    @Test
    fun stereoFramesShareOneGainAcrossChannels() {
        val processor = processor(clip(fadeInUs = 500_000L), channels = 2)
        val left = 10_000
        val right = -10_000
        val out = processor.run(shorts(*IntArray(2000) { if (it % 2 == 0) left else right }))
        for (frame in intArrayOf(0, 100, 250, 499)) {
            assertEquals(20 * frame, out[frame * 2].toInt())
            assertEquals(-20 * frame, out[frame * 2 + 1].toInt())
        }
    }

    @Test
    fun floatPcmIsScaledWithoutClamping() {
        val processor = processor(clip(volume = 2f), encoding = C.ENCODING_PCM_FLOAT)
        val out = processor.runFloats(floats(0.5f, -0.25f, 1f))
        assertArrayEquals(floatArrayOf(1f, -0.5f, 2f), out, 1e-6f)
    }

    @Test
    fun unsupportedEncodingsAreRejectedWhenConfigured() {
        val processor = ClipGainAudioProcessor(clip(), LiveParams())
        assertThrows(UnhandledAudioFormatException::class.java) {
            processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT))
        }
    }

    @Test
    fun trailingPartialFrameBytesPassThroughUnchanged() {
        val processor = processor(clip(muted = true), channels = 2)
        // One whole stereo frame (4 bytes) plus two stray bytes.
        val out = processor.run(shorts(100, 200, 300))
        assertArrayEquals(shortArrayOf(0, 0, 300), out)
    }

    @Test
    fun emptyInputProducesNoOutput() {
        val processor = processor(clip())
        processor.queueInput(buffer(0))
        assertEquals(0, processor.output.remaining())
    }
}
