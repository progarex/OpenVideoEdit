package org.libreframe.app

import android.os.Bundle
import android.view.View
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.Slider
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
class SelectedSoundWidgetsTest {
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

    @Test fun sourceOnlyControlsHaveRealRadiosBoundedGainAndAccessibleActions() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val view = SelectedSoundEditorView(activity)
            view.bind(SelectedSoundEditorUiState(edit, ClipAudio(gainMilliDb = -6_125), canReview = true))
            assertNull(view.findViewById<View>(R.id.editor_audio_add))
            assertNull(view.findViewById<View>(R.id.editor_audio_remove))
            val on = view.findViewById<MaterialRadioButton>(R.id.selected_sound_on)
            val muted = view.findViewById<MaterialRadioButton>(R.id.selected_sound_muted)
            assertTrue(on.isChecked)
            assertFalse(muted.isChecked)
            assertTrue(on.minHeight >= activity.editorDp(48))
            assertTrue(muted.minHeight >= activity.editorDp(48))
            val slider = view.findViewById<Slider>(R.id.selected_sound_gain_slider)
            assertEquals(-60f, slider.valueFrom, 0f)
            assertEquals(12f, slider.valueTo, 0f)
            assertTrue(slider.minimumHeight >= activity.editorDp(48))
            assertEquals("-6.125", view.findViewById<TextInputEditText>(R.id.selected_sound_gain_input).text.toString())
            var changed: ClipAudio? = null
            view.onAudioChanged = { changed = it }
            view.onReset = { changed = ClipAudio() }
            muted.performClick()
            assertEquals(ClipAudio(true, -6_125), changed)
            view.findViewById<MaterialButton>(R.id.selected_sound_reset).performClick()
            assertEquals(ClipAudio(), changed)
            for (id in listOf(R.id.selected_sound_review, R.id.selected_sound_apply, R.id.selected_sound_discard,
                R.id.selected_sound_back, R.id.selected_sound_listen, R.id.selected_sound_stop,
                R.id.selected_sound_undo, R.id.selected_sound_redo, R.id.selected_sound_reset)) {
                assertTrue(view.findViewById<MaterialButton>(id).minHeight >= activity.editorDp(48))
            }
        }
    }

    @Test fun invalidRawCannotBeBoundIntoApplyOrListenAndBindingNeverQuantizesAcceptedGain() {
        scenario!!.onActivity { activity ->
            val view = SelectedSoundEditorView(activity)
            val state = SelectedSoundEditorUiState(edit(), ClipAudio(gainMilliDb = -6_125), rawGain = "-",
                hasDraft = true, canReview = true, canApply = true, canListen = true)
            view.bind(state)
            view.bind(state)
            assertEquals("-", view.findViewById<TextInputEditText>(R.id.selected_sound_gain_input).text.toString())
            for (id in listOf(R.id.selected_sound_review, R.id.selected_sound_apply, R.id.selected_sound_listen))
                assertFalse(view.findViewById<MaterialButton>(id).isEnabled)
            view.bind(state.copy(rawGain = "-6.125"))
            assertTrue(view.findViewById<MaterialButton>(R.id.selected_sound_apply).isEnabled)
            assertEquals(-6.125f, view.findViewById<Slider>(R.id.selected_sound_gain_slider).value, 0f)
            view.invalidateReview()
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_sound_apply).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_sound_listen).isEnabled)
        }
    }

    @Test fun bundleRetainsOriginalRevisionSelectionOperationAndSubmittedInvalidRawWithoutSourceAccess() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val operation = id()
            val originalClip = edit.project.sequence.clips.first().id
            val saved = recovery(edit, operation).apply {
                putLong("selectedSoundExpectedRevision", 21)
                putString("selectedSoundClipId", originalClip)
                putString("selectedSoundRawGain", "-")
                putBoolean("selectedSoundSubmitted", true)
            }
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            var acknowledged = false
            val controller = SelectedSoundEditorController(activity, editor, SelectedSoundEditorView(activity),
                edit, Mutex(), { acknowledged = true }, {}, saved)
            val recovered = controller.capture()
            assertTrue(recovered.getBoolean("selectedSoundEditorOpen"))
            assertEquals(21L, recovered.getLong("selectedSoundExpectedRevision"))
            assertEquals(originalClip, recovered.getString("selectedSoundClipId"))
            assertEquals(operation, recovered.getString("selectedSoundOperationId"))
            assertEquals("-", recovered.getString("selectedSoundRawGain"))
            assertTrue(recovered.getBoolean("selectedSoundSubmitted"))
            assertEquals(-6_125, recovered.getInt("selectedSoundGainMilliDb"))
            assertFalse(acknowledged)
            controller.close()
        }
    }

    @Test fun restoredInvalidInputCanBeCorrectedWithoutNativePreviewOrGeometry() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val operation = id()
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val view = SelectedSoundEditorView(activity)
            val controller = SelectedSoundEditorController(activity, editor, view, edit, Mutex(), {}, {},
                recovery(edit, operation).apply { putString("selectedSoundRawGain", "-") })
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_sound_review).isEnabled)
            val input = view.findViewById<TextInputEditText>(R.id.selected_sound_gain_input)
            assertTrue(input.isEnabled)
            input.setText("-12.125")
            val captured = controller.capture()
            assertEquals("-12.125", captured.getString("selectedSoundRawGain"))
            assertEquals(-12_125, captured.getInt("selectedSoundGainMilliDb"))
            assertEquals(operation, captured.getString("selectedSoundOperationId"))
            controller.close()
        }
    }

    @Test fun malformedProposalStaysIntactAndDoesNotBecomeAcceptedSound() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val saved = recovery(edit, id()).apply {
                putInt("selectedSoundGainMilliDb", 12_001)
                putString("selectedSoundRawGain", "original-invalid-raw")
            }
            val view = SelectedSoundEditorView(activity)
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val controller = SelectedSoundEditorController(activity, editor, view, edit, Mutex(), {}, {}, saved)
            val captured = controller.capture()
            assertEquals(12_001, captured.getInt("selectedSoundGainMilliDb"))
            assertEquals("original-invalid-raw", captured.getString("selectedSoundRawGain"))
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_sound_review).isEnabled)
            assertFalse(view.findViewById<MaterialButton>(R.id.selected_sound_apply).isEnabled)
            assertFalse(view.findViewById<TextInputEditText>(R.id.selected_sound_gain_input).isEnabled)
            controller.close()
        }
    }

    private fun recovery(edit: ProjectEditState, operation: String) = Bundle().apply {
        putBoolean("selectedSoundEditorOpen", true)
        putString("selectedSoundProjectId", edit.project.id)
        putLong("selectedSoundExpectedRevision", edit.revision)
        putString("selectedSoundClipId", edit.selectedClipId)
        putString("selectedSoundOperationId", operation)
        putBoolean("selectedSoundMuted", true)
        putInt("selectedSoundGainMilliDb", -6_125)
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/sound", "sound.mp4", 2_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0),
            SequenceClip(id(), source.id, 1_000_000, 2_000_000, 1_000_000))
        val project = EditProject(id(), "Sound", EditSequence(id(), listOf(source), clips, CanvasVisual()))
        return ProjectEditState(project, selectedClipId = clips.last().id)
    }

    private fun id() = UUID.randomUUID().toString()
}
