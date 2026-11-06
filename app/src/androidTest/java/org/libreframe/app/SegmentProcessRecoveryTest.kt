package org.libreframe.app

import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SegmentProcessRecoveryTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val ready get() = File(context.filesDir, "segment-force-stop-ready.json")
    private val journalNames = listOf("editor-session.json") + (1..6).map { "editor-session.json.v$it" }

    @Test fun prepareAndHoldForHostForceStop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("segmentRecoveryPhase") == "prepare")
        check(!ready.exists()) { "Verify the prior owned segment recovery fixture before preparing another." }
        check(!ExportJobs.get(context).isBusy)
        val journal = EditorJournal(context)
        journal.load()
        val backups = JSONObject()
        for (name in journalNames) backups.put(name, AtomicTextFile(File(context.filesDir, name)).readBytes()?.let {
            Base64.encodeToString(it, Base64.NO_WRAP)
        } ?: JSONObject.NULL)
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()
        val source = SequenceRenderFixtures.source(context, 1)
        val project = EditProject.singleSource(id(), "Actual segment process recovery", source.uri, source.displayName,
            source.durationUs, 100_000, 1_800_000, 1, 1)
        val store = ProjectStore(context)
        store.create(project)
        val speedRecovery = InstrumentationRegistry.getArguments().getString("segmentRecoveryKind") == "speed"
        val baseline = if (speedRecovery) {
            val review = store.reviewSpeed(project.id, 0, id(), project.sequence.clips.single().id, ClipSpeed.HALF)
            assertTrue(review.receiptText + review.diagnostics, review.canApply)
            store.commitSpeed(review)
        } else requireNotNull(store.readEditState(project.id))
        val split = store.reviewSplit(project.id, baseline.revision, id(), id(), 600_000)
        assertTrue(split.receiptText + split.diagnostics, split.canApply)
        val edited = store.commitSplit(split)
        val selected = store.selectClip(project.id, edited.revision, id(), project.sequence.clips.single().id)
        assertEquals(if (speedRecovery) 3L else 2L, selected.revision)
        assertEquals(edited.history, selected.history)
        assertEquals(edited.cursor, selected.cursor)
        assertEquals(edited.project, selected.project)
        val pending = PendingSegmentSplit(project.id, selected.revision, selected.selectedClipId!!, id(), id(), "-")
        val pendingSpeed = PendingSegmentSpeed(project.id, selected.revision, selected.selectedClipId,
            id(), ClipSpeed.NORMAL)
        journal.save(if (speedRecovery) EditorSession(projectId = project.id, pendingSegmentSpeed = pendingSpeed)
            else EditorSession(projectId = project.id, pendingSegmentSplit = pending))
        val projectFile = projectFile(project.id)
        val editorFile = File(context.filesDir, "editor-session.json")
        val manifest = JSONObject().put("oldPid", Process.myPid()).put("projectId", project.id)
            .put("projectRecordBase64", Base64.encodeToString(projectFile.readBytes(), Base64.NO_WRAP))
            .put("journalBase64", Base64.encodeToString(editorFile.readBytes(), Base64.NO_WRAP))
            .put("journalBackups", backups).put("previousGrants", JSONArray(previousGrants.toList()))
            .put("pendingOperationId", pending.operationId).put("pendingRightClipId", pending.rightClipId)
            .put("speedRecovery", speedRecovery).put("pendingSpeedOperationId", pendingSpeed.operationId)
            .put("applicationApkSha256", apkHash(false)).put("testApkSha256", apkHash(true))
            .put("sourceHashes", JSONObject(selected.project.sources.associate {
                it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
            }))
        AtomicTextFile(ready).write(manifest.toString(2))
        Log.i("CortoSegmentRecovery", "SEGMENT_FORCE_STOP_READY pid=${Process.myPid()}")
        val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
        fail("Host did not force-stop the owned app process within the existing recovery bound.")
    }

    @Test fun verifyFreshProcessAfterHostForceStop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("segmentRecoveryPhase") == "verify")
        val manifest = JSONObject(requireNotNull(AtomicTextFile(ready).read()) { "Missing prepared recovery manifest." })
        val ledger = JSONObject().put("status", "running").put("oldPid", manifest.getInt("oldPid"))
            .put("newPid", Process.myPid())
        try {
            assertNotEquals(manifest.getInt("oldPid"), Process.myPid())
            assertEquals(manifest.getString("applicationApkSha256"), apkHash(false))
            assertEquals(manifest.getString("testApkSha256"), apkHash(true))
            val projectFile = projectFile(manifest.getString("projectId"))
            val projectBytes = Base64.decode(manifest.getString("projectRecordBase64"), Base64.NO_WRAP)
            val journalBytes = Base64.decode(manifest.getString("journalBase64"), Base64.NO_WRAP)
            val editorFile = File(context.filesDir, "editor-session.json")
            assertArrayEquals(projectBytes, projectFile.readBytes())
            assertArrayEquals(journalBytes, editorFile.readBytes())
            val expected = ProjectEditStateJson.decode(String(projectBytes, Charsets.UTF_8))
            val store = ProjectStore(context)
            val restored = requireNotNull(store.readEditState(expected.project.id))
            assertEquals(expected, restored)
            val speedRecovery = manifest.getBoolean("speedRecovery")
            assertEquals(if (speedRecovery) 3L else 2L, restored.revision)
            assertEquals(if (speedRecovery) 2 else 1, restored.history.size)
            assertEquals(if (speedRecovery) 2 else 1, restored.cursor)
            assertEquals(restored.project.sequence.clips.first().id, restored.selectedClipId)
            assertEquals(2, restored.project.sequence.clips.size)
            val expectedSession = if (speedRecovery) {
                assertTrue(restored.project.sequence.clips.all { it.speed == ClipSpeed.HALF })
                EditorSession(projectId = restored.project.id, pendingSegmentSpeed = PendingSegmentSpeed(
                    restored.project.id, restored.revision, restored.selectedClipId!!,
                    manifest.getString("pendingSpeedOperationId"), ClipSpeed.NORMAL,
                ))
            } else EditorSession(projectId = restored.project.id, pendingSegmentSplit = PendingSegmentSplit(
                    restored.project.id, restored.revision, restored.selectedClipId!!,
                    manifest.getString("pendingOperationId"), manifest.getString("pendingRightClipId"), "-",
                ))
            val restoredSession = EditorJournal(context).load()
            assertEquals(expectedSession, restoredSession)
            if (!speedRecovery) {
                val pending = requireNotNull(restoredSession.pendingSegmentSplit)
                assertEquals("-", pending.rawProjectTimeUs)
                assertEquals(restored.revision, pending.expectedRevision)
                assertEquals(restored.selectedClipId, pending.selectedClipId)
                ledger.put("pendingOperationId", pending.operationId).put("pendingRightClipId", pending.rightClipId)
                    .put("pendingRawTime", pending.rawProjectTimeUs)
            } else {
                val pending = requireNotNull(restoredSession.pendingSegmentSpeed)
                assertEquals(restored.revision, pending.expectedRevision)
                assertEquals(restored.selectedClipId, pending.selectedClipId)
                ledger.put("pendingSpeedOperationId", pending.operationId).put("pendingSpeed", pending.speed.name)
            }
            val hashes = manifest.getJSONObject("sourceHashes")
            for (uri in hashes.keys()) assertEquals(hashes.getString(uri), SequenceRenderFixtures.hash(context, Uri.parse(uri)))
            ledger.put("status", "passed").put("revision", restored.revision)
                .put("historyEntries", restored.history.size).put("historyCursor", restored.cursor)
                .put("selectedClipId", restored.selectedClipId).put("speedRecovery", speedRecovery)
                .put("sourceHashes", hashes).put("recordSha256", MusicAcceptanceLedger.hash(projectFile))
                .put("journalSha256", MusicAcceptanceLedger.hash(editorFile))
                .put("applicationApkSha256", apkHash(false)).put("testApkSha256", apkHash(true))
                .put("sameApplicationAndTestApks", true)
            restoreJournals(manifest)
            store.delete(restored.project.id)
            val media = ProjectMedia(store, MediaAccess(context))
            val prior = manifest.getJSONArray("previousGrants")
            val previous = (0 until prior.length()).map { prior.getString(it) }.toSet()
            for (source in restored.project.sources) if (source.uri !in previous) media.releaseUnused(Uri.parse(source.uri))
            assertTrue(ready.delete())
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally {
            MusicAcceptanceLedger.write("selected-segment-force-stop-recovery", ledger)
        }
    }

    private fun restoreJournals(manifest: JSONObject) {
        val originals = manifest.getJSONObject("journalBackups")
        for (name in journalNames) {
            val file = File(context.filesDir, name)
            if (originals.get(name) == JSONObject.NULL) check(!file.exists() || file.delete())
            else AtomicTextFile(file).writeBytes(Base64.decode(originals.getString(name), Base64.NO_WRAP))
        }
    }

    private fun projectFile(projectId: String) = File(File(context.filesDir, "projects"), "$projectId.json")
    private fun apkHash(test: Boolean) = MusicAcceptanceLedger.hash(
        File((if (test) instrumentation.context else context).applicationInfo.sourceDir),
    )
    private fun id() = UUID.randomUUID().toString()
}
