package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider

internal data class GraphicsEditorState(
    val edit: ProjectEditState,
    val change: GraphicChange,
    val selectedId: String?,
    val selection: PendingGraphicSelection?,
    val pending: PendingGraphicEdit?,
    val busy: Boolean,
    val message: String?,
    val reviewed: Boolean,
    val alreadyAccepted: Boolean,
    val previewReady: Boolean,
    val frameDescription: String? = null,
)

internal class GraphicsEditorView(context: Context) : LinearLayout(context) {
    val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    val preview = EditorPreviewFrame(context)
    private val summary = context.editorText("")
    private val passport = context.editorText("")
    private val rows = LinearLayout(context).apply { orientation = VERTICAL; id = R.id.graphics_layers }
    private val status = context.editorText("").apply {
        id = R.id.graphics_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val add = action(R.string.graphics_add, R.id.graphics_add)
    private val replace = action(R.string.graphics_replace, R.id.graphics_replace)
    private val visibility = action(R.string.graphics_hide, R.id.graphics_visibility)
    private val remove = action(R.string.graphics_delete, R.id.graphics_delete)
    private val up = action(R.string.graphics_up, R.id.graphics_up)
    private val down = action(R.string.graphics_down, R.id.graphics_down)
    private val rotate = action(R.string.graphics_rotate, R.id.graphics_rotate)
    private val whole = action(R.string.graphics_whole_project, R.id.graphics_whole_project)
    private val segment = action(R.string.graphics_selected_segment, R.id.graphics_selected_segment)
    private val review = action(R.string.graphics_review, R.id.graphics_review, true)
    private val apply = action(R.string.graphics_apply, R.id.graphics_apply, true)
    private val discard = action(R.string.graphics_discard, R.id.graphics_discard)
    private val undo = action(R.string.editor_ui_undo, R.id.graphics_undo)
    private val redo = action(R.string.editor_ui_redo, R.id.graphics_redo)
    private val export = action(R.string.graphics_export, R.id.graphics_export)
    private val back = action(R.string.graphics_back, R.id.graphics_back)
    private val rights = CheckBox(context).apply {
        id = R.id.graphics_rights
        text = context.getString(R.string.graphics_rights)
        minimumHeight = context.editorDp(48)
    }
    private val x = slider(R.id.graphics_x, R.string.graphics_horizontal, 0f, 1f, .01f)
    private val y = slider(R.id.graphics_y, R.string.graphics_vertical, 0f, 1f, .01f)
    private val size = slider(R.id.graphics_size, R.string.graphics_size, .05f, 1f, .05f)
    private val opacity = slider(R.id.graphics_opacity, R.string.graphics_opacity, 0f, 1f, .05f)
    private val interval = RangeSlider(context).apply {
        id = R.id.graphics_interval
        valueFrom = 0f
        valueTo = 1f
        values = listOf(0f, 1f)
        minimumHeight = context.editorDp(48)
        contentDescription = context.getString(R.string.graphics_interval)
    }
    private val geometryControls = ArrayList<View>()
    private var rowIds = emptyList<String>()
    private var binding = false
    var onAction: ((String) -> Unit)? = null
    var onSelect: ((String) -> Unit)? = null
    var onGeometry: ((Double?, Double?, Double?, Double?) -> Unit)? = null
    var onTiming: ((Double, Double) -> Unit)? = null
    var onRights: ((Boolean) -> Unit)? = null
    var onPositionPreset: ((Int, Int) -> Unit)? = null

    init {
        id = R.id.graphics_editor
        orientation = VERTICAL
        setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
        addView(context.editorText(context.getString(R.string.graphics_heading), heading = true))
        addView(summary)
        addView(context.editorText(context.getString(R.string.graphics_scope)))
        preview.setPreviewContent(image)
        preview.previewStage.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.editorDp(200))
        addView(preview)
        addView(rows)
        addView(EditorActionGrid(context).apply { addView(add); addView(replace) })
        addView(passport)
        addView(rights)
        addView(EditorActionGrid(context).apply { addView(this@GraphicsEditorView.visibility); addView(remove); addView(up); addView(down) })
        addView(context.editorText(context.getString(R.string.graphics_position)))
        for (row in 0..2) addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            for (column in 0..2) {
                val label = context.resources.getStringArray(R.array.graphics_positions)[row * 3 + column]
                addView(context.editorButton(label).apply {
                    setOnClickListener { onPositionPreset?.invoke(column, row) }
                    geometryControls += this
                }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        })
        for ((label, control) in listOf(
            R.string.graphics_horizontal to x, R.string.graphics_vertical to y,
            R.string.graphics_size to size, R.string.graphics_opacity to opacity,
        )) {
            addView(context.editorText(context.getString(label)))
            addView(control)
            geometryControls += control
        }
        addView(rotate)
        addView(context.editorText(context.getString(R.string.graphics_interval)))
        addView(interval)
        addView(EditorActionGrid(context).apply { addView(segment); addView(whole) })
        addView(status)
        addView(review)
        addView(apply)
        addView(discard)
        addView(EditorActionGrid(context).apply { addView(undo); addView(redo) })
        addView(export)
        addView(back)
        listOf(add to "add", replace to "replace", visibility to "visible", remove to "delete",
            up to "up", down to "down", rotate to "rotate", segment to "segment", whole to "whole",
            review to "review", apply to "apply", discard to "discard", undo to "undo", redo to "redo",
            export to "export", back to "back").forEach { (button, action) ->
            button.setOnClickListener { onAction?.invoke(action) }
        }
        rights.setOnCheckedChangeListener { _, checked -> if (!binding) onRights?.invoke(checked) }
        x.addOnChangeListener { _, value, user -> if (user && !binding) onGeometry?.invoke(value.toDouble(), null, null, null) }
        y.addOnChangeListener { _, value, user -> if (user && !binding) onGeometry?.invoke(null, value.toDouble(), null, null) }
        size.addOnChangeListener { _, value, user -> if (user && !binding) onGeometry?.invoke(null, null, value.toDouble(), null) }
        opacity.addOnChangeListener { _, value, user -> if (user && !binding) onGeometry?.invoke(null, null, null, value.toDouble()) }
        interval.addOnChangeListener { control, _, user ->
            if (user && !binding) onTiming?.invoke(control.values[0].toDouble(), control.values[1].toDouble())
        }
    }

    private fun action(text: Int, id: Int, primary: Boolean = false) =
        context.editorButton(context.getString(text), primary = primary).apply { this.id = id }

    private fun slider(id: Int, label: Int, from: Float, to: Float, step: Float) = Slider(context).apply {
        this.id = id
        valueFrom = from
        valueTo = to
        stepSize = step
        minimumHeight = context.editorDp(48)
        contentDescription = context.getString(label)
        setLabelFormatter { "${(it * 100).toInt()}%" }
    }

    fun bind(state: GraphicsEditorState) {
        binding = true
        try {
            val selected = state.change.overlays.firstOrNull { it.id == state.selectedId }
            val selectedAsset = selected?.let { node -> state.change.assets.first { it.id == node.assetId } }
            summary.text = context.getString(R.string.graphics_summary, state.change.overlays.size) +
                selected?.let { "\n${selectedAsset?.displayName} · ${seconds(it.startUs)}–${seconds(it.endUs)} s" }.orEmpty()
            val ordered = state.change.overlays.asReversed()
            val ids = ordered.map { it.id }
            if (ids != rowIds) {
                rows.removeAllViews()
                ids.forEach { id ->
                    rows.addView(context.editorButton("").apply {
                        tag = id
                        isCheckable = true
                        setOnClickListener { onSelect?.invoke(id) }
                    })
                }
                rowIds = ids
            }
            ordered.forEachIndexed { index, node ->
                val asset = state.change.assets.first { it.id == node.assetId }
                (rows.getChildAt(index) as MaterialButton).apply {
                    text = asset.displayName + " · " +
                        context.getString(if (node.visible) R.string.graphics_shown else R.string.graphics_hidden)
                    isChecked = node.id == state.selectedId
                    contentDescription = text.toString()
                    isEnabled = !state.busy && state.pending == null
                }
            }
            passport.text = state.selection?.let {
                it.source?.let { source ->
                    "${source.displayName} · PNG ${source.width} × ${source.height} · ${source.encodedBytes} B"
                } ?: context.getString(R.string.graphics_probe_pending)
            }.orEmpty()
            passport.editorVisible(state.selection != null)
            rights.editorVisible(state.selection != null)
            rights.isChecked = state.selection?.rightsConfirmed == true
            rights.isEnabled = !state.busy && state.pending == null && state.selection?.source != null
            val editable = !state.busy && state.pending == null && selected != null
            geometryControls.forEach { it.isEnabled = editable }
            listOf(visibility, remove, rotate, whole, segment).forEach { it.isEnabled = editable }
            val index = state.change.overlays.indexOfFirst { it.id == state.selectedId }
            up.isEnabled = editable && index in 0 until state.change.overlays.lastIndex
            down.isEnabled = editable && index > 0
            x.value = project(selected?.centerX ?: .5, x)
            y.value = project(selected?.centerY ?: .5, y)
            size.value = project(selected?.sizeFraction ?: .25, size)
            opacity.value = project(selected?.opacity ?: 1.0, opacity)
            visibility.text = context.getString(if (selected?.visible == false) R.string.graphics_show else R.string.graphics_hide)
            val duration = (state.edit.project.outputDurationUs / 1_000_000.0).toFloat().coerceAtLeast(.001f)
            interval.valueTo = maxOf(duration, interval.values.last())
            interval.values = listOf(
                ((selected?.startUs ?: 0) / 1_000_000.0).toFloat().coerceIn(0f, duration),
                ((selected?.endUs ?: state.edit.project.outputDurationUs) / 1_000_000.0).toFloat().coerceIn(0f, duration),
            )
            interval.valueTo = duration
            interval.isEnabled = editable
            add.isEnabled = !state.busy && state.pending == null && state.selection == null && state.change.overlays.size < 3
            replace.isEnabled = editable && state.selection == null
            review.text = context.getString(if (state.selection?.source == null && state.selection != null)
                R.string.graphics_retry_source else R.string.graphics_review)
            review.isEnabled = !state.busy && (state.selection == null || state.selection.source == null || state.selection.rightsConfirmed)
            apply.editorVisible(state.pending != null)
            apply.isEnabled = !state.busy && state.reviewed && (state.alreadyAccepted || state.previewReady)
            apply.text = context.getString(if (state.alreadyAccepted) R.string.graphics_reconcile else R.string.graphics_apply)
            discard.isEnabled = !state.busy
            undo.isEnabled = !state.busy && state.edit.cursor > 0
            redo.isEnabled = !state.busy && state.edit.cursor < state.edit.history.size
            export.isEnabled = !state.busy && state.pending == null && state.selection == null && state.previewReady &&
                state.change == GraphicChange(state.edit.project.sequence.graphicAssets, state.edit.project.sequence.graphicOverlays)
            back.isEnabled = !state.busy
            status.text = state.message.orEmpty()
            preview.bind(EditorPreviewUiState(
                aspectRatio = state.edit.project.sequence.canvas?.let { visualRenderProfile(state.edit.project).let { p -> p.width.toDouble() / p.height } },
                description = context.getString(R.string.graphics_preview),
                precisionText = context.getString(R.string.segment_preview_precision),
                loading = state.busy,
                positionText = state.frameDescription,
            ))
        } finally { binding = false }
    }

    private fun project(value: Double, slider: Slider): Float =
        (slider.valueFrom + kotlin.math.round((value.toFloat() - slider.valueFrom) / slider.stepSize) * slider.stepSize)
            .coerceIn(slider.valueFrom, slider.valueTo)

    private fun seconds(us: Long) = EditorTimeDisplay.tenths(us).toPlainString()
}
