package org.libreframe.app

import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SelectedAppendWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false
    private val createdProjects = mutableListOf<String>()

    @Before fun openHost() {
        check(!ExportJobs.get(context).isBusy)
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun restoreHost() {
        try {
            scenario?.close()
            EditorJournal(context).save(EditorSession())
            createdProjects.forEach { ProjectStore(context).delete(it) }
        } finally {
            if (journalCaptured) {
                val file = File(context.filesDir, "editor-session.json")
                originalJournal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test fun accessibleEntryCurrentVideoSourceCapAndNativeReceiptGateUseExplicitButtons() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val entry = segment.findViewById<MaterialButton>(R.id.segment_append_video)
            segment.bind(SelectedSegmentUiState(edit))
            assertTrue(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(entry.isEnabled)
            val second = EditCommands.apply(edit, 0, "append", EditAction.AppendVideo(incoming(), id()))
            segment.bind(SelectedSegmentUiState(second))
            assertFalse(entry.isEnabled)
            val view = SelectedAppendEditorView(activity)
            val ui = SelectedAppendEditorUiState("Incoming 1,000,000 us; total 1,200,000 us",
                false, false, false, true, true, true, null, null)
            view.bind(ui)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            view.bind(ui.copy(frameReceipt = "Current native complete-graph incoming-segment frame"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            view.bind(ui.copy(busy = true, frameReceipt = "Old frame"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            for (resource in listOf(R.id.selected_append_choose, R.id.selected_append_cancel,
                R.id.selected_append_review, R.id.selected_append_apply, R.id.selected_append_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun requestOwnedRecoveryKeepsOperationRevisionSourceClipAndPickerIdsButNeverNativeReceipt() {
        scenario!!.onActivity { activity ->
            val owner = ViewModelProvider(activity)[EditorViewModel::class.java]
            val state = persist(owner)
            val request = owner.beginVideoAppendSelection(state.project.id)
            val first = controller(activity, owner, SelectedAppendEditorView(activity), state)
            val captured = first.capture()
            first.close()
            assertEquals(request.operationId, captured.getString("selectedAppendOperation"))
            assertEquals(request.sourceId, captured.getString("selectedAppendSourceId"))
            assertEquals(request.clipId, captured.getString("selectedAppendClipId"))
            assertEquals(request.requestId, captured.getString("selectedAppendRequestId"))
            assertEquals(request.expectedRevision, captured.getLong("selectedAppendExpectedRevision"))
            val view = SelectedAppendEditorView(activity)
            val restored = controller(activity, owner, view, state, captured)
            assertEquals(request, owner.session.videoAppendPicker)
            assertEquals(captured.getString("selectedAppendOperation"), restored.capture().getString("selectedAppendOperation"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            assertNull(view.image.drawable)
            restored.close()
            val malformed = Bundle(captured).apply { remove("selectedAppendSourceId") }
            val blocked = SelectedAppendEditorView(activity)
            val broken = controller(activity, owner, blocked, state, malformed)
            assertFalse(blocked.findViewById<MaterialButton>(R.id.selected_append_choose).isEnabled)
            assertFalse(blocked.findViewById<MaterialButton>(R.id.selected_append_review).isEnabled)
            assertFalse(blocked.findViewById<MaterialButton>(R.id.selected_append_apply).isEnabled)
            assertFalse(broken.capture().containsKey("selectedAppendSourceId"))
            broken.close()
            assertEquals(GrantCleanup.NONE, owner.discardVideoAppendSelection())
        }
    }

    @Test fun olderStaleMissingOfferedFlagsAndExistingSourceResultsNeverAcquireOrResetTheProject() {
        scenario!!.onActivity { activity ->
            val owner = ViewModelProvider(activity)[EditorViewModel::class.java]
            val state = persist(owner)
            val request = owner.beginVideoAppendSelection(state.project.id)
            val uri = Uri.parse("content://append/unaccepted-${id()}")
            assertFalse(owner.media.access.hasReadGrant(uri))
            assertThrows(IllegalStateException::class.java) { owner.completeVideoAppendSelection(id(), uri, 65) }
            assertThrows(IllegalArgumentException::class.java) { owner.completeVideoAppendSelection(request.requestId, uri, 1) }
            assertThrows(IllegalArgumentException::class.java) {
                owner.completeVideoAppendSelection(request.requestId, Uri.parse(state.project.videoSources.single().uri), 65)
            }
            assertEquals(request, owner.session.videoAppendPicker)
            assertEquals(state, owner.loadSegmentState(state.project.id))
            assertFalse(owner.media.access.hasReadGrant(uri))
            val changed = owner.projects.selectClip(state.project.id, state.revision, "external-selection",
                state.project.sequence.clips.last().id)
            assertThrows(IllegalStateException::class.java) {
                owner.completeVideoAppendSelection(request.requestId, uri, 65)
            }
            assertEquals(changed, owner.loadSegmentState(state.project.id))
            assertEquals(request, owner.session.videoAppendPicker)
            assertNull(owner.session.pendingVideoAppend)
            assertFalse(owner.media.access.hasReadGrant(uri))
            assertEquals(GrantCleanup.NONE, owner.discardVideoAppendSelection())
            assertEquals(changed, owner.loadSegmentState(state.project.id))
        }
    }

    private fun controller(activity: MainActivity, owner: EditorViewModel, view: SelectedAppendEditorView,
        state: ProjectEditState, saved: Bundle? = null) =
        SelectedAppendEditorController(activity, owner, view, state, Mutex(), {}, {}, {}, saved)
    private fun persist(owner: EditorViewModel): ProjectEditState {
        val state = edit()
        createdProjects += state.project.id
        return owner.projects.create(state.project)
    }
    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://append/widget-${id()}", "a.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0), SequenceClip(id(), source.id, 200_000, 300_000, 100_000))
        return ProjectEditState(EditProject(id(), "Append widgets", EditSequence(id(), listOf(source), clips)))
    }
    private fun incoming() = ProjectSource(id(), "content://append/widget-${id()}", "b.mp4", 1_000_000)
    private fun id() = UUID.randomUUID().toString()
}
