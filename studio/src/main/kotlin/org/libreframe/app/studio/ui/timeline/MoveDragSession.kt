package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.ReorderMainClip
import org.libreframe.app.studio.domain.edit.SnapEngine
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Track

/**
 * One long-press move, free of pointer plumbing. Main-track clips are reordered (the ghost follows the finger and an
 * insertion line shows the drop slot); other clips move freely, snapping, hopping to eligible lanes of the same type
 * and never overlapping a neighbour. The ghost stays where it was when the finger is over a spot with no room.
 */
internal class MoveDragSession private constructor(
    private val project: Project,
    private val track: Track,
    private val clip: Clip,
    private val lanes: LaneLayout,
    private val scale: TimeScale,
    private val grabOffsetUs: Long,
    private val targets: List<SnapTarget>,
    private val thresholdUs: Long,
) {
    var drag: TimelineDrag.Move = TimelineDrag.Move(
        clipId = clip.id,
        fromTrackId = track.id,
        targetTrackId = track.id,
        ghostStartUs = clip.startInTimelineUs,
        durationUs = clip.durationUs,
        snapUs = null,
        insertionUs = if (track.isMain) clip.startInTimelineUs else null,
    )
        private set

    /** Main-track slot the clip would land in; changes while dragging past neighbours. */
    var reorderIndex: Int = -1
        private set

    private var lastPlan: ReorderPlan? = null

    fun update(xPx: Float, yPx: Float): TimelineDrag.Move {
        if (track.isMain) updateMain(xPx) else updateFree(xPx, yPx)
        return drag
    }

    /** The edit to run on release, or null when the clip ends up where it started. */
    fun commit(): EditCommand? {
        if (track.isMain) {
            val plan = lastPlan?.takeIf { it.changed } ?: return null
            return ReorderMainClip(clip.id, plan.toIndex)
        }
        val moved = drag.targetTrackId != track.id || drag.ghostStartUs != clip.startInTimelineUs
        return if (moved) MoveClip(clip.id, drag.targetTrackId, drag.ghostStartUs) else null
    }

    private fun updateMain(xPx: Float) {
        val half = clip.durationUs / 2L
        // The ghost centre may travel over the whole timeline, so the clip can be dropped after the last one.
        val ghostStartUs = (scale.timeAt(xPx) - grabOffsetUs).coerceIn(-half, maxOf(project.totalDurationUs - half, 0L))
        val plan = MoveDragMath.planMainReorder(track.clips, clip.id, ghostStartUs + half) ?: return
        lastPlan = plan
        reorderIndex = plan.toIndex
        drag = drag.copy(ghostStartUs = ghostStartUs, insertionUs = plan.insertionTimeUs)
    }

    private fun updateFree(xPx: Float, yPx: Float) {
        val lane = MoveDragMath.nearestLane(yPx, lanes) { candidate ->
            candidate.type == track.type && project.track(candidate.trackId)?.locked == false
        } ?: return
        val target = project.track(lane.trackId) ?: return
        val others = target.clips.filter { it.id != clip.id }
        val step = MoveDragMath.resolveFreeStart(
            desiredStartUs = scale.timeAt(xPx) - grabOffsetUs,
            durationUs = clip.durationUs,
            others = others,
            targets = targets,
            thresholdUs = thresholdUs,
            capUs = StudioLimits.MAX_PROJECT_DURATION_US,
        ) ?: return
        drag = drag.copy(targetTrackId = lane.trackId, ghostStartUs = step.startUs, snapUs = step.snap?.positionUs)
    }

    companion object {
        /** Null when the clip is gone. [downXPx] is where the finger rested during the long press. */
        fun create(
            project: Project,
            clipId: String,
            lanes: LaneLayout,
            scale: TimeScale,
            playheadUs: Long,
            density: Float,
            downXPx: Float,
        ): MoveDragSession? {
            val track = project.trackOf(clipId) ?: return null
            val clip = track.clip(clipId) ?: return null
            val targets = SnapEngine.targets(project, playheadUs, setOf(clipId))
            val thresholdUs = scale.durationFor(TimelineDims.SNAP_THRESHOLD * density)
            val grabOffsetUs = scale.timeAt(downXPx) - clip.startInTimelineUs
            return MoveDragSession(project, track, clip, lanes, scale, grabOffsetUs, targets, thresholdUs)
        }
    }
}
