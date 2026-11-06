package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.ceil

/*
 * Shared building blocks for the command bodies, the planner and TrimBounds. Everything here is pure and internal:
 * the frozen public surface (Commands.kt, EditCommand.kt, TrimBounds.kt ...) is unchanged.
 */

internal fun applied(project: Project): EditOutcome = EditOutcome.Applied(project)

internal fun rejected(rejection: Rejection): EditOutcome = EditOutcome.Rejected(rejection)

internal fun invalid(detail: String): EditOutcome = EditOutcome.Rejected(Rejection.InvalidArgument(detail))

/** Name shown in messages; tracks created by old drafts may have a blank name. */
internal val Track.displayName: String
    get() = name.ifBlank {
        when (type) {
            TrackType.VIDEO -> "Main"
            TrackType.OVERLAY_VIDEO -> "Overlay"
            TrackType.TEXT -> "Text"
            TrackType.AUDIO -> "Audio"
            TrackType.GRAPHIC -> "Sticker"
        }
    }

internal fun defaultTrackName(type: TrackType, existing: List<Track>): String {
    val prefix = when (type) {
        TrackType.VIDEO -> "Main"
        TrackType.OVERLAY_VIDEO -> "Overlay"
        TrackType.TEXT -> "Text"
        TrackType.AUDIO -> "Audio"
        TrackType.GRAPHIC -> "Sticker"
    }
    val used = existing.filter { it.type == type }.map { it.name }.toSet()
    var n = 1
    while ("$prefix $n" in used) n++
    return "$prefix $n"
}

internal fun layerLimitFor(type: TrackType): Int = when (type) {
    TrackType.VIDEO -> 1
    TrackType.OVERLAY_VIDEO -> StudioLimits.MAX_OVERLAY_TRACKS
    TrackType.TEXT -> StudioLimits.MAX_TEXT_TRACKS
    TrackType.AUDIO -> StudioLimits.MAX_AUDIO_TRACKS
    TrackType.GRAPHIC -> StudioLimits.MAX_GRAPHIC_TRACKS
}

internal fun typeNoun(type: TrackType): String = when (type) {
    TrackType.VIDEO -> "the main track"
    TrackType.OVERLAY_VIDEO -> "overlay tracks"
    TrackType.TEXT -> "text tracks"
    TrackType.AUDIO -> "audio tracks"
    TrackType.GRAPHIC -> "sticker tracks"
}

// ---- track / clip lookup -------------------------------------------------------------------------------------

/** Runs [block] on an unlocked track, or returns the matching rejection. */
internal inline fun Project.editTrack(trackId: String, block: (Track) -> EditOutcome): EditOutcome {
    val track = track(trackId) ?: return rejected(Rejection.TrackNotFound(trackId))
    if (track.locked) return rejected(Rejection.TrackLocked(track.displayName))
    return block(track)
}

/** Runs [block] on a clip whose track is unlocked, or returns the matching rejection. */
internal inline fun Project.editClip(clipId: String, block: (Track, Clip) -> EditOutcome): EditOutcome {
    val track = trackOf(clipId) ?: return rejected(Rejection.ClipNotFound(clipId))
    if (track.locked) return rejected(Rejection.TrackLocked(track.displayName))
    return block(track, track.clips.first { it.id == clipId })
}

internal fun Project.replaceTrack(updated: Track): Project =
    copy(tracks = tracks.map { if (it.id == updated.id) updated else it })

/** Swaps in [updated] for the clip with the same id. Only for edits that do not change timing or track membership. */
internal fun Project.replaceClip(updated: Clip): Project = copy(
    tracks = tracks.map { track ->
        if (track.clips.any { it.id == updated.id }) {
            track.copy(clips = track.clips.map { if (it.id == updated.id) updated else it })
        } else {
            track
        }
    },
)

// ---- track invariants ------------------------------------------------------------------------------------------

/** Clips in timeline order (the main track is a sequence; free tracks are kept sorted too). */
internal val Track.ordered: List<Clip> get() = clips.sortedBy { it.startInTimelineUs }

/** Lays [clips] out back to back from 0 in list order (the main-track invariant: gapless, no overlaps). */
internal fun packMain(clips: List<Clip>): List<Clip> {
    var cursor = 0L
    return clips.map { clip ->
        val placed = if (clip.startInTimelineUs == cursor) clip else clip.copy(startInTimelineUs = cursor)
        cursor += placed.durationUs
        placed
    }
}

/** Installs [clips] on this track and restores its invariant: main packs in list order, other tracks sort by start. */
internal fun Track.withClips(newClips: List<Clip>): Track =
    copy(clips = if (isMain) packMain(newClips) else newClips.sortedBy { it.startInTimelineUs })

/** The clip list a list operation should start from: timeline order on the main track, stored order elsewhere. */
internal val Track.baseClips: List<Clip> get() = if (isMain) ordered else clips

internal fun Track.overlapWith(startUs: Long, endUs: Long, ignoreClipId: String? = null): Clip? =
    clips.firstOrNull { it.id != ignoreClipId && it.startInTimelineUs < endUs && startUs < it.endInTimelineUs }

internal fun overlapRejection(other: Clip): Rejection.Overlap =
    Rejection.Overlap(
        "It would overlap the clip at ${Timecode.clockWithTenths(other.startInTimelineUs)}" +
            "\u2013${Timecode.clockWithTenths(other.endInTimelineUs)}.",
    )

// ---- clip normalisation ----------------------------------------------------------------------------------------

/** Text has no media, so its source is a virtual 0..duration played at speed 1. */
internal fun Clip.normalizedVirtual(): Clip {
    val d = durationUs.coerceAtLeast(0L)
    return copy(sourceInUs = 0L, sourceOutUs = d, speed = 1f)
}

/**
 * Keeps fadeIn + fadeOut <= duration. When the two do not fit, [preferIn] decides which fade keeps its length and
 * which one gives way.
 */
internal fun Clip.withFitFades(
    fadeIn: Long = fadeInUs,
    fadeOut: Long = fadeOutUs,
    preferIn: Boolean = true,
): Clip {
    val d = durationUs.coerceAtLeast(0L)
    var i = fadeIn.coerceIn(0L, d)
    var o = fadeOut.coerceIn(0L, d)
    if (i + o > d) {
        if (preferIn) o = d - i else i = d - o
    }
    return if (i == fadeInUs && o == fadeOutUs) this else copy(fadeInUs = i, fadeOutUs = o)
}

/** Timeline duration of a source span of [sourceSpanUs] played with this clip's speed (same rounding as [Clip.durationUs]). */
internal fun Clip.durationForSourceUs(sourceSpanUs: Long): Long =
    copy(sourceInUs = 0L, sourceOutUs = sourceSpanUs.coerceAtLeast(0L)).durationUs

/** Largest source span whose timeline duration is <= [maxTimelineUs]; searched so rounding always matches [Clip.durationUs]. */
internal fun Clip.maxSourceSpanFor(maxTimelineUs: Long): Long {
    if (maxTimelineUs < 0L) return 0L
    var lo = 0L
    var hi = ceil((maxTimelineUs + 1L) * speed.toDouble()).toLong() + 2L
    var guard = 0
    while (durationForSourceUs(hi) <= maxTimelineUs && guard++ < 40) hi *= 2L
    while (hi - lo > 1L) {
        val mid = lo + (hi - lo) / 2L
        if (durationForSourceUs(mid) <= maxTimelineUs) lo = mid else hi = mid
    }
    return lo
}

/** Smallest source span whose timeline duration is >= [minTimelineUs]. */
internal fun Clip.minSourceSpanFor(minTimelineUs: Long): Long {
    if (minTimelineUs <= 0L) return 0L
    var lo = 0L
    var hi = ceil(minTimelineUs * speed.toDouble()).toLong() + 2L
    var guard = 0
    while (durationForSourceUs(hi) < minTimelineUs && guard++ < 40) hi *= 2L
    while (hi - lo > 1L) {
        val mid = lo + (hi - lo) / 2L
        if (durationForSourceUs(mid) >= minTimelineUs) hi = mid else lo = mid
    }
    return hi
}

// ---- text ------------------------------------------------------------------------------------------------------

internal fun String.safeTake(maxChars: Int): String {
    if (length <= maxChars) return this
    val cut = take(maxChars)
    return if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
}

private val WHITESPACE_RUN = Regex("\\s+")

/** Timeline chip caption for a title: the text with whitespace collapsed, shortened to ~24 characters. */
internal fun textLabel(text: String): String {
    val collapsed = text.trim().replace(WHITESPACE_RUN, " ")
    if (collapsed.isEmpty()) return "Text"
    if (collapsed.length <= TEXT_LABEL_MAX) return collapsed
    return collapsed.safeTake(TEXT_LABEL_MAX - 1).trimEnd() + "\u2026"
}

private const val TEXT_LABEL_MAX = 24

// ---- project cap -----------------------------------------------------------------------------------------------

/**
 * Longest the project may become through an edit, mirroring [TimelineEditor]: the 60:00 cap, or the current total
 * when a legacy draft is already longer (shrinking and keeping the total is always allowed).
 */
internal fun Project.capLimitUs(): Long = maxOf(StudioLimits.MAX_PROJECT_DURATION_US, totalDurationUs)
