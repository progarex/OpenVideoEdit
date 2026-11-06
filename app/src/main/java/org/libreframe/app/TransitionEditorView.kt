package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal data class TransitionEditorUiState(
    val summary: String,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val canReview: Boolean = false,
    val canApply: Boolean = false,
    val canRemove: Boolean = false,
    val removal: Boolean = false,
    val retry: Boolean = false,
    val message: String? = null,
    val frameReceipt: String? = null,
)

internal class TransitionEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.transition_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.transition_preview_description)
    }
    private val summary = context.editorText("").apply { id = R.id.transition_summary }
    private val status = context.editorText("").apply {
        id = R.id.transition_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.transition_frame }
    private val review = context.editorButton(context.getString(R.string.transition_review)).apply {
        id = R.id.transition_review
    }
    private val apply = context.editorButton(context.getString(R.string.transition_apply), primary = true).apply {
        id = R.id.transition_apply
    }
    private val remove = context.editorButton(context.getString(R.string.transition_remove)).apply {
        id = R.id.transition_remove
    }
    private val back = context.editorButton(context.getString(R.string.transition_back)).apply {
        id = R.id.transition_back
    }
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onRemove: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        id = R.id.transition_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.transition_heading), heading = true))
            addView(context.editorText(context.getString(R.string.transition_policy)))
            addView(summary)
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 128 else 240))
            })
            addView(frame)
            addView(status)
            addView(context.editorActionGrid(review, apply))
            addView(remove)
            addView(back)
        })
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        remove.setOnClickListener { onRemove?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
    }

    fun invalidateReview() {
        apply.isEnabled = false
        frame.setText(R.string.transition_no_frame)
    }

    fun bind(value: TransitionEditorUiState) {
        summary.text = value.summary
        status.text = value.message ?: context.getString(R.string.transition_draft)
        frame.text = value.frameReceipt ?: context.getString(R.string.transition_no_frame)
        review.setText(when {
            value.retry -> R.string.transition_retry
            value.removal -> R.string.transition_review_removal
            else -> R.string.transition_review
        })
        apply.setText(if (value.removal) R.string.transition_apply_removal else R.string.transition_apply)
        review.isEnabled = value.canReview && !value.busy && !value.blocked
        apply.isEnabled = value.canApply && !value.busy && !value.blocked && value.frameReceipt != null
        remove.isEnabled = value.canRemove && !value.busy && !value.blocked
        back.isEnabled = !value.busy && !value.blocked
    }
}
