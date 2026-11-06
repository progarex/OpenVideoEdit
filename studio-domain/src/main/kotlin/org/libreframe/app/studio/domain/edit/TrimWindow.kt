package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track

/**
 * One side of a trim window: the SOURCE-time value, what produces it and, for neighbour limits, the rejection that
 * a too-far trim must report.
 */
internal data class Bound(val valueUs: Long, val limit: TrimLimit, val rejection: Rejection? = null)

internal class TrimWindow(val min: Bound, val max: Bound)

private val NO_LOWER = Bound(Long.MIN_VALUE / 4L, TrimLimit.NONE)
private val NO_UPPER = Bound(Long.MAX_VALUE / 4L, TrimLimit.NONE)

/** Reported when two limits coincide: the cap is the most notable, then a neighbour, then the end of the source. */
private fun TrimLimit.rank(): Int = when (this) {
    TrimLimit.NONE -> 0
    TrimLimit.SOURCE -> 1
    TrimLimit.NEIGHBOR -> 2
    TrimLimit.MIN_DURATION -> 3
    TrimLimit.DURATION_CAP -> 4
}

private fun List<Bound>.tightestLower(): Bound = fold(NO_LOWER) { best, b ->
    if (b.valueUs > best.valueUs || (b.valueUs == best.valueUs && b.limit.rank() > best.limit.rank())) b else best
}

private fun List<Bound>.tightestUpper(): Bound = fold(NO_UPPER) { best, b ->
    if (b.valueUs < best.valueUs || (b.valueUs == best.valueUs && b.limit.rank() > best.limit.rank())) b else best
}

private val RUN_INTO_NEIGHBOUR = Rejection.Overlap("Trimming further would run into it.")
private val BEFORE_ORIGIN = Rejection.InvalidArgument("A clip can't start before 0:00.")

/**
 * The single source of truth for trimming one edge, shared by [TrimClip] (with [includeCap] = false, because the
 * [TimelineEditor] owns the cap check and its message) and [TrimBounds] (with [includeCap] = true, so a drag stops
 * exactly where the editor would start refusing).
 *
 * All values are SOURCE times. The window always contains the clip's current edge: a legacy clip that already
 * breaks a rule may be left alone or repaired but never made worse.
 */
internal fun trimWindow(project: Project, track: Track, clip: Clip, edge: TrimEdge, includeCap: Boolean): TrimWindow {
    val minSpan = clip.minSourceSpanFor(StudioLimits.MIN_CLIP_DURATION_US)
    val capLimit = project.capLimitUs()
    val others = track.clips.filter { it.id != clip.id }
    val t0 = clip.startInTimelineUs
    val t1 = clip.endInTimelineUs
    val media = clip.media
    val lowers = ArrayList<Bound>()
    val uppers = ArrayList<Bound>()

    when (edge) {
        TrimEdge.START -> {
            uppers += Bound(clip.sourceOutUs - minSpan, TrimLimit.MIN_DURATION)
            if (media != null) lowers += Bound(0L, TrimLimit.SOURCE)
            if (track.isMain) {
                if (includeCap) {
                    val room = capLimit - (track.clips.sumOf { it.durationUs } - clip.durationUs)
                    lowers += Bound(clip.sourceOutUs - clip.maxSourceSpanFor(room), TrimLimit.DURATION_CAP)
                }
            } else {
                // The end stays put, so only the previous neighbour (or the timeline origin) limits how far the start can move.
                val prevEnd = others.filter { it.endInTimelineUs <= t0 }.maxOfOrNull { it.endInTimelineUs }
                val floor = maxOf(0L, prevEnd ?: 0L)
                val rejection = if (prevEnd != null && prevEnd > 0L) RUN_INTO_NEIGHBOUR else BEFORE_ORIGIN
                lowers += Bound(clip.sourceOutUs - clip.maxSourceSpanFor(t1 - floor), TrimLimit.NEIGHBOR, rejection)
            }
        }

        TrimEdge.END -> {
            lowers += Bound(clip.sourceInUs + minSpan, TrimLimit.MIN_DURATION)
            if (media != null) uppers += Bound(media.durationUs, TrimLimit.SOURCE)
            if (track.isMain) {
                if (includeCap) {
                    val room = capLimit - (track.clips.sumOf { it.durationUs } - clip.durationUs)
                    uppers += Bound(clip.sourceInUs + clip.maxSourceSpanFor(room), TrimLimit.DURATION_CAP)
                }
            } else {
                val nextStart = others.filter { it.startInTimelineUs >= t1 }.minOfOrNull { it.startInTimelineUs }
                if (nextStart != null) {
                    uppers += Bound(clip.sourceInUs + clip.maxSourceSpanFor(nextStart - t0), TrimLimit.NEIGHBOR, RUN_INTO_NEIGHBOUR)
                }
                if (includeCap) {
                    uppers += Bound(clip.sourceInUs + clip.maxSourceSpanFor(capLimit - t0), TrimLimit.DURATION_CAP)
                }
            }
        }
    }

    val current = if (edge == TrimEdge.START) clip.sourceInUs else clip.sourceOutUs
    val lower = lowers.tightestLower().let { if (it.valueUs > current) it.copy(valueUs = current) else it }
    val upper = uppers.tightestUpper().let { if (it.valueUs < current) it.copy(valueUs = current) else it }
    return TrimWindow(lower, upper)
}

/** The rejection TrimClip reports when [sourceUs] lies beyond [bound]. */
internal fun trimRejection(bound: Bound, clip: Clip, sourceUs: Long): Rejection {
    bound.rejection?.let { return it }
    return when (bound.limit) {
        TrimLimit.SOURCE -> Rejection.OutOfSourceRange(
            if (sourceUs < 0L) {
                "The source starts at 0:00."
            } else {
                "The source is only ${Timecode.clockWithTenths(clip.media?.durationUs ?: 0L)} long."
            },
        )

        TrimLimit.MIN_DURATION -> Rejection.MinDuration(StudioLimits.MIN_CLIP_DURATION_US)
        TrimLimit.NEIGHBOR -> RUN_INTO_NEIGHBOUR
        TrimLimit.DURATION_CAP, TrimLimit.NONE -> Rejection.InvalidArgument("That trim isn't possible.")
    }
}
