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
class SelectedDuplicateWidgetsTest {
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

    @Test fun groupedEntryHasBusyPendingSelectionGuardsAndApplyRequiresANativeFrameReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val duplicate = segment.findViewById<MaterialButton>(R.id.segment_duplicate)
            segment.bind(SelectedSegmentUiState(edit))
            assertTrue(duplicate.isEnabled)
            assertTrue(duplicate.parent is EditorActionGrid)
            assertSame(segment.findViewById<MaterialButton>(R.id.segment_split_shown).parent, duplicate.parent)
            assertTrue(duplicate.minHeight >= activity.editorDp(48))
            var clicks = 0
            segment.onDuplicate = { clicks++ }
            duplicate.performClick()
            assertEquals(1, clicks)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(duplicate.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, pendingSpeed = PendingSegmentSpeed(edit.project.id, edit.revision,
                edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
            assertFalse(duplicate.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project, selectedClipId = null)))
            assertFalse(duplicate.isEnabled)
            val sequence = edit.project.sequence
            val one = ProjectEditState(edit.project.copy(sequence = EditSequence(sequence.id, sequence.sources,
                listOf(sequence.clips.first()), sequence.canvas)))
            segment.bind(SelectedSegmentUiState(one))
            assertTrue(duplicate.isEnabled)

            val view = SelectedDuplicateEditorView(activity)
            val state = SelectedDuplicateEditorUiState("A,B,Bcopy,C", false, false, true, true, false, null, null)
            view.bind(state)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph native receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_review).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            for (resource in listOf(R.id.selected_duplicate_review, R.id.selected_duplicate_apply, R.id.selected_duplicate_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun openingShowsOneDecimalBeforeAfterAndCopiedVersusFixedProjectClockPolicyWithoutSaving() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedDuplicateEditorView(activity)
            val controller = controller(activity, view, edit)
            controller.start()
            val bundle = controller.capture()
            val duplicate = requireNotNull(bundle.getString("selectedDuplicateDuplicateClipId"))
            val expected = duplicateProject(edit.project, edit.selectedClipId!!, duplicate)
            val summary = view.findViewById<TextView>(R.id.selected_duplicate_summary).text.toString()
            assertEquals(sequenceDuplicateSummary(expected, duplicate), summary)
            assertTrue(summary.contains("0.4 s before → 0.6 s after"))
            assertTrue(summary.contains("Copied exactly: source range, speed, picture and sound"))
            assertTrue(summary.contains("Not copied or moved: project-clock title, music and PNG"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_duplicate_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            assertNull(view.image.drawable)
            assertEquals(edit.project.id, bundle.getString("selectedDuplicateProjectId"))
            assertEquals(edit.revision, bundle.getLong("selectedDuplicateExpectedRevision"))
            assertEquals(edit.selectedClipId, bundle.getString("selectedDuplicateClipId"))
            assertNotEquals(edit.selectedClipId, duplicate)
            assertFalse(bundle.getBoolean("selectedDuplicateSubmitted"))
            assertNotNull(bundle.getString("selectedDuplicateOperationId"))
            controller.close()
        }
    }

    @Test fun staleSubmittedAndMalformedBundlesKeepOriginalIdentitiesAndNeverAllocateAReplacement() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val operation = id()
            val duplicate = id()
            val bundle = recovery(edit, operation, duplicate).apply {
                putLong("selectedDuplicateExpectedRevision", 21)
                putBoolean("selectedDuplicateSubmitted", true)
            }
            val controller = controller(activity, SelectedDuplicateEditorView(activity), edit, bundle)
            val recovered = controller.capture()
            assertEquals(21L, recovered.getLong("selectedDuplicateExpectedRevision"))
            assertEquals(operation, recovered.getString("selectedDuplicateOperationId"))
            assertEquals(edit.selectedClipId, recovered.getString("selectedDuplicateClipId"))
            assertEquals(duplicate, recovered.getString("selectedDuplicateDuplicateClipId"))
            assertTrue(recovered.getBoolean("selectedDuplicateSubmitted"))
            controller.close()
            val malformed = recovery(edit, operation, duplicate).apply { remove("selectedDuplicateDuplicateClipId") }
            val view = SelectedDuplicateEditorView(activity)
            val broken = controller(activity, view, edit, malformed)
            broken.start()
            assertEquals(operation, broken.capture().getString("selectedDuplicateOperationId"))
            assertFalse(broken.capture().containsKey("selectedDuplicateDuplicateClipId"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_duplicate_back).isEnabled)
            broken.close()
        }
    }

    @Test fun restoredSavedScreenNeverCreatesASecondDuplication() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = Bundle().apply {
                putBoolean("selectedDuplicateEditorOpen", true)
                putBoolean("selectedDuplicateSaved", true)
                putString("selectedDuplicateSummary", "Saved A,B,Bcopy,C")
            }
            val view = SelectedDuplicateEditorView(activity)
            val controller = controller(activity, view, edit, saved)
            controller.start()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            assertTrue(controller.capture().getBoolean("selectedDuplicateSaved"))
            assertFalse(controller.capture().containsKey("selectedDuplicateOperationId"))
            assertFalse(controller.capture().containsKey("selectedDuplicateDuplicateClipId"))
            assertEquals("Saved A,B,Bcopy,C", view.findViewById<TextView>(R.id.selected_duplicate_summary).text.toString())
            assertEquals(activity.getString(R.string.selected_duplicate_saved),
                view.findViewById<TextView>(R.id.selected_duplicate_status).text.toString())
            controller.close()
        }
    }

    @Test fun unsubmittedRecreationRetainsAllocatedIdentityButNeverRetainsAFrameReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val first = controller(activity, SelectedDuplicateEditorView(activity), edit)
            val captured = first.capture()
            first.close()
            val view = SelectedDuplicateEditorView(activity)
            val recreated = controller(activity, view, edit, captured)
            recreated.start()
            val restored = recreated.capture()
            assertEquals(captured.getString("selectedDuplicateDuplicateClipId"), restored.getString("selectedDuplicateDuplicateClipId"))
            assertEquals(captured.getString("selectedDuplicateOperationId"), restored.getString("selectedDuplicateOperationId"))
            assertEquals(captured.getString("selectedDuplicateClipId"), restored.getString("selectedDuplicateClipId"))
            assertFalse(restored.getBoolean("selectedDuplicateSubmitted"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_duplicate_apply).isEnabled)
            assertNull(view.image.drawable)
            recreated.close()
        }
    }

    private fun controller(activity: MainActivity, view: SelectedDuplicateEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        SelectedDuplicateEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, saved)

    private fun recovery(edit: ProjectEditState, operation: String, duplicate: String) = Bundle().apply {
        putBoolean("selectedDuplicateEditorOpen", true)
        putString("selectedDuplicateProjectId", edit.project.id)
        putLong("selectedDuplicateExpectedRevision", edit.revision)
        putString("selectedDuplicateOperationId", operation)
        putString("selectedDuplicateClipId", edit.selectedClipId)
        putString("selectedDuplicateDuplicateClipId", duplicate)
        putString("selectedDuplicateSummary", "Original duplicate summary")
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/duplicate-widget", "duplicate.mp4", 600_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000))
        return ProjectEditState(EditProject(id(), "Duplicate", EditSequence(id(), listOf(source), clips, CanvasVisual())),
            selectedClipId = clips[1].id)
    }

    private fun id() = UUID.randomUUID().toString()
}
