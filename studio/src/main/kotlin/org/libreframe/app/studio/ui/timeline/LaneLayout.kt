package org.libreframe.app.studio.ui.timeline

import androidx.compose.runtime.Immutable
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType

@Immutable
internal data class LaneBox(
    val trackId: String,
    val type: TrackType,
    val top: Float,
    val height: Float,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
) {
    val bottom: Float get() = top + height
}

/** Vertical lane geometry in px (lane area coordinates, y = 0 at the top of the first lane). */
@Immutable
internal class LaneLayout(val lanes: List<LaneBox>, val totalHeight: Float) {
    fun indexOf(trackId: String): Int = lanes.indexOfFirst { it.trackId == trackId }

    fun lane(trackId: String): LaneBox? = lanes.firstOrNull { it.trackId == trackId }

    /** Indices of the lanes intersecting the vertical span [topPx]..[bottomPx]; empty when there are none. */
    fun visibleRange(topPx: Float, bottomPx: Float): IntRange {
        var first = -1
        var last = -1
        for (i in lanes.indices) {
            val lane = lanes[i]
            if (lane.bottom < topPx || lane.top > bottomPx) continue
            if (first < 0) first = i
            last = i
        }
        return if (first < 0) IntRange.EMPTY else first..last
    }

    /** The lane at [y]; the gap below a lane belongs to that lane. Null above the first and below the last lane. */
    fun laneAt(y: Float): LaneBox? {
        if (y < 0f || lanes.isEmpty() || y > lanes.last().bottom) return null
        for (i in lanes.indices) {
            val next = lanes.getOrNull(i + 1)
            if (next == null || y < next.top) return lanes[i]
        }
        return null
    }

    companion object {
        /** P1 order: text (zIndex desc), overlays (zIndex desc), the main track, then audio (zIndex asc). */
        fun order(project: Project): List<Track> = project.visualTracksTopDown + project.audioTracks

        fun laneHeightDp(type: TrackType): Float = when (type) {
            TrackType.VIDEO -> TimelineDims.MAIN_LANE
            TrackType.OVERLAY_VIDEO -> TimelineDims.OVERLAY_LANE
            TrackType.TEXT, TrackType.GRAPHIC -> TimelineDims.TEXT_LANE
            TrackType.AUDIO -> TimelineDims.AUDIO_LANE
        }

        fun build(project: Project, density: Float): LaneLayout {
            val tracks = order(project)
            val gap = TimelineDims.LANE_GAP * density
            var top = 0f
            val lanes = ArrayList<LaneBox>(tracks.size)
            for ((i, track) in tracks.withIndex()) {
                val height = laneHeightDp(track.type) * density
                val sameBandAbove = i > 0 && tracks[i - 1].type == track.type
                val sameBandBelow = i < tracks.lastIndex && tracks[i + 1].type == track.type
                lanes += LaneBox(
                    trackId = track.id,
                    type = track.type,
                    top = top,
                    height = height,
                    canMoveUp = !track.isMain && sameBandAbove,
                    canMoveDown = !track.isMain && sameBandBelow,
                )
                top += height + gap
            }
            val total = if (lanes.isEmpty()) 0f else lanes.last().bottom
            return LaneLayout(lanes, total)
        }
    }
}
