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
class TransitionWidgetsTest {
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

    @Test fun entryAndApplyHavePendingBusyNeighborAndCurrentNativeReceiptGates() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val segment = SelectedSegmentEditorView(activity)
            val entry = segment.findViewById<MaterialButton>(R.id.segment_transition)
            segment.bind(SelectedSegmentUiState(edit))
            assertEquals("Cross-dissolve (0.2 s)", entry.text.toString())
            assertTrue(entry.isEnabled)
            var entered = 0
            segment.onTransition = { entered++ }
            entry.performClick()
            assertEquals(1, entered)
            segment.bind(SelectedSegmentUiState(edit, externallyBusy = true))
            assertFalse(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(edit, pendingSpeed =
                PendingSegmentSpeed(edit.project.id, edit.revision, edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
            assertFalse(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project, selectedClipId = null)))
            assertFalse(entry.isEnabled)
            segment.bind(SelectedSegmentUiState(ProjectEditState(edit.project,
                selectedClipId = edit.project.sequence.clips.last().id)))
            assertFalse(entry.isEnabled)
            val view = TransitionEditorView(activity)
            val state = TransitionEditorUiState("Fixed six-frame candidate", canReview = true, canApply = true)
            view.bind(state)
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Current native mixed-frame receipt"))
            assertTrue(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Native receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_review).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            var removed = 0
            view.onRemove = { removed++ }
            view.bind(state.copy(canReview = false, canApply = false, canRemove = true))
            view.findViewById<MaterialButton>(R.id.transition_remove).performClick()
            assertEquals(1, removed)
            view.bind(state.copy(removal = true))
            assertEquals("Apply removal", view.findViewById<MaterialButton>(R.id.transition_apply).text.toString())
            for (resource in listOf(R.id.transition_review, R.id.transition_apply, R.id.transition_remove, R.id.transition_back))
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
            val routedView = SelectedSegmentEditorView(activity)
            var transitionRoutes = 0
            var mergeRoutes = 0
            val controller = SelectedSegmentEditorController(activity,
                ViewModelProvider(activity)[EditorViewModel::class.java], routedView, edit, Mutex(),
                onState = { fail("Entry navigation must not acknowledge an edit.") },
                onReturnEditor = {}, onBack = {}, onExport = {},
                onMergeNext = { mergeRoutes++ },
                onTransition = { routed ->
                    assertEquals(edit, routed)
                    transitionRoutes++
                })
            try {
                assertNotNull(routedView.onTransition)
                assertTrue(routedView.findViewById<MaterialButton>(R.id.segment_transition).isEnabled)
                routedView.findViewById<MaterialButton>(R.id.segment_transition).performClick()
                assertEquals(1, transitionRoutes)
                assertEquals(0, mergeRoutes)
            } finally { controller.close() }
        }
    }

    @Test fun openingAndBundleRecoveryKeepExactIdentityAndNeverRetainAFrameOrStageAfterSuccess() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = TransitionEditorView(activity)
            val first = controller(activity, view, edit)
            first.start()
            val payload = first.capture()
            assertEquals(edit.revision, payload.getLong("transitionExpectedRevision"))
            assertEquals(edit.project.sequence.clips[0].id, payload.getString("transitionOutgoingClipId"))
            assertEquals(edit.project.sequence.clips[1].id, payload.getString("transitionIncomingClipId"))
            assertFalse(payload.getBoolean("transitionSubmitted"))
            assertFalse(payload.getBoolean("transitionAttempted"))
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            assertTrue(view.findViewById<TextView>(R.id.transition_summary).text.contains("unchanged"))
            first.close()
            val restoredView = TransitionEditorView(activity)
            val restored = controller(activity, restoredView, edit, payload)
            restored.start()
            for (key in listOf("transitionProjectId", "transitionOperationId", "transitionId",
                "transitionOutgoingClipId", "transitionIncomingClipId"))
                assertEquals(payload.getString(key), restored.capture().getString(key))
            assertNull(restoredView.image.drawable)
            assertFalse(restoredView.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            restored.close()
            val stale = Bundle(payload).apply {
                putLong("transitionExpectedRevision", 21)
                putBoolean("transitionSubmitted", true)
            }
            val retained = controller(activity, TransitionEditorView(activity), edit, stale)
            assertEquals(21L, retained.capture().getLong("transitionExpectedRevision"))
            assertTrue(retained.capture().getBoolean("transitionSubmitted"))
            assertEquals(payload.getString("transitionOperationId"), retained.capture().getString("transitionOperationId"))
            retained.close()
            val malformed = Bundle(stale).apply { remove("transitionIncomingClipId") }
            val brokenView = TransitionEditorView(activity)
            val broken = controller(activity, brokenView, edit, malformed)
            broken.start()
            assertEquals(payload.getString("transitionOperationId"), broken.capture().getString("transitionOperationId"))
            assertFalse(broken.capture().containsKey("transitionIncomingClipId"))
            assertFalse(brokenView.findViewById<MaterialButton>(R.id.transition_review).isEnabled)
            assertTrue(brokenView.findViewById<MaterialButton>(R.id.transition_back).isEnabled)
            broken.close()
            val saved = Bundle().apply {
                putBoolean("transitionEditorOpen", true)
                putString("editorProjectId", edit.project.id)
                putBoolean("transitionSaved", true)
                putString("transitionSummary", "Saved")
            }
            val savedView = TransitionEditorView(activity)
            val completed = controller(activity, savedView, edit, saved)
            completed.start()
            assertTrue(completed.capture().getBoolean("transitionSaved"))
            assertFalse(completed.capture().containsKey("transitionOperationId"))
            assertFalse(savedView.findViewById<MaterialButton>(R.id.transition_review).isEnabled)
            assertFalse(savedView.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            assertFalse(savedView.findViewById<MaterialButton>(R.id.transition_remove).isEnabled)
            completed.close()
        }
    }

    @Test fun existingTransitionOffersReviewedRemovalAndPendingAppendBlocksWrappersBeforeMedia() {
        scenario!!.onActivity { activity ->
            val before = edit()
            val clips = before.project.sequence.clips
            val project = transitionProject(before.project,
                TransitionChange(CrossDissolveTransition(id(), clips[0].id, clips[1].id)))
            val edit = ProjectEditState(project, selectedClipId = clips.last().id)
            val view = TransitionEditorView(activity)
            val existing = controller(activity, view, edit)
            existing.start()
            assertTrue(view.findViewById<MaterialButton>(R.id.transition_remove).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
            assertFalse(existing.capture().containsKey("transitionOperationId"))
            existing.close()
            val segment = SelectedSegmentEditorView(activity)
            segment.bind(SelectedSegmentUiState(edit))
            assertTrue(segment.findViewById<MaterialButton>(R.id.segment_transition).isEnabled)
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val journal = editor.session
            val request = VideoAppendPickerContext(edit.project.id, edit.revision, id(), id(), id(), id(), edit.selectedClipId)
            val pending = PendingVideoAppendSelection(request, "content://transition/pending-video", 65, false)
            try {
                editor.updateSession(EditorSession(projectId = edit.project.id, pendingVideoAppend = pending))
                val blockedView = TransitionEditorView(activity)
                val blocked = controller(activity, blockedView, edit)
                blocked.start()
                assertFalse(blockedView.findViewById<MaterialButton>(R.id.transition_remove).isEnabled)
                assertThrows(IllegalStateException::class.java) {
                    editor.reviewTransition(edit.project.id, edit.revision, id(), TransitionChange(null))
                }
                val review = TransitionReview(edit.project.id, edit.revision, id(), TransitionChange(null),
                    null, null, null, listOf("blocked"), false, "Not reviewed.")
                assertThrows(IllegalStateException::class.java) { editor.commitTransition(review) }
                assertEquals(pending, EditorJournal(context).load().pendingVideoAppend)
                blocked.close()
            } finally { editor.updateSession(journal) }
        }
    }

    private fun controller(activity: MainActivity, view: TransitionEditorView, edit: ProjectEditState, saved: Bundle? = null) =
        TransitionEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
            view, edit, Mutex(), { fail("Widget-only checks must not acknowledge an edit.") }, {}, saved)

    private fun edit(): ProjectEditState {
        val outgoing = ProjectSource(id(), "content://fixture/transition-widget-a", "a.mp4", 1_000_000)
        val incoming = ProjectSource(id(), "content://fixture/transition-widget-b", "b.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), outgoing.id, 100_000, 500_000, 0),
            SequenceClip(id(), incoming.id, 100_000, 600_000, 400_000))
        return ProjectEditState(EditProject(id(), "Transition",
            EditSequence(id(), listOf(outgoing, incoming), clips, CanvasVisual())))
    }

    private fun id() = UUID.randomUUID().toString()
}
