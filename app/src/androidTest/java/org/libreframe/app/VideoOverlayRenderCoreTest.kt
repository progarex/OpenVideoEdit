package org.libreframe.app

import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoOverlayRenderCoreTest {
    @Test fun approvalNineIsCompleteStrictOfflineMetadataAndLeavesLegacyBytesUnchanged() {
        val (project, sources) = fixture()
        val plan = plan(project, sources)
        val baseline = plan.videoOverlayProof!!.baseline
        val legacyBytes = RenderApprovalJson.encode(RenderApproval(baseline, true))
        assertEquals(1, JSONObject(legacyBytes).getInt("schemaVersion"))
        assertEquals(legacyBytes, RenderApprovalJson.encode(RenderApprovalJson.decode(legacyBytes)))
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val json = JSONObject(encoded)
        assertEquals(9, json.getInt("schemaVersion"))
        assertEquals(11, json.getJSONObject("project").getInt("schemaVersion"))
        val recovered = RenderApprovalJson.decode(encoded)
        assertEquals(project, recovered.project)
        assertEquals(plan, recovered.plan)
        assertEquals(2, recovered.plan.allRenderSources.size)
        assertEquals(0, recovered.plan.outputAudioChannels)
        assertNull(recovered.plan.videoOverlayProof!!.nativePlan.audioProof)
        assertEquals(encoded, RenderApprovalJson.encode(recovered))
        val frame = recovered.plan.videoOverlayProof!!.mapping.frame(27)
        assertEquals(1_000_000L, frame.base.sourceTimeUs)
        assertEquals(800_000L, frame.overlay!!.sourceTimeUs)
        assertTrue(recovered.plan.videoOverlayProof!!.frameDescription(27).contains("MUTED"))
        assertEquals(listOf("BASE", "OVERLAY"), recovered.plan.videoOverlayProof!!.nativePlan.decoderRoles.map { it.id })
    }

    @Test fun contentSourceProofGeometryAlphaProfileAndUnknownMetadataTamperingAreRejected() {
        val (project, sources) = fixture()
        val encoded = RenderApprovalJson.encode(RenderApproval(plan(project, sources), true))
        for (field in listOf("fingerprint", "baselineFingerprint", "mappingFingerprint", "nativeFingerprint", "fullContentSha256")) {
            reject(encoded) { it.getJSONObject("videoOverlayProof").put(field, "f".repeat(64)) }
        }
        for (field in listOf("profile", "nativeProfile", "audioPolicy")) {
            reject(encoded) { it.getJSONObject("videoOverlayProof").put(field, "unknown-policy") }
        }
        reject(encoded) { it.getJSONObject("videoOverlayProof").put("unreviewedDecoder", true) }
        reject(encoded) { it.put("transitionProof", JSONObject.NULL) }
        reject(encoded) { it.getJSONArray("sources").getJSONObject(1).put("sha256", "f".repeat(64)) }
        reject(encoded) { it.getJSONArray("sources").getJSONObject(1).put("audioChannels", 1) }
        reject(encoded) { it.getJSONArray("sources").getJSONObject(1).put("byteCount", 129) }
        reject(encoded) { it.getJSONArray("sources").getJSONObject(1).put("videoPresentationTimesUs",
            it.getJSONArray("sources").getJSONObject(1).getJSONArray("videoPresentationTimesUs").put(6, 200_001)) }
        for ((key, value) in listOf("opacity" to .6, "centerX" to .7, "sizeFraction" to .3, "projectStartUs" to 400_000)) {
            reject(encoded) { it.getJSONObject("project").getJSONObject("sequence").getJSONObject("videoOverlay").put(key, value) }
        }
        reject(encoded) { it.getJSONObject("project").getJSONObject("sequence").getJSONObject("videoOverlay").put("visible", false) }
        reject(encoded) { it.put("confirmed", "true") }
        reject(encoded) { it.put("schemaVersion", 8) }
    }

    @Test fun pcmMetadataRecoversOfflineAcrossBuildsButNativeExecutionStillRequiresItsCurrentProof() {
        val (project, sources) = fixture(baseChannels = 1)
        val baseProject = videoOverlayBaselineProject(project)
        val baseline = SequenceRenderPlan(baseProject, 7, SequenceRenderProfile.P720P30_V1, listOf(sources.first()))
        val pcm = SequenceAudioRenderProof(audioProjectFingerprint(baseProject),
            baseline.allSources.map { it.sha256 + ":" + it.formatFingerprint },
            AudioMixAnalysis(48_000, 1, 81_600,
                listOf(AudioChannelPeak(0, .1, 0, 0, null)), "c".repeat(64)),
            "d".repeat(64), listOf("historical-owned-pcm-decoder"), sdkInt = 29,
            buildFingerprint = "offline-metadata-not-the-running-device")
        val proof = VideoOverlayRenderProof(project, baseline, sources, pcm)
        val full = SequenceRenderPlan(project, 7, baseline.profile, sources, videoOverlayProof = proof)
        val encoded = RenderApprovalJson.encode(RenderApproval(full, true))
        val recovered = RenderApprovalJson.decode(encoded)
        assertEquals(encoded, RenderApprovalJson.encode(recovered))
        assertEquals(pcm, recovered.plan.videoOverlayProof!!.pcmProof)
        assertEquals(1, recovered.plan.outputAudioChannels)
        assertThrows(IllegalArgumentException::class.java) {
            recovered.plan.videoOverlayProof!!.nativePlan.requireAudioMatches()
        }
    }

    @Test fun hiddenOverlayStillOwnsItsOriginalAndLegacyRenderersFailBeforeOpeningSourcesOrOutput() {
        val (project, sources) = fixture()
        val hidden = videoOverlayProject(project, VideoOverlayChange(project.sequence.videoOverlay!!.copy(visible = false, opacity = 0.0)))
        val approval = RenderApproval(plan(hidden, sources), true)
        val recovered = RenderApprovalJson.decode(RenderApprovalJson.encode(approval))
        assertEquals(hidden.renderSourceUris, recovered.project.renderSourceUris)
        assertNotNull(recovered.plan.videoOverlayProof!!.mapping.frame(27).overlay)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(context).execute(recovered, Uri.parse("content://offline/never-opened"),
                renderWorkspace(id(), hidden)) { false }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Media3HeadlessSequencePreview(context).captureFrame(recovered.plan, 27, { false }, hidden.sequence.clips.single().id)
        }
    }

    @Test fun fullPipTransferProtectsOverlayOriginalNonemptyAndAliasesThenCleansOnlyOwnedCancellation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir.canonicalFile, "video-overlay-transfer-${id()}").apply { check(mkdir()) }
        val a = File(root, "a.mp4").apply { writeBytes(ByteArray(128) { 1 }) }
        val b = File(root, "b.mp4").apply { writeBytes(ByteArray(128) { 2 }) }
        val stage = File(root, "stage.mp4").apply { writeBytes(ByteArray(128 * 1024) { (it % 127).toByte() }) }
        val nonempty = File(root, "nonempty.mp4").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val output = File(root, "fresh.mp4").apply { check(createNewFile()) }
        val (project, sources) = fixture(files = listOf(a, b))
        val full = plan(project, sources)
        val originals = listOf(a, b).map { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        try {
            PreparedRenderSources(root, mapOf(project.sources[0].id to a, project.sources[1].id to b), originals).use { prepared ->
                val transfer = SequenceRenderOutputTransfer(context)
                var producerRuns = 0
                for (destination in listOf(a, b, nonempty)) {
                    val before = destination.readBytes()
                    assertThrows(IllegalArgumentException::class.java) {
                        transfer.transfer(full, Uri.fromFile(destination), prepared, stage, { false }, null,
                            SequenceExportDiagnostics()) { producerRuns++; 51 }
                    }
                    assertArrayEquals(before, destination.readBytes())
                }
                assertEquals(0, producerRuns)
                var copiedPrefix = false
                assertThrows(CancellationException::class.java) {
                    transfer.transfer(full, Uri.fromFile(output), prepared, stage, {
                        if (output.length() > 0) { copiedPrefix = true; true } else false
                    }, null, SequenceExportDiagnostics()) { 51 }
                }
                assertTrue(copiedPrefix)
                assertFalse(output.exists())
                assertArrayEquals(ByteArray(128) { 1 }, a.readBytes())
                assertArrayEquals(ByteArray(128) { 2 }, b.readBytes())
                assertArrayEquals(byteArrayOf(7, 8, 9), nonempty.readBytes())
                val changedStageOutput = File(root, "stage-changed.mp4").apply { check(createNewFile()) }
                assertThrows(IllegalArgumentException::class.java) {
                    transfer.transfer(full, Uri.fromFile(changedStageOutput), prepared, stage, { false }, null,
                        SequenceExportDiagnostics(), "f".repeat(64)) { 51 }
                }
                assertFalse(changedStageOutput.exists())
            }
        } finally { check(root.deleteRecursively()) }
    }

    private fun reject(encoded: String, mutate: (JSONObject) -> Unit) {
        val json = JSONObject(encoded).also(mutate)
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(json) }
    }

    private fun plan(project: EditProject, sources: List<SequenceSourceSnapshot>): SequenceRenderPlan {
        val baselineProject = videoOverlayBaselineProject(project)
        val baseline = SequenceRenderPlan(baselineProject, 7, SequenceRenderProfile.P720P30_V1,
            sources.filter { proof -> baselineProject.videoSources.any { it.id == proof.sourceId } })
        val proof = VideoOverlayRenderProof(project, baseline, sources, null)
        return SequenceRenderPlan(project, 7, baseline.profile, sources, videoOverlayProof = proof)
    }

    private fun fixture(
        files: List<File>? = null, baseChannels: Int = 0,
    ): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val sources = (0..1).map { index ->
            ProjectSource(id(), files?.get(index)?.let { Uri.fromFile(it).toString() } ?: "content://unavailable-offline/$index",
                "$index.mp4", 4_000_000)
        }
        val project = EditProject(id(), "Complete offline PiP approval", EditSequence(id(), sources,
            listOf(SequenceClip(id(), sources[0].id, 100_000, 1_800_000, 0)),
            videoOverlay = VideoOverlay(id(), sources[1].id, 200_000, 1_400_000, 300_000, opacity = .5)), 1, 1)
        return project to sources.mapIndexed { index, source ->
            val channels = if (index == 0) baseChannels else 2
            SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128,
                files?.get(index)?.readBytes()?.let(::renderHash) ?: "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 120).map(::renderFrameTimeUs), channels, if (channels == 0) 0 else 48_000)
        }
    }
    private fun id(): String = UUID.randomUUID().toString()
}
