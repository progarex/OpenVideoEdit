package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform

/*
 * FROZEN PUBLIC SURFACE of the command set. Constructor signatures must not change without coordinator approval:
 * the presentation layer and the UI build these commands directly.
 * Bodies below are stubs owned by E-Domain; behavioural rules are in the engineering brief (studio-brief.md).
 */

enum class TrimEdge { START, END }

// ---- tracks --------------------------------------------------------------------------------------------------

/** Adds an empty track of [type] above the existing ones of the same band. Fails with LayerLimit when full. */
class AddTrack(val trackId: String, val type: TrackType, val name: String? = null) : EditCommand {
    override val label: String get() = "Add track"

    override fun apply(project: Project): EditOutcome {
        if (type == TrackType.VIDEO) return rejected(Rejection.LayerLimit(TrackType.VIDEO, 1))
        if (project.track(trackId) != null) return invalid("A track with that id already exists.")
        val sameType = project.tracks.filter { it.type == type }
        val limit = layerLimitFor(type)
        if (sameType.size >= limit) return rejected(Rejection.LayerLimit(type, limit))

        var tracks = project.tracks
        val zIndex = when (type) {
            TrackType.OVERLAY_VIDEO -> {
                val top = sameType.maxOfOrNull { it.zIndex } ?: 0
                if (top + 1 < StudioLimits.GRAPHIC_Z_BASE) {
                    top + 1
                } else {
                    // Defensive: renumber so overlay layers can never climb into the sticker or text band.
                    val renumbered = sameType.sortedBy { it.zIndex }.mapIndexed { i, t -> t.id to i + 1 }.toMap()
                    tracks = tracks.map { t -> renumbered[t.id]?.let { z -> t.copy(zIndex = z) } ?: t }
                    renumbered.size + 1
                }
            }

            TrackType.GRAPHIC -> (sameType.maxOfOrNull { it.zIndex } ?: (StudioLimits.GRAPHIC_Z_BASE - 1)) + 1
            TrackType.TEXT -> (sameType.maxOfOrNull { it.zIndex } ?: (StudioLimits.TEXT_Z_BASE - 1)) + 1
            else -> (sameType.maxOfOrNull { it.zIndex } ?: -1) + 1
        }
        val given = name?.trim().orEmpty().safeTake(MAX_TRACK_NAME_CHARS).trimEnd()
        val track = Track(
            id = trackId,
            type = type,
            zIndex = zIndex,
            name = given.ifBlank { defaultTrackName(type, project.tracks) },
        )
        return applied(project.copy(tracks = tracks + track))
    }

    private companion object {
        const val MAX_TRACK_NAME_CHARS = 40
    }
}

/** The main track cannot be deleted (MainTrackProtected). Locked tracks cannot be deleted. */
class DeleteTrack(val trackId: String) : EditCommand {
    override val label: String get() = "Delete track"

    override fun apply(project: Project): EditOutcome {
        val track = project.track(trackId) ?: return rejected(Rejection.TrackNotFound(trackId))
        if (track.isMain) return rejected(Rejection.MainTrackProtected)
        if (track.locked) return rejected(Rejection.TrackLocked(track.displayName))
        return applied(project.copy(tracks = project.tracks.filterNot { it.id == trackId }))
    }
}

/** Swaps zIndex with the neighbouring track of the same band (overlay/text/audio). No-op at the ends. */
class ReorderTrack(val trackId: String, val moveUp: Boolean) : EditCommand {
    override val label: String get() = "Reorder track"

    /** "Up" is the visual lane direction: text/overlay lanes run by descending zIndex, audio lanes by ascending zIndex. */
    override fun apply(project: Project): EditOutcome {
        val track = project.track(trackId) ?: return rejected(Rejection.TrackNotFound(trackId))
        if (track.isMain) return applied(project)
        if (track.locked) return rejected(Rejection.TrackLocked(track.displayName))
        val band = project.tracks.filter { it.type == track.type }.sortedBy { it.zIndex }
        val index = band.indexOfFirst { it.id == trackId }
        val towardsHigherZ = if (track.type == TrackType.AUDIO) !moveUp else moveUp
        val neighbour = band.getOrNull(if (towardsHigherZ) index + 1 else index - 1) ?: return applied(project)
        return applied(
            project.copy(
                tracks = project.tracks.map {
                    when (it.id) {
                        track.id -> it.copy(zIndex = neighbour.zIndex)
                        neighbour.id -> it.copy(zIndex = track.zIndex)
                        else -> it
                    }
                },
            ),
        )
    }
}

/** Only non-null flags change. Works on locked tracks (so they can be unlocked). */
class SetTrackFlags(
    val trackId: String,
    val muted: Boolean? = null,
    val hidden: Boolean? = null,
    val locked: Boolean? = null,
    val solo: Boolean? = null,
) : EditCommand {
    override val label: String get() = "Change track"

    override fun apply(project: Project): EditOutcome {
        val track = project.track(trackId) ?: return rejected(Rejection.TrackNotFound(trackId))
        return applied(
            project.replaceTrack(
                track.copy(
                    muted = muted ?: track.muted,
                    hidden = hidden ?: track.hidden,
                    locked = locked ?: track.locked,
                    solo = solo ?: track.solo,
                ),
            ),
        )
    }
}

class SetTrackVolume(val trackId: String, val volume: Float, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Track volume"

    override fun apply(project: Project): EditOutcome = project.editTrack(trackId) { track ->
        when {
            track.type != TrackType.AUDIO -> invalid("Only audio tracks have their own volume.")
            !volume.isFinite() -> invalid("Volume must be a number.")
            else -> applied(project.replaceTrack(track.copy(volume = volume.coerceIn(0f, StudioLimits.MAX_VOLUME))))
        }
    }
}

// ---- clips ---------------------------------------------------------------------------------------------------

/**
 * Main track: inserts at [index] (default: end) and re-packs gaplessly. Other tracks: places the clip at its own
 * startInTimelineUs; overlapping an existing clip is rejected (Overlap).
 */
class AddClip(val trackId: String, val clip: Clip, val index: Int? = null) : EditCommand {
    override val label: String get() = "Add clip"

    override fun apply(project: Project): EditOutcome = project.editTrack(trackId) { track ->
        val media = clip.media
        if (project.clip(clip.id) != null) return@editTrack invalid("A clip with that id already exists.")
        when (track.type) {
            TrackType.TEXT -> if (clip.text == null || media != null || clip.graphic != null) {
                return@editTrack rejected(Rejection.TrackTypeMismatch("Only titles can go on a text track."))
            }

            TrackType.GRAPHIC -> {
                val graphic = clip.graphic
                if (graphic == null || media != null || clip.text != null) {
                    return@editTrack rejected(Rejection.TrackTypeMismatch("Only stickers and pictures can go on a sticker track."))
                }
                if (!graphic.isValid) return@editTrack invalid("That sticker or picture is missing its image.")
            }

            else -> {
                if (clip.text != null || clip.graphic != null || media == null) {
                    return@editTrack rejected(
                        Rejection.TrackTypeMismatch("Titles, stickers and pictures go on their own tracks."),
                    )
                }
                if (track.type == TrackType.AUDIO && !media.hasAudio) {
                    return@editTrack rejected(Rejection.TrackTypeMismatch("This file has no sound."))
                }
                if (track.type != TrackType.AUDIO && !media.hasVideo) {
                    return@editTrack rejected(Rejection.TrackTypeMismatch("This file has no picture."))
                }
            }
        }
        if (!clip.speed.isFinite() || clip.speed < StudioLimits.MIN_SPEED || clip.speed > StudioLimits.MAX_SPEED) {
            return@editTrack invalid("Speed must be between 0.25x and 4x.")
        }
        if (media != null &&
            (clip.sourceInUs < 0L || clip.sourceOutUs <= clip.sourceInUs || clip.sourceOutUs > media.durationUs)
        ) {
            return@editTrack rejected(
                Rejection.OutOfSourceRange("The source is only ${Timecode.clockWithTenths(media.durationUs)} long."),
            )
        }

        val placed = (if (media == null) clip.normalizedVirtual() else clip).withFitFades()
        if (placed.durationUs <= 0L) return@editTrack invalid("That clip has no length.")

        if (track.isMain) {
            val list = track.ordered.toMutableList()
            list.add((index ?: list.size).coerceIn(0, list.size), placed)
            applied(project.replaceTrack(track.withClips(list)))
        } else {
            if (placed.startInTimelineUs < 0L) return@editTrack invalid("A clip can't start before 0:00.")
            track.overlapWith(placed.startInTimelineUs, placed.endInTimelineUs)?.let {
                return@editTrack rejected(overlapRejection(it))
            }
            applied(project.replaceTrack(track.withClips(track.clips + placed)))
        }
    }
}

/** Main track ripples (stays gapless); other tracks keep a gap. */
class DeleteClip(val clipId: String) : EditCommand {
    override val label: String get() = "Delete clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        applied(project.replaceTrack(track.withClips(track.baseClips.filter { it.id != clip.id })))
    }
}

/**
 * Splits at timeline position [atUs] into two independent clips. The first keeps [clipId]; the second gets [newClipId].
 * Both keep every transform/effect/text/volume setting. Fades: fade-in stays on the first half, fade-out on the second.
 * Works on any track type. Rejects SplitOutsideClip when either half would be shorter than MIN_CLIP_DURATION_US.
 */
class SplitClip(val clipId: String, val atUs: Long, val newClipId: String) : EditCommand {
    override val label: String get() = "Split clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (project.clip(newClipId) != null) return@editClip invalid("A clip with that id already exists.")
        if (atUs <= clip.startInTimelineUs || atUs >= clip.endInTimelineUs) {
            return@editClip rejected(Rejection.SplitOutsideClip)
        }

        val total = clip.durationUs
        val cut = clip.timelineToSourceUs(atUs)
        val firstDuration = clip.copy(sourceOutUs = cut).durationUs
        var secondIn = cut
        var secondDuration = clip.copy(sourceInUs = secondIn).durationUs
        // Rounding must never make the two halves longer than the original, or a split at the 60:00 cap would be refused.
        var guard = 0
        while (firstDuration + secondDuration > total && guard++ < MAX_ROUNDING_STEPS) {
            secondIn += 1L
            secondDuration = clip.copy(sourceInUs = secondIn).durationUs
        }
        if (firstDuration < StudioLimits.MIN_CLIP_DURATION_US || secondDuration < StudioLimits.MIN_CLIP_DURATION_US) {
            return@editClip rejected(Rejection.SplitOutsideClip)
        }

        var first = clip.copy(sourceOutUs = cut, fadeOutUs = 0L)
        var second = clip.copy(
            id = newClipId,
            startInTimelineUs = clip.startInTimelineUs + firstDuration,
            sourceInUs = secondIn,
            fadeInUs = 0L,
        )
        if (clip.media == null) {
            first = first.normalizedVirtual()
            second = second.normalizedVirtual()
        }
        first = first.withFitFades()
        second = second.withFitFades()

        val list = track.baseClips.flatMap { if (it.id == clip.id) listOf(first, second) else listOf(it) }
        applied(project.replaceTrack(track.withClips(list)))
    }

    private companion object {
        const val MAX_ROUNDING_STEPS = 16
    }
}

/**
 * Moves one edge to [sourceUs] (a SOURCE-time position). Strict: never clamps, rejects instead
 * (OutOfSourceRange / MinDuration / Overlap / DurationCapExceeded via the editor).
 * Main track: START keeps the clip's start and ripples later clips; END ripples later clips.
 * Other tracks: START keeps the clip's END fixed (start moves); END keeps the start.
 * Text clips have a virtual source (0..duration), so END can extend them freely within neighbours/cap.
 */
class TrimClip(
    val clipId: String,
    val edge: TrimEdge,
    val sourceUs: Long,
    override val mergeKey: String? = null,
) : EditCommand {
    override val label: String get() = "Trim clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        val current = if (edge == TrimEdge.START) clip.sourceInUs else clip.sourceOutUs
        if (sourceUs == current) return@editClip applied(project)

        val window = trimWindow(project, track, clip, edge, includeCap = false)
        if (sourceUs < window.min.valueUs) return@editClip rejected(trimRejection(window.min, clip, sourceUs))
        if (sourceUs > window.max.valueUs) return@editClip rejected(trimRejection(window.max, clip, sourceUs))

        var trimmed = when (edge) {
            TrimEdge.START -> {
                val moved = clip.copy(sourceInUs = sourceUs)
                if (track.isMain) moved else moved.copy(startInTimelineUs = clip.endInTimelineUs - moved.durationUs)
            }

            TrimEdge.END -> clip.copy(sourceOutUs = sourceUs)
        }
        if (trimmed.media == null) trimmed = trimmed.normalizedVirtual()
        trimmed = trimmed.withFitFades()
        applied(project.replaceTrack(track.withClips(track.baseClips.map { if (it.id == clip.id) trimmed else it })))
    }
}

/** Moves a clip on a non-main track (possibly to another track of the same type). Main-track clips use [ReorderMainClip]. */
class MoveClip(
    val clipId: String,
    val toTrackId: String,
    val toStartUs: Long,
    override val mergeKey: String? = null,
) : EditCommand {
    override val label: String get() = "Move clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { source, clip ->
        if (source.isMain) return@editClip invalid("Clips on the main track are reordered, not moved.")
        val dest = project.track(toTrackId) ?: return@editClip rejected(Rejection.TrackNotFound(toTrackId))
        if (dest.locked) return@editClip rejected(Rejection.TrackLocked(dest.displayName))
        if (dest.type != source.type) {
            return@editClip rejected(Rejection.TrackTypeMismatch("It can only stay on ${typeNoun(source.type)}."))
        }
        if (toStartUs < 0L) return@editClip invalid("A clip can't start before 0:00.")
        if (dest.id == source.id && toStartUs == clip.startInTimelineUs) return@editClip applied(project)

        val moved = clip.copy(startInTimelineUs = toStartUs)
        dest.overlapWith(moved.startInTimelineUs, moved.endInTimelineUs, ignoreClipId = clip.id)?.let {
            return@editClip rejected(overlapRejection(it))
        }
        val tracks = project.tracks.map { t ->
            when (t.id) {
                source.id ->
                    if (dest.id == source.id) {
                        t.withClips(t.clips.map { if (it.id == clip.id) moved else it })
                    } else {
                        t.withClips(t.clips.filter { it.id != clip.id })
                    }

                dest.id -> t.withClips(t.clips + moved)
                else -> t
            }
        }
        applied(project.copy(tracks = tracks))
    }
}

/** Reorders a main-track clip to [toIndex] (index in the list AFTER removing it) and re-packs gaplessly. */
class ReorderMainClip(val clipId: String, val toIndex: Int) : EditCommand {
    override val label: String get() = "Reorder clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (!track.isMain) return@editClip invalid("Only clips on the main track can be reordered.")
        val list = track.ordered.toMutableList()
        val from = list.indexOfFirst { it.id == clip.id }
        list.removeAt(from)
        val to = toIndex.coerceIn(0, list.size)
        if (to == from) return@editClip applied(project)
        list.add(to, clip)
        applied(project.replaceTrack(track.withClips(list)))
    }
}

/** Copy right after the original (main: ripples; other tracks: needs free space, else Overlap). */
class DuplicateClip(val clipId: String, val newClipId: String) : EditCommand {
    override val label: String get() = "Duplicate clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (project.clip(newClipId) != null) return@editClip invalid("A clip with that id already exists.")
        val copy = clip.copy(id = newClipId, startInTimelineUs = clip.endInTimelineUs)
        if (track.isMain) {
            val list = track.ordered.toMutableList()
            list.add(list.indexOfFirst { it.id == clip.id } + 1, copy)
            applied(project.replaceTrack(track.withClips(list)))
        } else {
            track.overlapWith(copy.startInTimelineUs, copy.endInTimelineUs)?.let {
                return@editClip rejected(overlapRejection(it))
            }
            applied(project.replaceTrack(track.withClips(track.clips + copy)))
        }
    }
}

/**
 * Creates an audio clip on [audioTrackId] from the video clip's audio (same media, source range, speed, volume, start)
 * and mutes the original video clip. Requires media.hasAudio.
 */
class ExtractAudio(val clipId: String, val newClipId: String, val audioTrackId: String) : EditCommand {
    override val label: String get() = "Extract audio"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        val media = clip.media
        if (track.type == TrackType.AUDIO || media == null) return@editClip invalid("Only video clips have audio to extract.")
        if (!media.hasAudio) return@editClip invalid("This video has no audio to extract.")
        if (project.clip(newClipId) != null) return@editClip invalid("A clip with that id already exists.")
        val audioTrack = project.track(audioTrackId) ?: return@editClip rejected(Rejection.TrackNotFound(audioTrackId))
        if (audioTrack.type != TrackType.AUDIO) {
            return@editClip rejected(Rejection.TrackTypeMismatch("Audio can only go on an audio track."))
        }
        if (audioTrack.locked) return@editClip rejected(Rejection.TrackLocked(audioTrack.displayName))

        val extracted = clip.copy(
            id = newClipId,
            muted = false,
            transform = Transform(),
            effects = ClipEffects(),
            blendMode = BlendMode.NORMAL,
            label = clip.label.ifBlank { media.displayName },
        )
        audioTrack.overlapWith(extracted.startInTimelineUs, extracted.endInTimelineUs)?.let {
            return@editClip rejected(overlapRejection(it))
        }
        val silenced = clip.copy(muted = true)
        val tracks = project.tracks.map { t ->
            when (t.id) {
                track.id -> t.copy(clips = t.clips.map { if (it.id == clip.id) silenced else it })
                audioTrack.id -> t.withClips(t.clips + extracted)
                else -> t
            }
        }
        applied(project.copy(tracks = tracks))
    }
}

// ---- clip properties -----------------------------------------------------------------------------------------

class SetClipTransform(val clipId: String, val transform: Transform, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Transform"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (track.type == TrackType.AUDIO) return@editClip invalid("Audio clips have no picture to transform.")
        val crop = transform.crop
        val numbers = listOf(
            transform.x, transform.y, transform.scale, transform.rotationDegrees, transform.opacity,
            crop.left, crop.top, crop.right, crop.bottom,
        )
        if (!numbers.all { it.isFinite() }) return@editClip invalid("Transform values must be numbers.")
        val cleanCrop = CropRect(
            left = crop.left.coerceIn(0f, 1f),
            top = crop.top.coerceIn(0f, 1f),
            right = crop.right.coerceIn(0f, 1f),
            bottom = crop.bottom.coerceIn(0f, 1f),
        )
        if (cleanCrop.right <= cleanCrop.left || cleanCrop.bottom <= cleanCrop.top) {
            return@editClip invalid("The crop area can't be empty.")
        }
        val clean = transform.copy(
            scale = transform.scale.coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE),
            opacity = transform.opacity.coerceIn(0f, 1f),
            crop = cleanCrop,
        )
        applied(project.replaceClip(clip.copy(transform = clean)))
    }
}

class SetClipVolume(val clipId: String, val volume: Float, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Volume"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { _, clip ->
        if (!volume.isFinite()) {
            invalid("Volume must be a number.")
        } else {
            applied(project.replaceClip(clip.copy(volume = volume.coerceIn(0f, StudioLimits.MAX_VOLUME))))
        }
    }
}

/** Fades are clamped so fadeIn + fadeOut never exceeds the clip duration. */
class SetClipFades(
    val clipId: String,
    val fadeInUs: Long,
    val fadeOutUs: Long,
    override val mergeKey: String? = null,
) : EditCommand {
    override val label: String get() = "Fade"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { _, clip ->
        val inChanged = fadeInUs != clip.fadeInUs
        val outChanged = fadeOutUs != clip.fadeOutUs
        // The fade that was not touched keeps its length; when both (or neither) changed, fade-in has priority.
        val preferIn = !(inChanged && !outChanged)
        applied(project.replaceClip(clip.withFitFades(fadeIn = fadeInUs, fadeOut = fadeOutUs, preferIn = preferIn)))
    }
}

class SetClipMuted(val clipId: String, val muted: Boolean) : EditCommand {
    override val label: String get() = if (muted) "Mute clip" else "Unmute clip"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { _, clip ->
        applied(project.replaceClip(clip.copy(muted = muted)))
    }
}

/** speed in 0.25..4. Start stays; the end moves. Main track ripples; other tracks reject Overlap. */
class SetClipSpeed(val clipId: String, val speed: Float, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Speed"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (clip.media == null) {
            return@editClip invalid("Titles, stickers and pictures don't have a speed. Change their duration instead.")
        }
        if (!speed.isFinite() || speed < StudioLimits.MIN_SPEED || speed > StudioLimits.MAX_SPEED) {
            return@editClip invalid("Speed must be between 0.25x and 4x.")
        }
        if (speed == clip.speed) return@editClip applied(project)

        val resped = clip.copy(speed = speed)
        val newDuration = resped.durationUs
        if (newDuration < StudioLimits.MIN_CLIP_DURATION_US && newDuration < clip.durationUs) {
            return@editClip rejected(Rejection.MinDuration(StudioLimits.MIN_CLIP_DURATION_US))
        }
        val fitted = resped.withFitFades()
        if (!track.isMain) {
            track.overlapWith(fitted.startInTimelineUs, fitted.endInTimelineUs, ignoreClipId = clip.id)?.let {
                return@editClip rejected(overlapRejection(it))
            }
        }
        applied(project.replaceTrack(track.withClips(track.baseClips.map { if (it.id == clip.id) fitted else it })))
    }
}

class SetClipEffects(val clipId: String, val effects: ClipEffects, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Adjust"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        if (track.type == TrackType.AUDIO) return@editClip invalid("Audio clips have no picture to adjust.")
        effects.videoEffect.validationError()?.let { return@editClip invalid(it) }
        if (clip.isVirtual && effects.videoEffect.type != org.libreframe.app.studio.domain.model.VideoEffectType.NONE) {
            return@editClip invalid("Video effects need a video clip, not text or a picture.")
        }
        val a = effects.adjustments
        val numbers = listOf(
            a.brightness, a.contrast, a.saturation, a.temperature, a.tint, a.highlights, a.shadows, a.sharpness,
            a.vignette, effects.filter.intensity,
        )
        if (!numbers.all { it.isFinite() }) return@editClip invalid("Adjustment values must be numbers.")
        val clean = effects.copy(
            adjustments = a.coerced(),
            filter = effects.filter.copy(intensity = effects.filter.intensity.coerceIn(0f, 1f)),
        )
        applied(project.replaceClip(clip.copy(effects = clean)))
    }
}

class SetClipBlendMode(val clipId: String, val mode: BlendMode) : EditCommand {
    override val label: String get() = "Blend mode"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { track, clip ->
        when {
            track.type == TrackType.AUDIO -> invalid("Audio clips have no picture to blend.")
            // Screen/Multiply cannot be rendered by the compositor; refuse instead of silently approximating.
            mode != BlendMode.NORMAL -> invalid("${mode.label} blending isn't supported yet.")
            else -> applied(project.replaceClip(clip.copy(blendMode = mode)))
        }
    }
}

/** Only valid for text clips. Also refreshes the clip label from the text. */
class SetTextContent(val clipId: String, val text: TextContent, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Edit text"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { _, clip ->
        if (clip.text == null) return@editClip invalid("That clip isn't a title.")
        val validStyle = text.sizeFraction.isFinite() && text.sizeFraction > 0f &&
            text.strokeWidthFraction.isFinite() && text.strokeWidthFraction >= 0f &&
            text.animationDurationUs >= 0L
        if (!validStyle) return@editClip invalid("That text style isn't valid.")
        applied(project.replaceClip(clip.copy(text = text, label = textLabel(text.text))))
    }
}

/**
 * Only valid for sticker/picture clips. The image source (bundled id or imported URI) and its size are fixed when the
 * clip is added, so this changes the animation only; any other difference is refused.
 */
class SetGraphicContent(val clipId: String, val graphic: GraphicContent, override val mergeKey: String? = null) : EditCommand {
    override val label: String get() = "Edit sticker"

    override fun apply(project: Project): EditOutcome = project.editClip(clipId) { _, clip ->
        val current = clip.graphic ?: return@editClip invalid("That clip isn't a sticker or picture.")
        if (!graphic.isValid) return@editClip invalid("That sticker setting isn't valid.")
        val sameImage = graphic.copy(
            animationIn = current.animationIn,
            animationOut = current.animationOut,
            animationDurationUs = current.animationDurationUs,
        ) == current
        if (!sameImage) return@editClip invalid("A sticker's image can't be swapped. Add a new one instead.")
        applied(project.replaceClip(clip.copy(graphic = graphic)))
    }
}

// ---- project -------------------------------------------------------------------------------------------------

class SetAspectRatio(val aspectRatio: AspectRatio) : EditCommand {
    override val label: String get() = "Canvas"

    override fun apply(project: Project): EditOutcome = applied(project.copy(aspectRatio = aspectRatio))
}

class SetBackgroundColor(val colorArgb: Int) : EditCommand {
    override val label: String get() = "Background"

    override fun apply(project: Project): EditOutcome = applied(project.copy(backgroundColorArgb = colorArgb))
}

class RenameProject(val name: String) : EditCommand {
    override val label: String get() = "Rename project"

    override fun apply(project: Project): EditOutcome {
        val clean = name.trim().safeTake(MAX_NAME_CHARS).trimEnd()
        if (clean.isEmpty()) return invalid("The project needs a name.")
        return applied(project.copy(name = clean))
    }

    private companion object {
        const val MAX_NAME_CHARS = 80
    }
}

/** Runs [commands] in order as ONE atomic undo step; the first rejection aborts everything. */
class CompositeCommand(
    override val label: String,
    val commands: List<EditCommand>,
    override val mergeKey: String? = null,
) : EditCommand {
    override fun apply(project: Project): EditOutcome {
        var current = project
        for (command in commands) {
            when (val outcome = command.apply(current)) {
                is EditOutcome.Applied -> current = outcome.project
                is EditOutcome.Rejected -> return outcome
            }
        }
        return applied(current)
    }
}
