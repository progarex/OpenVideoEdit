package org.libreframe.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Unreadable fake URIs make accidental provider/native access during recovery fail the test. */
@RunWith(AndroidJUnit4::class)
class FourLaneApprovalMetadataTest {
    @Test fun approvalTenRecoversCompleteContentAndAllFourSourcesOfflineWithoutRebuildingProofs() {
        val plan = fixture()
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val json = JSONObject(encoded)
        assertEquals(10, json.getInt("schemaVersion"))
        assertEquals(12, json.getJSONObject("project").getInt("schemaVersion"))
        assertEquals(11, json.getJSONObject("project").getJSONObject("project").getInt("schemaVersion"))
        assertEquals(2, json.getJSONObject("videoOverlayProof").getInt("schemaVersion"))
        val recovered = RenderApprovalJson.decode(encoded)
        assertEquals(encoded, RenderApprovalJson.encode(recovered))
        assertEquals(plan, recovered.plan)
        assertEquals(plan.project.renderSourceUris, recovered.project.renderSourceUris)
        assertEquals(4, recovered.plan.allSources.size)
        assertEquals(4, recovered.plan.allRenderSources.size)
        assertEquals("STEREO_L_R", recovered.plan.audioMixProof!!.outputLayout)
        assertEquals(81_600L, recovered.plan.audioMixProof!!.analysis.frameCount)
        assertEquals(plan.audioMixProof, recovered.plan.videoOverlayProof!!.pcmProof)
        assertEquals(2, recovered.plan.videoOverlayProof!!.baseline.allSources.size)
        assertEquals(4, recovered.plan.videoOverlayProof!!.nativePlan.sourcePlan.allSources.size)
        assertEquals(PlatformVideoOverlayPlan.FOUR_LANE_PROFILE, recovered.plan.videoOverlayProof!!.nativeProfile)
        assertEquals(PlatformDissolveAudioProof.FOUR_LANE_PROFILE,
            recovered.plan.videoOverlayProof!!.nativePlan.audioProof!!.profile)
        assertThrows(IllegalArgumentException::class.java) {
            recovered.plan.videoOverlayProof!!.nativePlan.requireAudioMatches()
        }
    }

    @Test fun unmuteOnlyCarriesFullStereoProofEvenWhenInternalVideoBaselineIsMono() {
        val plan = fixture(music = false)
        val native = plan.videoOverlayProof!!.nativePlan
        assertEquals(1, native.baseline.outputAudioChannels)
        assertEquals(2, native.sourcePlan.outputAudioChannels)
        assertEquals(2, native.audioProof!!.outputChannels)
        assertEquals(2, native.sourcePlan.allSources.size)
        assertEquals(plan.audioMixProof, native.sourcePlan.audioMixProof)
        val recovered = RenderApprovalJson.decode(RenderApprovalJson.encode(RenderApproval(plan, true)))
        assertEquals(plan, recovered.plan)
    }

    @Test fun everyClockGainFadeLayoutOriginalPcmAndNativeProofTamperIsRejected() {
        val encoded = RenderApprovalJson.encode(RenderApproval(fixture(), true))
        val edits: List<(JSONObject) -> Unit> = listOf(
            { it.getJSONObject("project").getJSONObject("overlayAudio").put("muted", true) },
            { it.getJSONObject("project").getJSONObject("overlayAudio").put("gainMilliDb", -11_000) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("sourceStartUs", 100_001) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("sourceEndUs", 1_299_999) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("projectStartUs", 200_001) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("gainMilliDb", -17_000) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("fadeInUs", 90_000) },
            { it.getJSONObject("project").getJSONObject("secondMusicTrack").put("fadeOutUs", 90_000) },
            { it.getJSONObject("secondMusicSource").put("sha256", "f".repeat(64)) },
            { it.getJSONObject("secondMusicSource").put("channels", 1) },
            { it.getJSONArray("sources").getJSONObject(1).put("sha256", "f".repeat(64)) },
            { it.getJSONObject("audioMixProof").put("outputLayout", "MONO") },
            { it.getJSONObject("audioMixProof").put("profile", SEQUENCE_AUDIO_PROFILE) },
            { it.getJSONObject("audioMixProof").getJSONObject("analysis").put("frameCount", 81_599) },
            { it.getJSONObject("audioMixProof").getJSONObject("analysis").put("pcmSha256", "f".repeat(64)) },
            { it.getJSONObject("videoOverlayProof").put("nativeProfile", PlatformVideoOverlayPlan.PROFILE) },
            { it.getJSONObject("videoOverlayProof").put("nativeFingerprint", "f".repeat(64)) },
            { it.getJSONObject("videoOverlayProof").put("audioPolicy", "OVERLAY_FIXED_MUTED") },
            { it.getJSONObject("videoOverlayProof").getJSONObject("pcmProof").put("unclippedSha256", "f".repeat(64)) },
            { it.getJSONObject("videoOverlayProof").put("baselineAudioMixProof", JSONObject.NULL) },
            { it.getJSONObject("videoOverlayProof").put("unknownAudioFallback", true) },
        )
        edits.forEachIndexed { index, edit ->
            val json = JSONObject(encoded).also(edit)
            assertThrows("tamper $index", IllegalArgumentException::class.java) { RenderApprovalJson.decode(json) }
        }
    }

    @Test fun unknownNewProofOrApprovalVersionIsNotSilentlyRebuilt() {
        val encoded = RenderApprovalJson.encode(RenderApproval(fixture(), true))
        for (mutate in listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", 11) },
            { it.getJSONObject("videoOverlayProof").put("schemaVersion", 3) },
            { it.getJSONObject("videoOverlayProof").put("profile", "unknown-future-audio") },
            { it.getJSONObject("audioMixProof").put("profile", "unknown-future-pcm") },
        )) {
            assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(JSONObject(encoded).also(mutate)) }
        }
    }

    @Test fun secondSlotWithoutPipOrFirstSlotStillHasCompleteOfflineApprovalTen() {
        val full = fixture()
        val s = full.project.sequence
        val sources = s.sources.filter { it.id == s.clips.single().sourceId || it.id == s.secondMusicTrack!!.sourceId }
        val project = full.project.copy(sequence = EditSequence(s.id, sources, s.clips, secondMusicTrack = s.secondMusicTrack))
        val videos = full.sources.filter { it.sourceId == s.clips.single().sourceId }
        val music = full.secondMusicSource!!
        val pcm = proof(project, videos + music, 2, SEQUENCE_FOUR_LANE_PCM_PROFILE)
        val plan = SequenceRenderPlan(project, 7, full.profile, videos, audioMixProof = pcm, secondMusicSource = music)
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val recovered = RenderApprovalJson.decode(encoded)
        assertEquals(encoded, RenderApprovalJson.encode(recovered))
        assertEquals(plan, recovered.plan)
        assertNull(recovered.project.sequence.musicTrack)
        assertNull(recovered.plan.musicSource)
        assertNotNull(recovered.plan.secondMusicSource)
        assertNull(recovered.plan.videoOverlayProof)
    }

    @Test fun defaultPipStillUsesApprovalNineOriginalSilentProfilesAndByteStableRoundTrip() {
        val new = fixture(music = false)
        val project = new.project.copy(sequence = EditSequence(new.project.sequence.id, new.project.sources,
            new.project.sequence.clips, videoOverlay = new.project.sequence.videoOverlay!!.copy(audio = ClipAudio(muted = true))))
        val baseProject = videoOverlayBaselineProject(project)
        val baseline = SequenceRenderPlan(baseProject, 7, new.profile, listOf(new.sources.first()))
        val pcm = proof(baseProject, baseline.allSources, 1, SEQUENCE_AUDIO_PROFILE)
        val pip = VideoOverlayRenderProof(project, baseline, new.sources, pcm)
        val plan = SequenceRenderPlan(project, 7, new.profile, new.sources, videoOverlayProof = pip)
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val json = JSONObject(encoded)
        assertEquals(9, json.getInt("schemaVersion"))
        assertEquals(11, json.getJSONObject("project").getInt("schemaVersion"))
        assertEquals(1, json.getJSONObject("videoOverlayProof").getInt("schemaVersion"))
        assertFalse(json.has("secondMusicSource"))
        assertFalse(json.getJSONObject("videoOverlayProof").getJSONObject("pcmProof").has("outputLayout"))
        assertEquals(PlatformVideoOverlayPlan.PROFILE, pip.nativeProfile)
        assertEquals(PlatformDissolveAudioProof.VIDEO_OVERLAY_PROFILE, pip.nativePlan.audioProof!!.profile)
        assertEquals(encoded, RenderApprovalJson.encode(RenderApprovalJson.decode(encoded)))
    }

    @Test fun fullWorkspaceDeclaresFourMediaProfileWithoutChangingOldWorkspaceLimits() {
        val plan = fixture()
        val workspace = renderWorkspace(id(), plan.project)
        assertEquals(4, workspace.version)
        assertEquals(plan.project.renderSourceIds.toList(), workspace.sourceIds)
        assertEquals(workspace, RenderWorkspaceJson.decode(RenderWorkspaceJson.encode(workspace)))
        val seven = (0 until 7).map { id() }
        assertThrows(IllegalArgumentException::class.java) { RenderWorkspace(id(), seven, 3) }
        assertThrows(IllegalArgumentException::class.java) { RenderWorkspace(id(), (0 until 8).map { id() }, 4) }
    }

    private fun fixture(music: Boolean = true): SequenceRenderPlan {
        val a = ProjectSource(id(), "content://offline-not-a-provider/base", "base.mp4", 2_000_000)
        val b = ProjectSource(id(), "content://offline-not-a-provider/pip", "pip.mp4", 2_000_000)
        val m0 = ProjectSource(id(), "content://offline-not-a-provider/music0", "music0.m4a", 2_000_000)
        val m1 = ProjectSource(id(), "content://offline-not-a-provider/music1", "music1.m4a", 2_000_000)
        val catalog = if (music) listOf(a, b, m0, m1) else listOf(a, b)
        val project = EditProject(id(), "Offline complete four lane approval", EditSequence(id(), catalog,
            listOf(SequenceClip(id(), a.id, 100_000, 1_800_000, 0)),
            musicTrack = if (music) MusicTrack(id(), m0.id, 200_000, 1_550_000, 150_000, -18_000, 100_000, 100_000) else null,
            videoOverlay = VideoOverlay(id(), b.id, 200_000, 1_400_000, 300_000,
                opacity = .5, audio = ClipAudio(false, -12_000)),
            secondMusicTrack = if (music) MusicTrack(id(), m1.id, 100_000, 1_300_000, 200_000, -18_000, 100_000, 100_000) else null), 1, 1)
        val videos = listOf(a, b).mapIndexed { index, source ->
            SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 60).map(::renderFrameTimeUs), index + 1, 48_000)
        }
        fun musicProof(source: ProjectSource) = SequenceMusicSourceSnapshot(source.id, source.uri, source.durationUs,
            128, "a".repeat(64), "b".repeat(64), 2, 48_000)
        val first = if (music) musicProof(m0) else null
        val second = if (music) musicProof(m1) else null
        val baseProject = videoOverlayBaselineProject(project)
        val baseSources = listOfNotNull<SequenceMediaSourceProof>(videos.first(), first)
        val basePcm = if (baseProject.requiresPcmPreparation) proof(baseProject, baseSources, 2, SEQUENCE_AUDIO_PROFILE) else null
        val baseline = SequenceRenderPlan(baseProject, 7, SequenceRenderProfile.P720P30_V1, listOf(videos.first()),
            musicSource = first, audioMixProof = basePcm)
        val all = listOf<SequenceMediaSourceProof>(videos[0], videos[1]) + listOfNotNull(first, second)
        val pcm = proof(project, all, 2, SEQUENCE_FOUR_LANE_PCM_PROFILE)
        val pip = VideoOverlayRenderProof(project, baseline, videos, pcm, second)
        return SequenceRenderPlan(project, 7, baseline.profile, videos, musicSource = first, audioMixProof = pcm,
            videoOverlayProof = pip, secondMusicSource = second)
    }

    private fun proof(project: EditProject, sources: List<SequenceMediaSourceProof>, channels: Int, profile: String) =
        SequenceAudioRenderProof(audioProjectFingerprint(project), sources.map { it.sha256 + ":" + it.formatFingerprint },
            AudioMixAnalysis(48_000, channels, 81_600, (0 until channels).map { AudioChannelPeak(it, .1, 0, 0, null) },
                "c".repeat(64)), "d".repeat(64), sources.map { "historical-decoder:${it.sourceId}" },
            sdkInt = 29, buildFingerprint = "offline-not-the-current-device-build", profile = profile)
    private fun id(): String = UUID.randomUUID().toString()
}
