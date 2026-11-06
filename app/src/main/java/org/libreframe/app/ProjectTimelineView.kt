package org.libreframe.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.roundToInt

internal class ProjectTimelineView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * resources.displayMetrics.scaledDensity
    }
    private val inset = context.editorDp(12).toFloat()
    private val rulerHeight = maxOf(context.editorDp(48).toFloat(), textPaint.fontSpacing + inset * 2)
    private val clipHeight = maxOf(context.editorDp(56).toFloat(), textPaint.fontSpacing * 2 + inset * 2)
    private val clipTop = rulerHeight + context.editorDp(4)
    private var state: SelectedSegmentUiState? = null
    private var projection: TimelineProjection? = null
    private var window: TimelineViewport? = null
    private var projectId: String? = null
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var gestureFrame: Int? = null
    private val dashed = DashPathEffect(floatArrayOf(context.editorDp(4).toFloat(), context.editorDp(3).toFloat()), 0f)

    var onSeekRequested: ((Int) -> Unit)? = null
    var onProposedFrameChanged: (() -> Unit)? = null
    var onViewportChanged: (() -> Unit)? = null

    val viewport: TimelineViewport? get() = projection?.let { it.clamp(window ?: it.fitted) } ?: window
    val scrubY: Float get() = clipTop + clipHeight / 2
    val requestedFrameIndex: Int? get() = projection?.takeIf { it.frameCount > 0 }?.let {
        (gestureFrame ?: state?.frameIndex ?: 0).coerceIn(0, it.frameCount - 1)
    }
    val shownFrameIndex: Int? get() = confirmedPresentation()?.frameIndex
    private val contentWidth: Float get() = (width - inset * 2).coerceAtLeast(1f)

    private val accessibility = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            if (x !in inset..(width - inset) || y !in 0f..(clipTop + clipHeight)) return INVALID_ID
            if (y < clipTop) return 0
            return state?.edit?.project?.sequence?.clips?.indices?.firstOrNull {
                clipBounds(it).contains(x, y)
            }?.plus(1) ?: INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            if (projection == null) return
            virtualViewIds += 0
            state?.edit?.project?.sequence?.clips?.indices?.filter {
                val bounds = clipBounds(it)
                bounds.right > inset && bounds.left < width - inset
            }?.forEach { virtualViewIds += it + 1 }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            node.isEnabled = isEnabled
            node.isFocusable = true
            if (virtualViewId == 0) {
                node.className = "android.widget.SeekBar"
                node.contentDescription = accessibilitySummary()
                node.setBoundsInParent(Rect(inset.toInt(), 0, (width - inset).toInt().coerceAtLeast(inset.toInt() + 1),
                    rulerHeight.toInt()))
                val count = projection?.frameCount ?: 0
                if (count > 0) {
                    node.rangeInfo = AccessibilityNodeInfoCompat.RangeInfoCompat.obtain(
                        AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_INT,
                        0f, (count - 1).toFloat(), (requestedFrameIndex ?: 0).toFloat())
                    node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SET_PROGRESS)
                    node.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD)
                    node.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD)
                }
            } else {
                val index = virtualViewId - 1
                node.className = "android.widget.Button"
                node.contentDescription = clipDescription(index)
                node.isSelected = state?.edit?.project?.sequence?.clips?.getOrNull(index)?.id == state?.edit?.selectedClipId
                val bounds = clipBounds(index)
                val halfTarget = context.editorDp(24)
                val center = bounds.centerX().coerceIn(inset, (width - inset).coerceAtLeast(inset))
                node.setBoundsInParent(Rect(
                    minOf(bounds.left, center - halfTarget).coerceAtLeast(0f).toInt(),
                    clipTop.toInt(),
                    maxOf(bounds.right, center + halfTarget).coerceAtMost(width.toFloat()).toInt().coerceAtLeast(1),
                    (clipTop + clipHeight).toInt()))
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
                node.isClickable = isEnabled
            }
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            val map = projection ?: return false
            if (!isEnabled || map.frameCount == 0) return false
            val target = if (virtualViewId == 0) {
                when (action) {
                    AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD -> (requestedFrameIndex ?: 0) + 1
                    AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD -> (requestedFrameIndex ?: 0) - 1
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SET_PROGRESS.id -> {
                        val value = arguments?.getFloat(AccessibilityNodeInfoCompat.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false
                        if (!value.isFinite()) return false
                        value.roundToInt()
                    }
                    else -> return false
                }
            } else {
                if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
                val clip = state?.edit?.project?.sequence?.clips?.getOrNull(virtualViewId - 1) ?: return false
                val schedule = state?.plan?.schedule ?: return false
                (0 until schedule.frameCount).firstOrNull { schedule.frame(it).clipId == clip.id } ?: return false
            }
            onSeekRequested?.invoke(target.coerceIn(0, map.frameCount - 1))
            return true
        }
    }

    init {
        id = R.id.segment_timeline
        minimumHeight = (clipTop + clipHeight + inset).toInt()
        isFocusable = true
        isSaveEnabled = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        ViewCompat.setAccessibilityDelegate(this, accessibility)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun bind(value: SelectedSegmentUiState) {
        if (state?.edit?.revision != value.edit.revision || !value.canStep) cancelGesture()
        if (projectId != null && projectId != value.edit.project.id) window = null
        projectId = value.edit.project.id
        state = value
        val duration = value.edit.project.sequence.durationUs
        val plan = value.plan?.takeIf { it.project == value.edit.project && it.projectRevision == value.edit.revision }
        projection = if (duration in 1..10_000_000L && value.edit.project.sequence.clips.size in 1..10) {
            TimelineProjection(duration, plan?.schedule?.let { schedule ->
                (0 until schedule.frameCount).map { schedule.frame(it).projectTimeUs }
            }.orEmpty())
        } else null
        projection?.let { window = it.clamp(window ?: it.fitted) }
        isEnabled = value.canStep && (projection?.frameCount ?: 0) > 0
        contentDescription = accessibilitySummary()
        accessibility.invalidateRoot()
        invalidate()
    }

    fun restoreViewport(viewport: TimelineViewport?) {
        window = viewport?.let { projection?.clamp(it) ?: it }
        invalidate()
        onViewportChanged?.invoke()
    }

    fun canZoom(zoomIn: Boolean): Boolean {
        val map = projection ?: return false
        val before = viewport ?: return false
        return map.zoom(before, anchorUs(), zoomIn).spanUs != before.spanUs
    }

    fun canPan(direction: Int): Boolean {
        val map = projection ?: return false
        val before = viewport ?: return false
        return map.pan(before, direction) != before
    }

    fun zoom(zoomIn: Boolean) {
        val map = projection ?: return
        val before = viewport ?: return
        changeViewport(map.zoom(before, anchorUs(), zoomIn))
    }

    fun pan(direction: Int) {
        val map = projection ?: return
        val before = viewport ?: return
        changeViewport(map.pan(before, direction))
    }

    fun requestTime(timeUs: Long): Boolean {
        val map = projection ?: return false
        if (!isEnabled || map.frameCount == 0 || timeUs !in 0 until map.durationUs) return false
        onSeekRequested?.invoke(map.frameForTime(timeUs))
        return true
    }

    private fun changeViewport(value: TimelineViewport) {
        cancelGesture()
        window = value
        accessibility.invalidateRoot()
        invalidate()
        onViewportChanged?.invoke()
    }

    private fun anchorUs(): Long = projection?.takeIf { it.frameCount > 0 }?.frameTime(requestedFrameIndex ?: 0) ?: 0

    fun xForFrame(index: Int): Float {
        val map = requireNotNull(projection)
        return xForTime(map.frameTime(index))
    }

    fun frameBounds(index: Int): RectF {
        val map = requireNotNull(projection)
        require(index in 0 until map.frameCount)
        return RectF(xForFrame(index), clipTop, xForTime(map.frameEndUs(index)), clipTop + clipHeight)
    }

    private fun xForTime(timeUs: Long): Float =
        requireNotNull(projection).pixelForTime(timeUs, inset, contentWidth, requireNotNull(viewport))

    private fun clipBounds(index: Int): RectF {
        val clip = state?.edit?.project?.sequence?.clips?.getOrNull(index) ?: return RectF()
        if (projection == null) return RectF()
        return RectF(xForTime(clip.projectStartUs), clipTop, xForTime(clip.projectEndUs), clipTop + clipHeight)
    }

    fun summary(): String {
        val map = projection ?: return context.getString(R.string.timeline_unavailable)
        val visible = requireNotNull(viewport)
        val position = requestedFrameIndex?.let { index ->
            val proof = confirmedPresentation()
            if (gestureFrame == null && proof?.frameIndex == index)
                state?.plan?.transitionFrameDescription(index) ?:
                    context.getString(R.string.timeline_shown, index + 1, seconds(proof.projectTimeUs))
            else context.getString(R.string.timeline_proposed, seconds(map.frameTime(index)))
        } ?: context.getString(R.string.timeline_unavailable)
        return context.getString(R.string.timeline_window, seconds(visible.startUs), seconds(visible.endUs),
            seconds(map.durationUs)) + "\n" + position
    }

    private fun accessibilitySummary() = context.getString(R.string.timeline_accessibility,
        summary().substringBefore('\n'), summary().substringAfter('\n', ""))

    private fun confirmedPresentation(): SelectedSegmentPresentation? {
        val current = state ?: return null
        val plan = current.plan ?: return null
        val shown = current.presented ?: return null
        if (plan.project != current.edit.project || plan.projectRevision != current.edit.revision ||
            shown.projectRevision != current.edit.revision || shown.frameIndex !in 0 until plan.schedule.frameCount) return null
        val frame = plan.schedule.frame(shown.frameIndex)
        return shown.takeIf { it.projectTimeUs == frame.projectTimeUs && it.clipId == frame.clipId && it.sourceTimeUs == frame.sourceTimeUs }
    }

    private fun clipDescription(index: Int): String {
        val sequence = state?.edit?.project?.sequence ?: return ""
        val clip = sequence.clips.getOrNull(index) ?: return ""
        val name = sequence.sources.firstOrNull { it.id == clip.sourceId }?.displayName.orEmpty()
        return context.getString(R.string.timeline_clip, index + 1, name,
            seconds(clip.projectStartUs), seconds(clip.projectEndUs))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(context.editorDp(280), widthMeasureSpec),
            resolveSize(minimumHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (projection == null) return
        val visible = requireNotNull(viewport)
        val surface = ContextCompat.getColor(context, R.color.corto_surface_variant)
        val ink = ContextCompat.getColor(context, R.color.corto_on_surface)
        val accent = ContextCompat.getColor(context, R.color.corto_on_primary_container)
        val selected = ContextCompat.getColor(context, R.color.corto_primary_container)
        val outline = ContextCompat.getColor(context, R.color.corto_outline)
        paint.color = ContextCompat.getColor(context, R.color.corto_surface_container)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), inset, inset, paint)
        textPaint.color = ink
        val tickCount = (contentWidth / maxOf(context.editorDp(64).toFloat(), textPaint.measureText("10.0 s") + inset)).toInt().coerceIn(1, 5)
        val interval = listOf(100_000L, 200_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L, 10_000_000L)
            .first { it >= visible.spanUs / tickCount }
        val firstTick = (visible.startUs + interval - 1) / interval * interval
        var tick = firstTick
        while (tick <= visible.endUs) {
            val x = xForTime(tick)
            paint.color = outline
            canvas.drawLine(x, rulerHeight - inset / 2, x, rulerHeight, paint)
            val label = "${seconds(tick)} s"
            val textX = (x - textPaint.measureText(label) / 2).coerceIn(0f,
                (width - textPaint.measureText(label)).coerceAtLeast(0f))
            canvas.drawText(label, textX, rulerHeight - inset, textPaint)
            tick += interval
        }
        val sequence = state?.edit?.project?.sequence ?: return
        canvas.save()
        canvas.clipRect(inset, clipTop, width - inset, clipTop + clipHeight)
        sequence.clips.forEachIndexed { index, clip ->
            val bounds = clipBounds(index)
            if (bounds.right <= inset || bounds.left >= width - inset) return@forEachIndexed
            paint.style = Paint.Style.FILL
            paint.color = if (clip.id == state?.edit?.selectedClipId) selected else surface
            canvas.drawRect(bounds, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.editorDp(if (clip.id == state?.edit?.selectedClipId) 2 else 1).toFloat()
            paint.color = if (clip.id == state?.edit?.selectedClipId) accent else outline
            canvas.drawRect(bounds, paint)
            paint.style = Paint.Style.FILL
            val name = sequence.sources.firstOrNull { it.id == clip.sourceId }?.displayName.orEmpty()
            val label = context.getString(R.string.timeline_clip_short, index + 1, name)
            val textLeft = maxOf(inset, bounds.left) + inset / 2
            val available = (minOf(width - inset, bounds.right) - textLeft - inset / 2).coerceAtLeast(0f)
            textPaint.color = if (clip.id == state?.edit?.selectedClipId) accent else ink
            canvas.drawText(TextUtils.ellipsize(label, textPaint, available, TextUtils.TruncateAt.END).toString(),
                textLeft, clipTop + inset - textPaint.ascent(), textPaint)
            val range = "${seconds(clip.projectStartUs)}–${seconds(clip.projectEndUs)} s"
            canvas.drawText(TextUtils.ellipsize(range, textPaint, available, TextUtils.TruncateAt.END).toString(),
                textLeft, clipTop + inset - textPaint.ascent() + textPaint.fontSpacing, textPaint)
        }
        canvas.restore()
        requestedFrameIndex?.let { index ->
            val x = xForFrame(index)
            if (x in inset..(width - inset)) {
                paint.color = ink
                paint.strokeWidth = context.editorDp(2).toFloat()
                paint.pathEffect = if (gestureFrame != null || shownFrameIndex != index) dashed else null
                canvas.drawLine(x, 0f, x, clipTop + clipHeight, paint)
                paint.pathEffect = null
                if (gestureFrame == null && shownFrameIndex == index) canvas.drawCircle(x, context.editorDp(4).toFloat(),
                    context.editorDp(4).toFloat(), paint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val map = projection ?: return false
        if (!isEnabled || map.frameCount == 0) return false
        if (!event.x.isFinite() || !event.y.isFinite()) { cancelGesture(); return false }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.y !in 0f..(clipTop + clipHeight)) return false
                pointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                propose(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                if (index < 0 || event.pointerCount != 1) { cancelGesture(); return true }
                propose(event.getX(index))
                return true
            }
            MotionEvent.ACTION_UP -> {
                val index = event.findPointerIndex(pointerId)
                if (index < 0 || gestureFrame == null) { cancelGesture(); return true }
                propose(event.getX(index))
                val target = requireNotNull(gestureFrame)
                cancelGesture()
                performClick()
                onSeekRequested?.invoke(target)
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                cancelGesture()
                return true
            }
        }
        return pointerId != MotionEvent.INVALID_POINTER_ID
    }

    private fun propose(x: Float) {
        if (!x.isFinite()) return
        val target = projection?.frameForPixel(x, inset, contentWidth, requireNotNull(viewport))
        if (gestureFrame == target) return
        gestureFrame = target
        invalidate()
        onProposedFrameChanged?.invoke()
    }

    private fun cancelGesture() {
        pointerId = MotionEvent.INVALID_POINTER_ID
        val changed = gestureFrame != null
        gestureFrame = null
        parent?.requestDisallowInterceptTouchEvent(false)
        if (changed) {
            invalidate()
            onProposedFrameChanged?.invoke()
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }
    override fun dispatchHoverEvent(event: MotionEvent): Boolean = accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = accessibility.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibility.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }
    override fun onDetachedFromWindow() { cancelGesture(); super.onDetachedFromWindow() }

    private fun seconds(timeUs: Long) = EditorTimeDisplay.tenths(timeUs).toPlainString()
}
