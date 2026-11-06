package org.libreframe.app

import kotlin.math.roundToLong

internal data class TimelineViewport(val startUs: Long, val spanUs: Long) {
    val endUs: Long get() = startUs + spanUs
}

/** Pixels describe an ephemeral viewport, never an edit to the source/project clock. */
internal class TimelineProjection(val durationUs: Long, frameTimesUs: List<Long>) {
    val frameTimesUs = frameTimesUs.toList()
    val frameCount: Int get() = frameTimesUs.size
    val fitted: TimelineViewport get() = TimelineViewport(0, durationUs)
    private val minimumSpanUs = minOf(durationUs, 66_667L)

    init {
        require(durationUs in 1..10_000_000L)
        require(frameCount in 0..300)
        require(this.frameTimesUs.all { it in 0 until durationUs })
        require(this.frameTimesUs.zipWithNext().all { (a, b) -> a < b })
        require(this.frameTimesUs.isEmpty() || this.frameTimesUs.first() == 0L)
    }

    fun clamp(viewport: TimelineViewport): TimelineViewport {
        val span = viewport.spanUs.coerceIn(minimumSpanUs, durationUs)
        return TimelineViewport(viewport.startUs.coerceIn(0, durationUs - span), span)
    }

    fun timeForPixel(x: Float, left: Float, width: Float, viewport: TimelineViewport): Long {
        require(x.isFinite() && left.isFinite() && width.isFinite() && width > 0)
        val bounded = clamp(viewport)
        val fraction = ((x.toDouble() - left) / width).coerceIn(0.0, 1.0)
        return (bounded.startUs + (fraction * bounded.spanUs).roundToLong()).coerceIn(0, durationUs - 1)
    }

    fun pixelForTime(timeUs: Long, left: Float, width: Float, viewport: TimelineViewport): Float {
        require(left.isFinite() && width.isFinite() && width > 0)
        val bounded = clamp(viewport)
        return (left + (timeUs - bounded.startUs).toDouble() * width / bounded.spanUs).toFloat()
    }

    fun frameForTime(timeUs: Long): Int {
        require(frameCount > 0)
        val time = timeUs.coerceIn(0, durationUs - 1)
        val found = frameTimesUs.binarySearch(time)
        return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
    }

    fun frameForPixel(x: Float, left: Float, width: Float, viewport: TimelineViewport): Int =
        frameForTime(timeForPixel(x, left, width, viewport))

    fun frameTime(index: Int): Long {
        require(frameCount > 0)
        return frameTimesUs[index.coerceIn(0, frameCount - 1)]
    }

    fun frameEndUs(index: Int): Long {
        require(index in 0 until frameCount)
        return frameTimesUs.getOrNull(index + 1) ?: durationUs
    }

    fun zoom(viewport: TimelineViewport, anchorUs: Long, zoomIn: Boolean): TimelineViewport {
        val before = clamp(viewport)
        val span = (if (zoomIn) before.spanUs / 2 else before.spanUs * 2)
            .coerceIn(minimumSpanUs, durationUs)
        val anchor = anchorUs.coerceIn(0, durationUs - 1)
        val fraction = if (anchor in before.startUs..before.endUs)
            (anchor - before.startUs).toDouble() / before.spanUs else 0.5
        return clamp(TimelineViewport(anchor - (fraction * span).roundToLong(), span))
    }

    fun pan(viewport: TimelineViewport, direction: Int): TimelineViewport {
        require(direction == -1 || direction == 1)
        val before = clamp(viewport)
        return clamp(before.copy(startUs = before.startUs + direction * maxOf(1, before.spanUs / 2)))
    }
}
