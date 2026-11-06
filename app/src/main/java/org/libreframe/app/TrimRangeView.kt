package org.libreframe.app

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.LinearLayout
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlin.math.abs

data class TrimRangeUiState(
    val token: EditorWidgetToken,
    val sourceDurationUs: Long,
    val startUs: Long,
    val endUs: Long,
    val saveState: EditorWidgetSaveState = EditorWidgetSaveState.SAVED,
    val message: String? = null,
    val candidate: TrimRangeCandidate? = null,
    val rawStartText: String? = null,
    val rawEndText: String? = null,
    val recoverRawInput: Boolean = false,
    val hasUnacceptedRawInput: Boolean = false,
    val enabled: Boolean = true,
    val gesturesEnabled: Boolean = true,
)

data class TrimRawInput(val token: EditorWidgetToken, val startText: String, val endText: String)

/** Long state is authoritative; Material's Float values are never persisted or rebound as edits. */
class TrimRangeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    val startInput = input(R.id.trim_start, R.string.editor_ui_trim_start_description)
    val endInput = input(R.id.trim_end, R.string.editor_ui_trim_end_description)
    val rangeSlider: RangeSlider
    private val slider = GestureSlider(ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets))
    private val summary = LinearLayout(context)
    private val startValue = context.editorText("")
    private val endValue = context.editorText("")
    private val durationValue = context.editorText("")
    private val exactToggle = context.editorButton(context.getString(R.string.editor_ui_exact_times))
    private val exactPanel = LinearLayout(context)
    private val receipt = context.editorText("")
    private val retry = context.editorButton(context.getString(R.string.editor_ui_retry_trim))
    private var state: TrimRangeUiState? = null
    private var binding = false
    private var pointerGesture = false
    private var cancelledDispatch = false
    private var activeEndpoint = TrimEndpoint.START
    private var gestureBaseline: TrimRangeCandidate? = null
    private var shown: TrimRangeCandidate? = null
    private var pending: TrimRangeCandidate? = null
    private var exactExpanded = false
    private var numericConflict = false
    private var commitInFlight = false
    private val stepButtons = mutableListOf<View>()
    private val rangeHelp = context.editorText(context.getString(R.string.editor_ui_trim_help))
    private var proposalOnly = false
    private var secondsScale = false

    var projectCandidate: ((TrimRangeCandidate) -> TrimRangeCandidate)? = null
    var projectStepCandidate: ((TrimRangeCandidate, Long) -> TrimRangeCandidate)? = null
    var onGestureBegin: ((EditorWidgetToken) -> Unit)? = null
    var onCandidateChanged: ((TrimRangeCandidate) -> Unit)? = null
    var onCommitCandidate: ((TrimRangeCandidate) -> Unit)? = null
    var onGestureCancelled: ((EditorWidgetToken) -> Unit)? = null
    var onRawInputChanged: ((TrimRawInput) -> Unit)? = null
    var onRetryRawInput: (() -> Unit)? = null

    val candidateForRetry: TrimRangeCandidate? get() = pending
    val isExactInputExpanded: Boolean get() = exactExpanded

    init {
        id = R.id.editor_trim_controls
        editorSurface()
        addView(context.editorText(context.getString(R.string.editor_ui_trim_title), heading = true))
        addView(rangeHelp)
        rangeSlider = slider
        slider.id = R.id.trim_range
        // Media time keeps its left-to-right direction independently of surrounding RTL text.
        slider.layoutDirection = View.LAYOUT_DIRECTION_LTR
        slider.contentDescription = context.getString(R.string.editor_ui_trim_range_description)
        slider.valueFrom = 0f
        slider.valueTo = 1f
        slider.stepSize = 0f
        slider.values = listOf(0f, 1f)
        slider.labelBehavior = LabelFormatter.LABEL_GONE
        slider.setLabelFormatter { value ->
            state?.let { formatTime(sliderTime(value, it.sourceDurationUs)) }.orEmpty()
        }
        slider.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(slider)
        summary.orientation = HORIZONTAL
        startValue.id = R.id.trim_start_value
        endValue.id = R.id.trim_end_value
        durationValue.id = R.id.trim_duration_value
        summary.addView(startValue)
        summary.addView(endValue)
        addView(summary)
        addView(durationValue)
        exactToggle.id = R.id.trim_exact_times_toggle
        exactToggle.setOnClickListener { setExactInputExpanded(!exactExpanded) }
        addView(exactToggle)
        exactPanel.id = R.id.trim_exact_panel
        exactPanel.orientation = VERTICAL
        exactPanel.addView(context.editorText(context.getString(R.string.editor_ui_exact_time_help)))
        exactPanel.addView(field(startInput, R.string.trim_start_label))
        exactPanel.addView(context.editorActionGrid(
            stepButton(R.string.editor_ui_start_earlier, TrimEndpoint.START, -1_000),
            stepButton(R.string.editor_ui_start_later, TrimEndpoint.START, 1_000)))
        exactPanel.addView(field(endInput, R.string.trim_end_label))
        exactPanel.addView(context.editorActionGrid(
            stepButton(R.string.editor_ui_end_earlier, TrimEndpoint.END, -1_000),
            stepButton(R.string.editor_ui_end_later, TrimEndpoint.END, 1_000)))
        addView(exactPanel)
        receipt.id = R.id.draft_status
        receipt.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        addView(receipt)
        retry.id = R.id.trim_retry
        retry.setOnClickListener {
            if (numericConflict || pending == null) onRetryRawInput?.invoke() else pending?.let(::submit)
        }
        addView(retry)
        setExactInputExpanded(false)
        retry.editorVisible(false)
        slider.beforeTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> beginGesture(event.x)
                MotionEvent.ACTION_CANCEL -> cancelledDispatch = true
            }
        }
        slider.afterTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_UP -> finishGesture(cancelled = false)
                MotionEvent.ACTION_CANCEL -> finishGesture(cancelled = true)
            }
        }
        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || slider.virtualActionInFlight) return@addOnChangeListener
            val index = slider.activeThumbIndex.takeIf { it >= 0 } ?: slider.focusedThumbIndex
            sliderValueChanged(value, index)
        }
        slider.onVirtualValueChanged = ::sliderValueChanged
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (binding) return
                val current = state ?: return
                cancelPendingGesture()
                numericConflict = true
                slider.isEnabled = false
                stepButtons.forEach { it.isEnabled = false }
                setExactInputExpanded(true)
                receipt.setText(R.string.editor_ui_unapplied)
                onRawInputChanged?.invoke(TrimRawInput(current.token, startInput.text.toString(), endInput.text.toString()))
            }
        }
        startInput.addTextChangedListener(watcher)
        endInput.addTextChangedListener(watcher)
    }

    private fun sliderValueChanged(value: Float, index: Int) {
        if (binding || cancelledDispatch || numericConflict || index !in 0..1) return
        val current = state ?: return
        val previous = shown ?: return
        activeEndpoint = if (index == 0) TrimEndpoint.START else TrimEndpoint.END
        val projected = TrimRangeProjection.candidate(current.token, current.sourceDurationUs,
            previous.startUs, previous.endUs, activeEndpoint, sliderTime(value, current.sourceDurationUs))
        val candidate = projectCandidate?.invoke(projected) ?: projected
        if (projectCandidate != null) updateSlider(candidate)
        if (candidate.startUs == previous.startUs && candidate.endUs == previous.endUs) return
        shown = candidate
        showValues(candidate)
        onCandidateChanged?.invoke(candidate)
        if (pointerGesture) {
            val dragging = context.getString(if (proposalOnly) R.string.selected_trim_dragging else R.string.editor_ui_trim_dragging)
            if (receipt.text.toString() != dragging) receipt.text = dragging
        } else submit(candidate)
    }

    fun bind(input: TrimRangeUiState) {
        val value = if (input.saveState == EditorWidgetSaveState.SAVED &&
            (input.candidate != null || input.hasUnacceptedRawInput)) input.copy(saveState = EditorWidgetSaveState.DRAFT) else input
        require(value.sourceDurationUs > 0 && value.startUs >= 0 && value.startUs < value.endUs &&
            value.endUs <= value.sourceDurationUs)
        require(value.candidate == null || (value.candidate.token == value.token && value.candidate.startUs >= 0 &&
            value.candidate.startUs < value.candidate.endUs && value.candidate.endUs <= value.sourceDurationUs))
        if (state?.token != value.token) {
            cancelPendingGesture()
            pending = null
        }

        state = value
        if (value.saveState == EditorWidgetSaveState.SAVED) pending = null
        else if (value.candidate != null) pending = value.candidate
        commitInFlight = value.saveState == EditorWidgetSaveState.SAVING
        val retained = value.candidate ?: shown?.takeIf { pointerGesture && it.token == value.token } ?: pending?.takeIf {
            it.token == value.token && value.saveState in setOf(EditorWidgetSaveState.FAILED, EditorWidgetSaveState.SAVING)
        }
        shown = retained ?: TrimRangeCandidate(value.token, value.startUs, value.endUs, TrimEndpoint.START)
        binding = true
        try {
            val startText = value.rawStartText ?: (value.startUs / 1_000).toString()
            val endText = value.rawEndText ?: (value.endUs / 1_000).toString()
            if (startInput.text.toString() != startText) startInput.setText(startText)
            if (endInput.text.toString() != endText) endInput.setText(endText)
            updateSlider(requireNotNull(shown))
        } finally {
            binding = false
        }
        numericConflict = value.hasUnacceptedRawInput
        val enabled = value.enabled && value.saveState != EditorWidgetSaveState.SAVING &&
            value.saveState != EditorWidgetSaveState.STALE
        slider.isEnabled = enabled && value.gesturesEnabled && !numericConflict
        startInput.isEnabled = enabled
        endInput.isEnabled = enabled
        stepButtons.forEach { it.isEnabled = enabled && value.gesturesEnabled && !numericConflict }
        showValues(requireNotNull(shown))
        receipt.text = value.message ?: context.editorSaveText(value.saveState)
        retry.editorVisible(value.saveState == EditorWidgetSaveState.FAILED &&
            ((pending != null && !numericConflict) || (numericConflict && onRetryRawInput != null)))
        retry.isEnabled = enabled
        if (value.recoverRawInput || value.hasUnacceptedRawInput ||
            TrimRangeProjection.position(value.startUs, value.sourceDurationUs) ==
            TrimRangeProjection.position(value.endUs, value.sourceDurationUs)) setExactInputExpanded(true)
    }

    fun useProposalMode() {
        proposalOnly = true
        rangeHelp.setText(R.string.selected_trim_snap_help)
        stepButtons.zip(listOf(R.string.selected_trim_start_earlier, R.string.selected_trim_start_later,
            R.string.selected_trim_end_earlier, R.string.selected_trim_end_later)).forEach { (button, label) ->
            (button as android.widget.TextView).setText(label)
        }
    }

    fun useSourceSecondsScale() {
        check(state == null) { "Choose the source slider scale before binding it." }
        secondsScale = true
        slider.isSaveEnabled = false
    }

    fun setExactInputExpanded(expanded: Boolean) {
        exactExpanded = expanded
        exactPanel.editorVisible(expanded)
        exactToggle.text = context.getString(if (expanded) R.string.editor_ui_hide_exact_times else R.string.editor_ui_exact_times)
    }

    fun cancelPendingGesture() {
        if (pointerGesture) finishGesture(cancelled = true)
    }

    fun discardCandidate() {
        cancelPendingGesture()
        pending = null
        state?.let { bind(it.copy(candidate = null, saveState =
            if (it.hasUnacceptedRawInput) it.saveState else EditorWidgetSaveState.SAVED)) }
    }

    private fun beginGesture(x: Float) {
        if (!slider.isEnabled || numericConflict) return
        val current = shown ?: return
        pointerGesture = true
        cancelledDispatch = false
        gestureBaseline = current
        val values = slider.values
        val trackWidth = slider.width - slider.paddingLeft - slider.paddingRight
        val startX = slider.paddingLeft + values[0] / slider.valueTo * trackWidth
        val endX = slider.paddingLeft + values[1] / slider.valueTo * trackWidth
        activeEndpoint = if (abs(x - startX) <= abs(x - endX)) TrimEndpoint.START else TrimEndpoint.END
        onGestureBegin?.invoke(current.token)
    }

    private fun finishGesture(cancelled: Boolean) {
        if (!pointerGesture) return
        pointerGesture = false
        val baseline = gestureBaseline
        gestureBaseline = null
        cancelledDispatch = false
        val current = state
        val candidate = shown
        if (baseline == null || current?.token != baseline.token) return
        if (cancelled) {
            shown = baseline
            updateSlider(baseline)
            showValues(baseline)
            receipt.text = current.message ?: context.editorSaveText(current.saveState)
            onGestureCancelled?.invoke(baseline.token)
        } else if (candidate != null && (candidate.startUs != baseline.startUs || candidate.endUs != baseline.endUs)) {
            submit(candidate)
        }
    }

    private fun submit(candidate: TrimRangeCandidate) {
        val current = state ?: return
        if (candidate.token != current.token || !current.enabled || numericConflict || commitInFlight ||
            current.saveState == EditorWidgetSaveState.STALE || current.saveState == EditorWidgetSaveState.SAVING) return
        val callback = onCommitCandidate ?: return
        commitInFlight = true
        pending = candidate
        shown = candidate
        receipt.setText(if (proposalOnly) R.string.selected_trim_draft else R.string.editor_ui_saving)
        retry.editorVisible(false)
        slider.isEnabled = false
        startInput.isEnabled = false
        endInput.isEnabled = false
        stepButtons.forEach { it.isEnabled = false }
        callback(candidate)
    }

    private fun stepButton(label: Int, endpoint: TrimEndpoint, deltaUs: Long) =
        context.editorButton(context.getString(label)).apply {
            stepButtons.add(this)
            setOnClickListener {
                val current = state ?: return@setOnClickListener
                val previous = shown ?: return@setOnClickListener
                if (numericConflict || !current.enabled) return@setOnClickListener
                val projected = TrimRangeProjection.step(current.token, current.sourceDurationUs,
                    previous.startUs, previous.endUs, endpoint, deltaUs)
                val candidate = projectStepCandidate?.invoke(projected, deltaUs) ?: projectCandidate?.invoke(projected) ?: projected
                if (candidate.startUs != previous.startUs || candidate.endUs != previous.endUs) {
                    shown = candidate
                    updateSlider(candidate)
                    showValues(candidate)
                    onCandidateChanged?.invoke(candidate)
                    submit(candidate)
                }
            }
        }

    private fun updateSlider(candidate: TrimRangeCandidate) {
        val current = state ?: return
        val wasBinding = binding
        binding = true
        try {
            if (secondsScale) {
                slider.values = listOf(0f, 0f)
                slider.valueTo = current.sourceDurationUs / 1_000_000f
                slider.values = listOf(candidate.startUs / 1_000_000f, candidate.endUs / 1_000_000f)
            } else slider.values = listOf(TrimRangeProjection.position(candidate.startUs, current.sourceDurationUs),
                TrimRangeProjection.position(candidate.endUs, current.sourceDurationUs))
        } finally {
            binding = wasBinding
        }
    }

    private fun sliderTime(value: Float, durationUs: Long): Long =
        if (secondsScale) (value.toDouble() * 1_000_000).toLong().coerceIn(0, durationUs)
        else TrimRangeProjection.time(value, durationUs)

    private fun showValues(candidate: TrimRangeCandidate) {
        startValue.text = context.getString(R.string.editor_ui_endpoint_time,
            context.getString(R.string.editor_ui_start), formatTime(candidate.startUs))
        endValue.text = context.getString(R.string.editor_ui_endpoint_time,
            context.getString(R.string.editor_ui_end), formatTime(candidate.endUs))
        durationValue.text = context.getString(R.string.editor_ui_duration_time,
            context.getString(R.string.editor_ui_duration), formatTime(candidate.endUs - candidate.startUs))
        slider.contentDescription = context.getString(R.string.editor_ui_trim_spoken_range,
            formatTime(candidate.startUs), formatTime(candidate.endUs))
    }

    private fun formatTime(timeUs: Long): String {
        val number = java.text.NumberFormat.getNumberInstance(resources.configuration.locales[0]).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
            isGroupingUsed = false
        }.format(EditorTimeDisplay.tenths(timeUs))
        return context.getString(R.string.editor_ui_time_us, number)
    }

    private fun input(viewId: Int, label: Int) = TextInputEditText(context).apply {
        id = viewId
        isSaveEnabled = false
        setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
        setTextColor(context.getColor(R.color.corto_on_surface))
        contentDescription = context.getString(label)
        inputType = InputType.TYPE_CLASS_NUMBER
        minHeight = context.editorDp(49)
        setSelectAllOnFocus(true)
    }

    private fun field(input: TextInputEditText, label: Int) = TextInputLayout(context).apply {
        hint = context.getString(label)
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        val radius = context.editorDp(12).toFloat()
        setBoxCornerRadii(radius, radius, radius, radius)
        addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val vertical = resources.configuration.fontScale >= 1.5f || w < context.editorDp(280)
        summary.orientation = if (vertical) VERTICAL else HORIZONTAL
        for (view in listOf(startValue, endValue)) {
            view.layoutParams = if (vertical) LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            else LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
    }

    override fun onDetachedFromWindow() {
        cancelPendingGesture()
        super.onDetachedFromWindow()
    }

    private class GestureSlider(context: Context) : RangeSlider(context) {
        var beforeTouch: ((MotionEvent) -> Unit)? = null
        var afterTouch: ((MotionEvent) -> Unit)? = null
        var onVirtualValueChanged: ((Float, Int) -> Unit)? = null
        var virtualActionInFlight = false
            private set
        private var delegateProvider: AccessibilityNodeProvider? = null
        private var forwardingProvider: AccessibilityNodeProvider? = null

        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
            val delegate = super.getAccessibilityNodeProvider() ?: return null
            if (delegateProvider !== delegate) {
                delegateProvider = delegate
                forwardingProvider = object : AccessibilityNodeProvider() {
                    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
                        delegate.createAccessibilityNodeInfo(virtualViewId)

                    override fun findAccessibilityNodeInfosByText(text: String, virtualViewId: Int): MutableList<AccessibilityNodeInfo>? =
                        delegate.findAccessibilityNodeInfosByText(text, virtualViewId)

                    override fun findFocus(focus: Int): AccessibilityNodeInfo? = delegate.findFocus(focus)

                    override fun addExtraDataToAccessibilityNodeInfo(
                        virtualViewId: Int, info: AccessibilityNodeInfo, extraDataKey: String, arguments: Bundle?,
                    ) = delegate.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

                    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
                        val valueAction = action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id ||
                            action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        if (!valueAction || virtualViewId !in 0..1) return delegate.performAction(virtualViewId, action, arguments)
                        virtualActionInFlight = true
                        try {
                            val changed = delegate.performAction(virtualViewId, action, arguments)
                            // Material resets virtual focus when projected values are rebound. Finish its action before projecting/committing.
                            if (changed) onVirtualValueChanged?.invoke(values[virtualViewId], virtualViewId)
                            return changed
                        } finally { virtualActionInFlight = false }
                    }
                }
            }
            return forwardingProvider
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            beforeTouch?.invoke(event)
            val result = super.dispatchTouchEvent(event)
            afterTouch?.invoke(event)
            return result
        }
    }
}
