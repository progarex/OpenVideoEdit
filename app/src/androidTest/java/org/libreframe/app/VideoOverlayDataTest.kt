package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.content.Intent
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VideoOverlayDataTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "video-overlay-data-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture media deliberately unavailable.")
        }
        store = ProjectStore(context)
    }

    @After fun cleanup() { assertTrue(root.deleteRecursively()) }

    @Test fun recordNineteenContentElevenRetainCompleteGraphHistoryReceiptsAndSidecarApproval() {
        val original = store.create(project())
        val change = change()
        val added = store.commit(original.project.id, 0, "add", EditAction.SetVideoOverlay(change))
        val json = JSONObject(ProjectEditStateJson.encode(added))
        assertEquals(21L, json.longValue("schemaVersion"))
        assertEquals(13L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(12L, json.getJSONObject("project").getJSONObject("project").longValue("schemaVersion"))
        assertEquals("VIDEO_OVERLAY", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        assertEquals("SET_VIDEO_OVERLAY", json.getJSONObject("lastOperation").getJSONObject("action").stringValue("type"))
        assertEquals(added, ProjectEditStateJson.decode(json.toString()))
        assertEquals(added, ProjectStore(context).readEditState(original.project.id))
        assertEquals(3, added.project.sources.size)
        assertEquals(3, added.project.sequence.graphicOverlays.size)
        assertEquals(original.project.sequence.clips, added.project.sequence.clips)
        assertEquals(original.project.sequence.musicTrack, added.project.sequence.musicTrack)
        assertEquals(original.project.sequence.captionTrack, added.project.sequence.captionTrack)
        assertEquals(original.project.sequence.staticTitle, added.project.sequence.staticTitle)
        assertEquals(original.selectedClipId, added.selectedClipId)
        val approval = SubtitleApproval(added.project, added.revision, SubtitleFormat.SRT, true)
        assertEquals(11L, SubtitleApprovalJson.encodeObject(approval).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(approval, SubtitleApprovalJson.decode(SubtitleApprovalJson.encode(approval)))
        val removed = store.commit(original.project.id, 1, "remove", EditAction.SetVideoOverlay(VideoOverlayChange(null)))
        assertEquals(original.project, removed.project)
        assertEquals(added.project, store.commit(original.project.id, 2, "undo", EditAction.Undo).project)
        assertEquals(original.project, store.commit(original.project.id, 3, "redo", EditAction.Redo).project)
        assertEquals(SourceUsage.USED, store.sourceUsage(change.source!!.uri))
    }

    @Test fun exactRecordEighteenContentTenMigrationAndFailedSaveKeepAcceptedBytes() {
        val original = project()
        val legacy = JSONObject(ProjectEditStateJson.encode(ProjectEditState(original)))
            .put("schemaVersion", 18).put("project", TransitionProjectJson.encodeObject(original))
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file(original.id).writeBytes(bytes)
        assertEquals(original, store.readEditState(original.id)!!.project)
        assertNull(store.readEditState(original.id)!!.project.sequence.videoOverlay)
        assertArrayEquals(bytes, file(original.id).readBytes())
        val proposed = change()
        val unavailable = store.reviewVideoOverlay(original.id, 0, "add", proposed)
        assertFalse(unavailable.canApply)
        assertNotNull(unavailable.candidate)
        assertTrue(unavailable.diagnostics.single().startsWith("VIDEO_OVERLAY_RENDER_UNAVAILABLE:"))
        assertArrayEquals(bytes, file(original.id).readBytes())
        deniedWrite(file(original.id)) {
            assertThrows(Exception::class.java) {
                store.commit(original.id, 0, "add", EditAction.SetVideoOverlay(proposed))
            }
        }
        assertArrayEquals(bytes, file(original.id).readBytes())
        assertNull(store.readEditState(original.id)!!.project.sequence.videoOverlay)
        val saved = store.commit(original.id, 0, "add", EditAction.SetVideoOverlay(proposed))
        assertArrayEquals(bytes, File(file(original.id).parentFile, "${original.id}.json.v18").readBytes())
        assertEquals(saved, ProjectStore(context).readEditState(original.id))
        assertEquals(SourceUsage.USED, store.sourceUsage(proposed.source!!.uri))
    }

    @Test fun frozenCodecsUnknownCorruptAndForgedDataFailClosedWithoutOverwriting() {
        val original = project()
        val current = original.withVideoOverlay(change())
        listOf<(EditProject) -> JSONObject>(
            ProjectJson::encodeObject, VisualProjectJson::encodeObject, TitleProjectJson::encodeObject,
            AudioProjectJson::encodeObject, RetimeProjectJson::encodeObject, GraphicProjectJson::encodeObject,
            CaptionProjectJson::encodeObject, TransitionProjectJson::encodeObject,
        ).forEach { encoder -> assertThrows(IllegalArgumentException::class.java) { encoder(current) } }
        val state = EditCommands.apply(ProjectEditState(original), 0, "add", EditAction.SetVideoOverlay(change()))
        val valid = ProjectEditStateJson.encode(state)
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", 22) },
            { it.put("schemaVersion", 18) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("future", true) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("visible", "false") },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("sourceStartUs", .5) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("centerX", 0) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("videoOverlay", JSONObject.NULL) },
        )
        val broken = mutations.map { mutate -> JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8) } +
            listOf("{broken".toByteArray(Charsets.UTF_8))
        broken.forEach { bytes ->
            file(original.id).writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(original.id) }
            assertThrows(Exception::class.java) { store.commit(original.id, 1, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(bytes, file(original.id).readBytes())
        }
    }

    @Test fun receiptFirstReconciliationDoesNotAccessMediaOrRemovedNodeAndStaleReviewKeepsBytes() {
        val initial = store.create(project())
        val proposal = change()
        val added = store.commit(initial.project.id, 0, "add", EditAction.SetVideoOverlay(proposal))
        val accepted = store.reviewVideoOverlay(initial.project.id, 0, "add", proposal) {
            throw AssertionError("Accepted operation retried media.")
        }
        assertTrue(accepted.alreadyAccepted)
        assertEquals(added, store.commitVideoOverlay(accepted))
        val removed = store.commit(initial.project.id, 1, "remove", EditAction.SetVideoOverlay(VideoOverlayChange(null)))
        val bytes = file(initial.project.id).readBytes()
        val retry = store.reviewVideoOverlay(initial.project.id, 1, "remove", VideoOverlayChange(null)) {
            throw AssertionError("Removal receipt retried media or the removed node.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(removed, store.commitVideoOverlay(retry))
        assertThrows(IllegalStateException::class.java) {
            store.reviewVideoOverlay(initial.project.id, 1, "stale", proposal)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewVideoOverlay(initial.project.id, 1, "remove", proposal)
        }
        val noChange = store.reviewVideoOverlay(initial.project.id, 2, "noop", VideoOverlayChange(null))
        assertFalse(noChange.canApply)
        assertThrows(IllegalArgumentException::class.java) { store.commitVideoOverlay(noChange) }
        assertArrayEquals(bytes, file(initial.project.id).readBytes())
        assertEquals(SourceUsage.USED, store.sourceUsage(proposal.source!!.uri))
    }

    @Test fun journalElevenPreservesExactV10AndRequestBoundUriBeforeMetadataAndGrantOwnership() {
        val initial = store.create(project())
        val journal = EditorJournal(context)
        journal.save(EditorSession(projectId = initial.project.id))
        val journalFile = File(root, "editor-session.json")
        val legacy = JSONObject(journalFile.readText()).put("schemaVersion", 10)
        listOf("videoOverlayPicker", "pendingVideoOverlaySelection", "pendingVideoOverlayEdit").forEach { legacy.remove(it) }
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        journalFile.writeBytes(bytes)
        val source = source("selected")
        val request = VideoOverlayPickerContext(initial.project.id, 0, id(), id(), id(), source.id,
            initial.selectedClipId!!, 0, 0, 0)
        val picker = EditorSession(initial.project.id, Picker.VIDEO_OVERLAY, initial.project.id, videoOverlayPicker = request)
        journal.save(picker)
        assertEquals(12L, JSONObject(journalFile.readText()).longValue("schemaVersion"))
        assertArrayEquals(bytes, File(root, "editor-session.json.v10").readBytes())
        assertEquals(picker, journal.load())
        val pending = PendingVideoOverlaySelection(request, source.uri, FLAGS, false)
        val received = EditorSession(projectId = initial.project.id, pendingVideoOverlaySelection = pending)
        journal.save(received)
        assertEquals(received, EditorJournal(context).load())
        assertNull(journal.load().pendingVideoOverlaySelection!!.source)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        val probed = pending.copy(context = request.copy(sourceEndUs = 1_000_000), source = source)
        val proposal = PendingVideoOverlayEdit(initial.project.id, 0, request.operationId,
            VideoOverlayChange(probed.context.overlay(), source))
        val retained = received.copy(pendingVideoOverlaySelection = probed, pendingVideoOverlayEdit = proposal)
        journal.save(retained)
        assertTrue(journal.load().hasVideoOverlayWork)
        assertEquals(retained, journal.load())
        val retainedBytes = journalFile.readBytes()
        deniedWrite(journalFile) {
            assertThrows(Exception::class.java) { journal.save(EditorSession(projectId = initial.project.id)) }
        }
        assertArrayEquals(retainedBytes, journalFile.readBytes())
        assertEquals(retained, journal.load())
        assertFalse(journal.load().pendingVideoOverlaySelection!!.hadReadGrant)
        journal.save(retained.copy(pendingVideoOverlaySelection = probed.copy(hadReadGrant = true)))
        assertTrue(journal.load().pendingVideoOverlaySelection!!.hadReadGrant)
        assertThrows(IllegalArgumentException::class.java) {
            retained.copy(pendingVideoOverlayEdit = proposal.copy(operationId = id()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            retained.copy(projectId = id())
        }
        journal.save(EditorSession(projectId = initial.project.id, pendingVideoOverlayEdit = proposal))
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        journal.save(EditorSession(projectId = initial.project.id))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(source.uri))
        assertArrayEquals(bytes, File(root, "editor-session.json.v10").readBytes())
    }

    @Test fun unknownAndCorruptJournalRemainExactAndKeepSourceAccountingUncertain() {
        val journal = EditorJournal(context)
        val file = File(root, "editor-session.json")
        for (text in listOf("{broken", """{"schemaVersion":13}""")) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(SourceUsage.UNCERTAIN, store.sourceUsage("content://pip/unowned"))
        }
    }

    private fun project(): EditProject {
        val base = source("base")
        val music = source("music")
        val graphics = (0..2).map { GraphicAsset(id(), "content://pip/png$it", "$it.png", 4, 4, 100, "a".repeat(64)) }
        return EditProject(id(), "Durable PiP graph", EditSequence(id(), listOf(base, music),
            listOf(SequenceClip(id(), base.id, 100_000, 2_000_000, 0, audio = ClipAudio(gainMilliDb = -1000))),
            CanvasVisual(), StaticTitle(id(), "Title", 0, 100_000), MusicTrack(id(), music.id, 0, 300_000, 0),
            graphics, graphics.map { GraphicOverlay(id(), it.id, 0, 100_000) },
            CaptionTrack(id(), listOf(CaptionCue(id(), "مرحبا 👋", 100_000, 200_000)))), 7, 11)
    }
    private fun source(name: String) = ProjectSource(id(), "content://pip/$name", "$name.mp4", 2_000_000)
    private fun change(): VideoOverlayChange {
        val source = source("overlay")
        return VideoOverlayChange(VideoOverlay(id(), source.id, 200_000, 1_200_000, 400_000), source)
    }
    private fun file(projectId: String) = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "$projectId.json")
    private fun deniedWrite(file: File, action: () -> Unit) {
        val directory = file.parentFile!!
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file.path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file.path, 0x100)
            action()
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file.exists()) Os.chmod(file.path, fileMode)
        }
    }
    private fun id() = UUID.randomUUID().toString()
    companion object {
        private val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
