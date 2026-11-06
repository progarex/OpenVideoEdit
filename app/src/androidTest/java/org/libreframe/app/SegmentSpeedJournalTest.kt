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
class SegmentSpeedJournalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var journal: EditorJournal

    @Before fun setUp() {
        root = File(context.cacheDir, "segment-speed-journal-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) { override fun getFilesDir() = root }
        journal = EditorJournal(isolated)
    }

    @After fun tearDown() {
        check(root.deleteRecursively()) { "Owned speed journal fixture cleanup failed." }
    }

    @Test fun allRatiosAndExactProposalIdentitySurviveColdReopen() {
        val original = proposal()
        for (rate in ClipSpeed.entries) {
            val pending = original.copy(speed = rate)
            val expected = EditorSession(projectId = pending.projectId, pendingSegmentSpeed = pending)
            journal.save(expected)
            assertEquals(expected, EditorJournal(isolated).load())
            assertEquals(original.operationId, EditorJournal(isolated).load().pendingSegmentSpeed!!.operationId)
        }
    }

    @Test fun versionSixReadsUnchangedAndPreservesExactBytesBeforeFirstChangedSave() {
        journal.save(EditorSession())
        val file = File(root, "editor-session.json")
        val bytes = (" \n" + JSONObject(file.readText()).put("schemaVersion", 6).apply {
            remove("pendingSegmentSpeed")
        }.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file.writeBytes(bytes)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(bytes, file.readBytes())
        val pending = proposal()
        journal.save(EditorSession(projectId = pending.projectId, pendingSegmentSpeed = pending))
        assertEquals(7, JSONObject(file.readText()).getInt("schemaVersion"))
        assertArrayEquals(bytes, File(root, "editor-session.json.v6").readBytes())
        journal.save(EditorSession())
        assertArrayEquals(bytes, File(root, "editor-session.json.v6").readBytes())
    }

    @Test fun missingUnknownLegacyOrNewerSpeedCannotBeSilentlyOverwritten() {
        val pending = proposal()
        journal.save(EditorSession(projectId = pending.projectId, pendingSegmentSpeed = pending))
        val file = File(root, "editor-session.json")
        val valid = JSONObject(file.readText())
        val invalid = listOf(
            JSONObject(valid.toString()).put("schemaVersion", 99),
            JSONObject(valid.toString()).put("schemaVersion", 6),
            JSONObject(valid.toString()).apply { remove("pendingSegmentSpeed") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSpeed").put("speed", "TRIPLE") },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSpeed").put("speed", 0.5) },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSpeed").put("expectedRevision", 1.5) },
            JSONObject(valid.toString()).apply { getJSONObject("pendingSegmentSpeed").put("unknown", true) },
        )
        for (value in invalid) {
            val bytes = value.toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun actualDeniedWritePreservesLastProposalAndAtomicBytes() {
        val pending = proposal()
        val state = EditorSession(projectId = pending.projectId, pendingSegmentSpeed = pending)
        journal.save(state)
        val file = File(root, "editor-session.json")
        val before = file.readBytes()
        val directoryMode = Os.stat(root.path).st_mode and 0x1ff
        val fileMode = Os.stat(file.path).st_mode and 0x1ff
        try {
            Os.chmod(file.path, OsConstants.S_IRUSR)
            Os.chmod(root.path, OsConstants.S_IRUSR or OsConstants.S_IXUSR)
            assertThrows(IOException::class.java) {
                journal.save(state.copy(pendingSegmentSpeed = pending.copy(speed = ClipSpeed.DOUBLE)))
            }
            assertArrayEquals(before, file.readBytes())
            assertEquals(state, journal.load())
        } finally {
            Os.chmod(root.path, directoryMode)
            Os.chmod(file.path, fileMode)
        }
    }

    @Test fun proposalCannotOverlapSplitPickerExportOrAnotherProject() {
        val pending = proposal()
        assertThrows(IllegalArgumentException::class.java) {
            EditorSession(projectId = id(), pendingSegmentSpeed = pending)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorSession(projectId = pending.projectId, picker = Picker.IMPORT, pendingSegmentSpeed = pending)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorSession(projectId = pending.projectId, pendingSegmentSpeed = pending,
                pendingSegmentSplit = PendingSegmentSplit(pending.projectId, pending.expectedRevision,
                    pending.selectedClipId, id(), id(), "600000"))
        }
        assertThrows(IllegalArgumentException::class.java) { pending.copy(expectedRevision = -1) }
        assertThrows(IllegalArgumentException::class.java) { pending.copy(operationId = "bad-id") }
        assertFalse(File(root, "editor-session.json").exists())
    }

    private fun proposal() = PendingSegmentSpeed(id(), 7, id(), id(), ClipSpeed.HALF)
    private fun id() = UUID.randomUUID().toString()
}
