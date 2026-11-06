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

@RunWith(AndroidJUnit4::class)
class SubtitleImportJournalTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var journal: EditorJournal

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "subtitle-journal-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) { override fun getFilesDir() = root }
        journal = EditorJournal(context)
    }

    @After fun cleanup() { check(root.deleteRecursively()) }

    @Test fun requestUnprobedSelectionAndCanonicalReviewRecoverWithoutReallocatingIdsOrRawBytes() {
        val request = request()
        val launching = EditorSession(projectId = request.projectId, picker = Picker.SUBTITLE_IMPORT,
            pendingProjectId = request.projectId, subtitlePicker = request)
        journal.save(launching)
        assertEquals(launching, EditorJournal(context).load())
        val pending = PendingSubtitleImport(request, "content://subtitles/input", 65, false)
        journal.save(EditorSession(projectId = request.projectId, pendingSubtitleImport = pending))
        assertEquals(pending, EditorJournal(context).load().pendingSubtitleImport)
        val parsed = SubtitleFormats.parse(("1\n00:00:00,100 --> 00:00:00,200\nH\u0301H\n\n" +
            "2\n00:00:00,300 --> 00:00:00,400\nMM\n\n").toByteArray(), SubtitleFormat.SRT)
        val checked = pending.copy(displayName = "manual.srt", sha256 = "a".repeat(64), result = parsed, reviewConfirmed = true)
        journal.save(EditorSession(projectId = request.projectId, pendingSubtitleImport = checked))
        val cold = EditorJournal(context).load().pendingSubtitleImport!!
        assertEquals(checked, cold)
        assertEquals(request.operationId, cold.context.operationId)
        assertEquals(request.cueIds.take(2), cold.track(null).cues.map { it.id })
        assertEquals(listOf("H\u0301H", "MM"), cold.track(null).cues.map { it.text })
        assertTrue(file().length() < 32 * 1024)
        assertFalse(JSONObject(file().readText()).getJSONObject("pendingSubtitleImport").has("bytes"))
    }

    @Test fun failedParseKeepsFilenameFingerprintLineAndExistingProjectSelection() {
        val request = request()
        val failed = PendingSubtitleImport(request, "content://subtitles/input", 65, true,
            "bad.vtt", "b".repeat(64), SubtitleParseResult(emptyList(),
                listOf(SubtitleDiagnostic(5, 1, "Unsupported cue settings"))))
        val session = EditorSession(projectId = request.projectId, pendingSubtitleImport = failed)
        journal.save(session)
        val restored = EditorJournal(context).load()
        assertEquals(session, restored)
        assertFalse(restored.pendingSubtitleImport!!.result!!.canImport)
        assertTrue(restored.pendingSubtitleImport!!.receipt().contains("Line 5"))
        assertTrue(restored.pendingSubtitleImport!!.receipt().contains("bad.vtt"))
        assertEquals(request.projectId, restored.projectId)
    }

    @Test fun versionNineBytesArePreservedBeforeFirstVersionTenAcknowledgement() {
        journal.save(EditorSession())
        val old = (" \n" + JSONObject(file().readText()).put("schemaVersion", 9).apply {
            remove("subtitlePicker"); remove("pendingSubtitleImport"); remove("subtitleApproval")
            remove("subtitleExportRequestId")
        }.toString(2) + "\n").toByteArray()
        file().writeBytes(old)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(old, file().readBytes())
        journal.save(EditorSession())
        assertEquals(12L, JSONObject(file().readText()).longValue("schemaVersion"))
        assertArrayEquals(old, File(root, "editor-session.json.v9").readBytes())
        journal.save(EditorSession())
        assertArrayEquals(old, File(root, "editor-session.json.v9").readBytes())
    }

    @Test fun malformedOrConflictingSubtitleRecoveryCannotOverwriteTheAcknowledgedBytes() {
        val request = request()
        journal.save(EditorSession(projectId = request.projectId,
            pendingSubtitleImport = PendingSubtitleImport(request, "content://subtitles/input", 65, false)))
        val good = file().readText()
        listOf(
            JSONObject(good).apply { remove("subtitleApproval") },
            JSONObject(good).put("schemaVersion", 9),
            JSONObject(good).put("subtitleExportRequestId", id()),
            JSONObject(good).apply { getJSONObject("pendingSubtitleImport").put("hadReadGrant", "false") },
            JSONObject(good).apply { getJSONObject("pendingSubtitleImport").put("reviewConfirmed", true) },
            JSONObject(good).apply { getJSONObject("pendingSubtitleImport").put("offeredFlags", 1) },
            JSONObject(good).apply {
                getJSONObject("pendingSubtitleImport").getJSONObject("context").put("projectId", id())
            },
        ).forEach {
            val bytes = it.toString(2).toByteArray()
            file().writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file().readBytes())
        }
    }

    @Test fun sidecarPickerRecoversOneExactConfirmedApprovalAndUniqueDestinationRequest() {
        val base = EditProject.create("Sidecar recovery", "content://video/input", "input.mp4", 400_000)
        val sequence = base.sequence
        val track = CaptionTrack(id(), listOf(CaptionCue(id(), "H\u0301H", 100_500, 200_500)))
        val project = base.copy(sequence = EditSequence(sequence.id, sequence.sources, sequence.clips,
            CanvasVisual(), captionTrack = track))
        val approval = SubtitleApproval(project, 3, SubtitleFormat.WEBVTT, confirmed = true)
        val requestId = id()
        val pending = EditorSession(projectId = project.id, picker = Picker.SUBTITLE_EXPORT,
            pendingProjectId = project.id, subtitleApproval = approval, subtitleExportRequestId = requestId)
        journal.save(pending)
        val restored = EditorJournal(context).load()
        assertEquals(pending, restored)
        assertEquals(requestId, restored.subtitleExportRequestId)
        assertEquals(approval.text, restored.subtitleApproval!!.text)
        assertEquals(approval.sha256, restored.subtitleApproval!!.sha256)
        assertEquals(1, restored.subtitleApproval!!.serialization.roundedCueCount)
        assertEquals(500L, restored.subtitleApproval!!.serialization.maxRoundingUs)
        assertThrows(IllegalArgumentException::class.java) { pending.copy(subtitleExportRequestId = null) }
        assertThrows(IllegalArgumentException::class.java) {
            pending.copy(subtitleApproval = approval.copy(confirmed = false))
        }
        assertThrows(IllegalArgumentException::class.java) {
            pending.copy(pendingSubtitleImport = PendingSubtitleImport(request(), "content://subtitles/input", 65, false))
        }
        assertThrows(IllegalArgumentException::class.java) {
            pending.copy(subtitleApproval = null)
        }
        assertEquals(100_500L, restored.subtitleApproval!!.project.sequence.captionTrack!!.cues.single().startUs)
    }

    private fun request() = SubtitlePickerContext(id(), 7, id(), id(), id(), SubtitleFormat.SRT,
        List(CaptionTrack.MAX_CUES) { id() })
    private fun file() = File(root, "editor-session.json")
    private fun id() = UUID.randomUUID().toString()
}
