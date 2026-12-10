package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.FilterPresets
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.abs

/** One chip in the sub-action strip. A disabled chip stays visible and explains itself ([disabledReason]). */
data class SubActionState(
    val action: SubAction,
    val enabled: Boolean,
    val disabledReason: String? = null,
    /** True when the option is currently on (e.g. Mute while the clip is muted). */
    val checked: Boolean = false,
)

data class ToolState(
    val tool: PrimaryTool,
    val expanded: Boolean,
    val subActions: List<SubActionState>,
)

/**
 * Pure function behind the bottom bar: which chips exist for the expanded tool and whether each is enabled.
 * Owned by E-UI-Shell (rules in the engineering brief); UI tests assert it directly.
 * [playheadUs] is a parameter so the function stays pure; callers must not recompute it every frame.
 *
 * Every tool carries the state of ALL its sub-actions (not only the expanded one) because the ViewModel uses the same
 * result to guard `RunSubAction`. For clip-targeting actions the reason precedence is: nothing selected, locked
 * track, then the action-specific requirement.
 */
fun buildActionBar(state: EditorUiState, playheadUs: Long): List<ToolState> {
    val rules = ActionRules(state, playheadUs)
    return PrimaryTool.entries.map { tool ->
        ToolState(
            tool = tool,
            expanded = state.expandedTool == tool,
            subActions = SubAction.of(tool).map(rules::stateOf),
        )
    }
}

/** Human-readable reasons. Internal so tests assert the exact wording the user sees. */
internal object ActionReasons {
    const val SELECT_CLIP = "Select a clip first"
    const val TRACK_LOCKED = "Track is locked"
    const val PLAYHEAD_INSIDE_CLIP = "Move the playhead inside the clip"
    const val PLAYHEAD_INSIDE_A_CLIP = "Move the playhead inside a clip"
    const val TOO_CLOSE_TO_EDGE = "Playhead is too close to the clip edge"
    const val TRIM_TOO_SHORT = "That would leave the clip too short"
    const val NOT_TRIMMED = "This clip isn't trimmed"
    const val SELECT_VISUAL = "Select a video or overlay clip"
    const val SELECT_TEXT = "Select a text clip"
    const val SELECT_GRAPHIC = "Select a sticker or picture"
    const val SELECT_PLACED = "Select a video, overlay or sticker"
    const val SELECT_VIDEO = "Select a video clip"
    const val SELECT_AUDIO_CLIP = "Select a clip with audio"
    const val SELECT_TIMED_CLIP = "Select a video or audio clip"
    const val NO_AUDIO = "This clip has no audio"
    const val ALREADY_RECORDING = "Already recording"
    const val NOTHING_TO_RESET = "Nothing to reset"
    const val APPLY_FILTER_FIRST = "Apply a filter first"

    val CAP_REACHED: String = "Project is at the ${capLabel()} limit"
    val PLAYHEAD_AT_CAP: String = "Playhead is at the ${capLabel()} limit"

    fun overlayLayersBusy(max: Int) = "All $max overlay layers are busy here"
    fun audioTracksBusy(max: Int) = "All $max audio tracks are busy here"
    fun stickerLayersBusy(max: Int) = "All $max sticker layers are busy here"

    private fun capLabel() = Timecode.clock(StudioLimits.MAX_PROJECT_DURATION_US)
}

private class ActionRules(private val state: EditorUiState, private val playheadUs: Long) {
    private val project = state.project
    private val clip: Clip? = state.selectedClip
    private val track: Track? = clip?.let { project.trackOf(it.id) }
    private val minUs = StudioLimits.MIN_CLIP_DURATION_US

    fun stateOf(action: SubAction): SubActionState = when (action) {
        SubAction.MEDIA_APPEND, SubAction.MEDIA_INSERT -> addMedia(action)
        SubAction.SPLIT_AT_PLAYHEAD -> onClip(action) { c, _ -> splitState(action, c) }
        SubAction.SPLIT_ALL -> splitAll(action)
        SubAction.TRIM_START_TO_PLAYHEAD -> onClip(action) { c, _ -> trimState(action, c, keepsTail = true) }
        SubAction.TRIM_END_TO_PLAYHEAD -> onClip(action) { c, _ -> trimState(action, c, keepsTail = false) }
        SubAction.TRIM_RESET -> onClip(action) { c, _ -> if (c.isTrimmed()) on(action) else off(action, ActionReasons.NOT_TRIMMED) }
        SubAction.DUPLICATE, SubAction.DELETE -> onClip(action) { _, _ -> on(action) }
        SubAction.TRANSITION_EDIT -> onClip(action) { c, t ->
            when {
                !t.isMain -> off(action, "Select a clip on the main video track")
                transitionSeamFor(project, c.id) == null -> off(action, "Add a second video to create a transition")
                else -> on(action)
            }
        }

        SubAction.OVERLAY_ADD -> overlayAdd(action)
        SubAction.OVERLAY_OPACITY, SubAction.OVERLAY_BLEND, SubAction.OVERLAY_FIT, SubAction.OVERLAY_FILL ->
            onVisual(action) { _ -> on(action) }

        SubAction.TEXT_ADD -> on(action)
        SubAction.TEXT_EDIT, SubAction.TEXT_ANIMATION ->
            onClip(action) { c, _ -> if (c.isText) on(action) else off(action, ActionReasons.SELECT_TEXT) }

        SubAction.STICKER_LIBRARY, SubAction.STICKER_IMPORT, SubAction.STICKER_PICTURE -> graphicAdd(action)
        SubAction.STICKER_OPACITY, SubAction.STICKER_ANIMATION ->
            onClip(action) { c, _ -> if (c.isGraphic) on(action) else off(action, ActionReasons.SELECT_GRAPHIC) }

        SubAction.AUDIO_EXTRACT -> onClip(action) { c, t -> extractState(action, c, t) }
        SubAction.AUDIO_ADD_MUSIC -> addAudio(action)
        SubAction.AUDIO_RECORD -> recordState(action)
        SubAction.AUDIO_VOLUME, SubAction.AUDIO_FADE, SubAction.AUDIO_MUTE -> onClip(action) { c, t -> audioState(action, c, t) }

        SubAction.ADJUST_COLOR, SubAction.ADJUST_CROP -> onVisual(action) { _ -> on(action) }
        SubAction.ADJUST_ROTATE -> onPlaced(action) { _ -> on(action) }
        SubAction.ADJUST_FLIP_H -> onPlaced(action) { c -> on(action, checked = c.transform.flipHorizontal) }
        SubAction.ADJUST_FLIP_V -> onPlaced(action) { c -> on(action, checked = c.transform.flipVertical) }
        SubAction.ADJUST_CANVAS -> on(action)
        SubAction.ADJUST_RESET ->
            onVisual(action) { c -> if (c.hasAdjustOverrides()) on(action) else off(action, ActionReasons.NOTHING_TO_RESET) }

        SubAction.SPEED_HALF, SubAction.SPEED_NORMAL, SubAction.SPEED_DOUBLE, SubAction.SPEED_CUSTOM ->
            onClip(action) { c, _ ->
                if (c.isVirtual) off(action, ActionReasons.SELECT_TIMED_CLIP) else on(action, checked = speedChecked(action, c.speed))
            }

        SubAction.EFFECT_FILTERS -> onVisual(action) { _ -> on(action) }
        SubAction.EFFECT_INTENSITY, SubAction.EFFECT_REMOVE ->
            onVisual(action) { c -> if (c.hasFilter()) on(action) else off(action, ActionReasons.APPLY_FILTER_FIRST) }
    }

    private fun on(action: SubAction, checked: Boolean = false) = SubActionState(action, enabled = true, checked = checked)

    private fun off(action: SubAction, reason: String) = SubActionState(action, enabled = false, disabledReason = reason)

    private inline fun onClip(action: SubAction, block: (Clip, Track) -> SubActionState): SubActionState {
        val c = clip ?: return off(action, ActionReasons.SELECT_CLIP)
        val t = track ?: return off(action, ActionReasons.SELECT_CLIP)
        if (t.locked) return off(action, ActionReasons.TRACK_LOCKED)
        return block(c, t)
    }

    /** Video or overlay clip (never text, a sticker or audio). */
    private inline fun onVisual(action: SubAction, block: (Clip) -> SubActionState): SubActionState =
        onClip(action) { c, t -> if (t.isVideoLayer() && !c.isVirtual) block(c) else off(action, ActionReasons.SELECT_VISUAL) }

    /** Anything with a free placement that rotates and flips: a video or overlay clip, or a sticker/picture. */
    private inline fun onPlaced(action: SubAction, block: (Clip) -> SubActionState): SubActionState =
        onClip(action) { c, t ->
            if ((t.isVideoLayer() && !c.isVirtual) || c.isGraphic) block(c) else off(action, ActionReasons.SELECT_PLACED)
        }

    private fun graphicAdd(action: SubAction): SubActionState = when {
        playheadUs >= StudioLimits.MAX_PROJECT_DURATION_US -> off(action, ActionReasons.PLAYHEAD_AT_CAP)
        !hasFreeLane(TrackType.GRAPHIC, StudioLimits.MAX_GRAPHIC_TRACKS, playheadUs, playheadUs + 1, skipHidden = true) ->
            off(action, ActionReasons.stickerLayersBusy(StudioLimits.MAX_GRAPHIC_TRACKS))
        else -> on(action)
    }

    private fun addMedia(action: SubAction): SubActionState {
        val mainLocked = project.tracks.firstOrNull { it.type == TrackType.VIDEO }?.locked == true
        return when {
            mainLocked -> off(action, ActionReasons.TRACK_LOCKED)
            state.remainingUs <= 0L -> off(action, ActionReasons.CAP_REACHED)
            else -> on(action)
        }
    }

    private fun splitState(action: SubAction, c: Clip): SubActionState = when {
        !c.strictlyContains(playheadUs) -> off(action, ActionReasons.PLAYHEAD_INSIDE_CLIP)
        !c.canSplitAt(playheadUs) -> off(action, ActionReasons.TOO_CLOSE_TO_EDGE)
        else -> on(action)
    }

    private fun splitAll(action: SubAction): SubActionState {
        val splittable = project.tracks.filter { t -> t.clips.any { it.canSplitAt(playheadUs) } }
        return when {
            splittable.isEmpty() -> off(action, ActionReasons.PLAYHEAD_INSIDE_A_CLIP)
            splittable.all { it.locked } -> off(action, ActionReasons.TRACK_LOCKED)
            else -> on(action)
        }
    }

    /** [keepsTail]: "Start here" keeps the part after the playhead, "End here" keeps the part before it. */
    private fun trimState(action: SubAction, c: Clip, keepsTail: Boolean): SubActionState {
        if (!c.strictlyContains(playheadUs)) return off(action, ActionReasons.PLAYHEAD_INSIDE_CLIP)
        val keptUs = if (keepsTail) c.endInTimelineUs - playheadUs else playheadUs - c.startInTimelineUs
        return if (keptUs >= minUs) on(action) else off(action, ActionReasons.TRIM_TOO_SHORT)
    }

    private fun overlayAdd(action: SubAction): SubActionState = when {
        playheadUs >= StudioLimits.MAX_PROJECT_DURATION_US -> off(action, ActionReasons.PLAYHEAD_AT_CAP)
        !hasFreeLane(TrackType.OVERLAY_VIDEO, StudioLimits.MAX_OVERLAY_TRACKS, playheadUs, playheadUs + 1) ->
            off(action, ActionReasons.overlayLayersBusy(StudioLimits.MAX_OVERLAY_TRACKS))
        else -> on(action)
    }

    private fun extractState(action: SubAction, c: Clip, t: Track): SubActionState = when {
        !t.isVideoLayer() || c.isVirtual -> off(action, ActionReasons.SELECT_VIDEO)
        c.media?.hasAudio != true -> off(action, ActionReasons.NO_AUDIO)
        !hasFreeLane(TrackType.AUDIO, StudioLimits.MAX_AUDIO_TRACKS, c.startInTimelineUs, c.endInTimelineUs) ->
            off(action, ActionReasons.audioTracksBusy(StudioLimits.MAX_AUDIO_TRACKS))
        else -> on(action)
    }

    private fun addAudio(action: SubAction): SubActionState = when {
        playheadUs >= StudioLimits.MAX_PROJECT_DURATION_US -> off(action, ActionReasons.PLAYHEAD_AT_CAP)
        !hasFreeLane(TrackType.AUDIO, StudioLimits.MAX_AUDIO_TRACKS, playheadUs, playheadUs + 1) ->
            off(action, ActionReasons.audioTracksBusy(StudioLimits.MAX_AUDIO_TRACKS))
        else -> on(action)
    }

    private fun recordState(action: SubAction): SubActionState =
        if (state.recording != null) off(action, ActionReasons.ALREADY_RECORDING) else addAudio(action)

    private fun audioState(action: SubAction, c: Clip, t: Track): SubActionState = when {
        c.isVirtual -> off(action, ActionReasons.SELECT_AUDIO_CLIP)
        t.type != TrackType.AUDIO && c.media?.hasAudio != true -> off(action, ActionReasons.NO_AUDIO)
        else -> on(action, checked = action == SubAction.AUDIO_MUTE && c.muted)
    }

    /**
     * True while another lane of [type] can still be created or an existing unlocked one is free in [fromUs, toUs).
     * [skipHidden] mirrors planners that never place new clips on a hidden lane.
     */
    private fun hasFreeLane(type: TrackType, max: Int, fromUs: Long, toUs: Long, skipHidden: Boolean = false): Boolean {
        val lanes = project.tracks.filter { it.type == type }
        return lanes.size < max || lanes.any { lane ->
            !lane.locked && !(skipHidden && lane.hidden) &&
                lane.clips.none { it.startInTimelineUs < toUs && it.endInTimelineUs > fromUs }
        }
    }

    private fun Track.isVideoLayer() = type == TrackType.VIDEO || type == TrackType.OVERLAY_VIDEO

    private fun Clip.strictlyContains(us: Long) = us > startInTimelineUs && us < endInTimelineUs

    private fun Clip.canSplitAt(us: Long) =
        strictlyContains(us) && us - startInTimelineUs >= minUs && endInTimelineUs - us >= minUs

    private fun Clip.isTrimmed(): Boolean {
        val source = media ?: return false
        return sourceInUs > 0L || sourceOutUs < source.durationUs
    }

    private fun Clip.hasFilter(): Boolean {
        val id = effects.filter.presetId
        return (id != null && id != FilterPresets.NONE.id) ||
            effects.videoEffect.type != org.libreframe.app.studio.domain.model.VideoEffectType.NONE
    }

    /** Adjust > Reset covers colour adjustments and geometry; opacity, filter and speed have their own tools. */
    private fun Clip.hasAdjustOverrides(): Boolean {
        val tf = transform
        return !effects.adjustments.isIdentity || tf.x != 0f || tf.y != 0f || tf.scale != 1f ||
            tf.rotationDegrees != 0f || tf.flipHorizontal || tf.flipVertical || !tf.crop.isFull
    }

    private fun speedChecked(action: SubAction, speed: Float): Boolean {
        fun near(target: Float) = abs(speed - target) < SPEED_EPSILON
        return when (action) {
            SubAction.SPEED_HALF -> near(0.5f)
            SubAction.SPEED_NORMAL -> near(1f)
            SubAction.SPEED_DOUBLE -> near(2f)
            SubAction.SPEED_CUSTOM -> !near(0.5f) && !near(1f) && !near(2f)
            else -> false
        }
    }

    private companion object {
        const val SPEED_EPSILON = 0.001f
    }
}
