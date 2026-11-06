package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project

internal sealed interface TimelineHit {
    /** Below the last lane (or above the first). */
    data object Below : TimelineHit

    data class EmptyLane(val trackId: String) : TimelineHit

    data class ClipBody(val trackId: String, val clipId: String) : TimelineHit

    /** A trim handle of the selected clip. */
    data class Handle(val trackId: String, val clipId: String, val edge: TrimEdge) : TimelineHit
}

/** Touch targeting in lane-area coordinates. Pure so the 48 dp handle and tiny-clip rules are unit-testable. */
internal object TimelineHitTest {
    fun hit(
        xPx: Float,
        yPx: Float,
        project: Project,
        lanes: LaneLayout,
        clipIndex: (trackId: String) -> ClipIndex?,
        scale: TimeScale,
        density: Float,
        selectedClipId: String?,
    ): TimelineHit {
        val lane = lanes.laneAt(yPx) ?: return TimelineHit.Below
        val track = project.track(lane.trackId) ?: return TimelineHit.Below

        // Handles of the selected clip win over neighbouring clip bodies; locked tracks offer none.
        val selected = selectedClipId?.let(track::clip)
        if (selected != null && !track.locked) {
            handleAt(selected, xPx, scale, density)?.let { return TimelineHit.Handle(track.id, selected.id, it) }
        }

        val index = clipIndex(track.id) ?: return TimelineHit.EmptyLane(track.id)
        val timeUs = scale.timeAt(xPx)
        val inside = index.clipAt(timeUs)
        if (inside != null) return TimelineHit.ClipBody(track.id, inside.id)

        // Very short clips get a minimum touch width so they stay selectable.
        val toleranceUs = scale.durationFor(TimelineDims.MIN_HIT_HALF_WIDTH * density)
        val near = index.nearest(timeUs, toleranceUs)
        if (near != null && scale.pxFor(near.durationUs) < 2f * TimelineDims.MIN_HIT_HALF_WIDTH * density) {
            return TimelineHit.ClipBody(track.id, near.id)
        }
        return TimelineHit.EmptyLane(track.id)
    }

    /**
     * Which trim handle of [clip] a touch at [xPx] grabs. Each handle's zone is [TimelineDims.MIN_TARGET] wide and
     * centred on the edge, but never reaches more than half the clip's width inwards; the nearer edge wins when the
     * zones of a tiny clip overlap.
     */
    fun handleAt(clip: Clip, xPx: Float, scale: TimeScale, density: Float): TrimEdge? {
        val left = scale.xOf(clip.startInTimelineUs)
        val right = scale.xOf(clip.endInTimelineUs)
        val inner = minOf(TimelineDims.HANDLE_INNER_MAX * density, (right - left) / 2f).coerceAtLeast(0f)
        val outer = TimelineDims.MIN_TARGET * density - inner
        val onStart = xPx >= left - outer && xPx <= left + inner
        val onEnd = xPx >= right - inner && xPx <= right + outer
        return when {
            onStart && onEnd -> if (xPx - left <= right - xPx) TrimEdge.START else TrimEdge.END
            onStart -> TrimEdge.START
            onEnd -> TrimEdge.END
            else -> null
        }
    }
}
