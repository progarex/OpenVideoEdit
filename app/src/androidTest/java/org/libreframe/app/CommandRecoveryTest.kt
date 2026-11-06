package org.libreframe.app

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
class CommandRecoveryTest {
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.filesDir, "command-recovery-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = root
        }
        store = ProjectStore(isolated)
        project = EditProject.create("Draft é", "content://fixture/original", "clip.mp4", 10_000_123)
    }

    @After
    fun tearDown() {
        assertTrue("Cannot remove owned command fixtures.", root.deleteRecursively())
    }

    @Test
    fun legacyOneTwoAndThreeMigrateOnlyOnChangedCommitWithExactBytesAndIds() {
        for (version in 1..3) {
            val original = if (version == 3) JSONObject(ProjectJson.encode(project)).toString(2)
                else legacyProjectJson(project, version)
            val bytes = (" \n$original\n").toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            val initial = requireNotNull(store.readEditState(project.id))
            assertEquals(ProjectEditState(project), initial)
            assertEquals(initial, ProjectStore(isolated).readEditState(project.id))
            assertArrayEquals(bytes, file().readBytes())
            store.save(project)
            assertArrayEquals(bytes, file().readBytes())
            assertFalse(copy(version).exists())
            val state = store.commit(project.id, 0, "migrate-$version", EditAction.ResetHistory)
            assertEquals(1L, state.revision)
            assertEquals(project, state.project)
            assertEquals(project.sequence.clips.first().id, state.selectedClipId)
            assertArrayEquals(bytes, copy(version).readBytes())
            assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(file().readText()).longValue("schemaVersion"))
            assertEquals(7L, JSONObject(file().readText()).getJSONObject("project").longValue("schemaVersion"))
            assertEquals(state, ProjectStore(isolated).readEditState(project.id))
            store.commitFixture(project.withTrim(123, 9_000_456))
            assertArrayEquals(bytes, copy(version).readBytes())
        }
        assertEquals(3L, JSONObject(ProjectJson.encode(project)).longValue("schemaVersion"))
    }

    @Test
    fun repeatedSaveReopenAndIdempotentRetriesKeepHistorySelectionCursorAndReceiptWithoutWrite() {
        AtomicTextFile(file()).write(ProjectEditStateJson.encode(ProjectEditState(project, selectedClipId = null)))
        val split = EditAction.SplitClip(project.sequence.clips.single().id, 1_000_123, UUID.randomUUID().toString())
        val changed = store.commit(project.id, 0, "split", split)
        val undone = store.commit(project.id, changed.revision, "undo", EditAction.Undo)
        assertNull(undone.selectedClipId)
        assertEquals(0, undone.cursor)
        assertEquals(1, undone.history.size)
        val accepted = file().readBytes()
        check(file().setLastModified(1_000))
        repeat(3) {
            val reopened = ProjectStore(isolated)
            assertEquals(undone, reopened.readEditState(project.id))
            reopened.save(undone.project)
            assertEquals(undone, reopened.commit(project.id, changed.revision, "undo", EditAction.Undo))
            assertArrayEquals(accepted, file().readBytes())
            assertEquals(1_000L, file().lastModified())
        }
        expectFailure { store.commit(project.id, changed.revision, "undo", EditAction.Redo) }
        expectFailure { store.commit(project.id, undone.revision, "undo", EditAction.Undo) }
        expectFailure { store.commit(project.id, 0, "split", split.copy(projectTimeUs = 2_000_123)) }
        assertArrayEquals(accepted, file().readBytes())
        val redone = store.commit(project.id, undone.revision, "redo", EditAction.Redo)
        assertEquals(changed.project, redone.project)
        assertEquals(split.rightClipId, redone.selectedClipId)
        assertEquals(redone, ProjectStore(isolated).readEditState(project.id))
        assertEquals(redone, store.commit(project.id, undone.revision, "redo", EditAction.Redo))
    }

    @Test
    fun oneHundredSplitsReopenUndoAndRedoExactlyAndCapRequiresExplicitReset() {
        var state = store.create(project)
        repeat(100) { index ->
            val clip = state.project.sequence.clips.last()
            state = store.commit(
                project.id, state.revision, "split-$index",
                EditAction.SplitClip(clip.id, clip.projectStartUs + 1_000, UUID.randomUUID().toString()),
            )
        }
        val complete = state
        assertEquals(100L, complete.revision)
        assertEquals(100, complete.history.size)
        assertEquals(101, complete.project.sequence.clips.size)
        assertEquals(complete, ProjectStore(isolated).readEditState(project.id))
        val bytes = file().readBytes()
        val last = complete.project.sequence.clips.last()
        expectFailure {
            store.commit(project.id, state.revision, "split-101",
                EditAction.SplitClip(last.id, last.projectStartUs + 1_000, UUID.randomUUID().toString()))
        }
        assertArrayEquals(bytes, file().readBytes())
        repeat(100) { index ->
            state = store.commit(project.id, state.revision, "undo-$index", EditAction.Undo)
            assertEquals(complete.history[99 - index].before, state.project)
            assertEquals(complete.history[99 - index].beforeSelection, state.selectedClipId)
        }
        assertEquals(project, state.project)
        assertEquals(0, state.cursor)
        assertEquals(state, ProjectStore(isolated).readEditState(project.id))
        repeat(100) { index ->
            state = store.commit(project.id, state.revision, "redo-$index", EditAction.Redo)
            assertEquals(complete.history[index].after, state.project)
            assertEquals(complete.history[index].afterSelection, state.selectedClipId)
        }
        assertEquals(complete.project, state.project)
        assertEquals(300L, state.revision)
        assertEquals(state, ProjectStore(isolated).readEditState(project.id))
        val reset = store.commit(project.id, state.revision, "reset", EditAction.ResetHistory)
        assertEquals(301L, reset.revision)
        assertEquals(state.project, reset.project)
        assertEquals(state.selectedClipId, reset.selectedClipId)
        assertTrue(reset.history.isEmpty())
        expectFailure { store.commit(project.id, reset.revision, "undo-reset", EditAction.Undo) }
        val next = store.commit(project.id, reset.revision, "split-after-reset",
            EditAction.SplitClip(last.id, last.projectStartUs + 1_000, UUID.randomUUID().toString()))
        assertEquals(1, next.history.size)
        assertEquals(next, ProjectStore(isolated).readEditState(project.id))
    }

    @Test
    fun twoStoreInstancesRacingTheSameRevisionAcceptOnlyOneCommand() {
        store.create(project)
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val outcomes = (1..2).map { index ->
                workers.submit<Boolean> {
                    start.await()
                    try {
                        ProjectStore(isolated).commit(
                            project.id, 0, "racing-$index",
                            EditAction.ReplaceProject(project.withTrim(index.toLong(), 9_000_000), EditKind.TRIM),
                        )
                        true
                    } catch (error: IllegalArgumentException) {
                        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("Stale edit revision"))
                        false
                    }
                }
            }
            start.countDown()
            assertEquals(1, outcomes.count { it.get(30, TimeUnit.SECONDS) })
            val current = requireNotNull(ProjectStore(isolated).readEditState(project.id))
            assertEquals(1L, current.revision)
            assertEquals(1, current.history.size)
            assertEquals(current.history.single().after, current.project)
        } finally {
            workers.shutdownNow()
            assertTrue(workers.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    @Test
    fun deniedExecuteUndoRedoAndResetKeepTheExactAcceptedBytesAndCanRetry() {
        var state = store.create(project)
        val execute = EditAction.ReplaceProject(project.withTrim(123, 9_000_456), EditKind.TRIM)
        state = deniedThenRetry(state, "execute", execute)
        state = deniedThenRetry(state, "undo", EditAction.Undo)
        state = deniedThenRetry(state, "redo", EditAction.Redo)
        state = deniedThenRetry(state, "reset", EditAction.ResetHistory)
        assertEquals(4L, state.revision)
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun interruptedAndBackupOnlyAtomicRecordsRecoverTheCompleteTransaction() {
        store.create(project)
        val state = store.commitFixture(project.withTrim(123, 9_000_456))
        val bytes = file().readBytes()
        val backup = File(file().parentFile, "${file().name}.bak")
        check(file().renameTo(backup))
        file().writeText("{interrupted graph and history")
        assertEquals(state, ProjectStore(isolated).readEditState(project.id))
        assertArrayEquals(bytes, file().readBytes())
        check(file().renameTo(backup))
        assertEquals(state.project, ProjectStore(isolated).list().projects.single())
        assertEquals(state, ProjectStore(isolated).readEditState(project.id))
        assertArrayEquals(bytes, file().readBytes())
    }

    @Test
    fun corruptNewerUnknownActionAndIncoherentHistoryArePreservedWithoutFallback() {
        store.create(project)
        val state = store.commitFixture(project.withTrim(123, 9_000_456))
        val valid = ProjectEditStateJson.encode(state)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.put("futureState", true) },
            { it.put("revision", 1.5) },
            { it.put("revision", -1) },
            { it.put("cursor", 2) },
            { it.put("selectedClipId", UUID.randomUUID().toString()) },
            { it.put("lastOperation", JSONObject.NULL) },
            { it.getJSONObject("lastOperation").put("operationId", "") },
            { it.getJSONObject("lastOperation").put("expectedRevision", 1) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("type", "FUTURE_ACTION") },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("futureActionData", true) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("kind", "FUTURE_KIND") },
            { it.getJSONObject("lastOperation").getJSONObject("action").getJSONObject("project").put("futureSnapshot", true) },
            { it.getJSONObject("project").put("schemaVersion", 2) },
            { it.getJSONObject("project").put("futureSnapshot", true) },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "FUTURE_KIND") },
            { it.getJSONArray("history").getJSONObject(0).put("futureHistory", true) },
            { it.getJSONArray("history").getJSONObject(0).put("beforeSelection", UUID.randomUUID().toString()) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("name", "lost graph") },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("before")
                .getJSONObject("sequence").getJSONArray("sources").getJSONObject(0).put("unknown", 1) },
            { it.remove("history") },
        )
        val records = listOf("{broken", "[]") + mutations.map { mutate -> JSONObject(valid).also(mutate).toString() }
        for (record in records) {
            val bytes = record.toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            assertEquals(1, store.list().failures.size)
            assertTrue(store.list().projects.isEmpty())
            expectFailure { store.readEditState(project.id) }
            expectFailure { store.create(project) }
            expectFailure { store.save(project) }
            expectFailure { store.commit(project.id, state.revision, "do-not-reset", EditAction.ResetHistory) }
            expectFailure { store.delete(project.id) }
            assertEquals(SourceUsage.UNCERTAIN, store.sourceUsage(project.sourceUri))
            assertArrayEquals(bytes, store.original(file().name))
            assertArrayEquals(bytes, file().readBytes())
        }
    }

    @Test
    fun conflictingMigrationCopiesBlockChangesAndAllThreeVersionsRetainSources() {
        for (version in 1..3) {
            val legacy = if (version == 3) ProjectJson.encode(project) else legacyProjectJson(project, version)
            file().writeText(legacy)
            copy(version).writeText("conflicting-copy-$version")
            expectFailure { store.commitFixture(project.withTrim(123, 9_000_456)) }
            assertEquals(legacy, file().readText())
            assertEquals("conflicting-copy-$version", copy(version).readText())
            assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
            expectFailure { store.delete(project.id) }
            assertEquals(legacy, file().readText())
            copy(version).writeText(legacy)
            val replacement = project.withSource("content://fixture/replacement-$version", "replacement.mp4", 10_000_123)
            val changed = store.commitFixture(replacement, EditKind.RELINK)
            val reset = store.commit(project.id, changed.revision, "reset-$version", EditAction.ResetHistory)
            assertTrue(reset.history.isEmpty())
            assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
            assertEquals(SourceUsage.USED, store.sourceUsage(replacement.sourceUri))
            assertEquals(setOf(project.sourceUri, replacement.sourceUri), store.delete(project.id))
            assertEquals(SourceUsage.UNUSED, store.sourceUsage(project.sourceUri))
            assertTrue(file().parentFile!!.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun undoAndRedoSourcesRemainReachableUntilResetAndCreateCannotOverwrite() {
        store.create(project)
        val replacement = project.withSource("content://fixture/replacement", "replacement.mp4", 5_000_000)
        val changed = store.commitFixture(replacement, EditKind.RELINK)
        val currentBytes = file().readBytes()
        expectFailure { store.create(project) }
        expectFailure { store.create(replacement) }
        expectFailure { store.save(project) }
        store.save(replacement)
        assertArrayEquals(currentBytes, file().readBytes())
        assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(replacement.sourceUri))
        val undone = store.commit(project.id, changed.revision, "undo", EditAction.Undo)
        assertEquals(project, undone.project)
        assertEquals(SourceUsage.USED, store.sourceUsage(replacement.sourceUri))
        val reset = store.commit(project.id, undone.revision, "reset-redo", EditAction.ResetHistory)
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(replacement.sourceUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
        assertEquals(reset, ProjectStore(isolated).readEditState(project.id))
        val again = store.commitFixture(replacement, EditKind.RELINK)
        val resetUndo = store.commit(project.id, again.revision, "reset-undo", EditAction.ResetHistory)
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(project.sourceUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(replacement.sourceUri))
        assertEquals(resetUndo.project.sources.map { it.uri }.toSet(), store.delete(project.id))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(replacement.sourceUri))
    }

    @Test
    fun exactEightMiBUtf8RecordIsAcceptedAndFirstByteOverIsRejectedBeforeMigration() {
        val legacyBytes = ProjectJson.encode(project).toByteArray(Charsets.UTF_8)
        file().writeBytes(legacyBytes)
        val initial = ProjectEditState(project)
        val prefix = "boundary"
        val base = ProjectEditStateJson.encode(EditCommands.apply(initial, 0, prefix, EditAction.ResetHistory))
            .toByteArray(Charsets.UTF_8).size
        val padding = ProjectEditStateJson.MAX_RECORD_BYTES - base
        val operationId = prefix + "é".repeat(padding / 2) + "a".repeat(padding % 2)
        expectFailure { store.commit(project.id, 0, operationId + "x", EditAction.ResetHistory) }
        assertArrayEquals(legacyBytes, file().readBytes())
        assertFalse(copy(3).exists())
        val accepted = store.commit(project.id, 0, operationId, EditAction.ResetHistory)
        assertEquals(ProjectEditStateJson.MAX_RECORD_BYTES.toLong(), file().length())
        assertArrayEquals(legacyBytes, copy(3).readBytes())
        val bytes = file().readBytes()
        assertEquals(accepted, ProjectStore(isolated).readEditState(project.id))
        expectFailure { store.commit(project.id, accepted.revision, operationId + "x", EditAction.ResetHistory) }
        assertArrayEquals(bytes, file().readBytes())
        file().appendBytes(byteArrayOf(32))
        assertEquals(ProjectEditStateJson.MAX_RECORD_BYTES.toLong() + 1, file().length())
        expectFailure { store.readEditState(project.id) }
        expectFailure { store.commit(project.id, accepted.revision, "small-reset", EditAction.ResetHistory) }
        assertEquals(1, store.list().failures.size)
        assertArrayEquals(bytes + byteArrayOf(32), store.original(file().name))
    }

    private fun deniedThenRetry(before: ProjectEditState, id: String, action: EditAction): ProjectEditState {
        val bytes = file().readBytes()
        withDeniedWrite(file()) {
            expectFailure { store.commit(project.id, before.revision, id, action) }
        }
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(before, ProjectStore(isolated).readEditState(project.id))
        val after = store.commit(project.id, before.revision, id, action)
        assertEquals(after, ProjectStore(isolated).readEditState(project.id))
        return after
    }

    private fun file(): File = File(root, "projects").apply { check(isDirectory || mkdirs()) }
        .resolve("${project.id}.json")

    private fun copy(version: Int): File = File(file().parentFile, "${file().name}.v$version")

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
        } catch (_: Exception) {
            return
        }
        fail("Expected an explicit failure.")
    }
}
