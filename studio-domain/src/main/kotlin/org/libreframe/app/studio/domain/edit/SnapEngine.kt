package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project
import kotlin.math.abs

enum class SnapKind { PLAYHEAD, CLIP_EDGE, ORIGIN }

data class SnapTarget(val kind: SnapKind, val positionUs: Long, val clipId: String? = null)

/** [target] == null means nothing was close enough and [positionUs] is the unchanged candidate. */
data class SnapResult(val positionUs: Long, val target: SnapTarget?) {
    val snapped: Boolean get() = target != null
}

/**
 * Magnetic snapping to the playhead, neighbouring clip edges (every track) and the timeline origin.
 * The threshold is in microseconds: the UI converts "N dp" with the current zoom (thresholdUs = N dp / pxPerUs).
 */
object SnapEngine {
    /** Candidate positions: playhead, 0, and the start/end of every clip not in [excludeClipIds]. */
    fun targets(project: Project, playheadUs: Long, excludeClipIds: Set<String> = emptySet()): List<SnapTarget> {
        val edges = project.tracks
            .flatMap { it.clips }
            .filter { it.id !in excludeClipIds }
            .flatMap { clip ->
                listOf(
                    SnapTarget(SnapKind.CLIP_EDGE, clip.startInTimelineUs, clip.id),
                    SnapTarget(SnapKind.CLIP_EDGE, clip.endInTimelineUs, clip.id),
                )
            }
            .sortedBy { it.positionUs }
        return listOf(SnapTarget(SnapKind.PLAYHEAD, playheadUs), SnapTarget(SnapKind.ORIGIN, 0L)) + edges
    }

    /** Snaps one point (trim handle, playhead drag). Picks the nearest target within [thresholdUs] (inclusive). */
    fun snapPoint(candidateUs: Long, targets: List<SnapTarget>, thresholdUs: Long): SnapResult {
        if (thresholdUs < 0L) return SnapResult(candidateUs, null)
        var best: SnapTarget? = null
        var bestDistance = Long.MAX_VALUE
        for (target in targets) {
            val distance = abs(target.positionUs - candidateUs)
            // Strictly closer wins, so equal distances keep the earlier target (playhead before edges).
            if (distance <= thresholdUs && distance < bestDistance) {
                best = target
                bestDistance = distance
            }
        }
        return if (best == null) SnapResult(candidateUs, null) else SnapResult(best.positionUs, best)
    }

    /**
     * Snaps a moving span: either its start or its end may snap (nearest wins, start wins ties).
     * The returned positionUs is the adjusted START of the span.
     */
    fun snapSpan(startUs: Long, durationUs: Long, targets: List<SnapTarget>, thresholdUs: Long): SnapResult {
        val endUs = startUs + durationUs
        val startSnap = snapPoint(startUs, targets, thresholdUs)
        val endSnap = snapPoint(endUs, targets, thresholdUs)
        return when {
            startSnap.snapped &&
                (!endSnap.snapped || abs(startSnap.positionUs - startUs) <= abs(endSnap.positionUs - endUs)) -> startSnap

            endSnap.snapped -> SnapResult(endSnap.positionUs - durationUs, endSnap.target)
            else -> SnapResult(startUs, null)
        }
    }
}
