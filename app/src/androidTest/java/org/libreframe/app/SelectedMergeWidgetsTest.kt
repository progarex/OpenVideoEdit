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
class SelectedMergeWidgetsTest {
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

    @Test fun entryHasSelectionLastBusyPendingGuardsAndApplyRequiresANativeFrameReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val merge = segment.findViewById<MaterialButton>(R.id.segment_merge_next)
            segment.bind(SelectedSegmentUiState(edit))
            assertEquals("Merge with next (1× only)", merge.text.toString())
            assertTrue(merge.isEnabled)
            var clicks = 0
            segment.onMergeNext = { clicks++ }
            merge.performClick()
            assertEquals(1, clicks)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(merge.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, pendingSpeed = PendingSegmentSpeed(edit.project.id, edit.revision,
                edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
            assertFalse(merge.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project, selectedClipId = null)))
            assertFalse(merge.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project, selectedClipId = edit.project.sequence.clips.last().id)))
            assertFalse(merge.isEnabled)
            val view = SelectedMergeEditorView(activity)
            val state = SelectedMergeEditorUiState("A+B,C", false, false, true, true, false, null, null)
            view.bind(state)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current full-graph merged-left native receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Native receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_review).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            for (resource in listOf(R.id.selected_merge_review, R.id.selected_merge_apply, R.id.selected_merge_back)) {
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun openingKeepsOldRevisionAndBothIdsAndRecreationNeverRetainsANativeFrame() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedMergeEditorView(activity)
            val first = controller(activity, view, edit)
            first.start()
            val bundle = first.capture()
            val left = edit.project.sequence.clips[0].id
            val right = edit.project.sequence.clips[1].id
            assertEquals(edit.project.id, bundle.getString("selectedMergeProjectId"))
            assertEquals(edit.revision, bundle.getLong("selectedMergeExpectedRevision"))
            assertEquals(left, bundle.getString("selectedMergeClipId"))
            assertEquals(right, bundle.getString("selectedMergeRightClipId"))
            assertNotNull(bundle.getString("selectedMergeOperationId"))
            val summary = view.findViewById<TextView>(R.id.selected_merge_summary).text.toString()
            assertEquals(sequenceMergeSummary(mergeNextProject(edit.project, left, right), left, right), summary)
            assertTrue(summary.contains("0.3 s before → 0.3 s after"))
            assertTrue(summary.contains("project-clock title, music and PNG"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            first.close()
            val restoredView = SelectedMergeEditorView(activity)
            val recreated = controller(activity, restoredView, edit, bundle)
            recreated.start()
            val restored = recreated.capture()
            for (key in listOf("selectedMergeProjectId", "selectedMergeOperationId", "selectedMergeClipId", "selectedMergeRightClipId")) {
                assertEquals(bundle.getString(key), restored.getString(key))
            }
            assertEquals(bundle.getLong("selectedMergeExpectedRevision"), restored.getLong("selectedMergeExpectedRevision"))
            assertFalse(restored.getBoolean("selectedMergeSubmitted"))
            assertFalse(restoredView.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            assertNull(restoredView.image.drawable)
            recreated.close()
        }
    }

    @Test fun staleSubmittedAndMalformedRecoveryPreserveExactPayloadWithoutAllocatingANewOperation() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val initial = controller(activity, SelectedMergeEditorView(activity), edit)
            val payload = initial.capture().apply {
                putLong("selectedMergeExpectedRevision", 21)
                putBoolean("selectedMergeSubmitted", true)
            }
            initial.close()
            val restored = controller(activity, SelectedMergeEditorView(activity), edit, payload)
            val captured = restored.capture()
            assertEquals(21L, captured.getLong("selectedMergeExpectedRevision"))
            assertEquals(payload.getString("selectedMergeOperationId"), captured.getString("selectedMergeOperationId"))
            assertEquals(payload.getString("selectedMergeRightClipId"), captured.getString("selectedMergeRightClipId"))
            assertTrue(captured.getBoolean("selectedMergeSubmitted"))
            restored.close()
            val malformed = Bundle(payload).apply { remove("selectedMergeRightClipId") }
            val view = SelectedMergeEditorView(activity)
            val broken = controller(activity, view, edit, malformed)
            broken.start()
            assertEquals(payload.getString("selectedMergeOperationId"), broken.capture().getString("selectedMergeOperationId"))
            assertFalse(broken.capture().containsKey("selectedMergeRightClipId"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_merge_back).isEnabled)
            broken.close()
        }
    }

    @Test fun restoredSuccessDoesNotStageASecondMergeAndIncompatibilityExplainsTheRejectedSubset() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = Bundle().apply {
                putBoolean("selectedMergeEditorOpen", true)
                putString("editorProjectId", edit.project.id)
                putBoolean("selectedMergeSaved", true)
                putString("selectedMergeSummary", "Saved A+B,C")
            }
            val view = SelectedMergeEditorView(activity)
            val restored = controller(activity, view, edit, saved)
            restored.start()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            assertTrue(restored.capture().getBoolean("selectedMergeSaved"))
            assertFalse(restored.capture().containsKey("selectedMergeOperationId"))
            assertFalse(restored.capture().containsKey("selectedMergeRightClipId"))
            restored.close()
            val sequence = edit.project.sequence
            val changed = edit.project.copy(sequence = EditSequence(sequence.id, sequence.sources,
                sequence.clips.mapIndexed { index, clip ->
                    if (index == 1) clip.copy(sourceStartUs = 200_000, sourceEndUs = 300_000) else clip
                }, sequence.canvas))
            val blockedView = SelectedMergeEditorView(activity)
            val blocked = controller(activity, blockedView, ProjectEditState(changed))
            blocked.start()
            assertFalse(blockedView.findViewById<MaterialButton>(R.id.selected_merge_review).isEnabled)
            assertFalse(blockedView.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
            assertTrue(blockedView.findViewById<TextView>(R.id.selected_merge_status).text.toString().contains("MERGE_RANGE"))
            assertFalse(blocked.capture().containsKey("selectedMergeOperationId"))
            blocked.close()
        }
    }

    @Test fun pendingVideoAppendJournalNineBlocksMergeReviewAndCommitBeforeMediaOrMutation() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val before = editor.session
            val request = VideoAppendPickerContext(edit.project.id, edit.revision, id(), id(), id(), id(), edit.selectedClipId)
            val pending = PendingVideoAppendSelection(request, "content://merge/pending-video", 65, false)
            try {
                editor.updateSession(EditorSession(projectId = edit.project.id, pendingVideoAppend = pending))
                val view = SelectedMergeEditorView(activity)
                val controller = controller(activity, view, edit)
                controller.start()
                assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_review).isEnabled)
                assertFalse(view.findViewById<MaterialButton>(R.id.selected_merge_apply).isEnabled)
                val clips = edit.project.sequence.clips
                assertThrows(IllegalStateException::class.java) {
                    editor.reviewSelectedMergeNext(edit.project.id, edit.revision, id(), clips[0].id, clips[1].id)
                }
                val review = SequenceMergeReview(edit.project.id, edit.revision, id(), clips[0].id, clips[1].id,
                    null, null, null, listOf("blocked"), false, "Not reviewed.")
                assertThrows(IllegalStateException::class.java) { editor.commitSelectedMergeNext(review) }
                assertEquals(pending, EditorJournal(context).load().pendingVideoAppend)
                controller.close()
            } finally { editor.updateSession(before) }
        }
    }

    private fun controller(activity: MainActivity, view: SelectedMergeEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        SelectedMergeEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, saved)
    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/merge-widget", "merge.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 100_000, 200_000, 100_000),
            SequenceClip(id(), source.id, 500_000, 600_000, 200_000))
        return ProjectEditState(EditProject(id(), "Merge", EditSequence(id(), listOf(source), clips, CanvasVisual())))
    }
    private fun id() = UUID.randomUUID().toString()
}
