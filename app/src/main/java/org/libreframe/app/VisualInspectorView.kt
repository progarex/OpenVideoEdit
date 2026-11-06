package org.libreframe.app

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.widget.LinearLayout
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.radiobutton.MaterialRadioButton

enum class VisualInspectorSection { PICTURE, CANVAS, ADJUST }

data class VisualInspectorConfiguration(
    val showCanvasPage: Boolean = true,
    val showCompare: Boolean = true,
    val showActions: Boolean = true,
    val helpText: String? = null,
)

enum class VisualNumericField {
    CROP_LEFT, CROP_TOP, CROP_RIGHT, CROP_BOTTOM, SCALE, POSITION_X, POSITION_Y, EXPOSURE, CONTRAST, SATURATION,
}

data class VisualInspectorCandidate(
    val token: EditorWidgetToken,
    val canvas: CanvasVisual,
    val clip: ClipVisual,
    val explicitCanvas: Boolean = true,
) {
    fun changesFrom(accepted: VisualInspectorUiState): VisualChange {
        require(token == accepted.token) { "Visual changes belong to a different editor revision or selection." }
        val clipId = token.selectedClipId
        require(clip == accepted.clip || clipId != null) { "Select a clip before changing its visuals." }
        return VisualChange(
            canvas = canvas.takeIf { explicitCanvas && (!accepted.explicitCanvas || it != accepted.canvas) },
            clips = if (clip != accepted.clip && clipId != null) mapOf(clipId to clip) else emptyMap(),
        )
    }
}

data class VisualInspectorUiState(
    val token: EditorWidgetToken,
    val canvas: CanvasVisual,
    val clip: ClipVisual,
    val orientedSourceWidth: Int,
    val orientedSourceHeight: Int,
    val canEditVisuals: Boolean = true,
    val saveState: EditorWidgetSaveState = EditorWidgetSaveState.SAVED,
    val message: String? = null,
    val candidate: VisualInspectorCandidate? = null,
    val rawValues: Map<VisualNumericField, String> = emptyMap(),
    val recoverRawInput: Boolean = false,
    val compareOriginal: Boolean = false,
    val explicitCanvas: Boolean = true,
    val canChangeValues: Boolean = true,
)

/** Edits a local typed draft. Only the caller may acknowledge an atomic Apply as saved. */
class VisualInspectorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    private val configuration: VisualInspectorConfiguration = VisualInspectorConfiguration(),
) : LinearLayout(context, attrs) {
    private val tabs = EditorActionGrid(context, maximumColumns = 3, minimumCellDp = 88)
    private val panels = VisualInspectorSection.values().associateWith { LinearLayout(context).apply { orientation = VERTICAL } }
    private val tabButtons = mutableMapOf<VisualInspectorSection, MaterialButton>()
    private val sliders = mutableMapOf<VisualNumericField, Slider>()
    private val readouts = mutableMapOf<VisualNumericField, MaterialTextView>()
    private val inputs = mutableMapOf<VisualNumericField, TextInputEditText>()
    private val inputLayouts = mutableMapOf<VisualNumericField, TextInputLayout>()
    private val rawDraft = mutableMapOf<VisualNumericField, String>()
    private val errors = mutableMapOf<VisualNumericField, Int>()
    private val cropHorizontal = cropSlider(R.id.editor_visual_crop_horizontal, R.string.editor_ui_crop_horizontal)
    private val cropVertical = cropSlider(R.id.editor_visual_crop_vertical, R.string.editor_ui_crop_vertical)
    private val cropHorizontalValue = context.editorText("")
    private val cropVerticalValue = context.editorText("")
    private val pictureNumbers = LinearLayout(context).apply { orientation = VERTICAL }
    private val adjustNumbers = LinearLayout(context).apply { orientation = VERTICAL }
    private val pictureExact = context.editorButton(context.getString(R.string.editor_ui_exact_picture))
    private val adjustExact = context.editorButton(context.getString(R.string.editor_ui_exact_adjust))
    private val fit = context.editorRadio(context.getString(R.string.editor_ui_fit_short), context.getString(R.string.editor_ui_fit))
    private val fill = context.editorRadio(context.getString(R.string.editor_ui_fill_short), context.getString(R.string.editor_ui_fill))
    private val mirrorX = context.editorButton(context.getString(R.string.editor_ui_mirror_x))
    private val mirrorY = context.editorButton(context.getString(R.string.editor_ui_mirror_y))
    private val rotation = context.editorText("")
    private val ratios = mutableMapOf<CanvasAspect, MaterialRadioButton>()
    private val originalCanvas = context.editorText(context.getString(R.string.editor_ui_original_canvas))
    private val geometryNotice = context.editorText(context.getString(R.string.editor_ui_default_visual_canvas))
    private val solidChoices = listOf(
        0x000000 to R.string.editor_ui_black, 0x1F1A33 to R.string.editor_ui_ink,
        0xFFF4E6 to R.string.editor_ui_cream, 0xFF5B3A to R.string.editor_ui_coral,
        0xFFC93C to R.string.editor_ui_sun, 0xFFFFFF to R.string.editor_ui_white,
    )
    private val rotationLabels = listOf(R.string.editor_ui_rotation_zero, R.string.editor_ui_rotation_ninety,
        R.string.editor_ui_rotation_half, R.string.editor_ui_rotation_left).map(context::getString)
    private val rotationChoice = EditorChoiceField(context, R.id.editor_visual_rotation_choice,
        context.getString(R.string.editor_ui_rotation_choice), rotationLabels) { index ->
        if (!binding) changeClip { it.copy(rotationDegrees = index * 90) }
    }
    private val backgroundChoice = EditorChoiceField(context, R.id.editor_visual_background_choice,
        context.getString(R.string.editor_ui_background), solidChoices.map { (rgb, name) ->
            context.getString(R.string.editor_ui_swatch_label, context.getString(name), rgb)
        }) { index ->
        if (!binding && index in solidChoices.indices) {
            candidate?.let { previous ->
                changeCandidate(previous.copy(canvas = previous.canvas.copy(rgb = solidChoices[index].first), explicitCanvas = true))
            }
        }
    }
    private val compare = context.editorButton(context.getString(R.string.editor_ui_compare))
    private val compareDescription = context.editorText("")
    private val receipt = context.editorText("")
    private val apply = context.editorButton(context.getString(R.string.editor_ui_apply_visuals), primary = true)
    private val cancel = context.editorButton(context.getString(R.string.editor_ui_cancel_visuals))
    private val retry = context.editorButton(context.getString(R.string.editor_ui_retry_visuals))
    private var state: VisualInspectorUiState? = null
    private var candidate: VisualInspectorCandidate? = null
    private var binding = false
    private var commitInFlight = false
    private var section = VisualInspectorSection.PICTURE
    private var pictureExpanded = false
    private var adjustExpanded = false
    private var comparingOriginal = false
    private var gestureRestore: Pair<VisualInspectorCandidate, Map<VisualNumericField, String>>? = null

    var onCandidateChanged: ((VisualInspectorCandidate) -> Unit)? = null
    var onApplyCandidate: ((VisualInspectorCandidate) -> Unit)? = null
    var onCancelChanges: ((EditorWidgetToken) -> Unit)? = null
    var onRawDraftChanged: ((EditorWidgetToken, Map<VisualNumericField, String>) -> Unit)? = null
    var onCompareChanged: ((Boolean) -> Unit)? = null

    val currentCandidate: VisualInspectorCandidate? get() = candidate
    val currentSection: VisualInspectorSection get() = section
    val hasValidCandidate: Boolean get() = candidate != null && errors.isEmpty()
    fun captureRawValues(): Map<VisualNumericField, String> = rawDraft.toMap()

    init {
        id = R.id.editor_visual_inspector
        editorSurface()
        addView(context.editorText(context.getString(R.string.editor_ui_visual_title), heading = true))
        addView(context.editorText(configuration.helpText ?: context.getString(R.string.editor_ui_visual_help)))
        addView(geometryNotice)
        geometryNotice.editorVisible(false)
        for ((page, label, viewId) in listOf(
            Triple(VisualInspectorSection.PICTURE, R.string.editor_ui_picture, R.id.editor_visual_picture),
            Triple(VisualInspectorSection.CANVAS, R.string.editor_ui_canvas, R.id.editor_visual_canvas),
            Triple(VisualInspectorSection.ADJUST, R.string.editor_ui_adjust, R.id.editor_visual_adjust),
        )) {
            if (page == VisualInspectorSection.CANVAS && !configuration.showCanvasPage) continue
            val button = context.editorButton(context.getString(label)).apply {
                id = viewId
                isCheckable = true
                setOnClickListener { selectSection(page) }
            }
            tabButtons[page] = button
            tabs.addView(button)
        }
        addView(tabs)
        panels.values.forEach(::addView)
        buildPicture()
        buildCanvas()
        buildAdjust()
        receipt.id = R.id.editor_visual_status
        receipt.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        addView(receipt)
        apply.id = R.id.editor_visual_apply
        cancel.id = R.id.editor_visual_cancel
        retry.id = R.id.editor_visual_retry
        apply.setOnClickListener { submit() }
        retry.setOnClickListener { submit() }
        cancel.setOnClickListener { cancelChanges() }
        addView(context.editorActionGrid(apply, cancel))
        addView(retry)
        retry.editorVisible(false)
        selectSection(section)
        setExactValuesExpanded(VisualInspectorSection.PICTURE, false)
        setExactValuesExpanded(VisualInspectorSection.ADJUST, false)
    }

    fun bind(value: VisualInspectorUiState) {
        require(value.candidate == null || value.candidate.token == value.token)
        val sameToken = state?.token == value.token
        if (!sameToken) gestureRestore = null
        val retained = if (sameToken && value.saveState != EditorWidgetSaveState.SAVED) candidate else null
        state = value
        commitInFlight = value.saveState == EditorWidgetSaveState.SAVING
        candidate = value.candidate ?: retained ?: VisualInspectorCandidate(value.token, value.canvas, value.clip, value.explicitCanvas)
        rawDraft.clear()
        rawDraft.putAll(value.rawValues)
        comparingOriginal = value.compareOriginal
        rebuildFromRaw(notify = false)
        if (value.recoverRawInput || value.rawValues.isNotEmpty()) {
            val hasPicture = value.rawValues.keys.any { it.ordinal <= VisualNumericField.POSITION_Y.ordinal }
            val hasAdjust = value.rawValues.keys.any { it.ordinal >= VisualNumericField.EXPOSURE.ordinal }
            if (hasPicture) setExactValuesExpanded(VisualInspectorSection.PICTURE, true)
            if (hasAdjust) setExactValuesExpanded(VisualInspectorSection.ADJUST, true)
            selectSection(if (hasPicture) VisualInspectorSection.PICTURE else VisualInspectorSection.ADJUST)
        }
        refresh()
    }

    fun selectSection(value: VisualInspectorSection) {
        if (value == VisualInspectorSection.CANVAS && !configuration.showCanvasPage) return
        section = value
        for ((page, panel) in panels) panel.editorVisible(page == value && state?.canEditVisuals == true &&
            state?.token?.selectedClipId != null)
        for ((page, button) in tabButtons) button.isChecked = page == value
    }

    fun setExactValuesExpanded(page: VisualInspectorSection, expanded: Boolean) {
        when (page) {
            VisualInspectorSection.PICTURE -> {
                pictureExpanded = expanded
                pictureNumbers.editorVisible(expanded)
                pictureExact.setText(if (expanded) R.string.editor_ui_hide_exact_values else R.string.editor_ui_exact_picture)
            }
            VisualInspectorSection.ADJUST -> {
                adjustExpanded = expanded
                adjustNumbers.editorVisible(expanded)
                adjustExact.setText(if (expanded) R.string.editor_ui_hide_exact_values else R.string.editor_ui_exact_adjust)
            }
            VisualInspectorSection.CANVAS -> Unit
        }
    }

    fun cancelChanges() {
        val accepted = state ?: return
        if (commitInFlight) return
        candidate = VisualInspectorCandidate(accepted.token, accepted.canvas, accepted.clip, accepted.explicitCanvas)
        rawDraft.clear()
        errors.clear()
        onRawDraftChanged?.invoke(accepted.token, emptyMap())
        onCancelChanges?.invoke(accepted.token)
        refresh()
    }

    private fun buildPicture() {
        val panel = panels.getValue(VisualInspectorSection.PICTURE)
        fit.id = R.id.editor_visual_fit
        fill.id = R.id.editor_visual_fill
        for (button in listOf(mirrorX, mirrorY)) button.isCheckable = true
        fit.setOnClickListener { changeClip { it.copy(fitMode = VisualFitMode.FIT) } }
        fill.setOnClickListener { changeClip { it.copy(fitMode = VisualFitMode.FILL) } }
        panel.addView(context.editorActionGrid(fit, fill, minimumCellDp = 96).apply {
            id = R.id.editor_visual_fit_choices
            singleSelection = true
        })
        panel.addView(context.editorText(context.getString(R.string.editor_ui_fit_help)))
        panel.addView(rotationChoice)
        val rotateLeft = context.editorButton(context.getString(R.string.editor_ui_rotate_left)).apply {
            id = R.id.editor_visual_rotate_left
            setOnClickListener { changeClip { it.copy(rotationDegrees = (it.rotationDegrees + 270) % 360) } }
        }
        val rotateRight = context.editorButton(context.getString(R.string.editor_ui_rotate_right)).apply {
            id = R.id.editor_visual_rotate_right
            setOnClickListener { changeClip { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) } }
        }
        panel.addView(context.editorActionGrid(rotateLeft, rotateRight))
        mirrorX.id = R.id.editor_visual_mirror_x
        mirrorY.id = R.id.editor_visual_mirror_y
        mirrorX.setOnClickListener { changeClip { it.copy(mirrorX = !it.mirrorX) } }
        mirrorY.setOnClickListener { changeClip { it.copy(mirrorY = !it.mirrorY) } }
        panel.addView(context.editorActionGrid(mirrorX, mirrorY))
        panel.addView(sliderRow(VisualNumericField.SCALE, R.id.editor_visual_scale, R.string.editor_ui_scale, 0.1f, 4f))
        panel.addView(sliderRow(VisualNumericField.POSITION_X, R.id.editor_visual_position_x, R.string.editor_ui_position_x, -1f, 1f))
        panel.addView(sliderRow(VisualNumericField.POSITION_Y, R.id.editor_visual_position_y, R.string.editor_ui_position_y, -1f, 1f))
        panel.addView(context.editorText(context.getString(R.string.editor_ui_crop_title), heading = true))
        panel.addView(context.editorText(context.getString(R.string.editor_ui_crop_help)))
        panel.addView(context.editorText(context.getString(R.string.editor_ui_crop_horizontal)))
        panel.addView(cropHorizontalValue)
        panel.addView(cropHorizontal)
        panel.addView(context.editorText(context.getString(R.string.editor_ui_crop_vertical)))
        panel.addView(cropVerticalValue)
        panel.addView(cropVertical)
        panel.addView(context.editorButton(context.getString(R.string.editor_ui_reset_crop)).apply {
            setOnClickListener {
                changeClip(setOf(VisualNumericField.CROP_LEFT, VisualNumericField.CROP_TOP,
                    VisualNumericField.CROP_RIGHT, VisualNumericField.CROP_BOTTOM)) { it.copy(crop = NormalizedCrop()) }
            }
        })
        pictureExact.id = R.id.editor_visual_exact_picture
        pictureExact.setOnClickListener { setExactValuesExpanded(VisualInspectorSection.PICTURE, !pictureExpanded) }
        panel.addView(pictureExact)
        for (field in listOf(VisualNumericField.CROP_LEFT, VisualNumericField.CROP_TOP, VisualNumericField.CROP_RIGHT,
            VisualNumericField.CROP_BOTTOM, VisualNumericField.SCALE, VisualNumericField.POSITION_X, VisualNumericField.POSITION_Y)) {
            pictureNumbers.addView(numericRow(field))
        }
        panel.addView(pictureNumbers)
        cropHorizontal.addOnChangeListener { slider, value, fromUser ->
            if (!binding && fromUser) {
                val index = slider.activeThumbIndex.takeIf { it >= 0 } ?: slider.focusedThumbIndex
                changeCrop(if (index == 0) VisualNumericField.CROP_LEFT else VisualNumericField.CROP_RIGHT, value.toDouble())
            }
        }
        cropVertical.addOnChangeListener { slider, value, fromUser ->
            if (!binding && fromUser) {
                val index = slider.activeThumbIndex.takeIf { it >= 0 } ?: slider.focusedThumbIndex
                changeCrop(if (index == 0) VisualNumericField.CROP_TOP else VisualNumericField.CROP_BOTTOM, value.toDouble())
            }
        }
    }

    private fun buildCanvas() {
        val panel = panels.getValue(VisualInspectorSection.CANVAS)
        panel.addView(context.editorText(context.getString(R.string.editor_ui_canvas_help)))
        panel.addView(originalCanvas)
        val choices = EditorActionGrid(context, maximumColumns = 3, minimumCellDp = 88).apply {
            id = R.id.editor_visual_ratio_choices
            singleSelection = true
        }
        for ((aspect, label, viewId) in listOf(
            Triple(CanvasAspect.LANDSCAPE, R.string.editor_ui_ratio_landscape, R.id.editor_visual_ratio_landscape),
            Triple(CanvasAspect.SQUARE, R.string.editor_ui_ratio_square, R.id.editor_visual_ratio_square),
            Triple(CanvasAspect.PORTRAIT, R.string.editor_ui_ratio_portrait, R.id.editor_visual_ratio_portrait),
        )) {
            val shortLabel = when (aspect) {
                CanvasAspect.LANDSCAPE -> R.string.editor_ui_ratio_landscape_short
                CanvasAspect.SQUARE -> R.string.editor_ui_ratio_square_short
                CanvasAspect.PORTRAIT -> R.string.editor_ui_ratio_portrait_short
            }
            val button = context.editorRadio(context.getString(shortLabel), context.getString(label)).apply {
                id = viewId
                setOnClickListener {
                    val previous = candidate ?: return@setOnClickListener
                    changeCandidate(previous.copy(canvas = previous.canvas.copy(aspect = aspect), explicitCanvas = true))
                }
            }
            ratios[aspect] = button
            choices.addView(button)
        }
        panel.addView(choices)
        panel.addView(rotation)
        panel.addView(backgroundChoice)
        panel.addView(context.editorText(context.getString(R.string.editor_ui_background_choice_help)))
    }

    private fun buildAdjust() {
        val panel = panels.getValue(VisualInspectorSection.ADJUST)
        panel.addView(sliderRow(VisualNumericField.EXPOSURE, R.id.editor_visual_exposure, R.string.editor_ui_exposure, -2f, 2f))
        panel.addView(sliderRow(VisualNumericField.CONTRAST, R.id.editor_visual_contrast, R.string.editor_ui_contrast, 0f, 2f))
        panel.addView(sliderRow(VisualNumericField.SATURATION, R.id.editor_visual_saturation, R.string.editor_ui_saturation, 0f, 2f))
        panel.addView(context.editorButton(context.getString(R.string.editor_ui_reset_adjustments)).apply {
            setOnClickListener {
                changeClip(setOf(VisualNumericField.EXPOSURE, VisualNumericField.CONTRAST, VisualNumericField.SATURATION)) {
                    it.copy(exposureEv = 0.0, contrast = 1.0, saturation = 1.0)
                }
            }
        })
        compare.id = R.id.editor_visual_compare
        compare.isCheckable = true
        compare.setOnClickListener {
            comparingOriginal = !comparingOriginal
            refreshCompare()
            onCompareChanged?.invoke(comparingOriginal)
        }
        panel.addView(compare)
        panel.addView(compareDescription)
        compare.editorVisible(configuration.showCompare)
        compareDescription.editorVisible(configuration.showCompare)
        adjustExact.id = R.id.editor_visual_exact_adjust
        adjustExact.setOnClickListener { setExactValuesExpanded(VisualInspectorSection.ADJUST, !adjustExpanded) }
        panel.addView(adjustExact)
        for (field in listOf(VisualNumericField.EXPOSURE, VisualNumericField.CONTRAST, VisualNumericField.SATURATION)) {
            adjustNumbers.addView(numericRow(field))
        }
        panel.addView(adjustNumbers)
    }

    private fun sliderRow(field: VisualNumericField, viewId: Int, label: Int, from: Float, to: Float): LinearLayout {
        val row = LinearLayout(context).apply { orientation = VERTICAL }
        row.addView(context.editorText(context.getString(label)))
        val readout = context.editorText("")
        readouts[field] = readout
        val reset = context.editorButton(context.getString(R.string.editor_ui_reset_short)).apply {
            contentDescription = context.getString(R.string.editor_ui_reset_value, context.getString(label))
            setOnClickListener { changeNumber(field, neutral(field)) }
        }
        row.addView(context.editorActionGrid(readout, reset, minimumCellDp = 104))
        val slider = DraftSlider(ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets)).apply {
            id = viewId
            contentDescription = context.getString(label)
            valueFrom = from
            valueTo = to
            stepSize = 0f
            value = from
            labelBehavior = LabelFormatter.LABEL_GONE
            setLabelFormatter { formatReadout(field, it.toDouble()) }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            beforeTouch = ::beforeDraftTouch
            afterTouch = ::afterDraftTouch
        }
        sliders[field] = slider
        slider.addOnChangeListener { _, value, fromUser ->
            if (!binding && fromUser) changeNumber(field, value.toDouble())
        }
        row.addView(slider, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun cropSlider(viewId: Int, label: Int) =
        DraftRangeSlider(ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets)).apply {
            id = viewId
            contentDescription = context.getString(label)
            valueFrom = 0f
            valueTo = 1f
            stepSize = 0f
            values = listOf(0f, 1f)
            labelBehavior = LabelFormatter.LABEL_GONE
            setLabelFormatter { context.getString(R.string.editor_ui_fraction_value, it.toDouble()) }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            beforeTouch = ::beforeDraftTouch
            afterTouch = ::afterDraftTouch
        }

    private fun numericRow(field: VisualNumericField): LinearLayout {
        val row = LinearLayout(context).apply { orientation = VERTICAL }
        val label = fieldLabel(field)
        val input = TextInputEditText(context).apply {
            id = fieldId(field)
            isSaveEnabled = false
            contentDescription = context.getString(label)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            minHeight = context.editorDp(49)
            setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
            setTextColor(context.getColor(R.color.corto_on_surface))
            setSelectAllOnFocus(true)
        }
        val layout = TextInputLayout(context).apply {
            hint = context.getString(label)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            val radius = context.editorDp(12).toFloat()
            setBoxCornerRadii(radius, radius, radius, radius)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        inputs[field] = input
        inputLayouts[field] = layout
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (binding) return
                val current = state ?: return
                rawDraft[field] = s.toString()
                onRawDraftChanged?.invoke(current.token, rawDraft.toMap())
                rebuildFromRaw(notify = true)
                refresh()
            }
        })
        row.addView(layout)
        val steps = EditorActionGrid(context)
        for (direction in listOf(-1, 1)) {
            steps.addView(context.editorButton(context.getString(
                if (direction < 0) R.string.editor_ui_step_decrease else R.string.editor_ui_step_increase,
                fineStep(field).toString(),
            )).apply {
                contentDescription = context.getString(
                    if (direction < 0) R.string.editor_ui_decrease_value else R.string.editor_ui_increase_value,
                    context.getString(label), fineStep(field).toString())
                setOnClickListener {
                    val previous = candidate ?: return@setOnClickListener
                    changeNumber(field, number(previous.clip, field) + direction * fineStep(field))
                }
            })
        }
        row.addView(steps)
        return row
    }

    private fun changeNumber(field: VisualNumericField, value: Double) {
        val previous = candidate ?: return
        if (field.ordinal <= VisualNumericField.CROP_BOTTOM.ordinal) {
            changeCrop(field, value)
            return
        }
        val limited = when (field) {
            VisualNumericField.SCALE -> value.coerceIn(0.1, 4.0)
            VisualNumericField.POSITION_X, VisualNumericField.POSITION_Y -> value.coerceIn(-1.0, 1.0)
            VisualNumericField.EXPOSURE -> value.coerceIn(-2.0, 2.0)
            else -> value.coerceIn(0.0, 2.0)
        }
        val updated = when (field) {
            VisualNumericField.SCALE -> previous.clip.copy(scale = limited)
            VisualNumericField.POSITION_X -> previous.clip.copy(positionX = limited)
            VisualNumericField.POSITION_Y -> previous.clip.copy(positionY = limited)
            VisualNumericField.EXPOSURE -> previous.clip.copy(exposureEv = limited)
            VisualNumericField.CONTRAST -> previous.clip.copy(contrast = limited)
            VisualNumericField.SATURATION -> previous.clip.copy(saturation = limited)
            else -> previous.clip
        }
        changeClip(setOf(field)) { updated }
    }

    private fun changeCrop(field: VisualNumericField, value: Double) {
        val current = state ?: return
        val previous = candidate ?: return
        if (current.orientedSourceWidth <= 0 || current.orientedSourceHeight <= 0) return
        val crop = previous.clip.crop
        val minimumX = 1.0 / current.orientedSourceWidth
        val minimumY = 1.0 / current.orientedSourceHeight
        fun lowerEdgeMaximum(opposite: Double, minimum: Double): Double {
            val limit = (opposite - minimum).coerceAtLeast(0.0)
            return if (opposite - limit < minimum) Math.nextDown(limit).coerceAtLeast(0.0) else limit
        }
        fun upperEdgeMinimum(opposite: Double, minimum: Double): Double {
            val limit = (opposite + minimum).coerceAtMost(1.0)
            return if (limit - opposite < minimum) Math.nextUp(limit).coerceAtMost(1.0) else limit
        }
        val updated = when (field) {
            VisualNumericField.CROP_LEFT -> crop.copy(left = value.coerceIn(0.0, lowerEdgeMaximum(crop.right, minimumX)))
            VisualNumericField.CROP_RIGHT -> crop.copy(right = value.coerceIn(upperEdgeMinimum(crop.left, minimumX), 1.0))
            VisualNumericField.CROP_TOP -> crop.copy(top = value.coerceIn(0.0, lowerEdgeMaximum(crop.bottom, minimumY)))
            VisualNumericField.CROP_BOTTOM -> crop.copy(bottom = value.coerceIn(upperEdgeMinimum(crop.top, minimumY), 1.0))
            else -> crop
        }
        changeClip(setOf(field)) { it.copy(crop = updated) }
    }

    private fun changeClip(clearedFields: Set<VisualNumericField> = emptySet(), update: (ClipVisual) -> ClipVisual) {
        val previous = candidate ?: return
        if (!canInteract()) return
        for (field in clearedFields) rawDraft.remove(field)
        candidate = previous.copy(clip = update(previous.clip))
        state?.let { onRawDraftChanged?.invoke(it.token, rawDraft.toMap()) }
        rebuildFromRaw(notify = false)
        refresh()
        candidate?.takeIf { it != previous }?.let { onCandidateChanged?.invoke(it) }
    }

    private fun changeCandidate(value: VisualInspectorCandidate) {
        if (!canInteract()) return
        val previous = candidate
        candidate = value
        refresh()
        if (previous != value) onCandidateChanged?.invoke(value)
    }

    private fun rebuildFromRaw(notify: Boolean) {
        errors.clear()
        val current = state ?: return
        val previous = candidate ?: return
        val values = VisualNumericField.values().associateWith { number(previous.clip, it) }.toMutableMap()
        for ((field, text) in rawDraft) {
            val parsed = text.trim().toDoubleOrNull()
            if (parsed == null || !parsed.isFinite()) errors[field] = R.string.editor_ui_invalid_number
            else values[field] = parsed
        }
        fun checkRange(field: VisualNumericField, from: Double, to: Double, error: Int) {
            if (values.getValue(field) !in from..to) errors[field] = error
        }
        checkRange(VisualNumericField.SCALE, 0.1, 4.0, R.string.editor_ui_invalid_scale)
        checkRange(VisualNumericField.POSITION_X, -1.0, 1.0, R.string.editor_ui_invalid_position)
        checkRange(VisualNumericField.POSITION_Y, -1.0, 1.0, R.string.editor_ui_invalid_position)
        checkRange(VisualNumericField.EXPOSURE, -2.0, 2.0, R.string.editor_ui_invalid_exposure)
        checkRange(VisualNumericField.CONTRAST, 0.0, 2.0, R.string.editor_ui_invalid_adjustment)
        checkRange(VisualNumericField.SATURATION, 0.0, 2.0, R.string.editor_ui_invalid_adjustment)
        val cropFields = listOf(VisualNumericField.CROP_LEFT, VisualNumericField.CROP_TOP,
            VisualNumericField.CROP_RIGHT, VisualNumericField.CROP_BOTTOM)
        val left = values.getValue(VisualNumericField.CROP_LEFT)
        val top = values.getValue(VisualNumericField.CROP_TOP)
        val right = values.getValue(VisualNumericField.CROP_RIGHT)
        val bottom = values.getValue(VisualNumericField.CROP_BOTTOM)
        if (current.orientedSourceWidth <= 0 || current.orientedSourceHeight <= 0) {
            cropFields.forEach { errors[it] = R.string.editor_ui_source_dimensions_needed }
        } else if (cropFields.any { values.getValue(it) !in 0.0..1.0 } ||
            right - left < 1.0 / current.orientedSourceWidth || bottom - top < 1.0 / current.orientedSourceHeight) {
            cropFields.forEach { errors.putIfAbsent(it, R.string.editor_ui_invalid_crop) }
        }
        if (errors.isEmpty()) {
            candidate = previous.copy(clip = previous.clip.copy(
                crop = NormalizedCrop(left, top, right, bottom),
                scale = values.getValue(VisualNumericField.SCALE),
                positionX = values.getValue(VisualNumericField.POSITION_X),
                positionY = values.getValue(VisualNumericField.POSITION_Y),
                exposureEv = values.getValue(VisualNumericField.EXPOSURE),
                contrast = values.getValue(VisualNumericField.CONTRAST),
                saturation = values.getValue(VisualNumericField.SATURATION),
            ))
            if (notify) candidate?.takeIf { it != previous }?.let { onCandidateChanged?.invoke(it) }
        }
    }

    private fun submit() {
        val current = state ?: return
        val proposed = candidate ?: return
        if (!canInteract() || errors.isNotEmpty() || proposed.token != current.token || !candidateDirty()) return
        val callback = onApplyCandidate ?: return
        commitInFlight = true
        receipt.setText(R.string.editor_ui_saving)
        refreshEnabled()
        callback(proposed)
    }

    private fun candidateDirty(): Boolean {
        val current = state ?: return false
        val proposed = candidate ?: return false
        return proposed.canvas != current.canvas || proposed.clip != current.clip ||
            proposed.explicitCanvas != current.explicitCanvas || rawDraft.isNotEmpty()
    }

    private fun canInteract(): Boolean {
        val current = state ?: return false
        return current.canEditVisuals && current.canChangeValues && current.token.selectedClipId != null && !commitInFlight &&
            current.saveState != EditorWidgetSaveState.STALE
    }

    private fun refresh() {
        val current = state ?: return
        val proposed = candidate ?: return
        binding = true
        try {
            for ((field, slider) in sliders) {
                val value = number(proposed.clip, field)
                slider.value = value.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
                readouts[field]?.text = formatReadout(field, value)
            }
            cropHorizontal.values = listOf(proposed.clip.crop.left.toFloat(), proposed.clip.crop.right.toFloat())
            cropVertical.values = listOf(proposed.clip.crop.top.toFloat(), proposed.clip.crop.bottom.toFloat())
            cropHorizontalValue.text = context.getString(R.string.editor_ui_crop_value, proposed.clip.crop.left, proposed.clip.crop.right)
            cropVerticalValue.text = context.getString(R.string.editor_ui_crop_value, proposed.clip.crop.top, proposed.clip.crop.bottom)
            rotationChoice.bindText(rotationLabels[proposed.clip.rotationDegrees / 90])
            rotation.text = if (proposed.explicitCanvas) context.getString(when (proposed.canvas.aspect) {
                CanvasAspect.LANDSCAPE -> R.string.editor_ui_ratio_landscape
                CanvasAspect.SQUARE -> R.string.editor_ui_ratio_square
                CanvasAspect.PORTRAIT -> R.string.editor_ui_ratio_portrait
            }) else ""
            rotation.editorVisible(proposed.explicitCanvas)
            fit.isChecked = proposed.clip.fitMode == VisualFitMode.FIT
            fill.isChecked = proposed.clip.fitMode == VisualFitMode.FILL
            mirrorX.isChecked = proposed.clip.mirrorX
            mirrorY.isChecked = proposed.clip.mirrorY
            originalCanvas.editorVisible(!proposed.explicitCanvas)
            val defaultVisualCanvas = !proposed.explicitCanvas && proposed.clip != ClipVisual()
            originalCanvas.setText(if (defaultVisualCanvas) R.string.editor_ui_default_visual_canvas else R.string.editor_ui_original_canvas)
            geometryNotice.editorVisible(defaultVisualCanvas && configuration.showCanvasPage)
            ratios.forEach { (aspect, button) -> button.isChecked = proposed.explicitCanvas && proposed.canvas.aspect == aspect }
            val solidIndex = solidChoices.indexOfFirst { it.first == proposed.canvas.rgb }
            backgroundChoice.bindText(when {
                !proposed.explicitCanvas -> context.getString(R.string.editor_ui_original_sizing_choice)
                solidIndex >= 0 -> backgroundChoice.optionLabels[solidIndex]
                else -> context.getString(R.string.editor_ui_custom_solid, proposed.canvas.rgb)
            })
            for ((field, input) in inputs) {
                val text = rawDraft[field] ?: number(proposed.clip, field).toString()
                if (input.text.toString() != text) input.setText(text)
                inputLayouts[field]?.error = errors[field]?.let(context::getString)
            }
        } finally {
            binding = false
        }
        val eligible = current.canEditVisuals && current.token.selectedClipId != null
        tabs.editorVisible(eligible)
        if (!eligible) geometryNotice.editorVisible(false)
        panels.forEach { (page, panel) -> panel.editorVisible(eligible && page == section) }
        receipt.text = when {
            !current.canEditVisuals -> current.message ?: context.getString(R.string.editor_ui_visual_unavailable)
            current.token.selectedClipId == null -> context.getString(R.string.editor_ui_select_clip)
            commitInFlight -> context.getString(R.string.editor_ui_saving)
            current.saveState in setOf(EditorWidgetSaveState.FAILED, EditorWidgetSaveState.STALE) ->
                current.message ?: context.editorSaveText(current.saveState)
            candidateDirty() || errors.isNotEmpty() -> context.getString(R.string.editor_ui_unapplied)
            else -> current.message ?: context.editorSaveText(current.saveState)
        }
        refreshCompare()
        refreshEnabled()
    }

    private fun refreshCompare() {
        compare.isChecked = comparingOriginal
        compareDescription.setText(if (comparingOriginal) R.string.editor_ui_compare_original else R.string.editor_ui_compare_edited)
    }

    private fun refreshEnabled() {
        val current = state ?: return
        val enabled = canInteract()
        val eligible = current.canEditVisuals && current.token.selectedClipId != null
        for (panel in panels.values) setEnabledRecursively(panel, enabled)
        apply.editorVisible(eligible && configuration.showActions)
        cancel.editorVisible(eligible && configuration.showActions)
        apply.isEnabled = enabled && errors.isEmpty() && candidateDirty()
        cancel.isEnabled = !commitInFlight && eligible && (candidateDirty() || errors.isNotEmpty())
        retry.editorVisible(eligible && configuration.showActions && current.saveState == EditorWidgetSaveState.FAILED && candidateDirty())
        retry.isEnabled = enabled && errors.isEmpty()
    }

    private fun setEnabledRecursively(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) for (index in 0 until view.childCount) setEnabledRecursively(view.getChildAt(index), enabled)
    }

    private fun number(clip: ClipVisual, field: VisualNumericField): Double = when (field) {
        VisualNumericField.CROP_LEFT -> clip.crop.left
        VisualNumericField.CROP_TOP -> clip.crop.top
        VisualNumericField.CROP_RIGHT -> clip.crop.right
        VisualNumericField.CROP_BOTTOM -> clip.crop.bottom
        VisualNumericField.SCALE -> clip.scale
        VisualNumericField.POSITION_X -> clip.positionX
        VisualNumericField.POSITION_Y -> clip.positionY
        VisualNumericField.EXPOSURE -> clip.exposureEv
        VisualNumericField.CONTRAST -> clip.contrast
        VisualNumericField.SATURATION -> clip.saturation
    }

    private fun formatReadout(field: VisualNumericField, value: Double): String = when (field) {
        VisualNumericField.EXPOSURE -> context.getString(R.string.editor_ui_ev_value, value)
        VisualNumericField.POSITION_X, VisualNumericField.POSITION_Y, VisualNumericField.CONTRAST, VisualNumericField.SATURATION ->
            context.getString(R.string.editor_ui_percent_value, value * 100)
        else -> context.getString(R.string.editor_ui_fraction_value, value)
    }

    private fun fineStep(field: VisualNumericField) = when (field) {
        VisualNumericField.EXPOSURE -> 0.1
        VisualNumericField.SCALE, VisualNumericField.CONTRAST, VisualNumericField.SATURATION -> 0.01
        else -> 0.001
    }

    private fun neutral(field: VisualNumericField) = when (field) {
        VisualNumericField.SCALE, VisualNumericField.CONTRAST, VisualNumericField.SATURATION,
        VisualNumericField.CROP_RIGHT, VisualNumericField.CROP_BOTTOM -> 1.0
        else -> 0.0
    }

    private fun fieldLabel(field: VisualNumericField) = when (field) {
        VisualNumericField.CROP_LEFT -> R.string.editor_ui_crop_left
        VisualNumericField.CROP_TOP -> R.string.editor_ui_crop_top
        VisualNumericField.CROP_RIGHT -> R.string.editor_ui_crop_right
        VisualNumericField.CROP_BOTTOM -> R.string.editor_ui_crop_bottom
        VisualNumericField.SCALE -> R.string.editor_ui_scale_numeric
        VisualNumericField.POSITION_X -> R.string.editor_ui_position_x_numeric
        VisualNumericField.POSITION_Y -> R.string.editor_ui_position_y_numeric
        VisualNumericField.EXPOSURE -> R.string.editor_ui_exposure_numeric
        VisualNumericField.CONTRAST -> R.string.editor_ui_contrast_numeric
        VisualNumericField.SATURATION -> R.string.editor_ui_saturation_numeric
    }

    private fun fieldId(field: VisualNumericField) = when (field) {
        VisualNumericField.CROP_LEFT -> R.id.editor_visual_crop_left_input
        VisualNumericField.CROP_TOP -> R.id.editor_visual_crop_top_input
        VisualNumericField.CROP_RIGHT -> R.id.editor_visual_crop_right_input
        VisualNumericField.CROP_BOTTOM -> R.id.editor_visual_crop_bottom_input
        VisualNumericField.SCALE -> R.id.editor_visual_scale_input
        VisualNumericField.POSITION_X -> R.id.editor_visual_position_x_input
        VisualNumericField.POSITION_Y -> R.id.editor_visual_position_y_input
        VisualNumericField.EXPOSURE -> R.id.editor_visual_exposure_input
        VisualNumericField.CONTRAST -> R.id.editor_visual_contrast_input
        VisualNumericField.SATURATION -> R.id.editor_visual_saturation_input
    }

    private fun beforeDraftTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && canInteract()) {
            gestureRestore = candidate?.let { it to rawDraft.toMap() }
        } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            binding = true
        }
    }

    private fun afterDraftTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            binding = false
            val restore = gestureRestore
            gestureRestore = null
            if (restore != null && restore.first.token == state?.token) {
                candidate = restore.first
                rawDraft.clear()
                rawDraft.putAll(restore.second)
                rebuildFromRaw(notify = false)
                refresh()
                onRawDraftChanged?.invoke(restore.first.token, rawDraft.toMap())
                onCandidateChanged?.invoke(restore.first)
            }
        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
            gestureRestore = null
        }
    }

    private class DraftSlider(context: Context) : Slider(context) {
        var beforeTouch: ((MotionEvent) -> Unit)? = null
        var afterTouch: ((MotionEvent) -> Unit)? = null
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            beforeTouch?.invoke(event)
            val result = super.dispatchTouchEvent(event)
            afterTouch?.invoke(event)
            return result
        }
    }

    private class DraftRangeSlider(context: Context) : RangeSlider(context) {
        var beforeTouch: ((MotionEvent) -> Unit)? = null
        var afterTouch: ((MotionEvent) -> Unit)? = null
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            beforeTouch?.invoke(event)
            val result = super.dispatchTouchEvent(event)
            afterTouch?.invoke(event)
            return result
        }
    }

}
