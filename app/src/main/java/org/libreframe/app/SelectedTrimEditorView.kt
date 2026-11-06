package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal data class SelectedTrimEditorUiState(
    val summary: String,
    val range: TrimRangeUiState?,
    val busy: Boolean,
    val blocked: Boolean,
    val canReview: Boolean,
    val canApply: Boolean,
    val submitted: Boolean,
    val message: String?,
    val frameReceipt: String?,
)

internal class SelectedTrimEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.selected_trim_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.selected_trim_policy)
    }
    val range = TrimRangeView(context).apply { useProposalMode() }
    private val summary = context.editorText("").apply { id = R.id.selected_trim_summary }
    private val status = context.editorText("").apply {
        id = R.id.selected_trim_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.selected_trim_frame }
    private val review = context.editorButton(context.getString(R.string.selected_trim_review)).apply {
        id = R.id.selected_trim_review
    }
    private val apply = context.editorButton(context.getString(R.string.selected_trim_apply), primary = true).apply {
        id = R.id.selected_trim_apply
    }
    private val back = context.editorButton(context.getString(R.string.selected_trim_back)).apply {
        id = R.id.selected_trim_back
    }
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        id = R.id.selected_trim_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.selected_trim_heading), heading = true))
            addView(context.editorText(context.getString(R.string.selected_trim_policy), heading = true))
            addView(summary)
            addView(range)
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
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
    }

    fun invalidateReview() {
        apply.isEnabled = false
        frame.setText(R.string.selected_trim_no_frame)
    }

    fun bind(value: SelectedTrimEditorUiState) {
        summary.text = value.summary
        status.text = value.message ?: context.getString(R.string.selected_trim_draft)
        frame.text = value.frameReceipt ?: context.getString(R.string.selected_trim_no_frame)
        range.editorVisible(value.range != null)
        value.range?.let { range.bind(it.copy(enabled = it.enabled && !value.busy && !value.blocked && !value.submitted)) }
        review.setText(if (value.submitted) R.string.selected_trim_retry else R.string.selected_trim_review)
        review.isEnabled = value.canReview && !value.busy && !value.blocked
        apply.isEnabled = value.canApply && !value.busy && !value.blocked && value.frameReceipt != null
        back.isEnabled = !value.busy && !value.blocked
    }
}
