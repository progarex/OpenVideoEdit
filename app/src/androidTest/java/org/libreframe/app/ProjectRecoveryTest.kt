package org.libreframe.app

import android.app.Application
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ProjectRecoveryTest {
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "recovery-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = root
        }
        store = ProjectStore(isolated)
        project = EditProject.create("Draft", "content://fixture/source", "clip.mp4", 10_000_123)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun concurrentAtomicReadersNeverDiscardAnotherInstancesWrite() {
        val file = File(root, "concurrent-metadata.bin")
        val size = 64 * 1024
        AtomicTextFile(file).writeBytes(ByteArray(size))
        val workers = Executors.newFixedThreadPool(3)
        val start = CountDownLatch(1)
        try {
            val writer = workers.submit {
                start.await()
                repeat(32) { generation ->
                    AtomicTextFile(file).writeBytes(ByteArray(size) { (generation + 1).toByte() })
                }
            }
            val readers = List(2) {
                workers.submit {
                    start.await()
                    repeat(64) {
                        val bytes = requireNotNull(AtomicTextFile(file).readBytes())
                        assertEquals(size, bytes.size)
                        assertTrue("A reader observed torn metadata.", bytes.all { it == bytes[0] })
                    }
                }
            }
            start.countDown()
            (listOf(writer) + readers).forEach { it.get(60, TimeUnit.SECONDS) }
            assertArrayEquals(ByteArray(size) { 32 }, AtomicTextFile(file).readBytes())
        } finally {
            workers.shutdownNow()
            assertTrue("Metadata workers did not stop.", workers.awaitTermination(60, TimeUnit.SECONDS))
        }
    }

    @Test
    fun testRoundTripKeepsMicrosecondsAndSource() {
        store.save(project.withTrim(123, 9_000_456))
        val reopened = ProjectStore(isolated).get(project.id)!!
        assertEquals(123L, reopened.trimStartUs)
        assertEquals(9_000_456L, reopened.trimEndUs)
        assertEquals(project.sourceUri, reopened.sourceUri)
    }

    @Test
    fun testVersionOneMigrationPreservesOriginalBeforeFirstSave() {
        val json = JSONObject(ProjectJson.encode(project)).put("schemaVersion", 1).apply { remove("timeBase") }.toString()
        val file = projectFile()
        file.parentFile!!.mkdirs()
        file.writeText(json)
        assertEquals(project, store.get(project.id))
        assertEquals(json, file.readText())
        store.save(project.withTrim(1_000, 9_000))
        assertEquals(2L, JSONObject(file.readText()).longValue("schemaVersion"))
        assertEquals(json, File(file.parentFile, "${file.name}.v1").readText())
        store.save(project.withTrim(2_000, 9_000))
        assertEquals(json, File(file.parentFile, "${file.name}.v1").readText())
    }

    @Test
    fun testFutureAndCorruptProjectsAreVisibleAndCannotBeOverwritten() {
        for (original in listOf(
            JSONObject(ProjectJson.encode(project)).put("schemaVersion", 999).toString(),
            "{broken",
            JSONObject(ProjectJson.encode(project)).put("trimStartUs", 1.5).toString(),
            JSONObject(ProjectJson.encode(project)).put("timeBase", "milliseconds").toString(),
            JSONObject(ProjectJson.encode(project)).apply { remove("schemaVersion") }.toString(),
        )) {
            val file = projectFile()
            file.parentFile!!.mkdirs()
            file.writeText(original)
            val listing = store.list()
            assertTrue(listing.projects.isEmpty())
            assertEquals(1, listing.failures.size)
            assertEquals(original, store.original(file.name).toString(Charsets.UTF_8))
            expectFailure { store.save(project) }
            assertEquals(original, file.readText())
        }
    }

    @Test
    fun testInterruptedAtomicWriteRestoresLastAcknowledgedProject() {
        store.save(project)
        val file = projectFile()
        check(file.renameTo(File(file.parentFile, "${file.name}.bak")))
        file.writeText("{interrupted replacement")
        assertEquals(project, store.list().projects.single())
        assertEquals(project, ProjectStore(isolated).get(project.id))
    }

    @Test
    fun testBackupWithoutBaseStillAppearsInListing() {
        store.save(project)
        val file = projectFile()
        check(file.renameTo(File(file.parentFile, "${file.name}.bak")))
        assertEquals(project, store.list().projects.single())
    }

    @Test
    fun testFailedWriteKeepsPreviouslySavedDraft() {
        store.save(project)
        val file = projectFile()
        withDeniedWrite(file) {
            expectFailure { store.save(project.withTrim(1_000, 9_000)) }
        }
        assertEquals(project, ProjectStore(isolated).get(project.id))
    }

    @Test
    fun testIdentityMismatchAndTraversalAreRejected() {
        val file = projectFile()
        file.parentFile!!.mkdirs()
        file.writeText(ProjectJson.encode(project.copy(id = UUID.randomUUID().toString())))
        assertEquals(1, store.list().failures.size)
        expectFailure { store.save(project) }
        expectFailure { store.get("../outside") }
        expectFailure { store.original("../outside.json") }
    }

    @Test
    fun testOriginalRecoveryCopyPreservesInvalidUtf8Bytes() {
        val original = ProjectJson.encode(project).toByteArray(Charsets.UTF_8)
        val nameOffset = ProjectJson.encode(project).indexOf("Draft")
        original[nameOffset] = -1
        val file = projectFile()
        file.parentFile!!.mkdirs()
        file.writeBytes(original)
        assertEquals(1, store.list().failures.size)
        assertArrayEquals(original, store.original(file.name))
        expectFailure { store.save(project) }
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun testEditorAndPickerStateRoundTrip() {
        val journal = EditorJournal(isolated)
        for (picker in Picker.entries) {
            val session = EditorSession(project.id, picker, project.id, "${project.id}.json")
            journal.save(session)
            assertEquals(session, EditorJournal(isolated).load())
        }
        journal.save(EditorSession(projectId = project.id))
        assertNull(journal.load().picker)
    }

    @Test
    fun testLegacyEditorJournalLoadsWithoutReplacementState() {
        val journal = EditorJournal(isolated)
        val session = EditorSession(projectId = project.id, picker = Picker.EXPORT, pendingProjectId = project.id)
        journal.save(session)
        val file = File(root, "editor-session.json")
        val legacy = JSONObject(file.readText()).put("schemaVersion", 1).apply { remove("relink") }.toString()
        file.writeText(legacy)
        assertEquals(session, journal.load())
        assertEquals(legacy, file.readText())
        journal.save(session)
        assertEquals(3L, JSONObject(file.readText()).longValue("schemaVersion"))
    }

    @Test
    fun testRunningJobBecomesInterruptedOnFreshOwner() {
        val journal = EditorJournal(isolated)
        journal.save(EditorSession(
            projectId = project.id,
            export = ExportRecord(project.id, "content://output/partial", ExportState.RUNNING, "Exporting"),
        ))
        val app = object : Application() {
            override fun getFilesDir(): File = root
        }
        val owner = EditorViewModel(app)
        assertNull(owner.recoveryError)
        assertEquals(ExportState.INTERRUPTED, owner.session.export!!.state)
        assertTrue(owner.status.value.contains("Partial output may remain"))
        assertEquals(ExportState.INTERRUPTED, journal.load().export!!.state)
    }

    @Test
    fun testTerminalJobsAreNeverChangedToCompleteDuringRecovery() {
        val journal = EditorJournal(isolated)
        val app = object : Application() {
            override fun getFilesDir(): File = root
        }
        for (state in listOf(ExportState.FAILED, ExportState.CANCELLED, ExportState.INTERRUPTED, ExportState.COMPLETE)) {
            journal.save(EditorSession(export = ExportRecord(project.id, "content://output", state, state.name)))
            assertEquals(state, EditorViewModel(app).session.export!!.state)
        }
    }

    @Test
    fun testCorruptSessionRequiresExplicitResetAndKeepsRecoveryCopy() {
        val file = File(root, "editor-session.json")
        file.writeText("{broken")
        expectFailure { EditorJournal(isolated).load() }
        val app = object : Application() {
            override fun getFilesDir(): File = root
        }
        val owner = EditorViewModel(app)
        assertNotNull(owner.recoveryError)
        expectFailure { owner.updateSession(EditorSession()) }
        assertEquals("{broken", file.readText())
        owner.resetSession()
        assertNull(owner.recoveryError)
        val recoveryCopy = root.listFiles()!!.single { it.name.endsWith(".recovery.json") }
        assertEquals("{broken", recoveryCopy.readText())
        assertEquals(EditorSession(), EditorJournal(isolated).load())
    }

    private fun projectFile() = File(File(root, "projects"), "${project.id}.json")

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
        } catch (_: Exception) {
            return
        }
        fail("Expected an explicit failure.")
    }
}
