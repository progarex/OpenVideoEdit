package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs

class SequencePcmMixTest {
    @Test fun gainIsLinearAmplitudeWithOneFinalPcmQuantization() {
        val f = fixture(2, 6000)
        val pcm = DecodedSequencePcm(2, ShortArray(96_000) { if (it % 2 == 0) 8000 else -4000 })
        val output = mix(f.project, listOf(f.proof), mapOf(f.source.id to pcm))
        val gain = StrictMath.pow(10.0, 0.3)
        assertEquals(StrictMath.rint(8000 * gain).toInt(), output.second[0].toInt())
        assertEquals(StrictMath.rint(-4000 * gain).toInt(), output.second[1].toInt())
        assertEquals(8000 * gain / 32768, output.first.analysis.channelPeaks[0].peakLinear, 1e-12)
        assertFalse(output.first.analysis.hasClipping)
        assertNotNull(output.first.analysis.pcmSha256)
    }

    @Test fun deliberateOverrangeIsMeasuredBeforeNarrowingAndNeverLimited() {
        val f = fixture(1)
        val m = music(f.project, 0, 1_000_000, 0)
        val mixed = mix(m.first, listOf(f.proof), mapOf(
            f.source.id to DecodedSequencePcm(1, ShortArray(48_000) { 24_576 }),
            m.second.id to DecodedSequencePcm(1, ShortArray(48_000) { 24_576 }),
        ))
        assertEquals(2, mixed.first.analysis.outputChannels)
        assertEquals(96_000L, mixed.first.analysis.clippingSampleCount)
        assertEquals(1.5, mixed.first.analysis.channelPeaks[0].peakLinear, 0.0)
        assertEquals(0L, mixed.first.analysis.channelPeaks[1].firstOverrangeProjectUs)
        assertNull(mixed.first.analysis.pcmSha256)
        assertTrue(mixed.second.isEmpty())
    }

    @Test fun opposingOverrangeContributionsAreSummedBeforeAnyPcmConversion() {
        val f = fixture(1, 12_000)
        val music = ProjectSource(id(), "content://fixture/music", "music.m4a", 1_000_000)
        val project = f.project.withAudio(AudioChange(music = MusicEdit.Put(music,
            MusicTrack(id(), music.id, 0, 1_000_000, 0, 12_000))))
        val result = mix(project, listOf(f.proof), mapOf(
            f.source.id to DecodedSequencePcm(1, ShortArray(48_000) { 30_000 }),
            music.id to DecodedSequencePcm(1, ShortArray(48_000) { -30_000 }),
        ))
        assertFalse(result.first.analysis.hasClipping)
        assertNotNull(result.first.analysis.pcmSha256)
        assertTrue(result.second.all { it == 0.toShort() })
    }

    @Test fun signedPcm16BoundsDistinguishNegativeFullScaleFromPositiveOverrange() {
        val f = fixture(1)
        val negative = mix(f.project, listOf(f.proof), mapOf(f.source.id to DecodedSequencePcm(1, ShortArray(48_000) { -32768 })))
        assertEquals(1.0, negative.first.analysis.channelPeaks.single().peakLinear, 0.0)
        assertFalse(negative.first.analysis.hasClipping)
        assertEquals(-32768, negative.second[0].toInt())
        val louder = f.project.withAudio(AudioChange(mapOf(f.project.sequence.clips.single().id to ClipAudio(false, 1))))
        val positive = mix(louder, listOf(f.proof), mapOf(f.source.id to DecodedSequencePcm(1, ShortArray(48_000) { 32767 })))
        assertEquals(48_000L, positive.first.analysis.clippingSampleCount)
        assertNull(positive.first.analysis.pcmSha256)
    }

    @Test fun sourceMuteKeepsVideoAndExplicitlyRemovesOnlyOutputAudioWhenNoMusic() {
        val f = fixture(1)
        val muted = f.project.withAudio(AudioChange(mapOf(f.project.sequence.clips.single().id to ClipAudio(true, 0))))
        val result = mix(muted, listOf(f.proof), emptyMap())
        assertEquals(0, result.first.analysis.outputChannels)
        assertEquals(48_000L, result.first.analysis.frameCount)
        assertTrue(result.first.analysis.channelPeaks.isEmpty())
        assertNull(result.first.analysis.pcmSha256)
        assertTrue(result.second.isEmpty())
        assertEquals(f.project.sequence.clips.single().sourceStartUs, muted.sequence.clips.single().sourceStartUs)
    }

    @Test fun musicMonoIsDuplicatedAtUnityAndStereoChannelsStayIndependent() {
        val f = fixture(0)
        val m = music(f.project, 0, 1_000_000, 0)
        val mono = mix(m.first, listOf(f.proof), mapOf(m.second.id to DecodedSequencePcm(1, ShortArray(48_000) { 8192 })))
        assertEquals(8192, mono.second[0].toInt()); assertEquals(8192, mono.second[1].toInt())
        val stereo = mix(m.first, listOf(f.proof), mapOf(m.second.id to DecodedSequencePcm(2,
            ShortArray(96_000) { if (it % 2 == 0) 7000 else -3000 })))
        assertEquals(7000, stereo.second[0].toInt()); assertEquals(-3000, stereo.second[1].toInt())
    }

    @Test fun fadesHaveExactEndpointsAndCrossBlockPositionsUseOneGlobalClock() {
        val f = fixture(0)
        val m = music(f.project, 0, 200_000, 85_001, fadeIn = 125, fadeOut = 250)
        val output = mix(m.first, listOf(f.proof), mapOf(m.second.id to DecodedSequencePcm(1, ShortArray(48_000) { 16384 }))).second
        val start = SequenceAudioClock.frameAtOrAfter(85_001).toInt()
        val frames = 9600
        for (frame in 0 until 48_000) {
            val local = frame - start
            val amplitude = when {
                local !in 0 until frames -> 0.0
                local < 6 -> local / 5.0
                local >= frames - 12 -> (frames - 1 - local) / 11.0
                else -> 1.0
            }
            val expected = StrictMath.rint(16384 * amplitude).toInt()
            assertEquals("left frame $frame", expected, output[frame * 2].toInt())
            assertEquals("right frame $frame", expected, output[frame * 2 + 1].toInt())
        }
        assertEquals(0, output[start * 2].toInt())
        assertEquals(16384, output[(start + 5) * 2].toInt())
        assertEquals(0, output[(start + frames - 1) * 2].toInt())
    }

    @Test fun offGridSourceCountNeverReadsAtOrBeyondAuthoredSourceEnd() {
        val f = fixture(0)
        val m = music(f.project, 1, 22, 0)
        val input = ShortArray(48_000).apply { this[0] = 100; this[1] = 2222; this[2] = 30000 }
        val result = mix(m.first, listOf(f.proof), mapOf(m.second.id to DecodedSequencePcm(1, input)))
        assertEquals(1L, SequenceAudioClock.sourceFrameCount(1, 22))
        assertEquals(2222, result.second[0].toInt())
        assertEquals(2222, result.second[1].toInt())
        assertEquals(0, result.second[2].toInt())
        assertEquals(0, result.second[3].toInt())
        assertEquals(1L, m.first.sequence.musicTrack!!.sourceStartUs)
        assertEquals(22L, m.first.sequence.musicTrack!!.sourceEndUs)
    }

    @Test fun effectiveFadeOverlapAndSubSampleRangesRejectWithoutCoercion() {
        val f = fixture(0)
        assertThrows(IllegalArgumentException::class.java) { music(f.project, 1, 2, 0) }
        assertThrows(IllegalArgumentException::class.java) { music(f.project, 1, 44, 0, 21, 21) }
        assertThrows(IllegalArgumentException::class.java) { music(f.project, 0, 1000, 0, 1, 0) }
        val valid = music(f.project, 0, 1000, 0, 125, 125)
        assertEquals(125L, valid.first.sequence.musicTrack!!.fadeInUs)
    }

    @Test fun missingOrIncompletePcmIsNotReplacedBySilence() {
        val f = fixture(1)
        assertThrows(IllegalArgumentException::class.java) { mix(f.project, listOf(f.proof), emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) {
            mix(f.project, listOf(f.proof), mapOf(f.source.id to DecodedSequencePcm(1, ShortArray(47_999))))
        }
        val m = music(f.project, 0, 100_000, 0)
        assertThrows(IllegalArgumentException::class.java) {
            mix(m.first, listOf(f.proof), mapOf(f.source.id to DecodedSequencePcm(1, ShortArray(48_000))))
        }
    }

    @Test fun cancellationInterruptsBlockWorkWithoutChangingModel() {
        val f = fixture(1)
        var checks = 0
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            SequencePcmMix.mix(f.project, listOf(f.proof), mapOf(f.source.id to DecodedSequencePcm(1, ShortArray(48_000))),
                { ++checks > 2 })
        }
        assertEquals(1_000_000L, f.project.sequence.clips.single().sourceEndUs)
    }

    private data class Fixture(val project: EditProject, val source: ProjectSource, val proof: SequenceSourceSnapshot)
    private fun fixture(channels: Int, gain: Int = 0): Fixture {
        val source = ProjectSource(id(), "content://fixture/video", "source.mp4", 1_000_000)
        val project = EditProject(id(), "audio", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0, audio = ClipAudio(false, gain)))), 1, 1)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64),
            1280, 720, 0, (0 until 30).map(::renderFrameTimeUs), channels, if (channels == 0) 0 else 48_000)
        return Fixture(project, source, proof)
    }
    private fun music(
        project: EditProject, sourceStart: Long, sourceEnd: Long, placement: Long, fadeIn: Long = 0, fadeOut: Long = 0,
    ): Pair<EditProject, ProjectSource> {
        val source = ProjectSource(id(), "content://fixture/music", "music.m4a", 1_000_000)
        val track = MusicTrack(id(), source.id, sourceStart, sourceEnd, placement, 0, fadeIn, fadeOut)
        return project.withAudio(AudioChange(music = MusicEdit.Put(source, track))) to source
    }
    private fun mix(project: EditProject, proofs: List<SequenceSourceSnapshot>, pcm: Map<String, DecodedSequencePcm>): Pair<SequenceMixedPcm, ShortArray> {
        val output = ByteArrayOutputStream()
        val result = SequencePcmMix.mix(project, proofs, pcm) { buffer -> output.write(ByteArray(buffer.remaining()).also(buffer::get)) }
        val bytes = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        return result to ShortArray(bytes.remaining() / 2) { bytes.short }
    }
    private fun id(): String = UUID.randomUUID().toString()
}
