package org.libreframe.app

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.min
import kotlin.math.roundToInt

data class EditorPreviewUiState(
    val aspectRatio: Double? = null,
    val description: String,
    val precisionText: String,
    val loading: Boolean = false,
    val error: String? = null,
    val actionLabel: String? = null,
    val actionEnabled: Boolean = true,
    val positionText: String? = null,
    val token: EditorWidgetToken? = null,
)

data class EditorPresentedFrame(
    val token: EditorWidgetToken,
    val sourceTimeUs: Long,
    val bitmapWidth: Int,
    val bitmapHeight: Int,
)

/** Hosts caller-owned media. Stage chrome is never part of the exported canvas. */
class EditorPreviewFrame @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    private val stage = CenteredStage(context)
    private val spinner = CircularProgressIndicator(context)
    private val message = context.editorText("")
    private val precision = context.editorText("")
    private val position = context.editorText("")
    private val action = context.editorButton("")
    private var content: View? = null
    private var currentState: EditorPreviewUiState? = null
    var onPreviewAction: (() -> Unit)? = null

    val previewStage: FrameLayout get() = stage
    val previewContent: View? get() = content
    val contentBounds: Rect get() = stage.contentRect()

    init {
        id = R.id.editor_preview_frame
        orientation = VERTICAL
        stage.id = R.id.editor_preview_stage
        stage.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        stage.background = MaterialShapeDrawable(
            ShapeAppearanceModel.builder().setAllCornerSizes(context.editorDp(20).toFloat()).build(),
        ).apply {
            fillColor = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.corto_ink))
            setStroke(context.editorDp(1).toFloat(), ContextCompat.getColor(context, R.color.corto_outline))
        }
        stage.setPadding(context.editorDp(12), context.editorDp(12), context.editorDp(12), context.editorDp(12))
        addView(stage, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        spinner.isIndeterminate = true
        spinner.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        stage.addView(spinner, FrameLayout.LayoutParams(context.editorDp(48), context.editorDp(48), Gravity.CENTER))
        message.id = R.id.editor_preview_message
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        precision.id = R.id.editor_preview_precision
        position.id = R.id.editor_preview_position
        action.id = R.id.editor_preview_action
        action.setOnClickListener { onPreviewAction?.invoke() }
        addView(message)
        addView(precision)
        addView(position)
        addView(action)
        spinner.editorVisible(false)
        message.editorVisible(false)
        action.editorVisible(false)
        position.editorVisible(false)
    }

    fun setPreviewContent(view: View) {
        if (view === content) return
        require(view.parent == null) { "Detach caller-owned preview content before attaching it." }
        content?.let(stage::removeView)
        content = view
        view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        stage.media = view
        stage.addView(view, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER,
        ))
        stage.requestLayout()
        currentState?.let(::bind)
    }

    fun bind(state: EditorPreviewUiState) {
        require(state.aspectRatio == null || (state.aspectRatio.isFinite() && state.aspectRatio > 0))
        currentState = state
        if (state.loading || state.error != null ||
            (content?.getTag(R.id.editor_preview_presentation) as? EditorPresentedFrame)?.token != state.token) {
            content?.setTag(R.id.editor_preview_presentation, null)
        }
        stage.aspectRatio = state.aspectRatio
        stage.contentDescription = state.description
        spinner.editorVisible(state.loading)
        // A hidden SurfaceView cannot create the surface needed to prepare VideoView's player.
        val hideWhileLoading = state.loading && content !is SurfaceView
        content?.visibility = if (hideWhileLoading || state.error != null) INVISIBLE else VISIBLE
        message.text = state.error ?: if (state.loading) context.getString(R.string.editor_ui_preview_loading) else ""
        message.editorVisible(state.loading || state.error != null)
        precision.text = state.precisionText
        position.text = state.positionText.orEmpty()
        position.editorVisible(state.positionText != null && !state.loading && state.error == null)
        action.text = state.actionLabel.orEmpty()
        action.editorVisible(state.actionLabel != null)
        action.isEnabled = state.actionEnabled && !state.loading
        stage.requestLayout()
    }

    /** Call only after assigning the coordinator's owned copy of the actual composed frame. */
    fun recordPresentedFrame(receipt: EditorPresentedFrame) {
        require(receipt.sourceTimeUs >= 0)
        require(currentState?.token == null || currentState?.token == receipt.token) { "A stale frame cannot replace the current preview." }
        check(currentState?.loading != true && currentState?.error == null) { "Bind the ready state before recording its frame." }
        val image = content as? ImageView ?: error("Composed frame presentation requires an ImageView.")
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap ?: error("Assign the actual composed bitmap before recording readiness.")
        check(!bitmap.isRecycled && bitmap.width == receipt.bitmapWidth && bitmap.height == receipt.bitmapHeight)
        image.setTag(R.id.editor_preview_presentation, receipt)
    }

    private class CenteredStage(context: Context) : FrameLayout(context) {
        var aspectRatio: Double? = null
        var media: View? = null

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val availableHeight = context.editorDp(resources.configuration.screenHeightDp)
            val height = min(context.editorDp(240), (availableHeight * 0.42).roundToInt())
                .coerceAtLeast(context.editorDp(112))
            val actualHeight = resolveSize(height, heightMeasureSpec)
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val drawable = (media as? ImageView)?.drawable
            val ratio = aspectRatio ?: drawable?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 }
                ?.let { it.intrinsicWidth.toDouble() / it.intrinsicHeight }
            (media?.layoutParams as? LayoutParams)?.apply {
                if (ratio != null && width > paddingLeft + paddingRight) {
                    val innerWidth = (width - paddingLeft - paddingRight).coerceAtLeast(1)
                    val innerHeight = (actualHeight - paddingTop - paddingBottom).coerceAtLeast(1)
                    val fittedWidth = min(innerWidth.toDouble(), innerHeight * ratio)
                    this.width = fittedWidth.roundToInt().coerceAtLeast(1)
                    this.height = (fittedWidth / ratio).roundToInt().coerceAtLeast(1)
                } else {
                    this.width = ViewGroup.LayoutParams.MATCH_PARENT
                    this.height = ViewGroup.LayoutParams.MATCH_PARENT
                }
                gravity = Gravity.CENTER
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(actualHeight, MeasureSpec.EXACTLY))
        }

        fun contentRect(): Rect = media?.let { Rect(it.left, it.top, it.right, it.bottom) } ?: Rect()
    }
}
