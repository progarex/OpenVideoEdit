package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.presentation.EditorUiState
import kotlin.math.roundToLong

/** Fixed timeline dimensions in dp. Every lane is at least 48 dp tall so each track header is a full-size target. */
internal object TimelineDims {
    const val RULER_HEIGHT = 28f
    const val MAIN_LANE = 64f
    const val OVERLAY_LANE = 52f
    const val TEXT_LANE = 48f
    const val AUDIO_LANE = 52f
    const val LANE_GAP = 2f
    const val CLIP_INSET = 3f
    const val HEADER_COMPACT = 56f
    const val HEADER_REGULAR = 88f
    const val REGULAR_HEADER_MIN_PANEL = 560f
    const val MIN_TARGET = 48f
    const val HANDLE_VISUAL = 14f
    const val HANDLE_INNER_MAX = 24f
    const val MIN_HIT_HALF_WIDTH = 12f
    const val SNAP_THRESHOLD = 8f
}

/**
 * Time <-> x mapping of the fixed-centre playhead: `x(t) = centre + (t - playhead) * pxPerUs`.
 * Offsets are always measured from the playhead in Double so a 60:00 timeline keeps sub-pixel accuracy.
 */
internal class TimeScale(val pxPerUs: Double, val playheadUs: Long, val centrePx: Float) {
    fun xOfD(timeUs: Long): Double = centrePx + (timeUs - playheadUs) * pxPerUs

    fun xOf(timeUs: Long): Float = xOfD(timeUs).toFloat()

    fun timeAtD(xPx: Double): Long = playheadUs + ((xPx - centrePx) / pxPerUs).roundToLong()

    fun timeAt(xPx: Float): Long = timeAtD(xPx.toDouble())

    fun pxFor(durationUs: Long): Float = (durationUs * pxPerUs).toFloat()

    fun durationFor(px: Float): Long = (px / pxPerUs).roundToLong()

    companion object {
        fun pxPerUs(dpPerSecond: Float, density: Float): Double =
            (dpPerSecond.toDouble() * density / StudioLimits.US_PER_SECOND).coerceAtLeast(1e-9)
    }
}

/** The time window around the playhead that the media loader and the accessibility layer keep ready. */
internal object ViewWindow {
    const val MIN_BUCKET_US = 100_000L

    fun spanUs(widthPx: Int, pxPerUs: Double): Long = (widthPx / pxPerUs).roundToLong()

    /** Playback moves the window in steps of a quarter viewport so the work behind it runs rarely. */
    fun bucketUs(spanUs: Long): Long = maxOf(spanUs / 4, MIN_BUCKET_US)

    /** One and a half viewports to each side: the visible half plus a full viewport of margin beyond one bucket. */
    fun halfWindowUs(spanUs: Long): Long = spanUs * 3 / 2
}

internal object TimelineZoom {
    const val STEP = 1.5f
    const val MIN = EditorUiState.MIN_DP_PER_SECOND
    const val MAX = EditorUiState.MAX_DP_PER_SECOND

    fun clamp(dpPerSecond: Float): Float =
        if (dpPerSecond.isNaN()) EditorUiState.DEFAULT_DP_PER_SECOND else dpPerSecond.coerceIn(MIN, MAX)

    fun zoomIn(dpPerSecond: Float): Float = clamp(dpPerSecond * STEP)

    fun zoomOut(dpPerSecond: Float): Float = clamp(dpPerSecond / STEP)

    fun canZoomIn(dpPerSecond: Float): Boolean = dpPerSecond < MAX - 0.01f

    fun canZoomOut(dpPerSecond: Float): Boolean = dpPerSecond > MIN + 0.01f

    /** Two-finger pinch: the zoom at gesture start times the accumulated scale factor. */
    fun pinch(startDpPerSecond: Float, scale: Float): Float = clamp(startDpPerSecond * scale)
}
