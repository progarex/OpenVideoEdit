package org.libreframe.app.studio.ui.timeline

import androidx.compose.runtime.Immutable
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One clip as TalkBack sees it. The strips are drawn on a canvas, so every clip needs its own semantics node. */
@Immutable
internal data class GhostClip(
    val trackId: String,
    val type: TrackType,
    val locked: Boolean,
    val clip: Clip,
    val selected: Boolean,
    val sourceMissing: Boolean,
    val canMoveEarlier: Boolean,
    val canMoveLater: Boolean,
)

/** Which clips get a semantics node and where it sits; pure so the placement rules can be unit-tested. */
internal object ClipGhosts {
    const val MAX_GHOSTS = 96

    /** As wide as the clip but never wider than the viewport, so the node keeps valid layout bounds at any zoom. */
    fun widthPx(clipWidthPx: Double, viewportPx: Int): Int =
        min(clipWidthPx, viewportPx.toDouble()).roundToInt().coerceAtLeast(1)

    /**
     * Left edge of the node in lanes-area pixels: as near the viewport's left edge as the clip allows, so the visible
     * part of a long clip is always covered. A clip that is entirely off-screen keeps its true off-screen position.
     */
    fun leftPx(clipLeftPx: Double, clipRightPx: Double, widthPx: Int): Int {
        val farthest = clipRightPx - widthPx
        val low = min(clipLeftPx, farthest)
        val high = max(clipLeftPx, farthest)
        return 0.0.coerceIn(low, high).roundToInt()
    }

    /**
     * The clips within [spanUs] * 1.5 of [centreUs], lane by lane in start order. When there are more than
     * [MAX_GHOSTS], the ones nearest the centre win.
     */
    fun select(
        project: Project,
        lanes: LaneLayout,
        clipIndexes: Map<String, ClipIndex>,
        selectedClipId: String?,
        missingSources: Set<String>,
        centreUs: Long,
        spanUs: Long,
    ): List<GhostClip> {
        val half = ViewWindow.halfWindowUs(spanUs)
        val from = centreUs - half
        val to = centreUs + half
        val found = ArrayList<Candidate>()
        for ((laneIndex, lane) in lanes.lanes.withIndex()) {
            val index = clipIndexes[lane.trackId] ?: continue
            index.forEachIn(from, to) { clip -> found += Candidate(laneIndex, lane.trackId, clip) }
        }
        val kept = if (found.size <= MAX_GHOSTS) found else {
            found.sortedBy { distanceUs(it.clip, centreUs) }.take(MAX_GHOSTS)
                .sortedWith(compareBy<Candidate> { it.laneIndex }.thenBy { it.clip.startInTimelineUs })
        }
        return kept.mapNotNull { candidate ->
            val track = project.track(candidate.trackId) ?: return@mapNotNull null
            val clip = candidate.clip
            GhostClip(
                trackId = track.id,
                type = track.type,
                locked = track.locked,
                clip = clip,
                selected = clip.id == selectedClipId,
                sourceMissing = (clip.sourceUri ?: clip.graphicUri)?.let { it in missingSources } == true,
                canMoveEarlier = ClipActions.moveCommand(project, track, clip, earlier = true) != null,
                canMoveLater = ClipActions.moveCommand(project, track, clip, earlier = false) != null,
            )
        }
    }

    private fun distanceUs(clip: Clip, centreUs: Long): Long = when {
        centreUs < clip.startInTimelineUs -> clip.startInTimelineUs - centreUs
        centreUs > clip.endInTimelineUs -> centreUs - clip.endInTimelineUs
        else -> 0L
    }

    private class Candidate(val laneIndex: Int, val trackId: String, val clip: Clip)
}
