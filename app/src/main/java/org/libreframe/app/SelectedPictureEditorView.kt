package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal data class SelectedPictureEditorUiState(
    val edit: ProjectEditState,
    val inspector: VisualInspectorUiState,
    val hasDraft: Boolean,
    val busy: Boolean,
    val blocked: Boolean,
    val canReview: Boolean,
    val canApply: Boolean,
    val submitted: Boolean,
    val message: String?,
    val frameReceipt: String?,
)

internal class SelectedPictureEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.selected_picture_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.selected_picture_heading)
    }
    val inspector = VisualInspectorView(context, configuration = VisualInspectorConfiguration(
        showCanvasPage = false, showCompare = false, showActions = false,
        helpText = context.getString(R.string.selected_picture_help),
    ))
    private val selected = context.editorText("").apply { id = R.id.selected_picture_selected }
    private val status = context.editorText("").apply {
        id = R.id.selected_picture_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.selected_picture_frame }
    private val review = context.editorButton(context.getString(R.string.selected_picture_review)).apply {
        id = R.id.selected_picture_review
    }
    private val apply = context.editorButton(context.getString(R.string.selected_picture_apply), primary = true).apply {
        id = R.id.selected_picture_apply
    }
    private val discard = context.editorButton(context.getString(R.string.selected_picture_discard)).apply {
        id = R.id.selected_picture_discard
    }
    private val undo = context.editorButton(context.getString(R.string.editor_ui_undo)).apply { id = R.id.selected_picture_undo }
    private val redo = context.editorButton(context.getString(R.string.editor_ui_redo)).apply { id = R.id.selected_picture_redo }
    private val back = context.editorButton(context.getString(R.string.selected_picture_back)).apply { id = R.id.selected_picture_back }

    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null
    var onHistory: ((Boolean) -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        id = R.id.selected_picture_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.selected_picture_heading), heading = true))
            addView(selected)
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 128 else 240))
            })
            addView(frame)
            addView(status)
            addView(inspector)
            addView(context.editorActionGrid(review, apply))
            addView(discard)
            addView(context.editorActionGrid(undo, redo))
            addView(back)
        })
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        back.setOnClickListener { onBack?.invoke() }
    }

    fun invalidateReview() {
        apply.isEnabled = false
        frame.setText(R.string.selected_picture_no_frame)
    }

    fun bind(value: SelectedPictureEditorUiState) {
        val clips = value.edit.project.sequence.clips
        val index = clips.indexOfFirst { it.id == value.edit.selectedClipId }
        val clip = clips.getOrNull(index)
        selected.text = if (clip == null) context.getString(R.string.editor_ui_select_clip)
            else context.getString(R.string.selected_picture_selected, index + 1, clips.size,
                EditorTimeDisplay.tenths(clip.projectStartUs).toPlainString(),
                EditorTimeDisplay.tenths(clip.projectEndUs).toPlainString())
        inspector.bind(value.inspector)
        status.text = value.message ?: context.getString(if (value.hasDraft) R.string.selected_picture_draft else R.string.selected_picture_saved)
        frame.text = value.frameReceipt ?: context.getString(R.string.selected_picture_no_frame)
        review.setText(if (value.submitted) R.string.selected_picture_retry else R.string.selected_picture_review)
        review.isEnabled = value.canReview
        apply.isEnabled = value.canApply && inspector.hasValidCandidate
        discard.isEnabled = value.hasDraft && !value.busy && !value.blocked
        undo.isEnabled = !value.busy && !value.blocked && value.edit.cursor > 0
        redo.isEnabled = !value.busy && !value.blocked && value.edit.cursor < value.edit.history.size
        back.isEnabled = !value.busy && !value.blocked
    }
}
