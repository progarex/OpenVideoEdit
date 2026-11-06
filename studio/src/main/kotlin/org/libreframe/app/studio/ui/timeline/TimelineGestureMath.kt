package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.Selection
import kotlin.math.roundToLong

/** What a plain tap does. Pure so the selection rules are unit-testable without a pointer stream. */
internal object TapIntents {
    fun forHit(hit: TimelineHit, selection: Selection): EditorIntent? = when (hit) {
        is TimelineHit.ClipBody ->
            if (selection.clipId == hit.clipId) null else EditorIntent.SelectClip(hit.trackId, hit.clipId)

        // A second tap on an already selected, clip-less lane is the way to deselect it.
        is TimelineHit.EmptyLane ->
            if (selection.trackId == hit.trackId && selection.clipId == null) {
                EditorIntent.ClearSelection
            } else {
                EditorIntent.SelectTrack(hit.trackId)
            }

        TimelineHit.Below -> if (selection == Selection.None) null else EditorIntent.ClearSelection
        is TimelineHit.Handle -> null
    }
}

internal object ScrubMath {
    /** Playhead for a finger at [xPx]: dragging the content right moves the fixed-centre playhead earlier. */
    fun targetUs(anchorUs: Long, anchorXPx: Float, xPx: Float, pxPerUs: Double, totalUs: Long): Long =
        (anchorUs - ((xPx - anchorXPx) / pxPerUs).roundToLong()).coerceIn(0L, maxOf(totalUs, 0L))
}

/**
 * Accumulated two-finger zoom. After a clamp the scale is re-synchronised with the clamped zoom so reversing the
 * pinch takes effect at once instead of first undoing the overshoot.
 */
internal class PinchZoom(private val startDpPerSecond: Float) {
    private var scale = 1f

    var dpPerSecond: Float = startDpPerSecond
        private set

    fun apply(factor: Float): Float {
        if (factor.isNaN() || factor <= 0f) return dpPerSecond
        scale *= factor
        dpPerSecond = TimelineZoom.pinch(startDpPerSecond, scale)
        scale = dpPerSecond / startDpPerSecond
        return dpPerSecond
    }
}
