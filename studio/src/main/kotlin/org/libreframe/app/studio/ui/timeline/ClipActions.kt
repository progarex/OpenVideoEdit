package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.ReorderMainClip
import org.libreframe.app.studio.domain.edit.TrimBounds
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Track
import kotlin.math.roundToLong

/** Command construction for the non-gesture alternatives (TalkBack custom actions, switch access). */
internal object ClipActions {
    const val STEP_US = StudioLimits.US_PER_SECOND

    /**
     * New SOURCE position of [edge] after moving it [deltaTimelineUs] later (positive) or earlier (negative) on the
     * timeline, clamped to what TrimBounds allows. When the clamp would leave the edge where it is, the unclamped
     * target is returned so the editor can reject it with its own explanation instead of staying silent.
     */
    fun trimTargetSourceUs(project: Project, clip: Clip, edge: TrimEdge, deltaTimelineUs: Long): Long {
        val current = TrimDragMath.currentSourceUs(clip, edge)
        val desired = current + (deltaTimelineUs * clip.speed.toDouble()).roundToLong()
        val clamped = TrimBounds.compute(project, clip.id, edge)?.clamp(desired) ?: return desired
        return if (clamped == current) desired else clamped
    }

    /** One step earlier or later: a reorder on the main track, a nearest-free-gap move elsewhere; null when impossible. */
    fun moveCommand(project: Project, track: Track, clip: Clip, earlier: Boolean): EditCommand? {
        if (track.locked) return null
        if (track.isMain) {
            val ordered = track.clips.sortedBy { it.startInTimelineUs }
            val index = ordered.indexOfFirst { it.id == clip.id }
            val to = if (earlier) index - 1 else index + 1
            return if (index < 0 || to !in ordered.indices) null else ReorderMainClip(clip.id, to)
        }
        val others = track.clips.filter { it.id != clip.id }
        val desired = clip.startInTimelineUs + if (earlier) -STEP_US else STEP_US
        val capUs = maxOf(StudioLimits.MAX_PROJECT_DURATION_US, project.totalDurationUs)
        val start = MoveDragMath.nearestFreeStart(desired, clip.durationUs, others, capUs) ?: return null
        // The nearest free gap can lie on the other side of a neighbour; that would be the wrong direction.
        val movedTheRightWay = if (earlier) start < clip.startInTimelineUs else start > clip.startInTimelineUs
        return if (movedTheRightWay) MoveClip(clip.id, track.id, start) else null
    }

    /** One frame at the frame rate of the visual clip under [positionUs] (30 fps when there is none). */
    fun frameStepUs(project: Project, positionUs: Long): Long {
        val fps = project.visualTracksTopDown.asSequence()
            .flatMap { it.clips.asSequence() }
            .firstOrNull { it.containsTimelineUs(positionUs) && (it.media?.frameRate ?: 0f) >= 1f }
            ?.media?.frameRate
            ?.let(RulerTicks::nominalFps)
            ?: RulerTicks.DEFAULT_FPS
        return StudioLimits.US_PER_SECOND / fps
    }

    /** The closest clip edge (on any track, or the very start) strictly after or before [positionUs]; null if there is none. */
    fun editPointUs(project: Project, positionUs: Long, forward: Boolean): Long? {
        var best = if (forward) Long.MAX_VALUE else Long.MIN_VALUE
        fun consider(timeUs: Long) {
            if (forward && timeUs > positionUs && timeUs < best) best = timeUs
            if (!forward && timeUs < positionUs && timeUs > best) best = timeUs
        }
        consider(0L)
        for (track in project.tracks) {
            for (clip in track.clips) {
                consider(clip.startInTimelineUs)
                consider(clip.endInTimelineUs)
            }
        }
        return if (best == Long.MAX_VALUE || best == Long.MIN_VALUE) null else best
    }
}
