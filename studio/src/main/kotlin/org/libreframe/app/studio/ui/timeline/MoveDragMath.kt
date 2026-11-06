package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.SnapEngine
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.domain.model.Clip
import kotlin.math.abs

/** Where a dragged free-track clip lands and which snap target (if any) is still honoured at that position. */
internal data class MoveStep(val startUs: Long, val snap: SnapTarget?)

/** Plan for dropping a main-track clip: `toIndex` counts clips AFTER removing the dragged one (ReorderMainClip). */
internal data class ReorderPlan(val fromIndex: Int, val toIndex: Int, val insertionTimeUs: Long) {
    val changed: Boolean get() = fromIndex != toIndex
}

internal object MoveDragMath {
    /**
     * The start closest to [desiredStartUs] where a clip of [durationUs] overlaps none of [others] and ends within
     * [capUs]; null when no gap is large enough. Ties go to the earlier gap.
     */
    fun nearestFreeStart(desiredStartUs: Long, durationUs: Long, others: List<Clip>, capUs: Long): Long? {
        if (durationUs <= 0L || durationUs > capUs) return null
        var best: Long? = null
        var bestDistance = Long.MAX_VALUE
        var cursor = 0L
        val sorted = others.sortedBy { it.startInTimelineUs }
        for (i in 0..sorted.size) {
            val gapEnd = if (i < sorted.size) sorted[i].startInTimelineUs else capUs
            if (gapEnd - cursor >= durationUs) {
                val candidate = desiredStartUs.coerceIn(cursor, gapEnd - durationUs)
                val distance = abs(candidate - desiredStartUs)
                if (distance < bestDistance) {
                    best = candidate
                    bestDistance = distance
                }
            }
            if (i < sorted.size) cursor = maxOf(cursor, sorted[i].endInTimelineUs)
        }
        return best
    }

    /** Snap the moving span first, then push it out of overlaps; the snap highlight is dropped if that moved it. */
    fun resolveFreeStart(
        desiredStartUs: Long,
        durationUs: Long,
        others: List<Clip>,
        targets: List<SnapTarget>,
        thresholdUs: Long,
        capUs: Long,
    ): MoveStep? {
        val snapped = SnapEngine.snapSpan(desiredStartUs, durationUs, targets, thresholdUs)
        val start = nearestFreeStart(snapped.positionUs, durationUs, others, capUs) ?: return null
        return MoveStep(start, if (start == snapped.positionUs) snapped.target else null)
    }

    /**
     * Same-type, unlocked, non-main lane whose vertical span is nearest to [yPx]; the lane under the finger when there
     * is one, otherwise the closest eligible lane (so the ghost never jumps to an invalid lane).
     */
    fun nearestLane(yPx: Float, lanes: LaneLayout, eligible: (LaneBox) -> Boolean): LaneBox? {
        var best: LaneBox? = null
        var bestDistance = Float.MAX_VALUE
        for (lane in lanes.lanes) {
            if (!eligible(lane)) continue
            val distance = when {
                yPx < lane.top -> lane.top - yPx
                yPx > lane.bottom -> yPx - lane.bottom
                else -> 0f
            }
            if (distance < bestDistance) {
                best = lane
                bestDistance = distance
            }
        }
        return best
    }

    /**
     * [mainClips] are the main-track clips; the dragged clip's centre decides how many of the others sit before it.
     * The insertion line is drawn at the original slot when nothing changes, otherwise at the start of the clip that
     * will follow it (or the end of the last clip).
     */
    fun planMainReorder(mainClips: List<Clip>, movingClipId: String, ghostCentreUs: Long): ReorderPlan? {
        val ordered = mainClips.sortedBy { it.startInTimelineUs }
        val from = ordered.indexOfFirst { it.id == movingClipId }
        if (from < 0) return null
        val others = ordered.filterIndexed { index, _ -> index != from }
        val to = others.count { (it.startInTimelineUs + it.endInTimelineUs) / 2L < ghostCentreUs }
        val insertion = when {
            to == from -> ordered[from].startInTimelineUs
            to < others.size -> others[to].startInTimelineUs
            else -> others.last().endInTimelineUs
        }
        return ReorderPlan(from, to, insertion)
    }
}
