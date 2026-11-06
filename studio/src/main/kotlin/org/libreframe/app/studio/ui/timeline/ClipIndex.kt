package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.Clip

/**
 * Start-sorted view of one lane. [maxEnd] is the running maximum of clip ends, so a window query stays
 * O(log n + k) even when clips overlap or the source list is not sorted.
 */
internal class ClipIndex(clips: List<Clip>) {
    val sorted: Array<Clip> = clips.sortedBy { it.startInTimelineUs }.toTypedArray()

    val maxEnd: LongArray = LongArray(sorted.size).also { out ->
        var running = Long.MIN_VALUE
        for (i in sorted.indices) {
            running = maxOf(running, sorted[i].endInTimelineUs)
            out[i] = running
        }
    }

    val size: Int get() = sorted.size

    /** First sorted position whose prefix-maximum end is beyond [timeUs]; every earlier clip ends at or before it. */
    fun firstEndingAfter(timeUs: Long): Int {
        var lo = 0
        var hi = maxEnd.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (maxEnd[mid] > timeUs) hi = mid else lo = mid + 1
        }
        return lo
    }

    /** Every clip intersecting `[fromUs, toUs)`, in start order. */
    inline fun forEachIn(fromUs: Long, toUs: Long, action: (Clip) -> Unit) {
        var i = firstEndingAfter(fromUs)
        while (i < sorted.size) {
            val clip = sorted[i]
            if (clip.startInTimelineUs >= toUs) break
            if (clip.endInTimelineUs > fromUs) action(clip)
            i++
        }
    }

    /** The clip containing [timeUs]; if clips overlap, the one that starts last (drawn on top). */
    fun clipAt(timeUs: Long): Clip? {
        var found: Clip? = null
        forEachIn(timeUs, timeUs + 1) { if (it.containsTimelineUs(timeUs)) found = it }
        return found
    }

    /** The clip closest to [timeUs] within [toleranceUs] of one of its edges (so very short clips stay tappable). */
    fun nearest(timeUs: Long, toleranceUs: Long): Clip? {
        var best: Clip? = null
        var bestDistance = Long.MAX_VALUE
        forEachIn(timeUs - toleranceUs, timeUs + toleranceUs + 1) { clip ->
            val distance = when {
                timeUs < clip.startInTimelineUs -> clip.startInTimelineUs - timeUs
                timeUs >= clip.endInTimelineUs -> timeUs - clip.endInTimelineUs + 1
                else -> 0L
            }
            if (distance <= toleranceUs && distance < bestDistance) {
                best = clip
                bestDistance = distance
            }
        }
        return best
    }
}
