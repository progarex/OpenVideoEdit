package org.libreframe.app.studio.media.engine

import kotlin.math.floor
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.model.isAudible

/*
 * Pure planning layer: Project -> lanes of clip/gap items with exact timeline windows. It has no Media3 types so it can
 * be unit-tested on the JVM; CompositionBuilder turns a plan into a Media3 Composition and both engines share it (P9).
 */

internal enum class RenderPurpose { PREVIEW, EXPORT }

internal data class Canvas(val width: Int, val height: Int) {
    companion object {
        fun forProject(project: Project, shortSide: Int): Canvas {
            val (w, h) = project.aspectRatio.sizeForShortSide(shortSide)
            return Canvas(w.coerceAtLeast(2), h.coerceAtLeast(2))
        }
    }
}

internal sealed interface LaneItem {
    val startUs: Long
    val durationUs: Long
    val endUs: Long get() = startUs + durationUs
}

internal data class GapItem(override val startUs: Long, override val durationUs: Long) : LaneItem

/**
 * One clip placed on a lane. [startUs]/[durationUs] are what Media3 will actually produce (the duration is floored the
 * way EditedMediaItem computes it for a constant speed), so the gaps derived from them keep every lane in step.
 */
internal data class ClipItem(
    val clip: Clip,
    override val startUs: Long,
    override val durationUs: Long,
    val keepAudio: Boolean,
    val keepVideo: Boolean,
    val trackGain: Float,
) : LaneItem

internal enum class LaneRole { BASE, OVERLAY }

/** A lane that draws pictures. In a plan the lanes are ordered top-most first; the last one is the [LaneRole.BASE]. */
internal data class VideoLane(
    val trackId: String,
    val zIndex: Int,
    val role: LaneRole,
    val items: List<LaneItem>,
    val transitionBase: Boolean = false,
) {
    val hasAudio: Boolean get() = items.any { it is ClipItem && it.keepAudio }

    /** The clip whose half-open window [startUs, endUs) contains [timeUs], or null over a gap. */
    fun clipAt(timeUs: Long): ClipItem? {
        var lo = 0
        var hi = items.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val item = items[mid]
            when {
                timeUs < item.startUs -> hi = mid - 1
                timeUs >= item.endUs -> lo = mid + 1
                else -> return item as? ClipItem
            }
        }
        return null
    }
}

/** Audio that has no picture on this lane (audio tracks, hidden tracks, overlay lanes the preview cannot draw). */
internal data class AudioLane(val trackId: String, val items: List<LaneItem>)

internal data class TextEntry(val clip: Clip, val trackId: String, val zIndex: Int)

/** A sticker or picture drawn as a composition-level overlay (below every title, above every video layer). */
internal data class GraphicEntry(val clip: Clip, val trackId: String, val zIndex: Int)

internal enum class IssueKind { MISSING_MEDIA, NO_VIDEO_STREAM, INVALID_TIMING, OVERLAPPING_CLIP, UNSUPPORTED_BLEND, INVALID_TRANSITION, INVALID_EFFECT }

internal data class PlanIssue(val kind: IssueKind, val clipId: String, val label: String, val detail: String = "")

internal enum class PlanNotice { OVERLAYS_EXPORT_ONLY, BLEND_NOT_PREVIEWED }

internal data class LayerPlan(
    val canvas: Canvas,
    val purpose: RenderPurpose,
    val durationUs: Long,
    val videoLanes: List<VideoLane>,
    val audioLanes: List<AudioLane>,
    val textEntries: List<TextEntry>,
    val issues: List<PlanIssue>,
    val notices: Set<PlanNotice>,
    val graphicEntries: List<GraphicEntry> = emptyList(),
    val transitionWindows: List<TransitionWindow> = emptyList(),
) {
    val isEmpty: Boolean get() = durationUs <= 0L

    /** Export applies each layer's placement in the compositor; a single layer (and the preview) uses GL matrices. */
    val placementViaCompositor: Boolean get() = videoLanes.size > 1 && (purpose == RenderPurpose.EXPORT || transitionWindows.isNotEmpty())
}

internal object LayerPlanner {
    /** Clips closer than this to the previous clip's end are butt-joined instead of getting a (sub-frame) gap. */
    const val SNAP_TOLERANCE_US = 1_000L

    private const val BASE_GAP_TRACK_ID = "studio-base-gap"

    private class Drawn(val track: Track, val items: List<LaneItem>)

    fun plan(project: Project, canvas: Canvas, purpose: RenderPurpose): LayerPlan {
        val issues = ArrayList<PlanIssue>()
        val notices = LinkedHashSet<PlanNotice>()
        for (track in project.tracks) {
            for (clip in track.clips) {
                clip.effects.videoEffect.validationError()?.let {
                    issues += PlanIssue(IssueKind.INVALID_EFFECT, clip.id, clip.label, it)
                }
            }
        }
        val transitionError = TransitionRules.validate(project)
        if (transitionError != null) {
            issues += PlanIssue(IssueKind.INVALID_TRANSITION, "", "", transitionError)
        }
        val windows = if (transitionError == null) TransitionPlanner.windows(project) else emptyList()

        // Top-most first, the main track last.
        val videoTracks = project.tracks
            .filter { it.type == TrackType.VIDEO || it.type == TrackType.OVERLAY_VIDEO }
            .sortedWith(compareBy<Track> { it.isMain }.thenByDescending { it.zIndex })

        val drawable = ArrayList<Drawn>()
        val audioOnlySources = ArrayList<Track>()
        for (track in videoTracks) {
            if (track.hidden) {
                audioOnlySources += track
                continue
            }
            val arranged = arrange(videoCandidates(track, project, issues), issues)
            if (arranged.any { it is ClipItem }) drawable += Drawn(track, arranged)
        }
        if (windows.isNotEmpty() && drawable.none { it.track.isMain }) {
            issues += PlanIssue(IssueKind.INVALID_TRANSITION, "", "", "Transitions need a visible main video track.")
        }

        val chosen: List<Drawn> = when (purpose) {
            RenderPurpose.EXPORT -> drawable
            // Rung 2 of the spike: the preview draws one video lane (see StudioPreviewEngine).
            RenderPurpose.PREVIEW -> if (windows.isNotEmpty()) drawable
                else listOfNotNull(drawable.firstOrNull { it.track.isMain } ?: drawable.lastOrNull())
        }
        for (drawn in drawable) {
            if (chosen.none { it === drawn }) {
                audioOnlySources += drawn.track
                notices += PlanNotice.OVERLAYS_EXPORT_ONLY
            }
        }

        val audioLanes = ArrayList<AudioLane>()
        for (track in audioOnlySources + project.audioTracks) {
            val arranged = arrange(audioCandidates(track, project, issues), issues)
            if (arranged.any { it is ClipItem }) audioLanes += AudioLane(track.id, arranged)
        }

        val textEntries = project.tracks
            .filter { it.type == TrackType.TEXT && !it.hidden }
            .flatMap { track ->
                track.clips
                    .filter { it.isText && it.durationUs > 0L && it.startInTimelineUs >= 0L }
                    .map { TextEntry(it, track.id, track.zIndex) }
            }
            .sortedWith(compareBy<TextEntry> { it.zIndex }.thenBy { it.clip.startInTimelineUs })

        val graphicEntries = project.tracks
            .filter { it.type == TrackType.GRAPHIC && !it.hidden }
            .flatMap { track ->
                track.clips
                    .filter { it.isGraphic && it.graphic?.isValid == true && it.durationUs > 0L && it.startInTimelineUs >= 0L }
                    .map { GraphicEntry(it, track.id, track.zIndex) }
            }
            .sortedWith(compareBy<GraphicEntry> { it.zIndex }.thenBy { it.clip.startInTimelineUs })

        val durationUs = maxOf(
            chosen.maxOfOrNull { it.items.last().endUs } ?: 0L,
            audioLanes.maxOfOrNull { it.items.last().endUs } ?: 0L,
            maxOf(
                textEntries.maxOfOrNull { it.clip.endInTimelineUs } ?: 0L,
                graphicEntries.maxOfOrNull { it.clip.endInTimelineUs } ?: 0L,
            ),
        )

        val originalVideoLanes: List<VideoLane> = when {
            durationUs <= 0L -> emptyList()
            // Text-, sticker- or audio-only projects still need a picture: a black base lane.
            chosen.isEmpty() -> listOf(VideoLane(BASE_GAP_TRACK_ID, 0, LaneRole.BASE, listOf(GapItem(0L, durationUs))))
            else -> chosen.mapIndexed { index, drawn ->
                VideoLane(
                    trackId = drawn.track.id,
                    zIndex = drawn.track.zIndex,
                    role = if (index == chosen.lastIndex) LaneRole.BASE else LaneRole.OVERLAY,
                    items = padTo(drawn.items, durationUs),
                )
            }
        }
        val mainId = project.tracks.firstOrNull { it.isMain }?.id
        val videoLanes = originalVideoLanes.flatMap { lane ->
            if (windows.isNotEmpty() && lane.trackId == mainId) {
                if (lane.hasAudio) {
                    val originalAudio = arrange(lane.items.filterIsInstance<ClipItem>()
                        .filter { it.keepAudio }.map { it.copy(keepVideo = false) }, issues)
                    audioLanes += AudioLane("${lane.trackId}:original-audio", padTo(originalAudio, durationUs))
                }
                TransitionPlanner.lanes(lane, windows, durationUs)
            } else listOf(lane)
        }

        for (lane in videoLanes) {
            for (item in lane.items) {
                if (item is ClipItem && item.clip.blendMode != BlendMode.NORMAL) {
                    if (purpose == RenderPurpose.EXPORT || windows.isNotEmpty()) {
                        issues += PlanIssue(IssueKind.UNSUPPORTED_BLEND, item.clip.id, item.clip.label, item.clip.blendMode.label)
                    } else {
                        notices += PlanNotice.BLEND_NOT_PREVIEWED
                    }
                }
            }
        }

        return LayerPlan(canvas, purpose, durationUs, videoLanes, audioLanes, textEntries, issues, notices, graphicEntries, windows)
    }

    /** Duration Media3 gives an item clipped to [sourceInUs, sourceOutUs] at a constant [Clip.speed]. */
    fun itemDurationUs(clip: Clip): Long {
        val source = clip.sourceOutUs - clip.sourceInUs
        val speed = clip.speed
        if (source <= 0L || speed.isNaN() || speed <= 0f) return 0L
        return if (speed == 1f) source else floor(source / speed.toDouble()).toLong()
    }

    private fun trackGain(track: Track): Float = track.volume.takeIf { it.isFinite() && it > 0f } ?: 0f

    private fun videoCandidates(track: Track, project: Project, issues: MutableList<PlanIssue>): List<ClipItem> {
        val gain = trackGain(track)
        val audible = project.isAudible(track) && gain > 0f
        val out = ArrayList<ClipItem>()
        for (clip in track.clips) {
            val media = clip.media
            val duration = itemDurationUs(clip)
            when {
                clip.isText || media == null -> issues += PlanIssue(IssueKind.MISSING_MEDIA, clip.id, clip.label)
                !media.hasVideo -> issues += PlanIssue(IssueKind.NO_VIDEO_STREAM, clip.id, clip.label)
                duration <= 0L || clip.startInTimelineUs < 0L -> issues += PlanIssue(IssueKind.INVALID_TIMING, clip.id, clip.label)
                else -> out += ClipItem(
                    clip = clip,
                    startUs = clip.startInTimelineUs,
                    durationUs = duration,
                    keepAudio = audible && !clip.muted && media.hasAudio,
                    keepVideo = true,
                    trackGain = gain,
                )
            }
        }
        return out
    }

    private fun audioCandidates(track: Track, project: Project, issues: MutableList<PlanIssue>): List<ClipItem> {
        val gain = trackGain(track)
        if (!project.isAudible(track) || gain <= 0f) return emptyList()
        val reportProblems = track.type == TrackType.AUDIO
        val out = ArrayList<ClipItem>()
        for (clip in track.clips) {
            val media = clip.media
            if (clip.isText || media == null) {
                if (reportProblems) issues += PlanIssue(IssueKind.MISSING_MEDIA, clip.id, clip.label)
                continue
            }
            if (clip.muted || !media.hasAudio) continue
            val duration = itemDurationUs(clip)
            if (duration <= 0L || clip.startInTimelineUs < 0L) {
                if (reportProblems) issues += PlanIssue(IssueKind.INVALID_TIMING, clip.id, clip.label)
                continue
            }
            out += ClipItem(clip, clip.startInTimelineUs, duration, keepAudio = true, keepVideo = false, trackGain = gain)
        }
        return out
    }

    /** Orders [candidates] by start and inserts the gaps between them; clips that overlap are dropped with an issue. */
    private fun arrange(candidates: List<ClipItem>, issues: MutableList<PlanIssue>): List<LaneItem> {
        val out = ArrayList<LaneItem>()
        var cursor = 0L
        for (candidate in candidates.sortedBy { it.startUs }) {
            val gap = candidate.startUs - cursor
            when {
                gap > SNAP_TOLERANCE_US -> {
                    out += GapItem(cursor, gap)
                    out += candidate
                    cursor = candidate.endUs
                }
                gap >= -SNAP_TOLERANCE_US -> {
                    val joined = candidate.copy(startUs = cursor)
                    out += joined
                    cursor = joined.endUs
                }
                else -> issues += PlanIssue(IssueKind.OVERLAPPING_CLIP, candidate.clip.id, candidate.clip.label)
            }
        }
        return out
    }

    private fun padTo(items: List<LaneItem>, durationUs: Long): List<LaneItem> {
        val end = items.last().endUs
        val remaining = durationUs - end
        return if (remaining >= SNAP_TOLERANCE_US) items + GapItem(end, remaining) else items
    }
}
