package org.libreframe.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.radiobutton.MaterialRadioButton
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Interaction/layout checks. Actual media screenshots and renderer parity have separate gates. */
@RunWith(AndroidJUnit4::class)
class EditorWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false
    private val token = EditorWidgetToken(
        "00000000-0000-4000-8000-000000000001", 12,
        "00000000-0000-4000-8000-000000000002", 7,
    )
    private val trimState get() = TrimRangeUiState(token, 10_000_123, 2_000_123, 9_000_456)
    private val visualState get() = VisualInspectorUiState(token, CanvasVisual(), ClipVisual(
        scale = 1.23456789, positionX = 0.0123456789,
    ), 640, 480)

    @Before
    fun openIsolatedWidgetHost() {
        assertFalse("Do not disturb an active export.", ExportJobs.get(context).isBusy)
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun restoreJournal() {
        try {
            scenario?.close()
        } finally {
            if (journalCaptured) {
                val file = File(context.filesDir, "editor-session.json")
                originalJournal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test
    fun trimBindingDoesNotCommitOrLoseMicroseconds() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            var commits = 0
            var rawChanges = 0
            widget.onCommitCandidate = { commits++ }
            widget.onRawInputChanged = { rawChanges++ }
            widget.bind(trimState)
            widget.bind(trimState)
            assertEquals(0, commits)
            assertEquals(0, rawChanges)
            assertFalse(widget.isExactInputExpanded)
            assertEquals("9000", widget.endInput.text.toString())
            assertTrue(widget.findViewById<TextView>(R.id.trim_end_value).text.contains("9.0"))
        }
    }

    @Test
    fun cancelledDragRestoresTheRangeAndNeverCommits() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            var commits = 0
            var cancelled = 0
            widget.onCommitCandidate = { commits++ }
            widget.onGestureCancelled = { cancelled++ }
            widget.bind(trimState)
            attach(it, widget)
            drag(widget.rangeSlider, cancelled = true)
            assertEquals(0, commits)
            assertEquals(1, cancelled)
            assertNull(widget.candidateForRetry)
            assertTrue(widget.findViewById<TextView>(R.id.trim_start_value).text.contains("2.0"))
            assertTrue(widget.findViewById<TextView>(R.id.trim_end_value).text.contains("9.0"))
        }
    }

    @Test
    fun releaseCommitsOnceAndRetryRetainsTheExactCandidateToken() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            val commits = mutableListOf<TrimRangeCandidate>()
            widget.onCommitCandidate = { candidate -> commits += candidate }
            widget.bind(trimState)
            attach(it, widget)
            drag(widget.rangeSlider, cancelled = false)
            assertEquals(1, commits.size)
            val proposed = commits.single()
            assertEquals(token, proposed.token)
            assertEquals(trimState.endUs, proposed.endUs)
            assertEquals(it.getString(R.string.editor_ui_saving), widget.findViewById<TextView>(R.id.draft_status).text.toString())
            widget.bind(trimState.copy(saveState = EditorWidgetSaveState.FAILED, message = "Not saved: denied write"))
            assertEquals(proposed, widget.candidateForRetry)
            widget.findViewById<MaterialButton>(R.id.trim_retry).performClick()
            assertEquals(listOf(proposed, proposed), commits)
            widget.bind(trimState.copy(token = token.copy(revision = 13), startUs = proposed.startUs))
            assertNull(widget.candidateForRetry)
            assertEquals(it.getString(R.string.editor_ui_saved), widget.findViewById<TextView>(R.id.draft_status).text.toString())
        }
    }

    @Test
    fun revisionChangeCancelsAnActiveDragInsteadOfCommittingStaleInput() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            var commits = 0
            widget.onCommitCandidate = { commits++ }
            widget.bind(trimState)
            attach(it, widget)
            val slider = widget.rangeSlider
            val down = SystemClock.uptimeMillis()
            event(slider, down, down, MotionEvent.ACTION_DOWN, slider.width * 0.25f)
            event(slider, down, down + 10, MotionEvent.ACTION_MOVE, slider.width * 0.4f)
            widget.bind(trimState.copy(token = token.copy(revision = 13), saveState = EditorWidgetSaveState.STALE))
            event(slider, down, down + 20, MotionEvent.ACTION_UP, slider.width * 0.4f)
            assertEquals(0, commits)
            assertFalse(slider.isEnabled)
        }
    }

    @Test
    fun accessibilityProgressCommitsWithoutATouchStopAndKeepsTheOtherEndpoint() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            val commits = mutableListOf<TrimRangeCandidate>()
            widget.onCommitCandidate = { candidate -> commits += candidate }
            widget.bind(trimState)
            attach(it, widget)
            val provider = requireNotNull(widget.rangeSlider.accessibilityNodeProvider)
            val info = requireNotNull(provider.createAccessibilityNodeInfo(0))
            val bounds = android.graphics.Rect()
            info.getBoundsInParent(bounds)
            assertTrue(bounds.width() >= it.editorDp(48))
            assertTrue(bounds.height() >= it.editorDp(48))
            assertTrue(provider.performAction(0, AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 0.4f) }))
            assertEquals(1, commits.size)
            assertEquals(trimState.endUs, commits.single().endUs)
            assertEquals(token, commits.single().token)
        }
    }

    @Test
    fun rawNumericInputStaysSeparateAndRecoveryOpensThePanel() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            var raw: TrimRawInput? = null
            var commits = 0
            widget.onCommitCandidate = { commits++ }
            widget.onRawInputChanged = { raw = it }
            widget.bind(trimState)
            widget.endInput.setText("")
            assertEquals("", raw?.endText)
            assertEquals("2000", raw?.startText)
            assertTrue(widget.isExactInputExpanded)
            assertEquals(0, commits)
            val recovered = TrimRangeView(it)
            recovered.bind(trimState.copy(rawStartText = "2000", rawEndText = "", recoverRawInput = true,
                hasUnacceptedRawInput = true, saveState = EditorWidgetSaveState.FAILED))
            assertEquals("", recovered.endInput.text.toString())
            assertTrue(recovered.isExactInputExpanded)
            assertFalse(recovered.rangeSlider.isEnabled)
        }
    }

    @Test
    fun recoveredFailedLongCandidateCanBeRetriedWithoutQuantizingItsEndpoints() {
        requireNotNull(scenario).onActivity {
            val proposed = TrimRangeCandidate(token, 3_456_789, 9_000_456, TrimEndpoint.START)
            val recovered = TrimRangeView(it)
            val commits = mutableListOf<TrimRangeCandidate>()
            recovered.onCommitCandidate = { candidate -> commits += candidate }
            recovered.bind(trimState.copy(saveState = EditorWidgetSaveState.FAILED, candidate = proposed))
            assertEquals(proposed, recovered.candidateForRetry)
            recovered.findViewById<MaterialButton>(R.id.trim_retry).performClick()
            assertEquals(listOf(proposed), commits)
            assertEquals(9_000_456L, commits.single().endUs)
        }
    }

    @Test
    fun previewCentersPortraitAndLandscapeWithoutViewEffects() {
        requireNotNull(scenario).onActivity {
            for (aspect in listOf(9.0 / 16, 16.0 / 9, 1.0)) {
                val frame = EditorPreviewFrame(it)
                val image = ImageView(it)
                frame.setPreviewContent(image)
                frame.bind(EditorPreviewUiState(aspect, "Actual canvas", "UI geometry test only"))
                measure(frame, it.editorDp(360))
                val bounds = frame.contentBounds
                assertTrue(bounds.width() > 0 && bounds.height() > 0)
                assertEquals(frame.previewStage.width / 2.0, bounds.exactCenterX().toDouble(), 1.0)
                assertEquals(frame.previewStage.height / 2.0, bounds.exactCenterY().toDouble(), 1.0)
                assertEquals(aspect, bounds.width().toDouble() / bounds.height(), 0.02)
                assertEquals(0f, image.rotation, 0f)
                assertEquals(1f, image.scaleX, 0f)
                assertEquals(1f, image.scaleY, 0f)
            }
        }
    }

    @Test
    fun loadingRawVideoKeepsItsSurfaceVisibleWithoutAcknowledgingAFrame() {
        requireNotNull(scenario).onActivity {
            val frame = EditorPreviewFrame(it)
            val video = VideoView(it)
            frame.bind(EditorPreviewUiState(description = "Raw source", precisionText = "Approximate", loading = true))
            frame.setPreviewContent(video)
            assertEquals(View.VISIBLE, video.visibility)
            assertNull(video.getTag(R.id.editor_preview_presentation))
            assertEquals(it.getString(R.string.editor_ui_preview_loading),
                frame.findViewById<TextView>(R.id.editor_preview_message).text.toString())
            frame.bind(EditorPreviewUiState(description = "Raw source", precisionText = "Approximate", error = "Source unavailable"))
            assertEquals(View.INVISIBLE, video.visibility)
        }
    }

    @Test
    fun composedReadinessRequiresAnAssignedBitmapAndRejectsStaleTokens() {
        requireNotNull(scenario).onActivity {
            val frame = EditorPreviewFrame(it)
            val image = ImageView(it)
            frame.setPreviewContent(image)
            frame.bind(EditorPreviewUiState(1.0, "Actual composed frame", "Single target, not realtime", token = token))
            val receipt = EditorPresentedFrame(token, 123_456, 16, 16)
            assertThrows(IllegalStateException::class.java) { frame.recordPresentedFrame(receipt) }
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            try {
                image.setImageBitmap(bitmap)
                frame.recordPresentedFrame(receipt)
                assertEquals(receipt, image.getTag(R.id.editor_preview_presentation))
                frame.bind(EditorPreviewUiState(1.0, "Loading", "Single target", loading = true, token = token.copy(revision = 13)))
                assertNull(image.getTag(R.id.editor_preview_presentation))
                assertEquals(View.INVISIBLE, image.visibility)
                assertThrows(IllegalArgumentException::class.java) { frame.recordPresentedFrame(receipt) }
            } finally {
                image.setImageDrawable(null)
                bitmap.recycle()
            }
        }
    }

    @Test
    fun visualChangesAreTypedDraftsUntilApplyAndCompareNeverEditsThem() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            val applied = mutableListOf<VisualInspectorCandidate>()
            val compares = mutableListOf<Boolean>()
            widget.onApplyCandidate = { applied += it }
            widget.onCompareChanged = { compares += it }
            widget.bind(visualState)
            val original = requireNotNull(widget.currentCandidate)
            widget.selectSection(VisualInspectorSection.ADJUST)
            widget.findViewById<MaterialButton>(R.id.editor_visual_compare).performClick()
            assertEquals(listOf(true), compares)
            assertEquals(original, widget.currentCandidate)
            assertTrue(applied.isEmpty())
            widget.selectSection(VisualInspectorSection.PICTURE)
            widget.findViewById<MaterialButton>(R.id.editor_visual_mirror_x).performClick()
            val proposed = requireNotNull(widget.currentCandidate)
            assertTrue(proposed.clip.mirrorX)
            assertEquals(visualState.clip.scale, proposed.clip.scale, 0.0)
            assertEquals(visualState.clip.positionX, proposed.clip.positionX, 0.0)
            assertTrue(applied.isEmpty())
            widget.findViewById<MaterialButton>(R.id.editor_visual_apply).performClick()
            assertEquals(listOf(proposed), applied)
        }
    }

    @Test
    fun visualFailedApplyRetainsCandidateAndRawInputRecoveryIsLossless() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            val applied = mutableListOf<VisualInspectorCandidate>()
            widget.onApplyCandidate = { applied += it }
            widget.bind(visualState)
            widget.findViewById<MaterialButton>(R.id.editor_visual_rotate_right).performClick()
            widget.findViewById<MaterialButton>(R.id.editor_visual_apply).performClick()
            val proposed = applied.single()
            widget.bind(visualState.copy(saveState = EditorWidgetSaveState.FAILED, message = "Not saved: denied write"))
            assertEquals(proposed, widget.currentCandidate)
            widget.findViewById<MaterialButton>(R.id.editor_visual_retry).performClick()
            assertEquals(listOf(proposed, proposed), applied)
            widget.bind(visualState.copy(rawValues = mapOf(VisualNumericField.EXPOSURE to "-"),
                recoverRawInput = true, saveState = EditorWidgetSaveState.DRAFT))
            assertEquals("-", widget.captureRawValues()[VisualNumericField.EXPOSURE])
            assertEquals(VisualInspectorSection.ADJUST, widget.currentSection)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_visual_apply).isEnabled)
            val recovered = VisualInspectorView(it)
            recovered.bind(visualState.copy(rawValues = widget.captureRawValues(), recoverRawInput = true))
            assertEquals("-", recovered.findViewById<TextInputEditText>(R.id.editor_visual_exposure_input).text.toString())
            assertEquals(visualState.clip.exposureEv, requireNotNull(recovered.currentCandidate).clip.exposureEv, 0.0)
        }
    }

    @Test
    fun subPixelCropAndOutOfRangeNumbersCannotBeApplied() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            widget.bind(visualState)
            val original = widget.currentCandidate
            widget.findViewById<TextInputEditText>(R.id.editor_visual_crop_right_input).setText("0.0001")
            assertEquals(original, widget.currentCandidate)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_visual_apply).isEnabled)
            widget.findViewById<TextInputEditText>(R.id.editor_visual_exposure_input).setText("2.1")
            assertEquals(original, widget.currentCandidate)
            assertEquals("2.1", widget.captureRawValues()[VisualNumericField.EXPOSURE])
            widget.bind(visualState.copy(token = token.copy(revision = 13), saveState = EditorWidgetSaveState.STALE,
                rawValues = widget.captureRawValues(), recoverRawInput = true))
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_visual_apply).isEnabled)
        }
    }

    @Test
    fun commonRatiosAndNamedSolidsAreOneCanvasCandidate() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            val applied = mutableListOf<VisualInspectorCandidate>()
            widget.onApplyCandidate = { applied += it }
            widget.bind(visualState)
            widget.selectSection(VisualInspectorSection.CANVAS)
            widget.findViewById<MaterialRadioButton>(R.id.editor_visual_ratio_portrait).performClick()
            selectChoice(widget.findViewById(R.id.editor_visual_background_choice), 4)
            val proposed = requireNotNull(widget.currentCandidate)
            assertEquals(CanvasAspect.PORTRAIT, proposed.canvas.aspect)
            assertEquals(0xFFC93C, proposed.canvas.rgb)
            assertEquals(visualState.clip, proposed.clip)
            widget.findViewById<MaterialButton>(R.id.editor_visual_apply).performClick()
            assertEquals(listOf(proposed), applied)
        }
    }

    @Test
    fun pictureOnlyChangesKeepTheLegacyCanvasSentinelUntilAnExplicitChoice() {
        requireNotNull(scenario).onActivity {
            val accepted = visualState.copy(explicitCanvas = false)
            val widget = VisualInspectorView(it)
            widget.bind(accepted)
            widget.findViewById<MaterialButton>(R.id.editor_visual_mirror_x).performClick()
            val picture = requireNotNull(widget.currentCandidate)
            assertFalse(picture.explicitCanvas)
            assertNull(picture.changesFrom(accepted).canvas)
            assertEquals(setOf(token.selectedClipId), picture.changesFrom(accepted).clips.keys)
            widget.selectSection(VisualInspectorSection.CANVAS)
            widget.findViewById<MaterialRadioButton>(R.id.editor_visual_ratio_landscape).performClick()
            val explicit = requireNotNull(widget.currentCandidate)
            assertTrue(explicit.explicitCanvas)
            assertEquals(accepted.canvas, explicit.changesFrom(accepted).canvas)
        }
    }

    @Test
    fun oneDecimalSummariesAndSpokenRangeKeepExactFieldsAndRetryCandidate() {
        requireNotNull(scenario).onActivity {
            val widget = TrimRangeView(it)
            val exact = TrimRangeCandidate(token, 1_450_001, 9_000_456, TrimEndpoint.START)
            var commits = 0
            widget.onCommitCandidate = { commits++ }
            widget.bind(trimState.copy(startUs = exact.startUs, candidate = exact, saveState = EditorWidgetSaveState.FAILED))
            assertEquals("Start\n1.5 s", widget.findViewById<TextView>(R.id.trim_start_value).text.toString())
            assertEquals("End\n9.0 s", widget.findViewById<TextView>(R.id.trim_end_value).text.toString())
            assertTrue(widget.rangeSlider.contentDescription.contains("1.5 s"))
            assertTrue(widget.rangeSlider.contentDescription.contains("9.0 s"))
            assertFalse(widget.isExactInputExpanded)
            assertEquals("1450", widget.startInput.text.toString())
            assertEquals(exact, widget.candidateForRetry)
            assertEquals(0, commits)
        }
    }

    @Test
    fun restoringRadioAndDropdownChoicesEmitsNoCandidateAndKeepsLegacyUnselected() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            var candidates = 0
            var applies = 0
            widget.onCandidateChanged = { candidates++ }
            widget.onApplyCandidate = { applies++ }
            val implicit = visualState.copy(explicitCanvas = false)
            widget.bind(implicit)
            for (id in listOf(R.id.editor_visual_ratio_landscape, R.id.editor_visual_ratio_square, R.id.editor_visual_ratio_portrait)) {
                assertFalse(widget.findViewById<MaterialRadioButton>(id).isChecked)
            }
            assertEquals(it.getString(R.string.editor_ui_original_sizing_choice),
                widget.findViewById<MaterialAutoCompleteTextView>(R.id.editor_visual_background_choice).text.toString())
            widget.bind(visualState.copy(canvas = CanvasVisual(CanvasAspect.PORTRAIT, 0xFFC93C),
                clip = visualState.clip.copy(rotationDegrees = 270, fitMode = VisualFitMode.FILL)))
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_visual_ratio_portrait).isChecked)
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_visual_fill).isChecked)
            assertFalse(widget.findViewById<MaterialRadioButton>(R.id.editor_visual_fit).isChecked)
            assertEquals(it.getString(R.string.editor_ui_rotation_left),
                widget.findViewById<MaterialAutoCompleteTextView>(R.id.editor_visual_rotation_choice).text.toString())
            assertEquals(0, candidates)
            assertEquals(0, applies)
        }
    }

    @Test
    fun radioAndDropdownUserChoicesAreDraftsWithUnchangedUntouchedPrecision() {
        requireNotNull(scenario).onActivity {
            val widget = VisualInspectorView(it)
            var applies = 0
            widget.onApplyCandidate = { applies++ }
            widget.bind(visualState.copy(explicitCanvas = false))
            widget.findViewById<MaterialRadioButton>(R.id.editor_visual_fill).performClick()
            selectChoice(widget.findViewById(R.id.editor_visual_rotation_choice), 2)
            widget.selectSection(VisualInspectorSection.CANVAS)
            widget.findViewById<MaterialRadioButton>(R.id.editor_visual_ratio_square).performClick()
            selectChoice(widget.findViewById(R.id.editor_visual_background_choice), 3)
            val candidate = requireNotNull(widget.currentCandidate)
            assertEquals(VisualFitMode.FILL, candidate.clip.fitMode)
            assertEquals(180, candidate.clip.rotationDegrees)
            assertEquals(visualState.clip.scale, candidate.clip.scale, 0.0)
            assertEquals(visualState.clip.positionX, candidate.clip.positionX, 0.0)
            assertEquals(CanvasAspect.SQUARE, candidate.canvas.aspect)
            assertEquals(0xFF5B3A, candidate.canvas.rgb)
            assertTrue(candidate.explicitCanvas)
            assertEquals(0, applies)
        }
    }

    @Test
    fun actionGridsShareRowsNormallyAndReflowWithoutShrinkingTargetsAtLargeText() {
        requireNotNull(scenario).onActivity { activity ->
            for (scale in listOf(1f, 2f)) {
                val config = Configuration(activity.resources.configuration).apply { fontScale = scale }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
                val first = themed.editorButton("Undo")
                val second = themed.editorButton("Redo")
                val grid = themed.editorActionGrid(first, second)
                measure(grid, themed.editorDp(360))
                assertEquals(if (scale == 1f) 2 else 1, grid.columnCount)
                assertTrue(first.width >= themed.editorDp(49) && first.height >= themed.editorDp(49))
                assertTrue(second.width >= themed.editorDp(49) && second.height >= themed.editorDp(49))
                if (scale == 1f) assertEquals(first.top, second.top) else assertTrue(second.top > first.bottom)
            }
        }
    }

    private fun selectChoice(choice: MaterialAutoCompleteTextView, position: Int) {
        val list = android.widget.ListView(choice.context)
        val adapter = choice.adapter
        val item = adapter.getView(position, null, list)
        // The widget-level test dispatches the same item-click event as the real popup.
        requireNotNull(choice.onItemClickListener).onItemClick(list, item, position, adapter.getItemId(position))
    }

    @Test
    fun largeTextReflowsNamedControlsInBothThemes() {
        requireNotNull(scenario).onActivity { activity ->
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
                val trim = TrimRangeView(themed)
                trim.bind(trimState.copy(recoverRawInput = true))
                measure(trim, themed.editorDp(360))
                assertEquals(LinearLayout.VERTICAL, (trim.findViewById<View>(R.id.trim_start_value).parent as LinearLayout).orientation)
                assertTrue(trim.startInput.minHeight >= themed.editorDp(48))
                assertTrue(trim.endInput.minHeight >= themed.editorDp(48))
                assertTrue(trim.rangeSlider.height >= themed.editorDp(48))
                val inspector = VisualInspectorView(themed)
                inspector.bind(visualState)
                measure(inspector, themed.editorDp(360))
                val picture = inspector.findViewById<MaterialButton>(R.id.editor_visual_picture)
                assertEquals(1, (picture.parent as EditorActionGrid).columnCount)
                assertTrue(picture.height >= themed.editorDp(48))
                assertTrue(picture.contentDescription == null || picture.contentDescription!!.isNotBlank())
                assertTrue(picture.text.isNotBlank())
            }
        }
    }

    private fun attach(activity: MainActivity, widget: View) {
        activity.setContentView(ScrollView(activity).apply { addView(widget) })
        measure(widget, activity.editorDp(360))
    }

    private fun measure(view: View, width: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, width, view.measuredHeight)
        // Size-triggered reflow requests a second measure, just as a real traversal does.
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, width, view.measuredHeight)
    }

    private fun drag(slider: RangeSlider, cancelled: Boolean) {
        val down = SystemClock.uptimeMillis()
        event(slider, down, down, MotionEvent.ACTION_DOWN, slider.width * 0.25f)
        event(slider, down, down + 10, MotionEvent.ACTION_MOVE, slider.width * 0.4f)
        event(slider, down, down + 20, if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, slider.width * 0.4f)
    }

    private fun event(slider: RangeSlider, down: Long, time: Long, action: Int, x: Float) {
        MotionEvent.obtain(down, time, action, x, slider.height / 2f, 0).useEvent { slider.dispatchTouchEvent(it) }
    }

    private fun MotionEvent.useEvent(action: (MotionEvent) -> Unit) {
        try {
            action(this)
        } finally {
            recycle()
        }
    }

    private fun findButton(view: View, label: String): MaterialButton? {
        if (view is MaterialButton && view.text.toString() == label) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findButton(view.getChildAt(index), label)?.let { return it }
        return null
    }
}
