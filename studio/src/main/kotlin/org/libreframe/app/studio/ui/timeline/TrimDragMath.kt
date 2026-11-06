package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.SnapEngine
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.edit.TrimLimit
import org.libreframe.app.studio.domain.edit.TrimRange
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import kotlin.math.roundToLong

/** One resolved step of a trim drag: the clamped source position and what the UI should show for it. */
internal data class TrimStep(
    /** SOURCE-time position, already clamped to the allowed range. */
    val sourceUs: Long,
    /** Timeline time at which the dragged edge is drawn (finger or snap target, or the clamp position). */
    val edgeTimelineUs: Long,
    /** Snap target to highlight; null when nothing snapped or the clamp overrode the snap. */
    val snap: SnapTarget?,
    /** The limit that clamped the drag, [TrimLimit.NONE] if the finger is inside the allowed range. */
    val limit: TrimLimit,
    /** Short chip text explaining [limit]; null when the drag is not limited. */
    val message: String? = null,
)

internal object TrimDragMath {
    /**
     * Snap, then convert to source time, then clamp. [desiredEdgeTimelineUs] is the finger position (plus the grab
     * offset) in timeline time; [targets] must already exclude the dragged clip's own edges.
     */
    fun resolve(
        clip: Clip,
        edge: TrimEdge,
        desiredEdgeTimelineUs: Long,
        range: TrimRange,
        targets: List<SnapTarget>,
        thresholdUs: Long,
    ): TrimStep {
        val snapped = SnapEngine.snapPoint(desiredEdgeTimelineUs, targets, thresholdUs)
        val rawSourceUs = clip.timelineToSourceUs(snapped.positionUs)
        val sourceUs = range.clamp(rawSourceUs)
        val clamped = sourceUs != rawSourceUs
        val edgeTimelineUs = if (clamped) clip.sourceToTimelineUs(sourceUs) else snapped.positionUs
        val limit = range.limitFor(rawSourceUs)
        return TrimStep(
            sourceUs = sourceUs,
            edgeTimelineUs = edgeTimelineUs,
            snap = if (clamped) null else snapped.target,
            limit = limit,
            message = limitMessage(limit, edge, edgeTimelineUs),
        )
    }

    fun currentSourceUs(clip: Clip, edge: TrimEdge): Long = if (edge == TrimEdge.START) clip.sourceInUs else clip.sourceOutUs

    /** Timeline duration the clip would have after moving [edge] to [sourceUs]. */
    fun durationAfterTrim(clip: Clip, edge: TrimEdge, sourceUs: Long): Long {
        val sourceDurationUs = if (edge == TrimEdge.START) clip.sourceOutUs - sourceUs else sourceUs - clip.sourceInUs
        return (sourceDurationUs / clip.speed.toDouble()).roundToLong().coerceAtLeast(0L)
    }

    /** How far later main-track clips ripple for this trim (negative = they move earlier). */
    fun rippleDeltaUs(clip: Clip, edge: TrimEdge, sourceUs: Long): Long = durationAfterTrim(clip, edge, sourceUs) - clip.durationUs

    /** [edgeTimelineUs] tells a neighbour limit apart from the timeline origin, which TrimBounds reports as NEIGHBOR too. */
    fun limitMessage(limit: TrimLimit, edge: TrimEdge, edgeTimelineUs: Long): String? = when (limit) {
        TrimLimit.NONE -> null
        TrimLimit.SOURCE -> if (edge == TrimEdge.START) "Start of source" else "End of source"
        TrimLimit.NEIGHBOR -> if (edge == TrimEdge.START && edgeTimelineUs <= 0L) "Timeline start" else "Neighbouring clip"
        TrimLimit.MIN_DURATION -> "Minimum length"
        TrimLimit.DURATION_CAP -> "${Timecode.clock(StudioLimits.MAX_PROJECT_DURATION_US)} limit"
    }
}
