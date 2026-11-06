package org.libreframe.app

import android.content.ContextWrapper
import android.system.Os
import android.system.OsConstants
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
class SegmentSplitJournalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var journal: EditorJournal

    @Before fun setUp() {
        root = File(context.cacheDir, "segment-split-journal-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
        }
        journal = EditorJournal(isolated)
    }

    @After fun tearDown() {
        check(root.deleteRecursively()) { "Segment journal test cleanup failed." }
    }

    @Test fun exactProposalAndInvalidRawInputSurviveColdJournalReopen() {
        val proposal = proposal()
        for (raw in listOf("", "-", "not a time", "600000", Long.MAX_VALUE.toString())) {
            val pending = proposal.copy(rawProjectTimeUs = raw)
            val state = EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending)
            journal.save(state)
            assertEquals(state, EditorJournal(isolated).load())
            assertEquals(proposal.operationId, EditorJournal(isolated).load().pendingSegmentSplit!!.operationId)
            assertEquals(proposal.rightClipId, EditorJournal(isolated).load().pendingSegmentSplit!!.rightClipId)
        }
    }

    @Test fun versionFiveIsUnchangedUntilChangedSaveAndPreservedExactly() {
        journal.save(EditorSession())
        val file = File(root, "editor-session.json")
        val old = JSONObject(file.readText()).put("schemaVersion", 5).apply {
            remove("pendingSegmentSplit")
        }.toString(2).toByteArray(Charsets.UTF_8)
        file.writeBytes(old)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(old, file.readBytes())
        val pending = proposal()
        journal.save(EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending))
        assertEquals(7L, JSONObject(file.readText()).longValue("schemaVersion"))
        assertArrayEquals(old, File(root, "editor-session.json.v5").readBytes())
        journal.save(EditorSession())
        assertArrayEquals(old, File(root, "editor-session.json.v5").readBytes())
    }

    @Test fun missingUnknownOrNewerProposalDataCannotBeOverwritten() {
        val pending = proposal()
        journal.save(EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending))
        val file = File(root, "editor-session.json")
        val valid = JSONObject(file.readText())
        val invalid = listOf(
            JSONObject(valid.toString()).put("schemaVersion", 99),
            JSONObject(valid.toString()).apply { remove("pendingSegmentSplit") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSplit").remove("rawProjectTimeUs") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSplit").put("unknown", true) },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSplit").put("expectedRevision", 1.5) },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSplit").put("rawProjectTimeUs", 600000) },
            JSONObject(valid.toString()).put("schemaVersion", 5),
        )
        for (value in invalid) {
            val original = value.toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(original)
            expectFailure { journal.load() }
            expectFailure { journal.save(EditorSession()) }
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test fun deniedSavePreservesPreviousProposalAndIdentity() {
        val pending = proposal()
        val previous = EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending)
        journal.save(previous)
        val file = File(root, "editor-session.json")
        val original = file.readBytes()
        val directoryMode = Os.stat(root.path).st_mode and 0x1ff
        val fileMode = Os.stat(file.path).st_mode and 0x1ff
        try {
            Os.chmod(file.path, OsConstants.S_IRUSR)
            Os.chmod(root.path, OsConstants.S_IRUSR or OsConstants.S_IXUSR)
            try {
                journal.save(previous.copy(pendingSegmentSplit = pending.copy(rawProjectTimeUs = "900000")))
                fail("Expected a denied atomic journal write.")
            } catch (_: IOException) {
            }
            assertArrayEquals(original, file.readBytes())
            assertEquals(previous, journal.load())
        } finally {
            Os.chmod(root.path, directoryMode)
            Os.chmod(file.path, fileMode)
        }
    }

    @Test fun conflictsAndOversizedInputRejectBeforePersistence() {
        val pending = proposal()
        expectFailure { pending.copy(rawProjectTimeUs = "1".repeat(129)) }
        expectFailure { pending.copy(rightClipId = pending.selectedClipId) }
        expectFailure { pending.copy(expectedRevision = -1) }
        expectFailure { pending.copy(operationId = "not-a-uuid") }
        expectFailure { EditorSession(projectId = UUID.randomUUID().toString(), pendingSegmentSplit = pending) }
        expectFailure { EditorSession(projectId = pending.projectId, pendingSegmentSplit = pending, picker = Picker.IMPORT) }
        assertFalse(File(root, "editor-session.json").exists())
    }

    private fun proposal() = PendingSegmentSplit(
        UUID.randomUUID().toString(), 7, UUID.randomUUID().toString(), UUID.randomUUID().toString(),
        UUID.randomUUID().toString(), "600000",
    )

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
            fail("Expected invalid segment journal rejection.")
        } catch (_: Exception) {
        }
    }
}
