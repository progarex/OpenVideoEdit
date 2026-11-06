package org.libreframe.app

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VideoAppendJournalTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var journal: EditorJournal

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "video-append-journal-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) { override fun getFilesDir() = root }
        journal = EditorJournal(context)
    }
    @After fun cleanup() { check(root.deleteRecursively()) }

    @Test fun requestAndUnprobedSelectionRoundTripWithEveryStableIdentityBeforeGrantAcquisition() {
        val request = request()
        val launching = EditorSession(projectId = request.projectId, picker = Picker.APPEND_VIDEO,
            pendingProjectId = request.projectId, videoAppendPicker = request)
        journal.save(launching)
        assertEquals(launching, EditorJournal(context).load())
        val selected = pending(request)
        journal.save(EditorSession(projectId = request.projectId, pendingVideoAppend = selected))
        val cold = EditorJournal(context).load().pendingVideoAppend!!
        assertEquals(selected, cold)
        assertEquals(request.sourceId, cold.context.sourceId)
        assertEquals(request.clipId, cold.context.clipId)
        assertEquals(request.selectedClipId, cold.context.selectedClipId)
        assertEquals(request.operationId, cold.context.operationId)
        assertNull(cold.source)
        assertFalse(cold.hadReadGrant)
        assertEquals(65, cold.offeredFlags)
    }

    @Test fun checkedSourceAndPreexistingGrantOwnershipSurviveColdReopenWithoutReallocation() {
        val selected = pending(request()).let {
            it.copy(hadReadGrant = true, source = ProjectSource(it.context.sourceId, it.uri, "incoming.mp4", 1_000_000))
        }
        val session = EditorSession(projectId = selected.context.projectId, pendingVideoAppend = selected)
        journal.save(session)
        assertEquals(session, EditorJournal(context).load())
        assertEquals(selected.source, journal.load().pendingVideoAppend!!.source)
    }

    @Test fun versionEightIsReadOnlyUntilSaveAndItsMigrationBytesArePreservedExactly() {
        journal.save(EditorSession())
        val old = (" \n" + JSONObject(file().readText()).put("schemaVersion", 8).apply {
            remove("videoAppendPicker"); remove("pendingVideoAppend")
        }.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().writeBytes(old)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(old, file().readBytes())
        val request = request()
        journal.save(EditorSession(projectId = request.projectId, picker = Picker.APPEND_VIDEO,
            pendingProjectId = request.projectId, videoAppendPicker = request))
        assertEquals(12L, JSONObject(file().readText()).longValue("schemaVersion"))
        val copy = File(root, "editor-session.json.v8")
        assertArrayEquals(old, copy.readBytes())
        journal.save(EditorSession())
        assertArrayEquals(old, copy.readBytes())
    }

    @Test fun unknownCorruptLegacyOrMissingAppendFieldsCannotBeSilentlyDroppedOrOverwritten() {
        val selected = pending(request()).let {
            it.copy(source = ProjectSource(it.context.sourceId, it.uri, "incoming.mp4", 1_000_000))
        }
        journal.save(EditorSession(projectId = selected.context.projectId, pendingVideoAppend = selected))
        val good = file().readText()
        val corrupt = listOf(
            JSONObject(good).put("schemaVersion", 99),
            JSONObject(good).put("schemaVersion", 8),
            JSONObject(good).put("unknown", true),
            JSONObject(good).apply { remove("videoAppendPicker") },
            JSONObject(good).apply { remove("pendingVideoAppend") },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").remove("source") },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").put("hadReadGrant", "false") },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").put("offeredFlags", 1.5) },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").put("offeredFlags", 1) },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").put("unknown", true) },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").getJSONObject("context").remove("selectedClipId") },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").getJSONObject("source").put("id", id()) },
            JSONObject(good).apply { getJSONObject("pendingVideoAppend").getJSONObject("source").put("unknown", true) },
        )
        corrupt.forEach {
            val bytes = it.toString(2).toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file().readBytes())
        }
    }

    @Test fun unprobedPendingAndJobPinsProtectAccessUntilExactUnusedCleanupIsSafe() {
        val selected = pending(request())
        val store = ProjectStore(context)
        val media = ProjectMedia(store, MediaAccess(context))
        val uri = Uri.parse(selected.uri)
        journal.save(EditorSession(projectId = selected.context.projectId, pendingVideoAppend = selected))
        assertEquals(SourceUsage.USED, store.sourceUsage(selected.uri))
        assertEquals(GrantCleanup.SHARED, media.releaseUnused(uri))
        val jobs = ExportJobStore(context)
        jobs.pinSourceUris("active-append-proof", setOf(selected.uri))
        journal.save(EditorSession())
        assertEquals(GrantCleanup.SHARED, media.releaseUnused(uri))
        jobs.unpinSources("active-append-proof")
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(selected.uri))
        assertEquals(GrantCleanup.NONE, media.releaseUnused(uri))
        file().writeText("{broken")
        assertEquals(GrantCleanup.UNCERTAIN, media.releaseUnused(uri))
    }

    @Test fun conflictingContextAndDeniedWritePreserveThePreviousAcknowledgedRequest() {
        val request = request()
        val saved = EditorSession(projectId = request.projectId, picker = Picker.APPEND_VIDEO,
            pendingProjectId = request.projectId, videoAppendPicker = request)
        journal.save(saved)
        val bytes = file().readBytes()
        assertThrows(IllegalArgumentException::class.java) { EditorSession(picker = Picker.APPEND_VIDEO) }
        assertThrows(IllegalArgumentException::class.java) {
            saved.copy(pendingVideoAppend = pending(request))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorSession(projectId = request.projectId, pendingVideoAppend = pending(request),
                pendingSegmentSpeed = PendingSegmentSpeed(request.projectId, request.expectedRevision,
                    request.selectedClipId!!, id(), ClipSpeed.DOUBLE))
        }
        val directoryMode = Os.stat(root.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(file().path, 0x100)
            Os.chmod(root.path, 0x140)
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file().readBytes())
            assertEquals(saved, journal.load())
        } finally {
            Os.chmod(root.path, directoryMode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
    }

    private fun request() = VideoAppendPickerContext(id(), 7, id(), id(), id(), id(), id())
    private fun pending(request: VideoAppendPickerContext) = PendingVideoAppendSelection(request,
        "content://append/${id()}", Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION, false)
    private fun file() = File(root, "editor-session.json")
    private fun id() = UUID.randomUUID().toString()
}
