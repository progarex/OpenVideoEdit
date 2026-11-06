package org.libreframe.app

import android.os.Bundle
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SequenceTitleWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun wrapperReusesRawTitleControlsAndDoesNotSaveOnBindOrOfferSegmentLinkedText() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 5)
            val title = StaticTitle(id(), "H\u0301H", 100_001, 300_001)
            val widget = SequenceTitleEditorView(context)
            var edits = 0
            var applies = 0
            widget.titleEditor.onDraftChanged = { edits++ }
            widget.titleEditor.onApplyRequested = { applies++ }
            val state = TitleEditorUiState(token, title, edit.project.outputDurationUs)
            widget.bind(state, edit, false, false, false, null, null, false)
            widget.bind(state, edit, false, false, false, null, null, false)
            assertEquals(0, edits)
            assertEquals(0, applies)
            assertEquals(title.text, widget.findViewById<TextInputEditText>(R.id.editor_title_text).text.toString())
            assertEquals("100001", widget.findViewById<TextInputEditText>(R.id.editor_title_start_input).text.toString())
            assertEquals("300001", widget.findViewById<TextInputEditText>(R.id.editor_title_end_input).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_title_align_center).isChecked)
            assertTrue(widget.findViewById<RangeSlider>(R.id.editor_title_range).minimumHeight >= context.editorDp(48))
            for (id in listOf(R.id.editor_title_review, R.id.editor_title_apply, R.id.editor_title_exact,
                R.id.sequence_title_back, R.id.sequence_title_undo, R.id.sequence_title_redo)) {
                assertTrue(widget.findViewById<MaterialButton>(id).minHeight >= context.editorDp(48))
            }
            assertNull(widget.findViewById<View>(R.id.editor_audio_add))
        }
    }

    @Test fun transactionParcelKeepsRawImeInvalidExactFieldsOperationRevisionAndRetryState() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 17, edit.selectedClipId, 5)
            val raw = EditorTitleDraft.from(token, null, edit.project.outputDurationUs).let {
                it.copy(text = TitleTextState("العربية H\u0301H 👩🏽‍💻", 2, 4, 0, 7),
                    numbers = it.numbers + (TitleNumber.END to "-"), exactExpanded = true,
                    focusedField = TitleNumber.END.name,
                    numberSelections = mapOf(TitleNumber.END to TitleSelectionState(0, 1, 0, 1)))
            }
            val draft = SequenceTitleDraft(raw, id(), adoptDefaultCanvas = true, submitted = true)
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(draft.toBundle())
                assertTrue(parcel.dataSize() < TitleRawLimit.PARCEL_BYTES)
                parcel.setDataPosition(0)
                SequenceTitleDraft.restore(requireNotNull(parcel.readBundle(javaClass.classLoader)), token.copy(revision = 19))
            } finally { parcel.recycle() }
            assertEquals(draft, restored)
            val widget = SequenceTitleEditorView(context)
            widget.bind(TitleEditorUiState(token, null, edit.project.outputDurationUs, restored.raw),
                edit, true, false, false, null, null, false)
            val actual = requireNotNull(widget.titleEditor.captureRawDraft())
            assertEquals(raw.text, actual.text)
            assertEquals("-", actual.numbers[TitleNumber.END])
            assertEquals(raw.numberSelections[TitleNumber.END], actual.numberSelections[TitleNumber.END])
            assertTrue(actual.isComposing)
            assertTrue(actual.exactExpanded)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_review).isEnabled)
            val malformed = Bundle(draft.toBundle()).apply { putString("submitted", "true") }
            assertThrows(IllegalArgumentException::class.java) { SequenceTitleDraft.restore(malformed, token) }
        }
    }

    @Test fun candidateStillGateReadOnlyRetryAndInvalidExactValuesCannotBeBypassedByBinding() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId)
            val title = StaticTitle(id(), "H\u0301H", 100_001, 300_001)
            val raw = EditorTitleDraft.from(token, title, edit.project.outputDurationUs)
            val widget = SequenceTitleEditorView(context)
            val base = TitleEditorUiState(token, title, edit.project.outputDurationUs, raw)
            widget.bind(base, edit, true, false, false, null, null, false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            widget.bind(base.copy(canApplyReview = true), edit, true, false, false, null, "native receipt", false)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            widget.bind(base.copy(canApplyReview = true,
                draft = raw.copy(numbers = raw.numbers + (TitleNumber.END to ""))),
                edit, true, false, false, null, "old receipt", false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            widget.bind(base.copy(saveState = EditorWidgetSaveState.FAILED, readOnly = true),
                edit, true, false, false, "Retry exact operation", null, false)
            assertFalse(widget.findViewById<TextInputEditText>(R.id.editor_title_text).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_title_retry).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_delete).isEnabled)
            var retries = 0
            widget.titleEditor.onRetryRequested = { retries++ }
            widget.findViewById<MaterialButton>(R.id.editor_title_retry).performClick()
            assertEquals(1, retries)
        }
    }

    private fun edit(): ProjectEditState {
        val project = EditProject.create("Project title", "content://title/video", "video.mp4", 400_000)
        return ProjectEditState(project)
    }
    private fun id() = UUID.randomUUID().toString()
}
