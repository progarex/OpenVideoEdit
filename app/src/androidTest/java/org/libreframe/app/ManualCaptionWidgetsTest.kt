package org.libreframe.app

import android.os.Bundle
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualCaptionWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun numberedManualLedgerUsesExactMicrosecondsWithoutSavingDuringBind() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val draft = draft(edit)
            val widget = ManualCaptionEditorView(context)
            var edits = 0
            var applies = 0
            widget.titleEditor.onDraftChanged = { edits++ }
            widget.onApply = { applies++ }
            repeat(2) { widget.bind(draft, edit, true, false, false, null, null, false, false, false) }
            assertEquals(0, edits)
            assertEquals(0, applies)
            assertEquals("H\u0301H", widget.findViewById<TextInputEditText>(R.id.caption_text).text.toString())
            assertEquals("100000", widget.findViewById<TextInputEditText>(R.id.caption_start_input).text.toString())
            assertEquals("200000", widget.findViewById<TextInputEditText>(R.id.caption_end_input).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            assertTrue(widget.findViewById<RangeSlider>(R.id.editor_title_range).minimumHeight >= context.editorDp(48))
            for (id in listOf(R.id.caption_add, R.id.caption_delete, R.id.caption_review, R.id.caption_apply,
                R.id.caption_back, R.id.caption_set_start, R.id.caption_set_end, R.id.caption_undo, R.id.caption_redo)) {
                assertTrue(widget.findViewById<MaterialButton>(id).minHeight >= context.editorDp(48))
            }
            assertEquals(View.GONE, widget.findViewById<View>(R.id.editor_title_review).visibility)
            assertEquals(View.GONE, widget.findViewById<View>(R.id.editor_title_add).visibility)
        }
    }

    @Test fun parcelAndRebindKeepInvalidTimingExactImeRangesCueSelectionAndPendingOperation() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val first = draft(edit)
            val staged = first.add(300_000, 400_000).let {
                it.withCue(it.selected!!.copy(text = TitleTextState("العربية e\u0301 👩🏽‍💻", 2, 4, 0, 7),
                    numbers = it.selected!!.numbers + (TitleNumber.START to "-") + (TitleNumber.END to ""),
                    exactExpanded = true, focusedField = TitleNumber.START.name,
                    numberSelections = mapOf(TitleNumber.START to TitleSelectionState(0, 1, 0, 1))))
            }.copy(submitted = true, adoptDefaultCanvas = true,
                projectTime = TitleTextState("-", 0, 1, 0, 1), projectTimeFocused = true)
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(staged.toBundle())
                assertTrue(parcel.dataSize() < TitleRawLimit.PARCEL_BYTES)
                parcel.setDataPosition(0)
                ManualCaptionDraft.restore(requireNotNull(parcel.readBundle(javaClass.classLoader)),
                    first.token.copy(revision = 1))
            } finally { parcel.recycle() }
            assertEquals(staged, restored)
            val widget = ManualCaptionEditorView(context)
            widget.bind(restored, edit, true, false, false, "Retry exact operation", null, false, true, false)
            val actual = widget.capture(restored)
            assertEquals(staged.cues.map { it.titleId }, actual.cues.map { it.titleId })
            assertTrue(staged.cues.zip(actual.cues).all { (before, after) -> before.sameContent(after) })
            assertEquals(staged.selected!!.text, actual.selected!!.text)
            assertEquals(staged.selected!!.numberSelections[TitleNumber.START],
                actual.selected!!.numberSelections[TitleNumber.START])
            assertEquals(staged.projectTime, actual.projectTime)
            assertEquals(staged.operationId, actual.operationId)
            assertEquals(staged.trackId, actual.trackId)
            assertEquals(staged.selectedCueId, actual.selectedCueId)
            assertFalse(widget.findViewById<TextInputEditText>(R.id.caption_text).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_review).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_retry).isEnabled)
            assertThrows(IllegalArgumentException::class.java) {
                ManualCaptionDraft.restore(Bundle(staged.toBundle()).apply { putString("submitted", "true") }, first.token)
            }
        }
    }

    @Test fun applyNeedsValidWholeTrackAndActualCandidatePresentationGateEvenWithNoSelectedCue() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val draft = draft(edit)
            val widget = ManualCaptionEditorView(context)
            widget.bind(draft, edit, true, false, false, null, null, false, false, false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            widget.bind(draft, edit, true, false, false, null, "native receipt", true, false, false)
            assertTrue(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            val invalid = draft.withCue(draft.selected!!.copy(numbers = draft.selected!!.numbers + (TitleNumber.END to "-")))
            widget.bind(invalid, edit, true, false, false, null, "old receipt", true, false, false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            val removed = draft.deleteSelected()
            widget.bind(removed, edit, true, false, false, null, null, false, false, false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            widget.bind(removed, edit, true, false, false, null, "native deletion frame", true, false, false)
            assertTrue(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            assertEquals(View.GONE, widget.titleEditor.visibility)
        }
    }

    @Test fun explicitFormatButtonsAndWholeImportReviewNeverEnableApplyForFailedOrUnreviewedInput() {
            instrumentation.runOnMainSync {
                val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
                val edit = edit()
                val draft = draft(edit)
                val widget = ManualCaptionEditorView(context)
                val imports = mutableListOf<SubtitleFormat>()
                val exports = mutableListOf<SubtitleFormat>()
                widget.onImport = { imports += it }
                widget.onExport = { exports += it }
                widget.bind(draft, edit, false, false, false, null, null, false, false, false)
                widget.bindExchange(null, false, false, false, true)
                listOf(R.id.caption_import_srt, R.id.caption_import_vtt, R.id.caption_export_srt,
                    R.id.caption_export_vtt).forEach { id ->
                    val button = widget.findViewById<MaterialButton>(id)
                    assertTrue(button.minHeight >= context.editorDp(48))
                    assertTrue(button.performClick())
                }
                assertEquals(listOf(SubtitleFormat.SRT, SubtitleFormat.WEBVTT), imports)
                assertEquals(listOf(SubtitleFormat.SRT, SubtitleFormat.WEBVTT), exports)
                val request = SubtitlePickerContext(edit.project.id, edit.revision, java.util.UUID.randomUUID().toString(),
                    java.util.UUID.randomUUID().toString(), draft.trackId, SubtitleFormat.SRT,
                    List(CaptionTrack.MAX_CUES) { java.util.UUID.randomUUID().toString() })
                val pending = PendingSubtitleImport(request, "content://subtitles/input", 65, false,
                    result = SubtitleParseResult(emptyList(), listOf(SubtitleDiagnostic(1, null, "Empty document"))))
                widget.bind(draft, edit, false, false, true, null, null, false, false, false)
                widget.bindExchange(pending, false, false, false, true)
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_import_review).isEnabled)
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_export_srt).isEnabled)
                assertTrue(widget.findViewById<MaterialButton>(R.id.caption_import_discard).isEnabled)
                assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.caption_import_receipt).visibility)
                assertTrue(draft.cues.zip(widget.capture(draft).cues).all { (before, after) -> before.sameContent(after) })
        }
    }

    private fun edit() = ProjectEditState(EditProject.create("Manual captions",
        "content://manual/video", "video.mp4", 400_000))
    private fun draft(edit: ProjectEditState) = ManualCaptionDraft.from(
        EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, 5), null,
    ).add(100_000, 200_000).let { it.withCue(it.selected!!.copy(text = TitleTextState("H\u0301H"))) }
}
