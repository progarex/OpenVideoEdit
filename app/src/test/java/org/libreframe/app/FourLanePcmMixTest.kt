package org.libreframe.app

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class FourLanePcmMixTest {
    @Test fun all81600FramesMatchIndependentFourInputClockGainFadeAndRoundingOracle() {
        val (project, sources, decoded) = fixture()
        val (mixed, bytes) = mix(project, sources, decoded)
        val expected = oracle(project, decoded)
        assertArrayEquals(expected, bytes)
        assertEquals(81_600L, mixed.analysis.frameCount)
        assertEquals(2, mixed.analysis.outputChannels)
        assertEquals(renderHash(expected), mixed.analysis.pcmSha256)
        assertFalse(mixed.analysis.hasClipping)
        assertEquals(listOf("OVERLAY", "MUSIC_0", "MUSIC_1"), supplementalPcmInputs(project).map { it.role })
    }

    @Test fun oneOriginalDecodedOnceStillKeepsIndependentBaseAndPipSourceClocksAndGains() {
        val (project, sources, decoded) = fixture(sharedOriginal = true)
        val (mixed, bytes) = mix(project, sources, decoded)
        assertEquals(3, decoded.size)
        assertArrayEquals(oracle(project, decoded), bytes)
        assertFalse(mixed.analysis.hasClipping)
        val pip = supplementalPcmInputs(project).first()
        assertEquals(project.sequence.clips.single().sourceId, pip.sourceId)
        assertEquals(9_600L, pip.sourceFrame(14_400))
        assertEquals(19_200L, 4_800L + 14_400)
    }

    @Test fun hiddenZeroAlphaPipStillSoundsButMuteNeedsNoDecodedPipAndRetainsItsOriginal() {
        val (project, sources, decoded) = fixture()
        val node = project.sequence.videoOverlay!!
        val hidden = replace(project, overlay = node.copy(visible = false, opacity = 0.0))
        assertArrayEquals(mix(project, sources, decoded).second, mix(hidden, sources, decoded).second)
        val muted = replace(hidden, overlay = node.copy(audio = ClipAudio(muted = true)))
        val noPipPcm = decoded.filterKeys { it != node.sourceId }
        assertArrayEquals(oracle(muted, noPipPcm), mix(muted, sources, noPipPcm).second)
        assertEquals(project.sources, muted.sources)
        assertEquals(project.renderSourceUris, muted.renderSourceUris)
    }

    @Test fun importedSlotsAreIndependentAndSlotOneIsNeverPromoted() {
        val (project, sources, decoded) = fixture()
        val firstSource = project.sequence.musicTrack!!.sourceId
        val sequence = project.sequence
        val onlySecond = project.copy(sequence = EditSequence(sequence.id,
            sequence.sources.filterNot { it.id == firstSource }, sequence.clips,
            musicTrack = null, videoOverlay = sequence.videoOverlay, secondMusicTrack = sequence.secondMusicTrack))
        assertNull(onlySecond.sequence.musicTrack)
        assertEquals(sequence.secondMusicTrack, onlySecond.sequence.secondMusicTrack)
        assertEquals(listOf("OVERLAY", "MUSIC_1"), supplementalPcmInputs(onlySecond).map { it.role })
        assertArrayEquals(oracle(onlySecond, decoded), mix(onlySecond, sources, decoded).second)
    }

    @Test fun twoImportedRolesMayShareOneDecodedOriginalWithoutMergingPlacementsGainsOrFades() {
        val (project, sources, decoded) = fixture()
        val s = project.sequence
        val oldSecond = s.secondMusicTrack!!
        val second = oldSecond.copy(sourceId = s.musicTrack!!.sourceId, gainMilliDb = -15_000)
        val shared = project.copy(sequence = EditSequence(s.id, s.sources.filterNot { it.id == oldSecond.sourceId },
            s.clips, musicTrack = s.musicTrack, videoOverlay = s.videoOverlay, secondMusicTrack = second))
        val inputs = supplementalPcmInputs(shared).filter { it.role.startsWith("MUSIC") }
        assertEquals(inputs[0].sourceId, inputs[1].sourceId)
        assertNotEquals(inputs[0].startFrame, inputs[1].startFrame)
        assertNotEquals(inputs[0].gainLinear, inputs[1].gainLinear)
        assertArrayEquals(oracle(shared, decoded), mix(shared, sources, decoded).second)
        val snapshots = snapshots(shared)
        validatePlatformVideoOverlayProfile(shared, sources, snapshots[0], snapshots[1])
    }

    @Test fun fadeEndpointsAreExactAndSingleSampleOrQuantizedOverlapFailsWithoutRounding() {
        val input = SequencePcmInput("MUSIC_1", id(), 20, 220, 100, -6_000, 42, 42)
        val start = input.startFrame
        assertEquals(0.0, input.gainAt(start), 0.0)
        assertEquals(0.0, input.gainAt(input.endFrame - 1), 0.0)
        assertEquals(StrictMath.pow(10.0, -.3), input.gainAt(start + 2), 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            SequencePcmInput("MUSIC_1", id(), 0, 100, 0, 0, 1, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequencePcmInput("MUSIC_1", id(), 1, 101, 0, 0, 50, 50)
        }
    }

    @Test fun fourLaneOverrangeReportsEveryChannelSampleWithoutNormalizationOrPcmHash() {
        val (original, sources, _) = fixture()
        val s = original.sequence
        val project = original.copy(sequence = EditSequence(s.id, s.sources,
            listOf(s.clips.single().copy(sourceStartUs = 0, sourceEndUs = 1_700_000, audio = ClipAudio())),
            musicTrack = s.musicTrack!!.copy(sourceStartUs = 0, sourceEndUs = 1_700_000, projectStartUs = 0,
                gainMilliDb = 0, fadeInUs = 0, fadeOutUs = 0),
            videoOverlay = s.videoOverlay!!.copy(sourceStartUs = 0, sourceEndUs = 1_700_000,
                projectStartUs = 0, audio = ClipAudio()),
            secondMusicTrack = s.secondMusicTrack!!.copy(sourceStartUs = 0, sourceEndUs = 1_700_000,
                projectStartUs = 0, gainMilliDb = 0, fadeInUs = 0, fadeOutUs = 0)))
        val decoded = project.sources.associate {
            val channels = sources.firstOrNull { source -> source.sourceId == it.id }?.audioChannels ?: 2
            it.id to DecodedSequencePcm(channels, ShortArray(96_000 * channels) { 10_000 })
        }
        val (mixed, bytes) = mix(project, sources, decoded)
        assertTrue(mixed.analysis.hasClipping)
        assertEquals(163_200L, mixed.analysis.clippingSampleCount)
        assertNull(mixed.analysis.pcmSha256)
        assertEquals(0, bytes.size)
        mixed.analysis.channelPeaks.forEach {
            assertEquals(40_000.0 / 32768, it.peakLinear, 0.0)
            assertEquals(0L, it.firstOverrangeProjectUs)
        }
    }

    @Test fun audibleMissingPcmOrMissingPipAacFailsExplicitlyInsteadOfOmittingALane() {
        val (project, sources, decoded) = fixture()
        val node = project.sequence.videoOverlay!!
        assertThrows(IllegalArgumentException::class.java) {
            mix(project, sources, decoded.filterKeys { it != node.sourceId })
        }
        val noAudio = sources.map {
            if (it.sourceId != node.sourceId) it else SequenceSourceSnapshot(it.sourceId, it.uri, it.durationUs,
                it.byteCount, it.sha256, it.formatFingerprint, it.width, it.height, it.rotationDegrees,
                it.videoPresentationTimesUs, 0, 0)
        }
        val music = snapshots(project)
        val error = assertThrows(IllegalArgumentException::class.java) {
            validatePlatformVideoOverlayProfile(project, noAudio, music[0], music[1])
        }
        assertTrue(error.message.orEmpty().contains("VIDEO_OVERLAY_AUDIO_UNSUPPORTED"))
    }

    @Test fun sourceEffectiveEndpointOverrunIsRejectedInsteadOfDroppingItsLastPcmSample() {
        val (project, sources, decoded) = fixture()
        val s = project.sequence
        val overrun = s.secondMusicTrack!!.copy(sourceStartUs = 20, sourceEndUs = 100,
            projectStartUs = 1_699_920, fadeInUs = 0, fadeOutUs = 0)
        val candidate = replace(project, second = overrun)
        assertEquals(1_700_000L, overrun.projectEndUs)
        assertThrows(IllegalArgumentException::class.java) { mix(candidate, sources, decoded) }
    }

    private fun mix(project: EditProject, sources: List<SequenceSourceSnapshot>,
        decoded: Map<String, DecodedSequencePcm>): Pair<SequenceMixedPcm, ByteArray> {
        val output = ByteArrayOutputStream()
        val result = SequencePcmMix.mix(project, sources, decoded) { buffer ->
            output.write(ByteArray(buffer.remaining()).also(buffer::get))
        }
        return result to output.toByteArray()
    }

    private fun oracle(project: EditProject, decoded: Map<String, DecodedSequencePcm>): ByteArray {
        fun ceil(us: Long) = (us * 48_000 + 999_999) / 1_000_000
        fun sample(id: String, frame: Long, channel: Int): Double {
            val pcm = decoded.getValue(id)
            return pcm.samples[(frame * pcm.channels + if (pcm.channels == 1) 0 else channel).toInt()] / 32768.0
        }
        val output = ByteBuffer.allocate(81_600 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val base = project.sequence.clips.single()
        val pip = project.sequence.videoOverlay!!
        for (frame in 0 until 81_600L) for (channel in 0..1) {
            var value = if (base.audio.muted) 0.0 else sample(base.sourceId, ceil(base.sourceStartUs) + frame, channel) *
                StrictMath.pow(10.0, base.audio.gainMilliDb / 20_000.0)
            val local = frame - ceil(pip.projectStartUs)
            if (!pip.audio.muted && local in 0 until ceil(pip.sourceEndUs) - ceil(pip.sourceStartUs))
                value += sample(pip.sourceId, ceil(pip.sourceStartUs) + local, channel) *
                    StrictMath.pow(10.0, pip.audio.gainMilliDb / 20_000.0)
            listOf(project.sequence.musicTrack, project.sequence.secondMusicTrack).forEach { music ->
                if (music != null) {
                    val offset = frame - ceil(music.projectStartUs)
                    val count = ceil(music.sourceEndUs) - ceil(music.sourceStartUs)
                    if (offset in 0 until count) {
                        val input = ceil(music.fadeInUs)
                        val end = ceil(music.fadeOutUs)
                        val fade = when {
                            input > 0 && offset < input -> offset.toDouble() / (input - 1)
                            end > 0 && offset >= count - end -> (count - 1 - offset).toDouble() / (end - 1)
                            else -> 1.0
                        }
                        value += sample(music.sourceId, ceil(music.sourceStartUs) + offset, channel) *
                            (StrictMath.pow(10.0, music.gainMilliDb / 20_000.0) * fade)
                    }
                }
            }
            output.putShort(StrictMath.rint(value * 32768).toInt().toShort())
        }
        return output.array()
    }

    private fun fixture(sharedOriginal: Boolean = false): Triple<EditProject, List<SequenceSourceSnapshot>, Map<String, DecodedSequencePcm>> {
        val base = ProjectSource(id(), "content://offline/base", "base.mp4", 2_000_000)
        val pip = if (sharedOriginal) base else ProjectSource(id(), "content://offline/pip", "pip.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://offline/music0", "music0.m4a", 2_000_000)
        val second = ProjectSource(id(), "content://offline/music1", "music1.m4a", 2_000_000)
        val project = EditProject(id(), "Four independent PCM lanes", EditSequence(id(),
            listOf(base, pip, music, second).distinct(), listOf(SequenceClip(id(), base.id, 100_000, 1_800_000, 0)),
            musicTrack = MusicTrack(id(), music.id, 200_000, 1_550_000, 150_000, -18_000, 100_000, 100_000),
            videoOverlay = VideoOverlay(id(), pip.id, 200_000, 1_400_000, 300_000,
                audio = ClipAudio(false, -12_000)),
            secondMusicTrack = MusicTrack(id(), second.id, 100_000, 1_300_000, 200_000, -18_000, 100_000, 100_000)), 1, 1)
        val sources = project.videoSources.map { source ->
            val channels = if (source.id == base.id) 1 else 2
            SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 60).map(::renderFrameTimeUs), channels, 48_000)
        }
        val decoded = project.sources.mapIndexed { index, source ->
            val channels = if (source.id == base.id) 1 else 2
            source.id to DecodedSequencePcm(channels, ShortArray(96_000 * channels) { sample ->
                (((sample / channels) * (index + 3) + sample % channels * 31) % 4001 - 2000).toShort()
            })
        }.toMap()
        return Triple(project, sources, decoded)
    }

    private fun snapshots(project: EditProject): List<SequenceMusicSourceSnapshot> = project.sequence.musicTracks.map { track ->
        val source = project.sources.single { it.id == track.sourceId }
        SequenceMusicSourceSnapshot(source.id, source.uri, source.durationUs, 128, "a".repeat(64), "b".repeat(64), 2, 48_000)
    }

    private fun replace(project: EditProject, overlay: VideoOverlay = project.sequence.videoOverlay!!,
        second: MusicTrack = project.sequence.secondMusicTrack!!): EditProject {
        val s = project.sequence
        return project.copy(sequence = EditSequence(s.id, s.sources, s.clips, musicTrack = s.musicTrack,
            videoOverlay = overlay, secondMusicTrack = second))
    }
    private fun id(): String = UUID.randomUUID().toString()
}
