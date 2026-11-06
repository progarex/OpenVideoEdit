package org.libreframe.app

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
class SelectedTrimWidgetsTest {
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

    @Test fun entryGuardsPrimaryRailAndNativeReceiptGateUseExistingAccessibleControls() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val entry = segment.findViewById<MaterialButton>(R.id.segment_trim)
            segment.bind(SelectedSegmentUiState(edit))
            assertTrue(entry.isEnabled)
            assertTrue(entry.minHeight >= activity.editorDp(48))
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, pendingSpeed = PendingSegmentSpeed(edit.project.id, 0,
                edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
            assertFalse(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project, selectedClipId = null)))
            assertFalse(entry.isEnabled)

            val view = SelectedTrimEditorView(activity)
            val range = TrimRangeUiState(EditorWidgetToken(edit.project.id, 0, edit.selectedClipId),
                4_000_000, 200_000, 1_200_000, saveState = EditorWidgetSaveState.DRAFT)
            val state = SelectedTrimEditorUiState("2.2 s → 0.4 s", range, false, false, true, true, false, null, null)
            view.bind(state)
            assertSame(view.range.rangeSlider, view.findViewById<android.view.View>(R.id.trim_range))
            assertTrue(view.range.rangeSlider.isEnabled)
            assertFalse(view.range.isExactInputExpanded)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current complete-graph native receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            view.bind(state.copy(submitted = true))
            assertFalse(view.range.startInput.isEnabled)
            assertFalse(view.range.endInput.isEnabled)
            assertFalse(view.range.rangeSlider.isEnabled)
            for (resource in listOf(R.id.selected_trim_review, R.id.selected_trim_apply, R.id.selected_trim_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun rawInvalidRecreationKeepsMillisecondsOriginalOperationRevisionAndExactSourceRange() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val firstView = SelectedTrimEditorView(activity)
            val first = controller(activity, firstView, edit)
            val original = first.capture()
            firstView.range.setExactInputExpanded(true)
            firstView.range.startInput.setText("-")
            firstView.range.endInput.setText("400")
            val captured = first.capture()
            assertEquals("-", captured.getString("selectedTrimRawStart"))
            assertEquals("400", captured.getString("selectedTrimRawEnd"))
            assertTrue(captured.getBoolean("selectedTrimRawEdited"))
            assertEquals(original.getString("selectedTrimOperationId"), captured.getString("selectedTrimOperationId"))
            assertEquals(0L, captured.getLong("selectedTrimExpectedRevision"))
            assertEquals(200_000L, captured.getLong("selectedTrimSourceStartUs"))
            first.close()
            val restoredView = SelectedTrimEditorView(activity)
            val restored = controller(activity, restoredView, edit, captured)
            assertEquals("-", restoredView.range.startInput.text.toString())
            assertEquals("400", restoredView.range.endInput.text.toString())
            assertTrue(restoredView.range.isExactInputExpanded)
            assertEquals(captured.getString("selectedTrimOperationId"), restored.capture().getString("selectedTrimOperationId"))
            assertFalse(restoredView.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            assertNull(restoredView.image.drawable)
            restoredView.range.startInput.setText("300")
            assertEquals("300", restored.capture().getString("selectedTrimRawStart"))
            assertTrue(restoredView.findViewById<MaterialButton>(R.id.selected_trim_review).isEnabled)
            restored.close()
        }
    }

    @Test fun staleSubmittedAndMalformedRecoveryNeverRebaseReplaceIdentityOrPermitInputEdits() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val original = controller(activity, SelectedTrimEditorView(activity), edit)
            val captured = original.capture().apply {
                putLong("selectedTrimExpectedRevision", 21)
                putBoolean("selectedTrimSubmitted", true)
                putString("selectedTrimRawStart", "300")
                putString("selectedTrimRawEnd", "400")
            }
            original.close()
            val submittedView = SelectedTrimEditorView(activity)
            val submitted = controller(activity, submittedView, edit, captured)
            assertEquals(21L, submitted.capture().getLong("selectedTrimExpectedRevision"))
            assertEquals(captured.getString("selectedTrimOperationId"), submitted.capture().getString("selectedTrimOperationId"))
            assertEquals(edit.selectedClipId, submitted.capture().getString("selectedTrimClipId"))
            assertTrue(submitted.capture().getBoolean("selectedTrimSubmitted"))
            assertFalse(submittedView.range.startInput.isEnabled)
            submittedView.range.startInput.setText("500")
            assertEquals("300", submitted.capture().getString("selectedTrimRawStart"))
            assertFalse(submittedView.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            submitted.close()

            val malformed = Bundle(captured).apply { remove("selectedTrimRawEnd") }
            val brokenView = SelectedTrimEditorView(activity)
            val broken = controller(activity, brokenView, edit, malformed)
            assertEquals(captured.getString("selectedTrimOperationId"), broken.capture().getString("selectedTrimOperationId"))
            assertFalse(broken.capture().containsKey("selectedTrimRawEnd"))
            assertFalse(brokenView.findViewById<MaterialButton>(R.id.selected_trim_review).isEnabled)
            assertFalse(brokenView.findViewById<MaterialButton>(R.id.selected_trim_apply).isEnabled)
            assertTrue(brokenView.findViewById<MaterialButton>(R.id.selected_trim_back).isEnabled)
            broken.close()
        }
    }

    private fun controller(activity: MainActivity, view: SelectedTrimEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        SelectedTrimEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, saved)

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/trim-widget", "trim.mp4", 4_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 1_200_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 2_100_000))
        return ProjectEditState(EditProject(id(), "Trim", EditSequence(id(), listOf(source), clips, CanvasVisual())),
            selectedClipId = clips[1].id)
    }
    private fun id() = UUID.randomUUID().toString()
}
