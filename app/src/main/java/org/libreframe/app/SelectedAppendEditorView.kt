package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal data class SelectedAppendEditorUiState(
    val summary: String,
    val busy: Boolean,
    val blocked: Boolean,
    val canChoose: Boolean,
    val canCancel: Boolean,
    val canReview: Boolean,
    val canApply: Boolean,
    val message: String?,
    val frameReceipt: String?,
)

internal class SelectedAppendEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.selected_append_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.selected_append_policy)
    }
    private val summary = context.editorText("").apply { id = R.id.selected_append_summary }
    private val status = context.editorText("").apply {
        id = R.id.selected_append_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.selected_append_frame }
    private val choose = context.editorButton(context.getString(R.string.selected_append_choose)).apply { id = R.id.selected_append_choose }
    private val cancel = context.editorButton(context.getString(R.string.selected_append_cancel)).apply { id = R.id.selected_append_cancel }
    private val review = context.editorButton(context.getString(R.string.selected_append_review)).apply { id = R.id.selected_append_review }
    private val apply = context.editorButton(context.getString(R.string.selected_append_apply), primary = true).apply { id = R.id.selected_append_apply }
    private val back = context.editorButton(context.getString(R.string.selected_append_back)).apply { id = R.id.selected_append_back }
    var onChoose: (() -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        id = R.id.selected_append_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.selected_append_heading), heading = true))
            addView(context.editorText(context.getString(R.string.selected_append_policy)))
            addView(summary)
            addView(context.editorActionGrid(choose, cancel))
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 128 else 240))
            })
            addView(frame)
            addView(status)
            addView(context.editorActionGrid(review, apply))
            addView(back)
        })
        choose.setOnClickListener { onChoose?.invoke() }
        cancel.setOnClickListener { onCancel?.invoke() }
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
    }

    fun invalidateReview() { apply.isEnabled = false; frame.setText(R.string.selected_append_no_frame) }

    fun bind(value: SelectedAppendEditorUiState) {
        summary.text = value.summary
        status.text = value.message ?: context.getString(R.string.selected_append_draft)
        frame.text = value.frameReceipt ?: context.getString(R.string.selected_append_no_frame)
        choose.isEnabled = value.canChoose && !value.busy && !value.blocked
        cancel.isEnabled = value.canCancel && !value.busy && !value.blocked
        review.isEnabled = value.canReview && !value.busy && !value.blocked
        apply.isEnabled = value.canApply && !value.busy && !value.blocked && value.frameReceipt != null
        back.isEnabled = !value.busy && !value.blocked
    }
}
