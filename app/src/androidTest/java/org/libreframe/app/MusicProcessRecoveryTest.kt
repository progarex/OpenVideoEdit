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

/** Explicit host-driven phases on one APK pair, never an Activity.recreate/process-death substitute. */
@RunWith(AndroidJUnit4::class)
class MusicProcessRecoveryTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val ready get() = File(context.filesDir, "music-force-stop-ready.json")
    private val journalNames = listOf("editor-session.json", "editor-session.json.v1", "editor-session.json.v2",
        "editor-session.json.v3", "editor-session.json.v4", "editor-session.json.v5", "editor-session.json.v6")

    @Test fun prepareAndHoldForHostForceStop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("musicRecoveryPhase") == "prepare")
        check(!ready.exists()) { "A prior owned music recovery fixture remains at $ready; verify it first." }
        check(!ExportJobs.get(context).isBusy)
        val journal = EditorJournal(context)
        journal.load()
        val backups = JSONObject()
        for (name in journalNames) backups.put(name, AtomicTextFile(File(context.filesDir, name)).readBytes()?.let {
            Base64.encodeToString(it, Base64.NO_WRAP)
        } ?: JSONObject.NULL)
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()
        val video = SequenceRenderFixtures.source(context, 1, channels = 1)
        val music = MusicAudioFixtures.source(context, 2)
        val project = EditProject.singleSource(id(), "Actual music process recovery", video.uri, video.displayName,
            video.durationUs, 100_000, 1_100_000, 1, 1)
        val store = ProjectStore(context)
        store.create(project)
        val projectFile = File(File(context.filesDir, "projects"), "${project.id}.json")
        val legacy = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project)))
            .put("schemaVersion", 6).put("project", TitleProjectJson.encodeObject(project))
        val legacyBytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        AtomicTextFile(projectFile).writeBytes(legacyBytes)
        val track = MusicTrack(id(), music.id, 100_001, 900_001, 100_001, -9123, 100_001, 100_001)
        val change = AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(false, -6123)), MusicEdit.Put(music, track))
        val review = store.reviewAudio(project.id, 0, id(), change)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val saved = store.commitAudio(review)
        assertEquals(1L, saved.revision); assertEquals(1, saved.history.size)
        val noOp = store.reviewAudio(project.id, saved.revision, id(), AudioChange())
        assertFalse(noOp.canApply); assertTrue(noOp.canAudition)
        val audition = SequenceAudioAudition(context).prepare(noOp, { false }, { true })
        try {
            assertEquals(AudioAuditionPhase.READY, audition.state.value.phase)
            val pendingUri = MediaFixtures.grant("unprobed-recovery-${id()}/${Uri.parse(music.uri).lastPathSegment}")
            assertFalse(MediaAccess(context).hasReadGrant(pendingUri))
            val selection = PendingMusicSelection(
                MusicPickerContext(project.id, saved.revision, id(), MusicPickerPurpose.REPLACE, track.id),
                id(), track.id, pendingUri.toString(), MediaFixtures.flags, false, null)
            journal.save(EditorSession(projectId = project.id, pendingMusic = selection))
            assertEquals(SourceUsage.USED, store.sourceUsage(pendingUri.toString()))
            val auditionRoot = File(context.cacheDir, SequenceAudioAudition.ROOT)
            val workspaceDirectory = requireNotNull(auditionRoot.listFiles()).single { it.isDirectory }
            val workspace = RenderWorkspaceJson.decode(File(workspaceDirectory, "owner.json").readText())
            assertEquals(saved.project.sources.map { it.id }, workspace.sourceIds)
            val pcm = File(workspaceDirectory, "mixed-audio.wav")
            assertTrue(pcm.length() > 44)
            val exportRoot = File(context.cacheDir, "sequence-render-v1").apply { check(isDirectory || mkdirs()) }
            val sentinel = File(exportRoot, "music-recovery-sentinel-${id()}.txt").apply {
                writeText("This separate export-root sentinel must survive checked audition reconciliation.")
            }
            val editorFile = File(context.filesDir, "editor-session.json")
            val manifest = JSONObject().put("oldPid", Process.myPid()).put("readyElapsedRealtimeMs", SystemClock.elapsedRealtime())
                .put("projectId", project.id).put("projectRecordBase64", Base64.encodeToString(projectFile.readBytes(), Base64.NO_WRAP))
                .put("projectRecordSha256", MusicAcceptanceLedger.hash(projectFile))
                .put("legacySixBase64", Base64.encodeToString(legacyBytes, Base64.NO_WRAP))
                .put("journalBase64", Base64.encodeToString(editorFile.readBytes(), Base64.NO_WRAP))
                .put("journalSha256", MusicAcceptanceLedger.hash(editorFile))
                .put("journalBackups", backups).put("previousGrants", JSONArray(previousGrants.toList()))
                .put("pendingUri", pendingUri.toString()).put("pendingFlags", MediaFixtures.flags)
                .put("pendingHadReadGrant", false).put("pendingSourceIsNull", true)
                .put("sourceHashes", JSONObject(saved.project.sources.associate {
                    it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
                }))
                .put("workspaceId", workspace.jobId).put("pcmSha256", MusicAcceptanceLedger.hash(pcm))
                .put("pcmBytes", pcm.length()).put("exportSentinel", sentinel.name)
                .put("exportSentinelSha256", MusicAcceptanceLedger.hash(sentinel))
                .put("applicationApkSha256", MusicAcceptanceLedger.hash(File(context.applicationInfo.sourceDir)))
                .put("testApkSha256", MusicAcceptanceLedger.hash(File(instrumentation.context.applicationInfo.sourceDir)))
            AtomicTextFile(ready).write(manifest.toString(2))
            Log.i("CortoMusicRecovery", "MUSIC_FORCE_STOP_READY pid=${Process.myPid()} manifest=${ready.absolutePath}")
            val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
            while (SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            fail("Host did not force-stop the owned app process within the existing 120-second qualification bound.")
        } finally {
            // A real force-stop cannot execute this cleanup. Ordinary completion/failure must.
            audition.close()
        }
    }

    @Test fun verifyFreshProcessAfterHostForceStop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("musicRecoveryPhase") == "verify")
        val manifest = JSONObject(requireNotNull(AtomicTextFile(ready).read()) { "Missing host-prepared recovery manifest." })
        val ledger = JSONObject().put("status", "running").put("oldPid", manifest.getInt("oldPid")).put("newPid", Process.myPid())
        try {
            assertNotEquals("This must be a new app process, not recreation.", manifest.getInt("oldPid"), Process.myPid())
            assertEquals(manifest.getString("applicationApkSha256"), MusicAcceptanceLedger.hash(File(context.applicationInfo.sourceDir)))
            assertEquals(manifest.getString("testApkSha256"), MusicAcceptanceLedger.hash(File(instrumentation.context.applicationInfo.sourceDir)))
            val projectFile = File(File(context.filesDir, "projects"), "${manifest.getString("projectId")}.json")
            val expectedBytes = Base64.decode(manifest.getString("projectRecordBase64"), Base64.NO_WRAP)
            assertArrayEquals(expectedBytes, projectFile.readBytes())
            assertEquals(ProjectEditStateJson.VERSION, JSONObject(projectFile.readText()).getInt("schemaVersion"))
            val expectedState = ProjectEditStateJson.decode(String(expectedBytes, Charsets.UTF_8))
            val state = requireNotNull(ProjectStore(context).readEditState(expectedState.project.id))
            assertEquals(expectedState, state); assertEquals(1L, state.revision); assertEquals(1, state.history.size)
            assertEquals(-6123, state.project.sequence.clips.single().audio.gainMilliDb)
            assertEquals(-9123, state.project.sequence.musicTrack!!.gainMilliDb)
            assertArrayEquals(Base64.decode(manifest.getString("legacySixBase64"), Base64.NO_WRAP),
                File(projectFile.parentFile, "${projectFile.name}.v6").readBytes())
            val editorFile = File(context.filesDir, "editor-session.json")
            assertArrayEquals(Base64.decode(manifest.getString("journalBase64"), Base64.NO_WRAP), editorFile.readBytes())
            assertEquals(7, JSONObject(editorFile.readText()).getInt("schemaVersion"))
            val pending = requireNotNull(EditorJournal(context).load().pendingMusic)
            assertEquals(manifest.getString("pendingUri"), pending.uri)
            assertEquals(manifest.getInt("pendingFlags"), pending.offeredFlags)
            assertFalse(pending.hadReadGrant); assertNull(pending.source)
            assertEquals(state.revision, pending.context.expectedRevision)
            assertEquals(state.project.sequence.musicTrack!!.id, pending.trackId)
            assertEquals(SourceUsage.USED, ProjectStore(context).sourceUsage(pending.uri))
            val hashes = manifest.getJSONObject("sourceHashes")
            val observedHashes = JSONObject()
            for (uri in hashes.keys()) {
                val hash = SequenceRenderFixtures.hash(context, Uri.parse(uri))
                assertEquals(hashes.getString(uri), hash)
                observedHashes.put(uri, hash)
            }
            val workspace = File(File(context.cacheDir, SequenceAudioAudition.ROOT), manifest.getString("workspaceId"))
            assertTrue("Owned PCM must really have survived the stopped process.", workspace.isDirectory)
            assertEquals(state.project.sources.map { it.id },
                RenderWorkspaceJson.decode(File(workspace, "owner.json").readText()).sourceIds)
            assertEquals(manifest.getString("pcmSha256"), MusicAcceptanceLedger.hash(File(workspace, "mixed-audio.wav")))
            assertFalse(SequenceRenderSession.isPinned(workspace.name))
            SequenceRenderSession.acquire().use { /* No engine/audio owner is automatically resumed. */ }
            val sentinel = File(File(context.cacheDir, "sequence-render-v1"), manifest.getString("exportSentinel"))
            assertEquals(manifest.getString("exportSentinelSha256"), MusicAcceptanceLedger.hash(sentinel))
            SequenceAudioAudition.reconcileOrphans(context)
            assertFalse(workspace.exists())
            assertEquals(manifest.getString("exportSentinelSha256"), MusicAcceptanceLedger.hash(sentinel))
            ledger.put("recordSha256", MusicAcceptanceLedger.hash(projectFile)).put("journalSha256", MusicAcceptanceLedger.hash(editorFile))
                .put("revision", state.revision).put("historyEntries", state.history.size)
                .put("sourceHashes", observedHashes).put("pendingUri", pending.uri).put("pendingSourceIsNull", true)
                .put("pendingFlags", pending.offeredFlags).put("pendingHadReadGrant", pending.hadReadGrant)
                .put("ownedPcmSurvivedProcess", true).put("checkedOrphanCleanupVerified", true)
                .put("exportSentinelPreserved", true).put("sameApplicationAndTestApks", true).put("status", "passed")
            restoreJournals(manifest)
            ProjectStore(context).delete(state.project.id)
            val media = ProjectMedia(ProjectStore(context), MediaAccess(context))
            val prior = manifest.getJSONArray("previousGrants")
            val previous = (0 until prior.length()).map { prior.getString(it) }.toSet()
            for (source in state.project.sources) if (source.uri !in previous) media.releaseUnused(Uri.parse(source.uri))
            assertTrue(sentinel.delete())
            assertTrue(ready.delete())
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("actual-force-stop-recovery", ledger) }
    }

    private fun restoreJournals(manifest: JSONObject) {
        val originals = manifest.getJSONObject("journalBackups")
        for (name in journalNames) {
            val file = File(context.filesDir, name)
            if (originals.get(name) == JSONObject.NULL) {
                check(!file.exists() || file.delete())
            } else AtomicTextFile(file).writeBytes(Base64.decode(originals.getString(name), Base64.NO_WRAP))
        }
    }
    private fun id(): String = UUID.randomUUID().toString()
}
