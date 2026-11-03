package org.libreframe.app

import android.content.res.Configuration
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TitleEditorWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var journal: ByteArray? = null
    private var captured = false
    private val token = EditorWidgetToken("00000000-0000-4000-8000-000000000001", 7,
        "00000000-0000-4000-8000-000000000002", 3)
    private val title get() = StaticTitle("00000000-0000-4000-8000-000000000003",
        "A\u0301 שלום 123", 123, 1_600_456)
    private val state get() = TitleEditorUiState(token, title, 1_700_000)

    @Before
    fun openHostWithoutChangingExistingProjects() {
        assertFalse(ExportJobs.get(context).isBusy)
        journal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        captured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun restoreOwnedJournal() {
        try { scenario?.close() } finally {
            if (captured) {
                val file = File(context.filesDir, "editor-session.json")
                journal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test
    fun bindingAndRadioDropdownRestorationNeverApplyOrQuantize() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = TitleEditorView(activity)
            var rawEvents = 0
            var applyEvents = 0
            widget.onDraftChanged = { rawEvents++ }
            widget.onApplyRequested = { applyEvents++ }
            widget.bind(state)
            widget.bind(state.copy(title = title.copy(bold = true, alignment = TitleAlignment.END)))
            assertEquals(0, rawEvents)
            assertEquals(0, applyEvents)
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_title_align_end).isChecked)
            assertEquals(activity.getString(R.string.editor_title_bold),
                widget.findViewById<MaterialAutoCompleteTextView>(R.id.editor_title_style).text.toString())
            val raw = requireNotNull(widget.captureRawDraft())
            assertEquals(123L, raw.title().startUs)
            assertEquals(1_600_456L, raw.title().endUs)
            assertEquals(title.text, raw.text.text)
        }
    }

    @Test
    fun inputConnectionCompositionSelectionAndDoneNeverApply() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = TitleEditorView(activity)
            activity.setContentView(ScrollView(activity).apply { addView(widget) })
            widget.bind(state)
            widget.textInput.requestFocus()
            var applies = 0
            widget.onApplyRequested = { applies++ }
            val connection = requireNotNull(widget.textInput.onCreateInputConnection(EditorInfo()))
            connection.setSelection(0, title.text.length)
            connection.setComposingText("العربية A\u0301 👩🏽‍💻", 1)
            connection.setSelection(2, 4)
            val raw = requireNotNull(widget.captureRawDraft())
            assertTrue(raw.text.isComposing)
            assertEquals("العربية A\u0301 👩🏽‍💻", raw.text.text)
            assertEquals(2, raw.text.selectionStart)
            assertEquals(4, raw.text.selectionEnd)
            widget.bind(state.copy(draft = raw, canApplyReview = true))
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            connection.performEditorAction(EditorInfo.IME_ACTION_DONE)
            assertEquals(0, applies)
            connection.finishComposingText()
            assertFalse(requireNotNull(widget.captureRawDraft()).text.isComposing)
            assertEquals(0, applies)
        }
    }

    @Test
    fun rawRecoveryPreservesUnicodePreeditAndStaysBelowParcelBudget() {
        requireNotNull(scenario).onActivity { activity ->
            val original = "🙂".repeat(8192)
            val draft = EditorTitleDraft.from(token, title, state.durationUs).copy(
                text = TitleTextState(original, 100, 104, 0, 10),
                numbers = EditorTitleDraft.from(token, title, state.durationUs).numbers + (TitleNumber.END to ""),
                focusedField = "text", exactExpanded = true,
            )
            val bundle = draft.toBundle()
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(bundle)
                assertTrue(parcel.dataSize() < TitleRawLimit.PARCEL_BYTES)
                parcel.setDataPosition(0)
                EditorTitleDraft.restore(requireNotNull(parcel.readBundle(activity.classLoader)), token)
            } finally { parcel.recycle() }
            val widget = TitleEditorView(activity)
            widget.bind(state.copy(draft = restored))
            val actual = requireNotNull(widget.captureRawDraft())
            assertEquals(original, actual.text.text)
            assertEquals(100, actual.text.selectionStart)
            assertEquals(104, actual.text.selectionEnd)
            val editable = checkNotNull(widget.textInput.text)
            assertEquals(0, BaseInputConnection.getComposingSpanStart(editable))
            assertEquals(10, BaseInputConnection.getComposingSpanEnd(editable))
            assertEquals("", widget.findViewById<TextInputEditText>(R.id.editor_title_end_input).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
        }
    }

    @Test
    fun rejectedComposingInsertPreservesWholeOldTextSelectionAndPreedit() {
        requireNotNull(scenario).onActivity { activity ->
            val input = TitleTextInput(activity)
            activity.setContentView(input)
            input.requestFocus()
            val before = TitleTextState("a".repeat(16_383), 10, 12, 10, 12)
            input.restore(before)
            var rejected = 0
            input.onInsertionRejected = { rejected++ }
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            assertFalse(connection.setComposingText("🙂🙂", 1))
            assertEquals(before, input.snapshot())
            assertEquals(1, rejected)
        }
    }

    @Test
    fun numericPreeditAndSelectionAlsoRecoverWithoutEnablingApply() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = TitleEditorView(activity)
            activity.setContentView(ScrollView(activity).apply { addView(widget) })
            widget.bind(state)
            widget.findViewById<MaterialButton>(R.id.editor_title_exact).performClick()
            val input = widget.findViewById<TitleTextInput>(R.id.editor_title_start_input)
            input.requestFocus()
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            connection.setSelection(0, input.text?.length ?: 0)
            connection.setComposingText("100", 1)
            connection.setSelection(1, 2)
            val raw = requireNotNull(widget.captureRawDraft())
            assertTrue(raw.isComposing)
            val restored = EditorTitleDraft.restore(raw.toBundle(), token)
            assertTrue("The outgoing numeric composition must survive Bundle decoding.", restored.isComposing)
            val replacement = TitleEditorView(activity)
            replacement.bind(state.copy(draft = restored, canApplyReview = true))
            val recovered = replacement.findViewById<TitleTextInput>(R.id.editor_title_start_input).snapshot()
            assertEquals("100", recovered.text)
            assertEquals(1, recovered.selectionStart)
            assertEquals(2, recovered.selectionEnd)
            assertTrue(recovered.isComposing)
            assertEquals(0, recovered.composingStart)
            assertEquals(3, recovered.composingEnd)
            assertFalse(replacement.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
        }
    }

    @Test
    fun failedAndStaleBindingsKeepRawRatherThanAcknowledgingReview() {
        requireNotNull(scenario).onActivity { activity ->
            val raw = EditorTitleDraft.from(token, title, state.durationUs).copy(text = TitleTextState("中文\nעברית A\u0301"))
            val widget = TitleEditorView(activity)
            widget.bind(state.copy(draft = raw, saveState = EditorWidgetSaveState.FAILED, message = "Not saved: denied"))
            assertEquals(raw.text.text, widget.textInput.text.toString())
            assertTrue(widget.findViewById<TextView>(R.id.editor_title_status).text.startsWith("Not saved:"))
            widget.bind(state.copy(token = token.copy(revision = 8), draft = raw,
                saveState = EditorWidgetSaveState.STALE, canApplyReview = true))
            assertEquals(raw.text.text, widget.textInput.text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_review).isEnabled)
        }
    }

    @Test
    fun fontLayoutDetailsAreSecondaryAndNeverMutateCandidateOrHideBlockingDiagnostics() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = TitleEditorView(activity)
            val full = "Device fingerprint: exact-test-profile\nLayout SHA-256: ${"ab".repeat(32)}\nFallback UNKNOWN"
            var changes = 0
            var applies = 0
            widget.onDraftChanged = { changes++ }
            widget.onApplyRequested = { applies++ }
            widget.bind(state.copy(receipt = full, canApplyReview = true))
            val before = widget.captureRawDraft()
            val receipt = widget.findViewById<TextView>(R.id.editor_title_receipt)
            val details = widget.findViewById<MaterialButton>(R.id.editor_title_details)
            val summary = widget.findViewById<TextView>(R.id.editor_title_summary)
            assertEquals(View.GONE, receipt.visibility)
            assertFalse(details.isChecked)
            assertTrue(summary.text.contains("System sans-serif"))
            assertTrue(summary.text.contains("UNKNOWN"))
            assertFalse(summary.text.contains("exact-test-profile"))
            details.performClick()
            assertEquals(View.VISIBLE, receipt.visibility)
            assertEquals(full, receipt.text.toString())
            assertEquals(before, widget.captureRawDraft())
            details.performClick()
            assertEquals(View.GONE, receipt.visibility)
            assertEquals(before, widget.captureRawDraft())
            assertEquals(0, changes)
            assertEquals(0, applies)
            val outside = title.copy(box = TitleBox(left = 0.0, top = .7, width = .8, height = .2))
            val raw = EditorTitleDraft.from(token, outside, state.durationUs)
            val blocked = "TITLE_MISSING_GLYPH: text kept.\nTITLE_LAYOUT_OVERFLOW: Apply blocked."
            widget.bind(state.copy(draft = raw, receipt = full, message = blocked, canApplyReview = false))
            assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.editor_title_box_warning).visibility)
            assertEquals(blocked, widget.findViewById<TextView>(R.id.editor_title_status).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            details.performClick()
            assertEquals(blocked, widget.findViewById<TextView>(R.id.editor_title_status).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
            assertEquals(0, changes)
            assertEquals(0, applies)
        }
    }

    @Test
    fun largeTextAndRtlKeepRealChoicesAndAdaptiveActionTargets() {
        requireNotNull(scenario).onActivity { activity ->
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                    setLayoutDirection(java.util.Locale("ar"))
                }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
                val widget = TitleEditorView(themed)
                widget.bind(state)
                widget.measure(View.MeasureSpec.makeMeasureSpec(themed.editorDp(360), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                widget.layout(0, 0, widget.measuredWidth, widget.measuredHeight)
                val review = widget.findViewById<MaterialButton>(R.id.editor_title_review)
                assertEquals(1, (review.parent as EditorActionGrid).columnCount)
                for (id in listOf(R.id.editor_title_review, R.id.editor_title_apply, R.id.editor_title_cancel,
                    R.id.editor_title_align_start, R.id.editor_title_text)) {
                    val target = widget.findViewById<View>(id)
                    assertTrue(target.width >= themed.editorDp(48))
                    assertTrue(target.height >= themed.editorDp(48))
                }
            }
        }
    }
}
