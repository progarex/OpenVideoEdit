package org.libreframe.app.studio.domain.usecase

import org.libreframe.app.studio.domain.edit.AddClip
import org.libreframe.app.studio.domain.edit.AddTrack
import org.libreframe.app.studio.domain.edit.CompositeCommand
import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.ExtractAudio
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.SetAspectRatio
import org.libreframe.app.studio.domain.edit.capLimitUs
import org.libreframe.app.studio.domain.edit.displayName
import org.libreframe.app.studio.domain.edit.layerLimitFor
import org.libreframe.app.studio.domain.edit.ordered
import org.libreframe.app.studio.domain.edit.overlapWith
import org.libreframe.app.studio.domain.edit.textLabel
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.isAudible
import org.libreframe.app.studio.domain.port.IdGenerator
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProbeResult
import kotlin.coroutines.cancellation.CancellationException

data class SkippedImport(val uri: String, val reason: String)

/**
 * A proposed edit built from picker results. [command] is null when nothing can be added.
 * [rejection] is set when the project cap (or a layer limit) stopped some or all of the items.
 */
data class EditPlan(
    val command: EditCommand?,
    val addedClipIds: List<String> = emptyList(),
    val skipped: List<SkippedImport> = emptyList(),
    val rejection: Rejection? = null,
    /** Timeline position where the first added clip starts (the UI may seek there). */
    val firstStartUs: Long? = null,
)

/**
 * Turns picker results into ONE atomic [EditCommand] (so one undo step removes the whole import).
 * Never mutates the project itself; the ViewModel executes the plan through the TimelineEditor.
 */
class MediaPlanner(
    private val probe: MediaProbe,
    private val ids: IdGenerator,
) {
    /**
     * Probes [uris] in order and appends them to the main track (or inserts them at the main-track clip boundary at or
     * after [insertAtUs]). The import stops at the first video that would push the project past 60:00: that video and
     * every later one are skipped with a reason (they are not probed) and [EditPlan.rejection] explains the cap, while the
     * videos before it still import. The first clip in an EMPTY project also sets the canvas aspect ratio to the nearest
     * preset (SetAspectRatio). Image-only or unreadable files are skipped with a reason.
     */
    suspend fun appendVideos(project: Project, uris: List<String>, insertAtUs: Long? = null): EditPlan {
        if (uris.isEmpty()) return EditPlan(command = null)
        val main = project.tracks.firstOrNull { it.isMain }
            ?: return EditPlan(command = null, rejection = Rejection.TrackNotFound(Project.MAIN_TRACK_ID))
        if (main.locked) return EditPlan(command = null, rejection = Rejection.TrackLocked(main.displayName))

        // Where the main track places its clips once packed: boundaries[k] is the start of clip k, the last one the end.
        val boundaries = mutableListOf(0L)
        main.ordered.forEach { boundaries += boundaries.last() + it.durationUs }
        val insertIndex = if (insertAtUs == null) {
            boundaries.lastIndex
        } else {
            boundaries.indexOfFirst { it >= insertAtUs }.takeIf { it >= 0 } ?: boundaries.lastIndex
        }
        val firstStartUs = boundaries[insertIndex]
        val mainEndUs = boundaries.last()
        val otherEndUs = project.tracks.filter { !it.isMain }.maxOfOrNull { it.durationUs } ?: 0L
        val capUs = project.capLimitUs()
        val setsCanvas = project.isEmpty

        val commands = mutableListOf<EditCommand>()
        val addedIds = mutableListOf<String>()
        val skipped = mutableListOf<SkippedImport>()
        var rejection: Rejection? = null
        var addedUs = 0L

        for ((position, uri) in uris.withIndex()) {
            val info = when (val result = safeProbe(uri)) {
                is ProbeResult.Ok -> result.info
                is ProbeResult.Failed -> {
                    skipped += SkippedImport(uri, result.reason.ifBlank { UNREADABLE_REASON })
                    continue
                }
            }
            if (!info.hasVideo || info.durationUs <= 0L) {
                skipped += SkippedImport(uri, NOT_A_VIDEO_REASON)
                continue
            }
            val currentTotalUs = maxOf(otherEndUs, mainEndUs + addedUs)
            val newTotalUs = maxOf(otherEndUs, mainEndUs + addedUs + info.durationUs)
            if (newTotalUs > capUs) {
                rejection = Rejection.DurationCapExceeded(attemptedUs = newTotalUs, currentUs = currentTotalUs)
                uris.drop(position).forEach { skipped += SkippedImport(it, CAP_REASON) }
                break
            }
            if (setsCanvas && addedIds.isEmpty()) {
                commands += SetAspectRatio(AspectRatio.nearest(info.displayAspect))
            }
            val clipId = ids.newId()
            val clip = Clip(
                id = clipId,
                media = info,
                startInTimelineUs = firstStartUs + addedUs,
                sourceInUs = 0L,
                sourceOutUs = info.durationUs,
                label = info.displayName.ifBlank { "Video" },
            )
            commands += AddClip(main.id, clip, index = insertIndex + addedIds.size)
            addedIds += clipId
            addedUs += info.durationUs
        }

        if (addedIds.isEmpty()) return EditPlan(command = null, skipped = skipped, rejection = rejection)
        val label = if (addedIds.size == 1) "Add video" else "Add videos"
        return EditPlan(CompositeCommand(label, commands), addedIds, skipped, rejection, firstStartUs)
    }

    /**
     * Adds [uri] as a new OVERLAY_VIDEO layer (AddTrack + AddClip) starting at [playheadUs]; transform defaults to a
     * 40%-scale picture-in-picture at the lower-right. Clamped so it ends within the project cap.
     */
    suspend fun addOverlay(project: Project, uri: String, playheadUs: Long): EditPlan {
        if (project.tracks.count { it.type == TrackType.OVERLAY_VIDEO } >= StudioLimits.MAX_OVERLAY_TRACKS) {
            return EditPlan(
                command = null,
                rejection = Rejection.LayerLimit(TrackType.OVERLAY_VIDEO, StudioLimits.MAX_OVERLAY_TRACKS),
            )
        }
        val info = when (val result = safeProbe(uri)) {
            is ProbeResult.Ok -> result.info
            is ProbeResult.Failed -> return skippedPlan(uri, result.reason.ifBlank { UNREADABLE_REASON })
        }
        if (!info.hasVideo || info.durationUs <= 0L) return skippedPlan(uri, NOT_A_VIDEO_REASON)

        val fit = fitInCap(project, playheadUs, info.durationUs)
        if (fit.durationUs <= 0L) return EditPlan(command = null, rejection = fit.capRejection)

        val trackId = ids.newId()
        val clipId = ids.newId()
        val clip = Clip(
            id = clipId,
            media = info,
            startInTimelineUs = fit.startUs,
            sourceInUs = 0L,
            sourceOutUs = fit.durationUs,
            transform = pictureInPicture(project.aspectRatio, info),
            label = info.displayName.ifBlank { "Overlay" },
        )
        val command = CompositeCommand(
            "Add overlay",
            listOf(AddTrack(trackId, TrackType.OVERLAY_VIDEO), AddClip(trackId, clip)),
        )
        return EditPlan(command, listOf(clipId), rejection = fit.capRejection, firstStartUs = fit.startUs)
    }

    /** Adds an audio file as a new AUDIO track clip at [playheadUs] (creates the track when needed or when the lane is busy). */
    suspend fun addAudio(project: Project, uri: String, playheadUs: Long, label: String? = null): EditPlan {
        val info = when (val result = safeProbe(uri)) {
            is ProbeResult.Ok -> result.info
            is ProbeResult.Failed -> return skippedPlan(uri, result.reason.ifBlank { UNREADABLE_REASON })
        }
        if (!info.hasAudio || info.durationUs <= 0L) return skippedPlan(uri, NO_SOUND_REASON)

        val fit = fitInCap(project, playheadUs, info.durationUs)
        if (fit.durationUs <= 0L) return EditPlan(command = null, rejection = fit.capRejection)

        val lane = laneOrNew(project, TrackType.AUDIO, freeAudioLane(project, fit.startUs, fit.startUs + fit.durationUs))
            ?: return audioLayerLimit()
        val clipId = ids.newId()
        val clip = Clip(
            id = clipId,
            media = info,
            startInTimelineUs = fit.startUs,
            sourceInUs = 0L,
            sourceOutUs = fit.durationUs,
            label = label?.trim().orEmpty().ifBlank { info.displayName.ifBlank { "Audio" } },
        )
        val command = CompositeCommand("Add audio", lane.setup + AddClip(lane.trackId, clip))
        return EditPlan(command, listOf(clipId), rejection = fit.capRejection, firstStartUs = fit.startUs)
    }

    /** Adds a text clip ([org.libreframe.app.studio.domain.model.StudioLimits.DEFAULT_TEXT_DURATION_US] long) on a text track at [playheadUs]. */
    fun addText(project: Project, playheadUs: Long): EditPlan {
        val fit = fitInCap(project, playheadUs, StudioLimits.DEFAULT_TEXT_DURATION_US)
        if (fit.durationUs <= 0L) return EditPlan(command = null, rejection = fit.capRejection)

        val endUs = fit.startUs + fit.durationUs
        val free = project.tracks
            .filter { it.type == TrackType.TEXT }
            .sortedByDescending { it.zIndex }
            .firstOrNull { !it.locked && !it.hidden && it.overlapWith(fit.startUs, endUs) == null }
        val lane = laneOrNew(project, TrackType.TEXT, free)
            ?: return EditPlan(
                command = null,
                rejection = Rejection.LayerLimit(TrackType.TEXT, StudioLimits.MAX_TEXT_TRACKS),
            )
        val clipId = ids.newId()
        val text = TextContent()
        val clip = Clip(
            id = clipId,
            startInTimelineUs = fit.startUs,
            sourceInUs = 0L,
            sourceOutUs = fit.durationUs,
            text = text,
            label = textLabel(text.text),
        )
        val command = CompositeCommand("Add text", lane.setup + AddClip(lane.trackId, clip))
        return EditPlan(command, listOf(clipId), rejection = fit.capRejection, firstStartUs = fit.startUs)
    }

    /**
     * Adds a sticker or picture clip ([StudioLimits.DEFAULT_GRAPHIC_DURATION_US] long, clamped to the cap) on a sticker
     * track at [playheadUs], centred and contain-fitted at the default scale for its [GraphicContent.kind]. Uses the
     * top-most editable visible sticker lane that is free there, otherwise creates one (LayerLimit when all are busy).
     */
    fun addGraphic(project: Project, graphic: GraphicContent, playheadUs: Long, label: String? = null): EditPlan {
        if (!graphic.isValid) {
            return EditPlan(command = null, rejection = Rejection.InvalidArgument("That sticker or picture can't be used."))
        }
        val fit = fitInCap(project, playheadUs, StudioLimits.DEFAULT_GRAPHIC_DURATION_US)
        if (fit.durationUs <= 0L) return EditPlan(command = null, rejection = fit.capRejection)

        val endUs = fit.startUs + fit.durationUs
        val free = project.tracks
            .filter { it.type == TrackType.GRAPHIC }
            .sortedByDescending { it.zIndex }
            .firstOrNull { !it.locked && !it.hidden && it.overlapWith(fit.startUs, endUs) == null }
        val lane = laneOrNew(project, TrackType.GRAPHIC, free)
            ?: return EditPlan(
                command = null,
                rejection = Rejection.LayerLimit(TrackType.GRAPHIC, StudioLimits.MAX_GRAPHIC_TRACKS),
            )
        val scale = when (graphic.kind) {
            GraphicKind.STICKER -> StudioLimits.DEFAULT_STICKER_SCALE
            GraphicKind.PICTURE -> StudioLimits.DEFAULT_PICTURE_SCALE
        }
        val clipId = ids.newId()
        val clip = Clip(
            id = clipId,
            startInTimelineUs = fit.startUs,
            sourceInUs = 0L,
            sourceOutUs = fit.durationUs,
            transform = Transform(scale = scale),
            graphic = graphic,
            label = graphicLabel(graphic, label),
        )
        val title = if (graphic.kind == GraphicKind.PICTURE) "Add picture" else "Add sticker"
        val command = CompositeCommand(title, lane.setup + AddClip(lane.trackId, clip))
        return EditPlan(command, listOf(clipId), rejection = fit.capRejection, firstStartUs = fit.startUs)
    }

    private fun graphicLabel(graphic: GraphicContent, label: String?): String {
        val given = label?.trim().orEmpty().take(MAX_GRAPHIC_LABEL_CHARS).trimEnd()
        if (given.isNotEmpty()) return given
        graphic.stickerId?.let { id -> CortoStickers.byId(id)?.let { return it.label } }
        return graphic.kind.label
    }

    /** ExtractAudio into the first free audio lane (creating a track if needed) as one atomic command. */
    fun extractAudio(project: Project, clipId: String): EditPlan {
        val track = project.trackOf(clipId)
            ?: return EditPlan(command = null, rejection = Rejection.ClipNotFound(clipId))
        if (track.locked) return EditPlan(command = null, rejection = Rejection.TrackLocked(track.displayName))
        val clip = track.clip(clipId)
            ?: return EditPlan(command = null, rejection = Rejection.ClipNotFound(clipId))
        val media = clip.media
        if (track.type == TrackType.AUDIO || media == null) {
            return EditPlan(command = null, rejection = Rejection.InvalidArgument("Only video clips have audio to extract."))
        }
        if (!media.hasAudio) {
            return EditPlan(command = null, rejection = Rejection.InvalidArgument("This video has no audio to extract."))
        }

        val lane = laneOrNew(project, TrackType.AUDIO, freeAudioLane(project, clip.startInTimelineUs, clip.endInTimelineUs))
            ?: return audioLayerLimit()
        val newClipId = ids.newId()
        val command = CompositeCommand("Extract audio", lane.setup + ExtractAudio(clipId, newClipId, lane.trackId))
        return EditPlan(command, listOf(newClipId), firstStartUs = clip.startInTimelineUs)
    }

    private class Lane(val trackId: String, val setup: List<EditCommand>)

    /** [existing] when there is one, otherwise a fresh track (null when that kind of track is at its layer limit). */
    private fun laneOrNew(project: Project, type: TrackType, existing: Track?): Lane? {
        if (existing != null) return Lane(existing.id, emptyList())
        if (project.tracks.count { it.type == type } >= layerLimitFor(type)) return null
        val trackId = ids.newId()
        return Lane(trackId, listOf(AddTrack(trackId, type)))
    }

    /** First audio lane (in lane order) that can be heard, is editable and has room for [startUs, endUs). */
    private fun freeAudioLane(project: Project, startUs: Long, endUs: Long): Track? =
        project.audioTracks.firstOrNull { !it.locked && project.isAudible(it) && it.overlapWith(startUs, endUs) == null }

    private fun audioLayerLimit(): EditPlan = EditPlan(
        command = null,
        rejection = Rejection.LayerLimit(TrackType.AUDIO, StudioLimits.MAX_AUDIO_TRACKS),
    )

    private fun skippedPlan(uri: String, reason: String): EditPlan =
        EditPlan(command = null, skipped = listOf(SkippedImport(uri, reason)))

    /** Probes defensively: a misbehaving provider becomes an unreadable-file skip instead of failing the whole import. */
    private suspend fun safeProbe(uri: String): ProbeResult = try {
        probe.probe(uri)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        // The reason stays blank so the caller shows the plain-language message instead of a technical one.
        ProbeResult.Failed("")
    }

    /**
     * A clip placed at [playheadUs] for [wantedUs]. When the project cap leaves less room the clip is shortened and
     * [capRejection] (informational) explains why; [durationUs] is 0 when not even the minimum clip fits.
     */
    private class Fit(val startUs: Long, val durationUs: Long, val capRejection: Rejection.DurationCapExceeded?)

    private fun fitInCap(project: Project, playheadUs: Long, wantedUs: Long): Fit {
        val startUs = maxOf(0L, playheadUs)
        val roomUs = project.capLimitUs() - startUs
        // The clip starts at startUs, so the message counts the room from there, not from the end of the project.
        val capped = Rejection.DurationCapExceeded(attemptedUs = startUs + wantedUs, currentUs = startUs)
        return when {
            wantedUs <= roomUs -> Fit(startUs, wantedUs, null)
            roomUs >= StudioLimits.MIN_CLIP_DURATION_US -> Fit(startUs, roomUs, capped)
            else -> Fit(startUs, 0L, capped)
        }
    }

    /** 40 % picture-in-picture in the lower-right corner, keeping a small margin and the picture's own proportions. */
    private fun pictureInPicture(canvas: AspectRatio, info: MediaInfo): Transform {
        val media = info.displayAspect
        // Contain-fit footprint of the picture at scale 1, as fractions of the canvas width and height.
        val fitWidth = if (media >= canvas.ratio) 1f else media / canvas.ratio
        val fitHeight = if (media >= canvas.ratio) canvas.ratio / media else 1f
        return Transform(
            x = 0.5f - PIP_MARGIN - PIP_SCALE * fitWidth / 2f,
            y = 0.5f - PIP_MARGIN - PIP_SCALE * fitHeight / 2f,
            scale = PIP_SCALE,
        )
    }

    private companion object {
        const val PIP_SCALE = 0.4f
        const val PIP_MARGIN = 0.04f
        const val MAX_GRAPHIC_LABEL_CHARS = 60
        const val UNREADABLE_REASON = "Couldn't read this file."
        const val NOT_A_VIDEO_REASON = "It isn't a video, so it can't be added here."
        const val NO_SOUND_REASON = "It has no sound to add."
        val CAP_REASON = "Not added: a project can't be longer than ${Timecode.clock(StudioLimits.MAX_PROJECT_DURATION_US)}."
    }
}
