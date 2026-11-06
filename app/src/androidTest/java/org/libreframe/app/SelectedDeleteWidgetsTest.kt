package org.libreframe.app

import android.os.Bundle
import android.widget.TextView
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
class SelectedDeleteWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false

    @Before fun openHost() {
        check(!ExportJobs.get(context).isBusy)
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun restoreHost() {
        try { scenario?.close() } finally {
            if (journalCaptured) {
                val file = File(context.filesDir, "editor-session.json")
                originalJournal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test fun entryAndReviewUseAccessibleGridActionsAndApplyRequiresANativeFrameReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            segment.bind(SelectedSegmentUiState(edit))
            val entry = segment.findViewById<MaterialButton>(R.id.segment_delete)
            assertEquals(activity.getString(R.string.selected_delete_entry), entry.text.toString())
            assertTrue(entry.isEnabled)
            assertTrue(entry.minHeight >= activity.editorDp(48))
            assertTrue(entry.parent is EditorActionGrid)
            var entered = false
            segment.onDelete = { entered = true }
            entry.performClick()
            assertTrue(entered)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(entry.isEnabled)
            val first = edit.project.sequence.clips.first()
            val sequence = edit.project.sequence
            val final = ProjectEditState(edit.project.copy(sequence = EditSequence(sequence.id, sequence.sources,
                listOf(first), sequence.canvas)),
                selectedClipId = first.id)
            segment.bind(SelectedSegmentUiState(final))
            assertFalse(entry.isEnabled)

            val view = SelectedDeleteEditorView(activity)
            val state = SelectedDeleteEditorUiState("0.4 → 0.2 s", false, false, true, true, false, null, null)
            view.bind(state)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_review).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            for (resource in listOf(R.id.selected_delete_review, R.id.selected_delete_apply, R.id.selected_delete_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun openingIsOnlyAProposalWithExactOneDecimalDurationAndRightSurvivor() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedDeleteEditorView(activity)
            val controller = controller(activity, view, edit)
            controller.start()
            assertEquals(activity.getString(R.string.selected_delete_summary, 2, 3, "0.4", "0.2", 2, 2),
                view.findViewById<TextView>(R.id.selected_delete_summary).text.toString())
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_delete_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            assertNull(view.image.drawable)
            val captured = controller.capture()
            assertEquals(edit.project.id, captured.getString("selectedDeleteProjectId"))
            assertEquals(edit.revision, captured.getLong("selectedDeleteExpectedRevision"))
            assertEquals(edit.selectedClipId, captured.getString("selectedDeleteClipId"))
            assertFalse(captured.getBoolean("selectedDeleteSubmitted"))
            assertNotNull(captured.getString("selectedDeleteOperationId"))
            var returned: ProjectEditState? = null
            val backController = SelectedDeleteEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
                SelectedDeleteEditorView(activity), edit, Mutex(), { fail("Opening must not save.") }, { returned = it })
            backController.leave()
            assertEquals(edit, returned)
            controller.close()
            backController.close()
        }
    }

    @Test fun staleSubmittedBundleKeepsOriginalIdentityWithoutOpeningSourcesOrRebasing() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val originalClip = edit.project.sequence.clips.first().id
            val operation = id()
            val saved = recovery(edit, operation).apply {
                putString("selectedDeleteClipId", originalClip)
                putLong("selectedDeleteExpectedRevision", 21)
                putBoolean("selectedDeleteSubmitted", true)
            }
            val controller = controller(activity, SelectedDeleteEditorView(activity), edit, saved)
            val recovered = controller.capture()
            assertEquals(edit.project.id, recovered.getString("selectedDeleteProjectId"))
            assertEquals(21L, recovered.getLong("selectedDeleteExpectedRevision"))
            assertEquals(originalClip, recovered.getString("selectedDeleteClipId"))
            assertEquals(operation, recovered.getString("selectedDeleteOperationId"))
            assertTrue(recovered.getBoolean("selectedDeleteSubmitted"))
            assertEquals(saved.getString("selectedDeleteSummary"), recovered.getString("selectedDeleteSummary"))
            controller.close()
        }
    }

    @Test fun malformedProposalStaysIntactAndCannotEnableReviewOrApply() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val operation = id()
            val saved = recovery(edit, operation).apply { putLong("selectedDeleteExpectedRevision", -1) }
            val view = SelectedDeleteEditorView(activity)
            val controller = controller(activity, view, edit, saved)
            controller.start()
            val recovered = controller.capture()
            assertEquals(-1L, recovered.getLong("selectedDeleteExpectedRevision"))
            assertEquals(operation, recovered.getString("selectedDeleteOperationId"))
            assertEquals(edit.selectedClipId, recovered.getString("selectedDeleteClipId"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_delete_back).isEnabled)
            assertNull(view.image.drawable)
            controller.close()
        }
    }

    @Test fun restoredSavedScreenNeverCreatesASecondDeletionForTheSurvivor() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = Bundle().apply {
                putBoolean("selectedDeleteEditorOpen", true)
                putBoolean("selectedDeleteSaved", true)
                putString("selectedDeleteSummary", "Saved 0.4 → 0.2 s")
            }
            val view = SelectedDeleteEditorView(activity)
            val controller = controller(activity, view, edit, saved)
            controller.start()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_delete_apply).isEnabled)
            assertTrue(controller.capture().getBoolean("selectedDeleteSaved"))
            assertFalse(controller.capture().containsKey("selectedDeleteOperationId"))
            assertEquals("Saved 0.4 → 0.2 s", view.findViewById<TextView>(R.id.selected_delete_summary).text.toString())
            assertEquals(activity.getString(R.string.selected_delete_saved),
                view.findViewById<TextView>(R.id.selected_delete_status).text.toString())
            controller.close()
        }
    }

    private fun controller(activity: MainActivity, view: SelectedDeleteEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        SelectedDeleteEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, saved)

    private fun recovery(edit: ProjectEditState, operation: String) = Bundle().apply {
        putBoolean("selectedDeleteEditorOpen", true)
        putString("selectedDeleteProjectId", edit.project.id)
        putLong("selectedDeleteExpectedRevision", edit.revision)
        putString("selectedDeleteOperationId", operation)
        putString("selectedDeleteClipId", edit.selectedClipId)
        putString("selectedDeleteSummary", "Original deletion summary")
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/delete-widget", "delete.mp4", 300_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 100_000, 200_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 200_000, 300_000, 300_000))
        val project = EditProject(id(), "Delete", EditSequence(id(), listOf(source), clips, CanvasVisual()))
        return ProjectEditState(project, selectedClipId = clips[1].id)
    }

    private fun id() = UUID.randomUUID().toString()
}
