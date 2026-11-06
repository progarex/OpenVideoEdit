package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs

class SequenceSpeedPcmTest {
    @Test fun halfUsesTheGlobalRationalPhaseNotRoundedTrimOrPlacement() {
        val clip = SequenceClip(id(), id(), 33_333, 133_333, 1, speed = ClipSpeed.HALF)
        val source = DecodedSequencePcm(2, ShortArray(16_000) { (it / 2 * if (it % 2 == 0) 1 else -1).toShort() })
        for (frame in listOf(1L, 2, 4095, 4096, 8191, 9598)) {
            val numerator = BigInteger.valueOf(clip.sourceStartUs).multiply(BigInteger.valueOf(96_000)) +
                (BigInteger.valueOf(frame).multiply(BigInteger.valueOf(1_000_000)) -
                    BigInteger.valueOf(clip.projectStartUs).multiply(BigInteger.valueOf(48_000)))
            val position = numerator.toDouble() / 2_000_000
            assertEquals(position / 32768, SequenceSpeedPcm.sample(clip, frame, 0, source), 1e-12)
            assertEquals(-position / 32768, SequenceSpeedPcm.sample(clip, frame, 1, source), 1e-12)
        }
        assertEquals(1600.46 / 32768, SequenceSpeedPcm.sample(clip, 1, 0, source), 1e-12)
        assertEquals(6399.0 / 32768, SequenceSpeedPcm.sample(clip, 9600, 0, source), 0.0)
        assertEquals(-6399.0 / 32768, SequenceSpeedPcm.sample(clip, 9600, 1, source), 0.0)
    }

    @Test fun fixedHannKernelIsSymmetricNormalizedAndCenteredWithNoDspDelay() {
        val taps = SequenceSpeedPcm.coefficients()
        assertEquals(17, taps.size)
        assertEquals(1.0, taps.sum(), 1e-14)
        for (index in taps.indices) assertEquals(taps[index], taps[16 - index], 0.0)
        assertEquals(0.0, taps.first(), 0.0)
        assertEquals(0.0, taps.last(), 0.0)
        val clip = clip(ClipSpeed.DOUBLE)
        val samples = ShortArray(48_000).apply { this[24_000] = 16_384 }
        val source = DecodedSequencePcm(1, samples)
        val values = (11_990L..12_010L).map { SequenceSpeedPcm.sample(clip, it, 0, source) }
        assertEquals(12_000, 11_990 + values.indices.maxBy { abs(values[it]) })
        for (distance in 1..8) assertEquals(values[10 - distance], values[10 + distance], 1e-14)
    }

    @Test fun bothSpeedsPreserveDcAndNeverReadOutsideTheTrimAtEdges() {
        for (speed in listOf(ClipSpeed.HALF, ClipSpeed.DOUBLE)) {
            val clip = SequenceClip(id(), id(), 100_000, 200_000, 0, speed = speed)
            val pcm = ShortArray(48_000) { 30_000 }.apply {
                for (i in 4800 until 9600) this[i] = 8192
            }
            val decoded = DecodedSequencePcm(1, pcm)
            val count = SequenceAudioClock.frameAtOrAfter(clip.durationUs)
            for (frame in listOf(0L, 1, count / 2, count - 2, count - 1))
                assertEquals(0.25, SequenceSpeedPcm.sample(clip, frame, 0, decoded), 1e-14)
        }
    }

    @Test fun naturalPitchMovesTonesAndDoubleRejectsAliasedHighBandThroughTheFixedLowPass() {
        fun rms(speed: ClipSpeed, frequency: Double): Double {
            val clip = clip(speed)
            val source = DecodedSequencePcm(1, ShortArray(48_000) {
                StrictMath.rint(8192 * StrictMath.sin(2 * StrictMath.PI * frequency * it / 48_000)).toInt().toShort()
            })
            var energy = 0.0
            var crossings = 0
            var previous = 0.0
            val start = 100L
            val end = SequenceAudioClock.frameAtOrAfter(clip.durationUs) - 100
            for (frame in start until end) {
                val value = SequenceSpeedPcm.sample(clip, frame, 0, source)
                energy += value * value
                if (previous <= 0 && value > 0) crossings++
                previous = value
            }
            if (frequency == 1000.0) {
                val observed = crossings * 48_000.0 / (end - start)
                val expected = frequency * speed.numerator / speed.denominator
                assertEquals(expected, observed, 3.0)
            }
            return StrictMath.sqrt(energy / (end - start))
        }
        rms(ClipSpeed.HALF, 1000.0)
        val passband = rms(ClipSpeed.DOUBLE, 1000.0)
        val rejected = rms(ClipSpeed.DOUBLE, 20_000.0)
        assertTrue("High-band alias suppression ${rejected / passband}", rejected / passband < 0.02)
    }

    @Test fun mixingRetimesSourceOnlyAndKeepsMusicGainFadeAndGlobalSampleCount() {
        for (speed in listOf(ClipSpeed.HALF, ClipSpeed.NORMAL, ClipSpeed.DOUBLE)) {
            val source = ProjectSource(id(), "content://fixture/a", "a.mp4", 1_000_000)
            val musicSource = ProjectSource(id(), "content://fixture/music", "music.m4a", 1_000_000)
            val clip = SequenceClip(id(), source.id, 0, 1_000_000, 0,
                audio = ClipAudio(false, -6000), speed = speed)
            val music = MusicTrack(id(), musicSource.id, 0, 100_000, 100_000, -6000, 1000, 1000)
            val project = EditProject(id(), "Mix", EditSequence(id(), listOf(source, musicSource), listOf(clip),
                CanvasVisual(), musicTrack = music))
            val proof = proof(source)
            val input = DecodedSequencePcm(2, ShortArray(96_000) { if (it % 2 == 0) 8192 else -4096 })
            val musicPcm = DecodedSequencePcm(1, ShortArray(48_000) { 4096 })
            val bytes = ByteArrayOutputStream()
            val result = SequencePcmMix.mix(project, listOf(proof),
                mapOf(source.id to input, musicSource.id to musicPcm), onPcm = { buffer ->
                    val block = ByteArray(buffer.remaining()); buffer.get(block); bytes.write(block)
                })
            assertEquals(SequenceAudioClock.frameAtOrAfter(clip.durationUs), result.analysis.frameCount)
            val pcm = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val gain = StrictMath.pow(10.0, -0.3)
            for (frame in listOf(0, 4799, 4800, 4824, 4847, 6000, 9552, 9599, 9600)) {
                val fade = when {
                    frame !in 4800 until 9600 -> 0.0
                    frame < 4848 -> (frame - 4800) / 47.0
                    frame >= 9552 -> (9599 - frame) / 47.0
                    else -> 1.0
                }
                assertEquals(StrictMath.rint((8192 + 4096 * fade) * gain).toInt(), pcm[frame * 2].toInt())
                assertEquals(StrictMath.rint((-4096 + 4096 * fade) * gain).toInt(), pcm[frame * 2 + 1].toInt())
            }
        }
    }

    @Test fun missingDecodedTailIsRejectedAndCancellationRemainsBlockBounded() {
        val clip = clip(ClipSpeed.DOUBLE)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceSpeedPcm.sample(clip, 0, 0, DecodedSequencePcm(1, ShortArray(47_999)))
        }
        val source = ProjectSource(clip.sourceId, "content://fixture/a", "a.mp4", 1_000_000)
        val project = EditProject(id(), "Cancel", EditSequence(id(), listOf(source), listOf(clip)))
        var checks = 0
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            SequencePcmMix.mix(project, listOf(proof(source)), mapOf(source.id to DecodedSequencePcm(2, ShortArray(96_000))),
                isCancelled = { ++checks > 2 })
        }
    }

    private fun clip(speed: ClipSpeed) = SequenceClip(id(), id(), 0, 1_000_000, 0, speed = speed)
    private fun proof(source: ProjectSource) = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
        "a".repeat(64), "b".repeat(64), 1280, 720, 0, (0 until 30).map(::renderFrameTimeUs), 2, 48_000)
    private fun id() = UUID.randomUUID().toString()
}
