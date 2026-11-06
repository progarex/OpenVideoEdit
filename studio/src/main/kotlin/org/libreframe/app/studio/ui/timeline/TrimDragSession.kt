package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.SnapEngine
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.domain.edit.TrimBounds
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.edit.TrimLimit
import org.libreframe.app.studio.domain.edit.TrimRange
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track

/**
 * One trim-handle drag, free of pointer plumbing: feed it finger x positions, get the preview to draw. Snap targets,
 * the allowed source range and the grab offset are resolved once at the start, so a move is a few comparisons.
 */
internal class TrimDragSession private constructor(
    private val track: Track,
    private val clip: Clip,
    private val edge: TrimEdge,
    private val scale: TimeScale,
    private val range: TrimRange,
    private val targets: List<SnapTarget>,
    private val thresholdUs: Long,
    downXPx: Float,
) {
    val clipId: String get() = clip.id
    val edgeOfClip: TrimEdge get() = edge
    val initialSourceUs: Long = TrimDragMath.currentSourceUs(clip, edge)

    /** Source position of the dragged edge after the latest [update]. */
    var sourceUs: Long = initialSourceUs
        private set

    var snap: SnapTarget? = null
        private set

    var limited: Boolean = false
        private set

    val changed: Boolean get() = sourceUs != initialSourceUs

    // Keeps the finger at the same distance from the edge it grabbed, so the edge does not jump under it.
    private val grabOffsetUs: Long =
        (if (edge == TrimEdge.START) clip.startInTimelineUs else clip.endInTimelineUs) - scale.timeAt(downXPx)

    fun update(xPx: Float): TimelineDrag.Trim {
        val step = TrimDragMath.resolve(clip, edge, scale.timeAt(xPx) + grabOffsetUs, range, targets, thresholdUs)
        sourceUs = step.sourceUs
        snap = step.snap
        limited = step.limit != TrimLimit.NONE
        val start = if (edge == TrimEdge.START) step.edgeTimelineUs else clip.startInTimelineUs
        val end = if (edge == TrimEdge.END) step.edgeTimelineUs else clip.endInTimelineUs
        // Only a main-track END trim shows later clips shifting; a START trim keeps its timeline start when committed.
        val ripple = if (track.isMain && edge == TrimEdge.END) TrimDragMath.rippleDeltaUs(clip, edge, step.sourceUs) else 0L
        return TimelineDrag.Trim(clip.id, track.id, edge, start, end, ripple, step.snap?.positionUs, step.message)
    }

    companion object {
        /** Null when the clip is gone or TrimBounds offers no range for this edge. */
        fun create(
            project: Project,
            clipId: String,
            edge: TrimEdge,
            scale: TimeScale,
            playheadUs: Long,
            density: Float,
            downXPx: Float,
        ): TrimDragSession? {
            val track = project.trackOf(clipId) ?: return null
            val clip = track.clip(clipId) ?: return null
            val range = TrimBounds.compute(project, clipId, edge) ?: return null
            val targets = SnapEngine.targets(project, playheadUs, setOf(clipId))
            val thresholdUs = scale.durationFor(TimelineDims.SNAP_THRESHOLD * density)
            return TrimDragSession(track, clip, edge, scale, range, targets, thresholdUs, downXPx)
        }
    }
}
