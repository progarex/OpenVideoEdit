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
class TransitionRenderCoreTest {
    @Test fun metadataRoundTripIsOfflineStrictAndDoesNotUpgradeLegacyApprovalBytes() {
        val (project, sources) = fixture()
        val baseline = SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, sources)
        val legacy = RenderApproval(baseline, true)
        val oldBytes = RenderApprovalJson.encode(legacy)
        assertEquals(1, JSONObject(oldBytes).getInt("schemaVersion"))
        assertEquals(oldBytes, RenderApprovalJson.encode(RenderApprovalJson.decode(oldBytes)))
        val full = transitionProject(project, TransitionChange(
            CrossDissolveTransition(id(), project.sequence.clips[0].id, project.sequence.clips[1].id)))
        val proof = TransitionRenderProof(full, baseline, null)
        val plan = SequenceRenderPlan(full, 7, baseline.profile, sources, transitionProof = proof)
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        val decoded = RenderApprovalJson.decode(encoded)
        assertEquals(8, JSONObject(encoded).getInt("schemaVersion"))
        assertEquals(10, JSONObject(encoded).getJSONObject("project").getInt("schemaVersion"))
        assertEquals(full, decoded.project)
        assertEquals(plan, decoded.plan)
        assertEquals(encoded, RenderApprovalJson.encode(decoded))
        assertEquals(18, decoded.plan.transitionProof!!.mapping.seamFrame)
        assertTrue(decoded.plan.transitionProof!!.frameDescription(18).startsWith("Mixed"))
        for (field in listOf("fingerprint", "baselineFingerprint", "mappingFingerprint", "nativeFingerprint", "fullContentSha256")) {
            val tampered = JSONObject(encoded)
            tampered.getJSONObject("transitionProof").put(field, "f".repeat(64))
            assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(tampered) }
        }
        val version = JSONObject(encoded)
        version.getJSONObject("transitionProof").put("profile", "unknown-future-engine")
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(version) }
        assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(InstrumentationRegistry.getInstrumentation().targetContext)
                .execute(decoded, Uri.parse("content://offline/never-opened"),
                    renderWorkspace(id(), full)) { false }
        }
    }

    @Test fun sharedTransferPreservesOriginalAndNonemptyFilesAndDeletesOnlyOwnedCancelledOutput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir.canonicalFile, "transition-transfer-${id()}").apply { check(mkdir()) }
        val a = File(root, "a.mp4").apply { writeBytes(ByteArray(128) { 1 }) }
        val b = File(root, "b.mp4").apply { writeBytes(ByteArray(128) { 2 }) }
        val stage = File(root, "stage.mp4").apply { writeBytes(ByteArray(128 * 1024) { (it % 127).toByte() }) }
        val existing = File(root, "existing.mp4").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val output = File(root, "fresh.mp4").apply { check(createNewFile()) }
        val (project, snapshots) = fixture(listOf(a, b))
        val plan = SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, snapshots)
        val originals = listOf(a, b).map { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        try {
            PreparedRenderSources(root, mapOf(project.sources[0].id to a, project.sources[1].id to b), originals).use { prepared ->
                val transfer = SequenceRenderOutputTransfer(context)
                var producerRuns = 0
                for (destination in listOf(a, b, existing)) {
                    val before = destination.readBytes()
                    assertThrows(IllegalArgumentException::class.java) {
                        transfer.transfer(plan, Uri.fromFile(destination), prepared, stage, { false }, null,
                            SequenceExportDiagnostics()) { producerRuns++; 51 }
                    }
                    assertArrayEquals(before, destination.readBytes())
                }
                assertEquals(0, producerRuns)
                var sawOwnedPrefix = false
                assertThrows(CancellationException::class.java) {
                    transfer.transfer(plan, Uri.fromFile(output), prepared, stage, {
                        if (output.length() > 0) { sawOwnedPrefix = true; true } else false
                    }, null, SequenceExportDiagnostics()) { 51 }
                }
                assertTrue(sawOwnedPrefix)
                assertFalse(output.exists())
                assertArrayEquals(ByteArray(128) { 1 }, a.readBytes())
                assertArrayEquals(ByteArray(128) { 2 }, b.readBytes())
                assertArrayEquals(byteArrayOf(7, 8, 9), existing.readBytes())
            }
        } finally { check(root.deleteRecursively()) }
    }

    private fun fixture(files: List<File>? = null): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val sources = (0..1).map { index ->
            ProjectSource(id(), files?.get(index)?.let { Uri.fromFile(it).toString() } ?: "content://unavailable-offline/$index",
                "$index.mp4", 4_000_000)
        }
        val project = EditProject(id(), "Offline transition metadata", EditSequence(id(), sources, listOf(
            SequenceClip(id(), sources[0].id, 100_000, 700_000, 0),
            SequenceClip(id(), sources[1].id, 200_000, 900_000, 600_000),
            SequenceClip(id(), sources[0].id, 1_100_000, 1_500_000, 1_300_000),
        )), 1, 1)
        return project to sources.mapIndexed { index, source ->
            SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128,
                files?.get(index)?.readBytes()?.let(::renderHash) ?: "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 120).map(::renderFrameTimeUs), 0, 0)
        }
    }
    private fun id(): String = UUID.randomUUID().toString()
}
