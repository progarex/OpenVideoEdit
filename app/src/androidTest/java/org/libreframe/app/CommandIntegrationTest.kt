package org.libreframe.app

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CommandIntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var app: Application
    private lateinit var store: ProjectStore

    @Before
    fun setUp() {
        root = File(context.cacheDir, "command-integration-${id()}").apply { check(mkdirs()) }
        app = object : Application() {
            override fun getFilesDir(): File = root
            override fun getContentResolver(): ContentResolver = context.contentResolver
        }
        store = ProjectStore(app)
    }

    @After
    fun tearDown() {
        context.contentResolver.persistedUriPermissions
            .filter { it.uri.authority == "org.libreframe.app.test.media" }
            .forEach { MediaAccess(context).releaseRead(it.uri) }
        root.deleteRecursively()
    }

    @Test
    fun approvalRevisionRoundTripsAndOldApprovalDefaultsToZero() {
        val project = EditProject.create("Draft", "content://fixture/source", "clip.mp4", 10_000_123)
        val approval = ExportApproval(project, 0, project.sourceDurationUs, "fixture", true, 7)
        assertEquals(approval, ExportApprovalJson.decode(ExportApprovalJson.encode(approval)))
        val legacy = ExportApprovalJson.encode(approval).apply { remove("projectRevision") }
        assertEquals(approval.copy(projectRevision = 0), ExportApprovalJson.decode(legacy))
        expectFailure("integer") {
            ExportApprovalJson.decode(ExportApprovalJson.encode(approval).put("projectRevision", 1.5))
        }
        expectFailure("revision") { approval.copy(projectRevision = -1) }
    }

    @Test
    fun undoCannotReviveAnAlreadyConfirmedExportApproval() {
        val owner = EditorViewModel(app)
        val project = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        val approval = owner.prepareExport(project)
        owner.confirmExport(approval)
        val confirmed = requireNotNull(owner.session.exportApproval)
        val initial = requireNotNull(store.readEditState(project.id))
        val split = store.commit(
            project.id, initial.revision, id(),
            EditAction.SplitClip(project.sequence.clips.single().id, project.outputDurationUs / 2, id()),
        )
        val restored = store.commit(project.id, split.revision, id(), EditAction.Undo)
        assertEquals(project, restored.project)
        assertEquals(initial.revision + 2, restored.revision)
        expectFailure("revision changed") { owner.requireCurrentApproval(confirmed) }
        expectFailure("revision changed") { owner.confirmExport(confirmed) }
        owner.setForeground(true)
        expectFailure("revision changed") {
            owner.startExport(project, Uri.parse("content://fixture/untouched-output"))
        }
        assertNull(ExportJobStore(app).load().record)
        assertEquals(restored, store.readEditState(project.id))
    }

    @Test
    fun relinkUndoRedoRetainsHistoryGrantsAndOriginalHashes() {
        val owner = EditorViewModel(app)
        val oldUri = MediaFixtures.grant("long.mp4")
        val project = owner.importSource(oldUri, MediaFixtures.flags)
        val before = requireNotNull(store.readEditState(project.id))
        val oldHash = hash(oldUri)
        val newUri = MediaFixtures.grant("short.mp4")
        owner.prepareRelink(project.id, newUri, MediaFixtures.flags)
        val pending = owner.refreshRelink()
        val newHash = hash(newUri)
        val (updated, cleanup) = owner.confirmRelink(project, pending, before.revision)
        assertEquals(GrantCleanup.SHARED, cleanup)
        assertTrue(owner.media.access.hasReadGrant(oldUri))
        assertTrue(owner.media.access.hasReadGrant(newUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(oldUri.toString()))
        val accepted = requireNotNull(store.readEditState(project.id))
        assertEquals(1, accepted.history.size)
        val undone = store.commit(project.id, accepted.revision, id(), EditAction.Undo)
        assertEquals(project, undone.project)
        assertEquals(SourceUsage.USED, store.sourceUsage(newUri.toString()))
        val redone = store.commit(project.id, undone.revision, id(), EditAction.Redo)
        assertEquals(updated, redone.project)
        assertEquals(oldHash, hash(oldUri))
        assertEquals(newHash, hash(newUri))
        owner.deleteProject(project.id)
        assertFalse(owner.media.access.hasReadGrant(oldUri))
        assertFalse(owner.media.access.hasReadGrant(newUri))
        owner.media.access.acquireRead(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        owner.media.access.acquireRead(MediaFixtures.grant("short.mp4"), MediaFixtures.flags)
        assertEquals(oldHash, hash(oldUri))
        assertEquals(newHash, hash(newUri))
    }

    @Test
    fun relinkReviewCannotCommitAcrossAnUndoAbaRevision() {
        val owner = EditorViewModel(app)
        val project = owner.importSource(MediaFixtures.grant("long.mp4"), MediaFixtures.flags)
        owner.prepareRelink(project.id, MediaFixtures.grant("short.mp4"), MediaFixtures.flags)
        val reviewed = owner.refreshRelink()
        val expected = requireNotNull(store.readEditState(project.id))
        val edited = store.commit(
            project.id, expected.revision, id(),
            EditAction.ReplaceProject(project.withTrim(123, 1_000_456), EditKind.TRIM),
        )
        val restored = store.commit(project.id, edited.revision, id(), EditAction.Undo)
        assertEquals(project, restored.project)
        expectFailure("revision") { owner.confirmRelink(project, reviewed, expected.revision) }
        assertEquals(restored, store.readEditState(project.id))
        assertEquals(reviewed, owner.session.relink)
        owner.cancelRelink()
    }

    @Test
    fun staleTrimInputAndItsRevisionSurviveRecreationWithoutOverwritingUndo() {
        val realStore = ProjectStore(context)
        val project = EditProject.create("Command input test", "content://missing/command-fixture", "clip.mp4", 10_000_123)
        val journalFile = File(context.filesDir, "editor-session.json")
        val originalJournal = AtomicTextFile(journalFile).readBytes()
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            val initial = realStore.create(project)
            EditorJournal(context).save(EditorSession(projectId = project.id))
            val screen = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
            val projectFile = File(context.filesDir, "projects").resolve("${project.id}.json")
            withDeniedWrite(projectFile) {
                screen.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.trim_start).setText("1000")
                    assertTrue(activity.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
                    assertEquals(initial, realStore.readEditState(project.id))
                }
            }
            screen.onActivity { activity ->
                activity.findViewById<EditText>(R.id.trim_start).setText("1000")
                assertEquals("Saved on this device.", activity.findViewById<TextView>(R.id.draft_status).text.toString())
            }
            val accepted = requireNotNull(realStore.readEditState(project.id))
            assertEquals(1, accepted.history.size)
            assertEquals(initial.revision + 1, accepted.revision)
            screen.onActivity { activity ->
                activity.findViewById<EditText>(R.id.trim_start).setText("1000")
                assertEquals(accepted, realStore.readEditState(project.id))
            }
            val edited = realStore.commit(
                project.id, accepted.revision, id(),
                EditAction.ReplaceProject(accepted.project.withTrim(123, 9_000_456), EditKind.TRIM),
            )
            val restored = realStore.commit(project.id, edited.revision, id(), EditAction.Undo)
            screen.onActivity { activity ->
                activity.findViewById<EditText>(R.id.trim_start).setText("2000")
                assertTrue(activity.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
                assertEquals(restored, realStore.readEditState(project.id))
            }
            screen.recreate()
            screen.onActivity { activity ->
                assertEquals("2000", activity.findViewById<EditText>(R.id.trim_start).text.toString())
                assertTrue(activity.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
                assertEquals(restored, realStore.readEditState(project.id))
            }
        } finally {
            scenario?.close()
            if (realStore.get(project.id) != null) realStore.delete(project.id)
            if (originalJournal == null) {
                if (journalFile.exists()) check(journalFile.delete())
            } else {
                AtomicTextFile(journalFile).writeBytes(originalJournal)
            }
        }
    }

    private fun hash(uri: Uri): String {
        val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun expectFailure(message: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            assertTrue(error.toString(), error.message.orEmpty().contains(message, ignoreCase = true))
            return
        }
        fail("Expected an explicit failure containing $message")
    }

    private fun id(): String = UUID.randomUUID().toString()
}
