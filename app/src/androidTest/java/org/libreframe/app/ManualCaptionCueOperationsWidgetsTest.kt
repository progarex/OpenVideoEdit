package org.libreframe.app

import android.os.Parcel
import android.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManualCaptionCueOperationsWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun runtimeIcuRejectsCombiningEmojiZwjSkinToneFlagAndVariationSelectorInteriors() {
        for (cluster in listOf("e\u0301", "\u0646\u0651", "👩🏽‍💻", "👨‍👩‍👧‍👦", "🇨🇱", "❤️")) {
            val text = cluster + "B"
            for (index in 1 until cluster.length) {
                assertFalse("Split inside $cluster at UTF-16 index $index", CaptionGraphemeBoundary.isBoundary(text, index))
            }
            assertTrue(CaptionGraphemeBoundary.isBoundary(text, cluster.length))
            val raw = draft(edit(), text).let { at(it, cluster.length) }
            val split = raw.splitAtProjectTime(400_000, CaptionGraphemeBoundary::isBoundary)
            assertEquals(listOf(cluster, "B"), split.change().track!!.cues.map { it.text })
        }
        assertFalse(CaptionGraphemeBoundary.isBoundary("e\u0301B", -1))
        assertFalse(CaptionGraphemeBoundary.isBoundary("e\u0301B", 4))
    }

    @Test fun actualWidgetCaretAndProjectTimeStageSplitAndMergeButNeverApplyAutomatically() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            var raw = draft(edit, "e\u0301B")
            val originalId = raw.selectedCueId
            val widget = ManualCaptionEditorView(context)
            var applies = 0
            var error: String? = null
            widget.onApply = { applies++ }
            widget.onSplit = {
                raw = widget.capture(raw)
                try {
                    raw = raw.splitAtProjectTime(400_000, CaptionGraphemeBoundary::isBoundary)
                    error = null
                } catch (failure: IllegalArgumentException) { error = failure.message }
            }
            widget.onMerge = { raw = widget.capture(raw).mergeWithNext(400_000) }
            widget.bind(raw, edit, false, false, false, null, null, false, false, false)
            val split = widget.findViewById<MaterialButton>(R.id.caption_split_at_time)
            val merge = widget.findViewById<MaterialButton>(R.id.caption_merge_next)
            assertEquals("Split at cursor and project time", split.text.toString())
            assertEquals("Merge with next using a line break", merge.text.toString())
            assertTrue(split.minHeight >= context.editorDp(48))
            assertTrue(merge.minHeight >= context.editorDp(48))
            widget.projectTime.setText("200000")
            widget.titleEditor.textInput.setSelection(1)
            split.performClick()
            assertTrue(error.orEmpty().contains("Unicode grapheme"))
            assertEquals(1, raw.cues.size)
            assertEquals("e\u0301B", raw.selected!!.text.text)
            assertEquals(1, raw.selected!!.text.selectionStart)
            widget.titleEditor.textInput.setSelection(2)
            split.performClick()
            assertNull(error)
            assertEquals(listOf("e\u0301", "B"), raw.change().track!!.cues.map { it.text })
            assertEquals(listOf(100_000L, 200_000L), raw.change().track!!.cues.map { it.startUs })
            assertEquals(listOf(200_000L, 300_000L), raw.change().track!!.cues.map { it.endUs })
            assertEquals(originalId, raw.selectedCueId)
            widget.bind(raw, edit, true, false, false, null, null, false, false, false)
            assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.caption_review).isEnabled)
            merge.performClick()
            assertEquals("e\u0301\nB", raw.change().track!!.cues.single().text)
            assertEquals(originalId, raw.change().track!!.cues.single().id)
            assertEquals(100_000L, raw.change().track!!.cues.single().startUs)
            assertEquals(300_000L, raw.change().track!!.cues.single().endUs)
            assertEquals(0, applies)
        }
    }

    @Test fun parcelRecreationAndFailedSaveKeepSplitIdentitiesTextImeRangesCaretAndOperation() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val split = at(draft(edit, "e\u0301B"), 2).splitAtProjectTime(400_000, CaptionGraphemeBoundary::isBoundary)
            val right = split.cues[1]
            val invalid = split.copy(selectedCueId = right.titleId).withCue(right.copy(
                text = TitleTextState("B\u0301", 1, 2, 0, 2),
                numbers = right.numbers + (TitleNumber.END to "-"),
                numberSelections = mapOf(TitleNumber.END to TitleSelectionState(0, 1, 0, 1)),
                focusedField = TitleNumber.END.name,
            )).copy(projectTime = TitleTextState("200000", 1, 3), projectTimeFocused = true)
            for (retained in listOf(split.copy(submitted = true), invalid)) {
                val restored = parcel(retained)
                assertEquals(retained, restored)
                val widget = ManualCaptionEditorView(context)
                widget.bind(restored, edit, true, false, false, "Save failed; exact proposal retained", null,
                    false, true, false)
                val captured = widget.capture(restored)
                assertEquals(retained.operationId, captured.operationId)
                assertEquals(retained.trackId, captured.trackId)
                assertEquals(retained.selectedCueId, captured.selectedCueId)
                assertEquals(retained.cues.map { it.titleId }, captured.cues.map { it.titleId })
                assertEquals(retained.selected!!.text, captured.selected!!.text)
                assertEquals(retained.selected!!.numbers, captured.selected!!.numbers)
                retained.selected!!.numberSelections.forEach { (field, selection) ->
                    assertEquals(selection, captured.selected!!.numberSelections[field])
                }
                assertEquals(retained.projectTime, captured.projectTime)
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_apply).isEnabled)
                if (retained.submitted) {
                    assertFalse(widget.findViewById<MaterialButton>(R.id.caption_split_at_time).isEnabled)
                    assertFalse(widget.findViewById<MaterialButton>(R.id.caption_merge_next).isEnabled)
                }
            }
            val submitted = parcel(split.copy(submitted = true))
            val accepted = requireNotNull(submitted.reconcileAccepted(submitted.token.copy(revision = 1),
                submitted.change().track))
            assertEquals(split.operationId, accepted.operationId)
            assertEquals(split.selected!!.text, accepted.selected!!.text)
            assertEquals(split.cues.map { it.titleId }, accepted.cues.map { it.titleId })
        }
    }

    @Test fun subtitleTransactionsBusyAndUncertainApplyBlockOperationsWithoutDisablingIdleExchange() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val raw = draft(edit, "e\u0301B")
            val widget = ManualCaptionEditorView(context)
            fun assertBlocked() {
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_split_at_time).isEnabled)
                assertFalse(widget.findViewById<MaterialButton>(R.id.caption_merge_next).isEnabled)
            }
            widget.bind(raw, edit, false, true, false, null, null, false, false, false)
            assertBlocked()
            widget.bind(raw, edit, false, false, true, null, null, false, false, false)
            assertBlocked()
            widget.bind(raw.copy(submitted = true), edit, true, false, false, null, null, false, false, false)
            assertBlocked()
            widget.bind(raw, edit, false, false, false, null, null, false, false, false)
            widget.bindExchange(null, true, false, false, true)
            assertBlocked()
            val request = SubtitlePickerContext(edit.project.id, edit.revision, id(), id(), raw.trackId,
                SubtitleFormat.SRT, List(CaptionTrack.MAX_CUES) { id() })
            val pending = PendingSubtitleImport(request, "content://subtitles/input", 65, false,
                result = SubtitleParseResult(emptyList(), listOf(SubtitleDiagnostic(1, null, "Empty document"))))
            widget.bind(raw, edit, false, false, false, null, null, false, false, false)
            widget.bindExchange(pending, false, false, false, true)
            assertBlocked()
            widget.bind(raw, edit, false, false, false, null, null, false, false, false)
            widget.bindExchange(null, false, false, false, true)
            for (viewId in listOf(R.id.caption_import_srt, R.id.caption_import_vtt,
                R.id.caption_export_srt, R.id.caption_export_vtt)) {
                assertTrue(widget.findViewById<MaterialButton>(viewId).isEnabled)
            }
            assertTrue(widget.findViewById<MaterialButton>(R.id.caption_split_at_time).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.caption_merge_next).isEnabled)
        }
    }

    private fun parcel(raw: ManualCaptionDraft): ManualCaptionDraft {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(raw.toBundle())
            parcel.setDataPosition(0)
            ManualCaptionDraft.restore(requireNotNull(parcel.readBundle(javaClass.classLoader)), raw.token)
        } finally { parcel.recycle() }
    }

    private fun edit() = ProjectEditState(EditProject.create("Cue operations",
        "content://manual/video", "video.mp4", 400_000))
    private fun draft(edit: ProjectEditState, text: String) = ManualCaptionDraft.from(
        EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, 5),
        CaptionTrack(id(), listOf(CaptionCue(id(), text, 100_000, 300_000))),
    ).copy(projectTime = TitleTextState("200000"))
    private fun at(raw: ManualCaptionDraft, index: Int) = raw.withCue(
        raw.selected!!.copy(text = raw.selected!!.text.copy(selectionStart = index, selectionEnd = index)))
    private fun id() = UUID.randomUUID().toString()
}
