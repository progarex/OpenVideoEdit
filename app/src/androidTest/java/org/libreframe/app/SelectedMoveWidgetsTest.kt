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
class SelectedMoveWidgetsTest {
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

    @Test fun groupedMoveEntriesHaveBoundaryBusyAndPendingGuardsAndApplyRequiresANativeFrameReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val earlier = segment.findViewById<MaterialButton>(R.id.segment_move_earlier)
            val later = segment.findViewById<MaterialButton>(R.id.segment_move_later)
            segment.bind(SelectedSegmentUiState(edit))
            assertTrue(earlier.isEnabled)
            assertTrue(later.isEnabled)
            assertTrue(earlier.parent is EditorActionGrid)
            assertSame(earlier.parent, later.parent)
            assertTrue(earlier.minHeight >= activity.editorDp(48))
            assertTrue(later.minHeight >= activity.editorDp(48))
            var direction = 0
            segment.onMove = { direction = it }
            earlier.performClick()
            assertEquals(-1, direction)
            later.performClick()
            assertEquals(1, direction)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(earlier.isEnabled)
            assertFalse(later.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, pendingSpeed = PendingSegmentSpeed(edit.project.id, edit.revision,
                edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
            assertFalse(earlier.isEnabled)
            assertFalse(later.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project,
                selectedClipId = edit.project.sequence.clips.first().id)))
            assertFalse(earlier.isEnabled)
            assertTrue(later.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project,
                selectedClipId = edit.project.sequence.clips.last().id)))
            assertTrue(earlier.isEnabled)
            assertFalse(later.isEnabled)

            val view = SelectedMoveEditorView(activity)
            val state = SelectedMoveEditorUiState("A,C,B", false, false, true, true, false, null, null)
            view.bind(state)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_review).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            for (resource in listOf(R.id.selected_move_review, R.id.selected_move_apply, R.id.selected_move_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun openingKeepsExactCandidateOrderIntervalAndUnsubmittedOriginalOperationWithoutSaving() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedMoveEditorView(activity)
            val controller = controller(activity, view, edit)
            controller.start()
            val expected = moveProject(edit.project, edit.selectedClipId!!, 2)
            val summary = view.findViewById<TextView>(R.id.selected_move_summary).text.toString()
            assertEquals(sequenceMoveSummary(expected, edit.selectedClipId), summary)
            assertTrue(summary.contains("[200000, 400000) us"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_move_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            assertNull(view.image.drawable)
            val bundle = controller.capture()
            assertEquals(edit.project.id, bundle.getString("selectedMoveProjectId"))
            assertEquals(edit.revision, bundle.getLong("selectedMoveExpectedRevision"))
            assertEquals(edit.selectedClipId, bundle.getString("selectedMoveClipId"))
            assertEquals(2, bundle.getInt("selectedMoveTargetIndex"))
            assertFalse(bundle.getBoolean("selectedMoveSubmitted"))
            assertNotNull(bundle.getString("selectedMoveOperationId"))
            controller.close()
        }
    }

    @Test fun staleSubmittedAndMalformedBundlesKeepOriginalIdentitiesAndNeverRebaseTargetIndex() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val operation = id()
            val bundle = recovery(edit, operation).apply {
                putLong("selectedMoveExpectedRevision", 21)
                putBoolean("selectedMoveSubmitted", true)
                putInt("selectedMoveTargetIndex", 0)
            }
            val controller = controller(activity, SelectedMoveEditorView(activity), edit, bundle)
            val recovered = controller.capture()
            assertEquals(21L, recovered.getLong("selectedMoveExpectedRevision"))
            assertEquals(operation, recovered.getString("selectedMoveOperationId"))
            assertEquals(edit.selectedClipId, recovered.getString("selectedMoveClipId"))
            assertEquals(0, recovered.getInt("selectedMoveTargetIndex"))
            assertTrue(recovered.getBoolean("selectedMoveSubmitted"))
            controller.close()
            val malformed = recovery(edit, operation).apply { remove("selectedMoveTargetIndex") }
            val view = SelectedMoveEditorView(activity)
            val broken = controller(activity, view, edit, malformed)
            broken.start()
            assertEquals(operation, broken.capture().getString("selectedMoveOperationId"))
            assertFalse(broken.capture().containsKey("selectedMoveTargetIndex"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_move_back).isEnabled)
            broken.close()
        }
    }

    @Test fun restoredSavedScreenNeverCreatesASecondMove() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = Bundle().apply {
                putBoolean("selectedMoveEditorOpen", true)
                putBoolean("selectedMoveSaved", true)
                putString("selectedMoveSummary", "Saved A,C,B")
            }
            val view = SelectedMoveEditorView(activity)
            val controller = controller(activity, view, edit, saved)
            controller.start()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_move_apply).isEnabled)
            assertTrue(controller.capture().getBoolean("selectedMoveSaved"))
            assertFalse(controller.capture().containsKey("selectedMoveOperationId"))
            assertEquals("Saved A,C,B", view.findViewById<TextView>(R.id.selected_move_summary).text.toString())
            assertEquals(activity.getString(R.string.selected_move_saved),
                view.findViewById<TextView>(R.id.selected_move_status).text.toString())
            controller.close()
        }
    }

    private fun controller(activity: MainActivity, view: SelectedMoveEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        SelectedMoveEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, 2, saved)

    private fun recovery(edit: ProjectEditState, operation: String) = Bundle().apply {
        putBoolean("selectedMoveEditorOpen", true)
        putString("selectedMoveProjectId", edit.project.id)
        putLong("selectedMoveExpectedRevision", edit.revision)
        putString("selectedMoveOperationId", operation)
        putString("selectedMoveClipId", edit.selectedClipId)
        putInt("selectedMoveTargetIndex", 2)
        putString("selectedMoveSummary", "Original move summary")
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/move-widget", "move.mp4", 600_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000))
        return ProjectEditState(EditProject(id(), "Move", EditSequence(id(), listOf(source), clips, CanvasVisual())),
            selectedClipId = clips[1].id)
    }

    private fun id() = UUID.randomUUID().toString()
}
