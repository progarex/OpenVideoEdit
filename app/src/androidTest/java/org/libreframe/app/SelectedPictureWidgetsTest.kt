package org.libreframe.app

import android.os.Bundle
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.Button
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SelectedPictureWidgetsTest {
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

    @Test fun selectedInspectorReusesPictureAdjustAndCannotNavigateToGlobalCanvas() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedPictureEditorView(activity)
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 7)
            val inspector = VisualInspectorUiState(token, CanvasVisual(), ClipVisual(), 640, 480)
            view.bind(SelectedPictureEditorUiState(edit, inspector, false, false, false, false, false, false, null, null))
            assertNull(view.inspector.findViewById<View>(R.id.editor_visual_canvas))
            view.inspector.selectSection(VisualInspectorSection.CANVAS)
            assertEquals(VisualInspectorSection.PICTURE, view.inspector.currentSection)
            assertEquals(View.GONE, view.findViewById<View>(R.id.editor_visual_apply).visibility)
            assertEquals(View.GONE, view.findViewById<View>(R.id.editor_visual_cancel).visibility)
            view.inspector.selectSection(VisualInspectorSection.ADJUST)
            assertEquals(View.GONE, view.findViewById<View>(R.id.editor_visual_compare).visibility)
            var candidate: VisualInspectorCandidate? = null
            view.inspector.onCandidateChanged = { candidate = it }
            view.inspector.selectSection(VisualInspectorSection.PICTURE)
            view.findViewById<MaterialButton>(R.id.editor_visual_rotate_right).performClick()
            assertEquals(edit.selectedClipId, candidate!!.token.selectedClipId)
            assertEquals(90, candidate!!.clip.rotationDegrees)
            assertEquals(CanvasVisual(), candidate!!.canvas)
            for (id in listOf(R.id.selected_picture_review, R.id.selected_picture_apply, R.id.selected_picture_discard,
                R.id.selected_picture_back, R.id.selected_picture_undo, R.id.selected_picture_redo)) {
                assertTrue(view.findViewById<MaterialButton>(id).minHeight >= activity.editorDp(48))
            }
            val oldInspector = VisualInspectorView(activity)
            oldInspector.bind(inspector)
            assertNotNull(oldInspector.findViewById<View>(R.id.editor_visual_canvas))
            oldInspector.selectSection(VisualInspectorSection.CANVAS)
            assertEquals(VisualInspectorSection.CANVAS, oldInspector.currentSection)
        }
    }

    @Test fun invalidRawSurvivesBindingAndApplyNeedsCurrentReviewedFrame() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedPictureEditorView(activity)
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId)
            val candidate = VisualInspectorCandidate(token, CanvasVisual(), ClipVisual(scale = 1.25))
            val inspector = VisualInspectorUiState(token, CanvasVisual(), ClipVisual(), 640, 480,
                candidate = candidate, saveState = EditorWidgetSaveState.DRAFT,
                rawValues = mapOf(VisualNumericField.EXPOSURE to "-"), recoverRawInput = true)
            val state = SelectedPictureEditorUiState(edit, inspector, true, false, false, false, false, false, null, null)
            view.bind(state)
            view.bind(state)
            assertEquals("-", view.findViewById<TextInputEditText>(R.id.editor_visual_exposure_input).text.toString())
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
            view.bind(state.copy(canApply = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
            val valid = state.copy(inspector = inspector.copy(rawValues = emptyMap()), canReview = true)
            view.bind(valid)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_picture_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
            view.bind(valid.copy(canApply = true, frameReceipt = "Current graph/revision/selection/generation checked"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
        }
    }

    @Test fun bundleRetainsOriginalRevisionSelectionOperationAndInvalidInputWithoutNativeAccess() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val oldId = edit.project.sequence.clips.first().id
            val operation = id()
            val saved = recovery(edit, operation).apply {
                putString("selectedPictureClipId", oldId)
                putLong("selectedPictureExpectedRevision", 21)
                putBundle("selectedPictureRaw", Bundle().apply { putString(VisualNumericField.EXPOSURE.name, "-") })
                putBoolean("selectedPictureSubmitted", true)
                putBoolean("selectedPictureAdoptDefaultCanvas", true)
            }
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            var acknowledged = false
            val controller = SelectedPictureEditorController(activity, editor, SelectedPictureEditorView(activity),
                edit, Mutex(), { acknowledged = true }, {}, saved)
            val recovered = controller.capture()
            assertFalse(acknowledged)
            assertEquals(21L, recovered.getLong("selectedPictureExpectedRevision"))
            assertEquals(oldId, recovered.getString("selectedPictureClipId"))
            assertEquals(operation, recovered.getString("selectedPictureOperationId"))
            assertEquals("-", recovered.getBundle("selectedPictureRaw")!!.getString(VisualNumericField.EXPOSURE.name))
            assertTrue(recovered.getBoolean("selectedPictureSubmitted"))
            assertTrue(recovered.getBoolean("selectedPictureAdoptDefaultCanvas"))
            assertEquals(edit.selectedClipId, edit.project.sequence.clips.last().id)
            controller.close()
        }
    }

    @Test fun malformedProposalStaysIntactAndDoesNotSilentlyBecomeTheSavedPicture() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = recovery(edit, id()).apply { putString("selectedPictureVisual", "not-json") }
            val view = SelectedPictureEditorView(activity)
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val controller = SelectedPictureEditorController(activity, editor, view, edit, Mutex(), {}, {}, saved)
            assertEquals("not-json", controller.capture().getString("selectedPictureVisual"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_picture_review).isEnabled)
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_picture_discard).isEnabled)
            assertTrue(controller.diagnostics().contains("restore="))
            controller.close()
        }
    }

    @Test fun freshNullCanvasCanDraftButDecliningExistingConfirmationKeepsOriginalGraphAndProposal() {
        var controller: SelectedPictureEditorController? = null
        var operation: String? = null
        lateinit var initial: ProjectEditState
        scenario!!.onActivity { activity ->
            initial = edit(canvas = null)
            val view = SelectedPictureEditorView(activity)
            controller = SelectedPictureEditorController(activity, ViewModelProvider(activity)[EditorViewModel::class.java],
                view, initial, Mutex(), { fail("Canvas consent must not save the graph.") }, {})
            val rotate = view.findViewById<MaterialButton>(R.id.editor_visual_rotate_right)
            assertTrue(rotate.isEnabled)
            rotate.performClick()
            val raw = controller!!.capture()
            operation = raw.getString("selectedPictureOperationId")
            assertFalse(raw.getBoolean("selectedPictureAdoptDefaultCanvas"))
            assertNull(view.findViewById<View>(R.id.editor_visual_canvas))
            view.onReview!!.invoke()
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        scenario!!.onActivity {
            val keep = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull {
                it.findViewById<Button>(android.R.id.button2)
            }
            assertNotNull("The actual default-canvas confirmation must be shown.", keep)
            assertEquals(context.getString(R.string.editor_ui_keep_editing), keep!!.text.toString())
            assertTrue(keep.performClick())
        }
        instrumentation.waitForIdleSync()
        scenario!!.onActivity {
            val raw = controller!!.capture()
            assertEquals(operation, raw.getString("selectedPictureOperationId"))
            assertEquals(initial.revision, raw.getLong("selectedPictureExpectedRevision"))
            assertEquals(initial.selectedClipId, raw.getString("selectedPictureClipId"))
            assertFalse(raw.getBoolean("selectedPictureAdoptDefaultCanvas"))
            assertEquals(90, VisualProjectJson.decodeVisual(org.json.JSONObject(
                raw.getString("selectedPictureVisual")!!)).rotationDegrees)
            assertNull(initial.project.sequence.canvas)
            controller!!.close()
        }
    }

    private fun recovery(edit: ProjectEditState, operation: String) = Bundle().apply {
        putBoolean("selectedPictureEditorOpen", true)
        putString("selectedPictureProjectId", edit.project.id)
        putLong("selectedPictureExpectedRevision", edit.revision)
        putString("selectedPictureClipId", edit.selectedClipId)
        putString("selectedPictureOperationId", operation)
        putString("selectedPictureVisual", VisualProjectJson.visual(ClipVisual(scale = 1.25)).toString())
        putString("selectedPictureCanvas", VisualProjectJson.canvas(CanvasVisual()).toString())
        putBoolean("selectedPictureExplicitCanvas", true)
    }

    private fun edit(canvas: CanvasVisual? = CanvasVisual()): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/picture", "picture.mp4", 2_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0),
            SequenceClip(id(), source.id, 1_000_000, 2_000_000, 1_000_000))
        val project = EditProject(id(), "Picture", EditSequence(id(), listOf(source), clips, canvas))
        return ProjectEditState(project, selectedClipId = clips.last().id)
    }

    private fun id() = UUID.randomUUID().toString()
}
