package org.libreframe.app

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Unreadable sources and historical native receipts prohibit accidental recovery-time decoding. */
@RunWith(AndroidJUnit4::class)
class LayeredVideoApprovalMetadataTest {
    @Test fun approvalElevenRecoversFullContentThirteenFourSourcesAndThreeRoleClocksOffline() {
        val plan = fixture()
        val bytes = RenderApprovalJson.encode(RenderApproval(plan, true))
        val json = JSONObject(bytes)
        assertEquals(11, json.getInt("schemaVersion"))
        assertEquals(13, json.getJSONObject("project").getInt("schemaVersion"))
        assertEquals(12, json.getJSONObject("project").getJSONObject("project").getInt("schemaVersion"))
        assertFalse(json.has("videoOverlayProof")); assertFalse(json.has("transitionProof"))
        val recovered = RenderApprovalJson.decode(bytes)
        assertEquals(bytes, RenderApprovalJson.encode(recovered))
        assertEquals(plan, recovered.plan)
        assertEquals(4, recovered.plan.allSources.size)
        assertEquals(plan.project.renderSourceUris, recovered.project.renderSourceUris)
        val proof = recovered.plan.layeredVideoProof!!
        assertEquals(PlatformLayeredVideoPlan.PROFILE, proof.nativeProfile)
        assertEquals(3, proof.nativePlan.decoderRoles.size)
        assertEquals(2, proof.nativePlan.decoderRoles.map { it.source.sourceId }.distinct().size)
        assertEquals(listOf(700_000L, 200_000L, 500_000L), proof.mapping.frame(18).inputs.map { it.sourceTimeUs })
        assertEquals(81_600L, proof.pcmProof.analysis.frameCount)
        assertEquals("STEREO_L_R", proof.pcmProof.outputLayout)
        assertEquals(SEQUENCE_FOUR_LANE_PCM_PROFILE, proof.pcmProof.profile)
        assertEquals(plan.audioMixProof, proof.nativePlan.sourcePlan.audioMixProof)
        assertEquals(4, proof.nativePlan.sourcePlan.allSources.size)
        assertThrows(IllegalArgumentException::class.java) { proof.nativePlan.requireAudioMatches() }
        val transitionReview = TransitionReview(plan.project.id, 6, "add-transition",
            TransitionChange(plan.project.sequence.crossDissolve), plan.project, plan, 18, emptyList(), true, "Reviewed seam")
        val pipReview = VideoOverlayReview(plan.project.id, 6, "add-pip",
            VideoOverlayChange(plan.project.sequence.videoOverlay), plan.project, plan, 18, emptyList(), true, "Reviewed PiP")
        assertTrue(transitionReview.canApply)
        assertTrue(pipReview.canApply)
        assertNull(transitionReview.plan!!.transitionProof)
        assertNull(pipReview.plan!!.videoOverlayProof)
        val wrongTransition = plan.project.sequence.crossDissolve!!.copy(id = id())
        val wrongTransitionError = assertThrows(IllegalArgumentException::class.java) {
            TransitionReview(plan.project.id, 6, "wrong-transition", TransitionChange(wrongTransition),
                plan.project, plan, 18, emptyList(), true, "Wrong node")
        }
        assertTrue(wrongTransitionError.message!!.startsWith("TRANSITION_REVIEW_NODE:"))
        val wrongPip = plan.project.sequence.videoOverlay!!.copy(id = id())
        val wrongPipError = assertThrows(IllegalArgumentException::class.java) {
            VideoOverlayReview(plan.project.id, 6, "wrong-pip", VideoOverlayChange(wrongPip),
                plan.project, plan, 18, emptyList(), true, "Wrong node")
        }
        assertTrue(wrongPipError.message!!.startsWith("VIDEO_OVERLAY_REVIEW_NODE:"))
        val badFrame = assertThrows(IllegalArgumentException::class.java) {
            TransitionReview(plan.project.id, 6, "wrong-frame", TransitionChange(plan.project.sequence.crossDissolve),
                plan.project, plan, plan.schedule.frameCount, emptyList(), true, "Wrong frame")
        }
        assertTrue(badFrame.message!!.startsWith("TRANSITION_REVIEW_FRAME:"))
        val badRevision = assertThrows(IllegalArgumentException::class.java) {
            VideoOverlayReview(plan.project.id, 5, "wrong-revision", VideoOverlayChange(plan.project.sequence.videoOverlay),
                plan.project, plan, 18, emptyList(), true, "Wrong revision")
        }
        assertTrue(badRevision.message!!.startsWith("VIDEO_OVERLAY_REVIEW_PLAN:"))
    }

    @Test fun actualPtsRoleSourceOrderGeometryBlendContentPcmAndUnknownFieldsAreStrictlyBound() {
        val encoded = RenderApprovalJson.encode(RenderApproval(fixture(), true))
        val edits: List<(JSONObject) -> Unit> = listOf(
            { it.getJSONObject("layeredVideoProof").put("profile", "unknown-future-profile") },
            { it.getJSONObject("layeredVideoProof").put("nativeProfile", PlatformVideoOverlayPlan.FOUR_LANE_PROFILE) },
            { it.getJSONObject("layeredVideoProof").put("fullContentSha256", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("baselineFingerprint", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("mappingFingerprint", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("nativeFingerprint", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("fingerprint", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("unreviewedDecoder", true) },
            { it.getJSONObject("layeredVideoProof").getJSONArray("roles").getJSONObject(2).put("roleId", "BASE:B") },
            { it.getJSONObject("layeredVideoProof").getJSONArray("roles").getJSONObject(2).put("sourceId", id()) },
            { it.getJSONObject("layeredVideoProof").getJSONArray("roles").getJSONObject(2).put("sourceFrameIndex", 16) },
            { it.getJSONObject("layeredVideoProof").getJSONArray("roles").getJSONObject(2)
                .getJSONArray("videoPresentationTimesUs").put(15, 500_001) },
            { it.getJSONObject("layeredVideoProof").getJSONArray("roles").getJSONObject(2)
                .getJSONArray("videoPresentationTimesUs").put(15, "500000") },
            { it.getJSONArray("sources").getJSONObject(1).put("sha256", "f".repeat(64)) },
            { it.getJSONArray("sources").getJSONObject(1).getJSONArray("videoPresentationTimesUs").put(8, 266_666) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("opacity", .6) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("centerX", .7) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("sourceStartUs", 300_000) },
            { it.getJSONObject("project").getJSONObject("overlayAudio").put("gainMilliDb", -11_000) },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("project")
                .getJSONObject("sequence").getJSONObject("crossDissolve").put("durationFrames", 5) },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("secondMusicTrack").put("fadeInUs", 90_000) },
            { it.getJSONObject("audioMixProof").put("outputLayout", "MONO") },
            { it.getJSONObject("audioMixProof").getJSONObject("analysis").put("frameCount", 81_599) },
            { it.getJSONObject("layeredVideoProof").getJSONObject("pcmProof").put("unclippedSha256", "f".repeat(64)) },
            { it.getJSONObject("layeredVideoProof").put("baselineAudioMixProof", JSONObject.NULL) },
            { it.getJSONObject("secondMusicSource").put("sha256", "f".repeat(64)) },
            { it.put("videoOverlayProof", JSONObject.NULL) },
            { it.put("transitionProof", JSONObject.NULL) },
            { it.put("schemaVersion", 12) },
        )
        edits.forEachIndexed { index, edit ->
            assertThrows("tamper $index", IllegalArgumentException::class.java) {
                RenderApprovalJson.decode(JSONObject(encoded).also(edit))
            }
        }
    }

    @Test fun allThreePngRastersEveryCaptionCueAndTitleFontLayoutRemainBoundDuringOfflineRecovery() {
        val old = fixture()
        val s = old.project.sequence
        val title = StaticTitle(id(), "Manual title", 0, 1_700_000)
        val captions = CaptionTrack(id(), listOf(CaptionCue(id(), "First manual cue", 0, 800_000),
            CaptionCue(id(), "Second manual cue", 900_000, 1_700_000)))
        val assets = (0..2).map { GraphicAsset(id(), "content://offline-layered-not-a-provider/png-$it",
            "$it.png", 32, 32, 128, "a".repeat(64)) }
        val overlays = assets.map { GraphicOverlay(id(), it.id, 0, 1_700_000) }
        val project = old.project.copy(sequence = EditSequence(s.id, s.sources, s.clips, CanvasVisual(),
            title, s.musicTrack, assets, overlays, captions, s.crossDissolve, s.videoOverlay, s.secondMusicTrack))
        fun textProof(value: StaticTitle) = TitleRenderProof(TITLE_RENDER_PROFILE, titleFingerprint(value),
            1280, 720, 29, "offline-not-the-current-device-build", "sans-serif:NORMAL:root:FIRSTSTRONG_LTR",
            "UNKNOWN", "c".repeat(64), "d".repeat(64), 1, 100, 100, 200, 200)
        val titleProof = textProof(title)
        val captionProof = CaptionRenderProof(CAPTION_RENDER_PROFILE, captionTrackFingerprint(captions),
            captions.cues.map { CaptionCueRenderProof(it.id, textProof(it.asTitle(captions.style))) })
        val graphicProofs = assets.map { GraphicRenderProof(it.id, it.sha256, "e".repeat(64), it.width, it.height,
            "sRGB-explicit-8-v1", 29, "offline-not-the-current-device-build", 128) }
        val plan = plan(project, old.sources, old.musicSource, old.secondMusicSource, titleProof, graphicProofs, captionProof)
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val recovered = RenderApprovalJson.decode(encoded)
        assertEquals(encoded, RenderApprovalJson.encode(recovered))
        assertEquals(7, recovered.plan.allRenderSources.size)
        assertEquals(3, recovered.plan.graphicProofs.size)
        assertEquals(2, recovered.plan.captionProof!!.cues.size)
        assertEquals(titleProof, recovered.plan.layeredVideoProof!!.baseline.titleProof)
        val edits: List<(JSONObject) -> Unit> = listOf(
            { it.getJSONObject("titleProof").put("rasterSha256", "f".repeat(64)) },
            { it.getJSONObject("titleProof").put("layoutFingerprint", "f".repeat(64)) },
            { it.getJSONObject("titleProof").put("fontDescriptor", "sans-serif:BOLD:root:FIRSTSTRONG_LTR") },
            { it.getJSONObject("captionProof").put("trackFingerprint", "f".repeat(64)) },
            { it.getJSONObject("captionProof").getJSONArray("cues").getJSONObject(1)
                .getJSONObject("titleProof").put("rasterSha256", "f".repeat(64)) },
            { it.getJSONArray("graphicProofs").getJSONObject(2).put("decodedPixelSha256", "f".repeat(64)) },
        )
        edits.forEachIndexed { index, edit ->
            assertThrows("ink tamper $index", IllegalArgumentException::class.java) {
                RenderApprovalJson.decode(JSONObject(encoded).also(edit))
            }
        }
    }

    @Test fun removingDissolveRetainsTheCompleteLayeredMulticlipPipApprovalAndFourLanes() {
        val old = fixture()
        val project = transitionProject(old.project, TransitionChange(null))
        val plan = plan(project, old.sources, old.musicSource, old.secondMusicSource)
        val recovered = RenderApprovalJson.decode(RenderApprovalJson.encode(RenderApproval(plan, true)))
        assertEquals(11, renderApprovalVersion(project))
        assertNull(recovered.project.sequence.crossDissolve)
        assertNotNull(recovered.project.sequence.videoOverlay)
        assertEquals(3, recovered.project.sequence.clips.size)
        assertEquals(2, recovered.project.sequence.musicTracks.size)
        assertNull(recovered.plan.layeredVideoProof!!.mapping.transitionMapping)
        assertEquals(listOf(200_000L, 500_000L), recovered.plan.layeredVideoProof!!.mapping.frame(18).inputs.map { it.sourceTimeUs })
        val removed = TransitionReview(project.id, 6, "remove-transition", TransitionChange(null),
            project, recovered.plan, 18, emptyList(), true, "Retained sequential PiP")
        assertTrue(removed.canApply)
        assertEquals(old.project.sequence.videoOverlay, removed.candidate!!.sequence.videoOverlay)
        assertEquals(old.project.sequence.musicTracks, removed.candidate!!.sequence.musicTracks)
        val pip = VideoOverlayReview(project.id, 6, "retained-pip", VideoOverlayChange(project.sequence.videoOverlay),
            project, recovered.plan, 18, emptyList(), true, "Retained PiP")
        assertTrue(pip.canApply)
        val base = recovered.plan.layeredVideoProof!!.baseline
        val noPip = VideoOverlayReview(base.project.id, 6, "remove-pip", VideoOverlayChange(null),
            base.project, base, 18, emptyList(), true, "No PiP")
        val noTransition = TransitionReview(base.project.id, 6, "no-transition", TransitionChange(null),
            base.project, base, 18, emptyList(), true, "No transition")
        assertTrue(noPip.canApply)
        assertTrue(noTransition.canApply)
    }

    @Test fun thirdIndependentVideoFitsFourOriginalsOnlyWhenAtMostOneMusicOriginalIsPresent() {
        val shared = fixture()
        val s = shared.project.sequence
        val c = ProjectSource(id(), "content://offline-layered/independent-c", "c.mp4", 2_000_000)
        val catalog = s.sources.filterNot { it.id == s.secondMusicTrack!!.sourceId } + c
        val project = shared.project.copy(sequence = EditSequence(s.id, catalog, s.clips, s.canvas, s.staticTitle,
            s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve,
            s.videoOverlay!!.copy(sourceId = c.id)))
        val snapshot = video(c)
        val plan = plan(project, shared.sources + snapshot, shared.musicSource, null)
        val decoded = RenderApprovalJson.decode(RenderApprovalJson.encode(RenderApproval(plan, true))).plan
        assertEquals(3, decoded.sources.size)
        assertEquals(4, decoded.allSources.size)
        assertEquals(3, decoded.layeredVideoProof!!.mapping.frame(18).inputs.map { it.sourceId }.distinct().size)
        assertThrows(IllegalArgumentException::class.java) {
            shared.project.copy(sequence = EditSequence(s.id, s.sources + c, s.clips, s.canvas, s.staticTitle,
                s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve,
                s.videoOverlay!!.copy(sourceId = c.id), s.secondMusicTrack))
        }
    }

    @Test fun legacyMedia3AndCompareFailClosedBeforeAccessingOfflineOriginalsOrFinalOutput() {
        val plan = fixture()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.parse("content://offline/no-output"),
                renderWorkspace(id(), plan.project)) { false }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Media3HeadlessSequencePreview(context).captureFrame(plan, 18, { false }, plan.project.sequence.clips[0].id)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(plan.project, plan.projectRevision, plan.profile, plan.sources,
                musicSource = plan.musicSource, audioMixProof = plan.audioMixProof, secondMusicSource = plan.secondMusicSource)
        }
    }

    @Test fun checkedTransferProtectsEveryOriginalAliasAndNonemptyFileThenDeletesOnlyOwnedCancellation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir.canonicalFile, "layered-video-transfer-${id()}").apply { check(mkdir()) }
        val originals = (0..3).map { index ->
            File(root, "original-$index.mp4").apply { writeBytes(ByteArray(128) { (index + 1).toByte() }) }
        }
        val stage = File(root, "stage.mp4").apply { writeBytes(ByteArray(128 * 1024) { (it % 127).toByte() }) }
        val nonempty = File(root, "nonempty.mp4").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val output = File(root, "fresh.mp4").apply { check(createNewFile()) }
        val alias = File(root, ".${File.separator}${originals[1].name}")
        val plan = fixture(originals)
        try {
            val originalStat = Os.stat(originals[1].path)
            val aliasStat = Os.stat(alias.path)
            assertEquals(Process.myUid(), Os.stat(root.path).st_uid)
            assertEquals(Process.myUid(), originalStat.st_uid)
            assertNotEquals(Uri.fromFile(originals[1]), Uri.fromFile(alias))
            assertEquals(originals[1].canonicalFile, alias.canonicalFile)
            assertEquals(originalStat.st_dev, aliasStat.st_dev)
            assertEquals(originalStat.st_ino, aliasStat.st_ino)
            val descriptors = originals.map { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
            PreparedRenderSources(root, plan.project.sources.mapIndexed { index, source ->
                source.id to originals[index]
            }.toMap(), descriptors).use { prepared ->
                val transfer = SequenceRenderOutputTransfer(context)
                var producerRuns = 0
                for (destination in originals + listOf(nonempty, alias, stage)) {
                    val before = destination.readBytes()
                    assertThrows(IllegalArgumentException::class.java) {
                        transfer.transfer(plan, Uri.fromFile(destination), prepared, stage, { false }, null,
                            SequenceExportDiagnostics()) { producerRuns++; 51 }
                    }
                    assertArrayEquals(before, destination.readBytes())
                }
                assertEquals(0, producerRuns)
                val success = transfer.transfer(plan, Uri.fromFile(output), prepared, stage, { false }, null,
                    SequenceExportDiagnostics(), renderHash(stage.readBytes())) { 51 }
                assertEquals(51, success.videoFrameCount)
                assertArrayEquals(stage.readBytes(), output.readBytes())
                val cancelled = File(root, "cancelled.mp4").apply { check(createNewFile()) }
                var sawPrefix = false
                assertThrows(CancellationException::class.java) {
                    transfer.transfer(plan, Uri.fromFile(cancelled), prepared, stage, {
                        if (cancelled.length() > 0) { sawPrefix = true; true } else false
                    }, null, SequenceExportDiagnostics(), renderHash(stage.readBytes())) { 51 }
                }
                assertTrue(sawPrefix)
                assertFalse(cancelled.exists())
                originals.forEachIndexed { index, file -> assertArrayEquals(ByteArray(128) { (index + 1).toByte() }, file.readBytes()) }
                assertArrayEquals(byteArrayOf(7, 8, 9), nonempty.readBytes())
            }
        } finally { check(root.deleteRecursively()) }
    }

    private fun fixture(files: List<File>? = null): SequenceRenderPlan {
        val catalog = (0..3).map { index -> ProjectSource(id(),
            files?.get(index)?.let { Uri.fromFile(it).toString() } ?: "content://offline-layered-not-a-provider/$index",
            "$index.mp4", 2_000_000) }
        val clips = listOf(SequenceClip(id(), catalog[0].id, 100_000, 700_000, 0, audio = ClipAudio(false, -6_000)),
            SequenceClip(id(), catalog[1].id, 200_000, 900_000, 600_000, audio = ClipAudio(true)),
            SequenceClip(id(), catalog[0].id, 1_100_000, 1_500_000, 1_300_000, audio = ClipAudio(false, -12_000)))
        val project = EditProject(id(), "Offline complete layered approval", EditSequence(id(), catalog, clips,
            musicTrack = MusicTrack(id(), catalog[2].id, 200_000, 1_550_000, 150_000, -18_000, 100_000, 100_000),
            crossDissolve = CrossDissolveTransition(id(), clips[0].id, clips[1].id),
            videoOverlay = VideoOverlay(id(), catalog[1].id, 200_000, 1_400_000, 300_000,
                opacity = .5, audio = ClipAudio(false, -12_000)),
            secondMusicTrack = MusicTrack(id(), catalog[3].id, 100_000, 1_300_000, 200_000, -18_000, 100_000, 100_000)), 1, 1)
        val videos = catalog.take(2).mapIndexed { index, source -> video(source, files?.get(index)) }
        fun music(source: ProjectSource, file: File?) = SequenceMusicSourceSnapshot(source.id, source.uri, source.durationUs,
            128, file?.readBytes()?.let(::renderHash) ?: "a".repeat(64), "b".repeat(64), 2, 48_000)
        return plan(project, videos, music(catalog[2], files?.get(2)), music(catalog[3], files?.get(3)))
    }

    private fun video(source: ProjectSource, file: File? = null) =
        SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128,
            file?.readBytes()?.let(::renderHash) ?: "a".repeat(64), "b".repeat(64),
            1280, 720, 0, (0 until 60).map(::renderFrameTimeUs), 2, 48_000)

    private fun plan(project: EditProject, videos: List<SequenceSourceSnapshot>,
        music: SequenceMusicSourceSnapshot?, secondMusic: SequenceMusicSourceSnapshot?,
        title: TitleRenderProof? = null, graphics: List<GraphicRenderProof> = emptyList(),
        caption: CaptionRenderProof? = null): SequenceRenderPlan {
        val baseProject = layeredVideoBaselineProject(project)
        val baseVideos = videos.filter { proof -> baseProject.videoSources.any { it.id == proof.sourceId } }
        fun ordered(p: EditProject) = p.sources.map { source -> videos.firstOrNull { it.sourceId == source.id }
            ?: requireNotNull(listOfNotNull(music, secondMusic).firstOrNull { it.sourceId == source.id }) }
        val baseline = SequenceRenderPlan(baseProject, 7, SequenceRenderProfile.P720P30_V1, baseVideos,
            titleProof = title, musicSource = music, audioMixProof = proof(baseProject, ordered(baseProject), SEQUENCE_AUDIO_PROFILE),
            graphicProofs = graphics, captionProof = caption)
        val pcm = proof(project, ordered(project), SEQUENCE_FOUR_LANE_PCM_PROFILE)
        val layered = LayeredVideoRenderProof(project, baseline, videos, pcm, secondMusic)
        return SequenceRenderPlan(project, 7, baseline.profile, videos, titleProof = title, musicSource = music, audioMixProof = pcm,
            graphicProofs = graphics, captionProof = caption, secondMusicSource = secondMusic, layeredVideoProof = layered)
    }

    private fun proof(project: EditProject, sources: List<SequenceMediaSourceProof>, profile: String) =
        SequenceAudioRenderProof(audioProjectFingerprint(project), sources.map { it.sha256 + ":" + it.formatFingerprint },
            AudioMixAnalysis(48_000, 2, 81_600, (0..1).map { AudioChannelPeak(it, .1, 0, 0, null) }, "c".repeat(64)),
            "d".repeat(64), sources.map { "historical-owned-pcm:${it.sourceId}" }, sdkInt = 29,
            buildFingerprint = "offline-not-the-current-device-build", profile = profile)
    private fun id(): String = UUID.randomUUID().toString()
}
