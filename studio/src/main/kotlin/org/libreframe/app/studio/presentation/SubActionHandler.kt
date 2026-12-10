package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.edit.CompositeCommand
import org.libreframe.app.studio.domain.edit.DeleteClip
import org.libreframe.app.studio.domain.edit.DuplicateClip
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.SetClipEffects
import org.libreframe.app.studio.domain.edit.SetClipMuted
import org.libreframe.app.studio.domain.edit.SetClipSpeed
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.edit.SplitClip
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.edit.SetTransition
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionType
import org.libreframe.app.studio.domain.usecase.EditPlan

/**
 * Maps a tapped sub-action chip to a domain command, a panel, a picker or a recording request. Every chip is first
 * checked against the same [actionBar] model the UI renders, so a disabled chip explains itself instead of failing.
 */
internal class SubActionHandler(
    private val core: EditorCore,
    private val playback: PlaybackController,
    private val voice: VoiceRecordingController,
    private val actionBar: (EditorUiState, Long) -> List<ToolState>,
) {
    fun run(action: SubAction) {
        val state = core.current
        val chip = actionBar(state, core.playhead.positionUs)
            .firstOrNull { it.tool == action.tool }
            ?.subActions
            ?.firstOrNull { it.action == action }
        if (chip != null && !chip.enabled) {
            core.snackbar(chip.disabledReason ?: "That isn't available right now.")
            return
        }
        dispatch(action, state)
    }

    private fun dispatch(action: SubAction, state: EditorUiState) {
        val clip = state.selectedClip
        val playheadUs = core.playhead.positionUs
        when (action) {
            SubAction.MEDIA_APPEND -> launchPicker(PickerKind.VIDEOS_APPEND)
            SubAction.MEDIA_INSERT -> launchPicker(PickerKind.VIDEOS_AT_PLAYHEAD)

            SubAction.SPLIT_AT_PLAYHEAD -> clip?.let { splitSelected(it, playheadUs) }
            SubAction.SPLIT_ALL -> splitAll(state, playheadUs)

            SubAction.TRIM_START_TO_PLAYHEAD -> clip?.let { trimToPlayhead(it, TrimEdge.START, playheadUs) }
            SubAction.TRIM_END_TO_PLAYHEAD -> clip?.let { trimToPlayhead(it, TrimEdge.END, playheadUs) }
            SubAction.TRIM_RESET -> clip?.let { resetTrim(it) }
            SubAction.DUPLICATE -> clip?.let { duplicate(it) }
            SubAction.DELETE -> clip?.let { core.execute(DeleteClip(it.id)) }
            SubAction.TRANSITION_EDIT -> transitionSeamFor(state.project, clip?.id)?.let { openTransition(it.left.id) }

            SubAction.OVERLAY_ADD -> launchPicker(PickerKind.OVERLAY_VIDEO)
            SubAction.OVERLAY_OPACITY -> openPanel(EditorPanel.OPACITY)
            SubAction.OVERLAY_BLEND -> openPanel(EditorPanel.BLEND)
            SubAction.OVERLAY_FIT -> clip?.let { fitOrFill(it, state, fill = false) }
            SubAction.OVERLAY_FILL -> clip?.let { fitOrFill(it, state, fill = true) }

            SubAction.TEXT_ADD -> addText(playheadUs)
            SubAction.TEXT_EDIT -> openPanel(EditorPanel.TEXT_EDITOR)
            SubAction.TEXT_ANIMATION -> openPanel(EditorPanel.TEXT_ANIMATION)

            SubAction.STICKER_LIBRARY -> openPanel(EditorPanel.STICKER_LIBRARY)
            SubAction.STICKER_IMPORT -> launchPicker(PickerKind.STICKER_FILE)
            SubAction.STICKER_PICTURE -> launchPicker(PickerKind.PICTURE)
            SubAction.STICKER_OPACITY -> openPanel(EditorPanel.GRAPHIC_OPACITY)
            SubAction.STICKER_ANIMATION -> openPanel(EditorPanel.GRAPHIC_ANIMATION)

            SubAction.AUDIO_EXTRACT -> clip?.let { extractAudio(it) }
            SubAction.AUDIO_ADD_MUSIC -> launchPicker(PickerKind.AUDIO_FILE)
            SubAction.AUDIO_RECORD -> voice.requestPermission()
            SubAction.AUDIO_VOLUME -> openPanel(EditorPanel.VOLUME)
            SubAction.AUDIO_FADE -> openPanel(EditorPanel.FADE)
            SubAction.AUDIO_MUTE -> clip?.let { core.execute(SetClipMuted(it.id, !it.muted)) }

            SubAction.ADJUST_COLOR -> openPanel(EditorPanel.COLOR)
            SubAction.ADJUST_ROTATE -> clip?.let { rotate(it) }
            SubAction.ADJUST_FLIP_H -> clip?.let { updateTransform(it) { t -> t.copy(flipHorizontal = !t.flipHorizontal) } }
            SubAction.ADJUST_FLIP_V -> clip?.let { updateTransform(it) { t -> t.copy(flipVertical = !t.flipVertical) } }
            SubAction.ADJUST_CROP -> openPanel(EditorPanel.CROP)
            SubAction.ADJUST_CANVAS -> openPanel(EditorPanel.CANVAS)
            SubAction.ADJUST_RESET -> clip?.let { resetAdjustments(it) }

            SubAction.SPEED_HALF -> clip?.let { core.execute(SetClipSpeed(it.id, 0.5f)) }
            SubAction.SPEED_NORMAL -> clip?.let { core.execute(SetClipSpeed(it.id, 1f)) }
            SubAction.SPEED_DOUBLE -> clip?.let { core.execute(SetClipSpeed(it.id, 2f)) }
            SubAction.SPEED_CUSTOM -> openPanel(EditorPanel.SPEED)

            SubAction.EFFECT_FILTERS, SubAction.EFFECT_INTENSITY -> openPanel(EditorPanel.FILTERS)
            SubAction.EFFECT_REMOVE -> clip?.let {
                core.execute(SetClipEffects(it.id, it.effects.copy(
                    filter = FilterSelection(),
                    videoEffect = org.libreframe.app.studio.domain.model.VideoEffectSelection(),
                )))
            }
        }
    }

    private fun launchPicker(kind: PickerKind) {
        core.emit(EditorEffect.LaunchPicker(kind))
    }

    fun openTransition(leftClipId: String) {
        val state = core.current
        val seam = transitionSeams(state.project).firstOrNull { it.left.id == leftClipId }
        if (seam == null) {
            core.snackbar("Choose a join between two videos on the main track.")
            return
        }
        playback.pause()
        val track = state.project.trackOf(leftClipId) ?: return
        core.selectClip(track.id, leftClipId)
        playback.seek((seam.timeUs - (seam.transition?.durationUs ?: 400_000L) / 2 - 100_000L).coerceAtLeast(0L), scrubbing = false)
        core.update { it.copy(panel = EditorPanel.TRANSITION, expandedTool = PrimaryTool.TRANSITIONS) }
    }

    fun applyTransition(leftClipId: String, type: TransitionType, durationUs: Long) {
        core.current.transitionPreviewUnavailableReason?.let {
            core.snackbar(it)
            return
        }
        val seam = transitionSeams(core.current.project).firstOrNull { it.left.id == leftClipId }
        if (seam == null) {
            core.snackbar("That join no longer exists. Choose another join.")
            return
        }
        val outcome = core.execute(
            SetTransition(
                Transition(seam.transition?.id ?: core.deps.ids.newId(), seam.left.id, seam.right.id, type, durationUs),
            ),
        )
        if (outcome is EditOutcome.Applied) previewTransition(leftClipId)
    }

    fun previewTransition(leftClipId: String) {
        val state = core.current
        state.transitionPreviewUnavailableReason?.let {
            core.snackbar(it)
            return
        }
        if (state.recording != null || state.export is ExportUiState.Running || state.busyMessage != null) {
            core.snackbar("Finish recording, importing or exporting before reviewing a transition.")
            return
        }
        val seam = transitionSeams(state.project).firstOrNull { it.left.id == leftClipId }
        val transition = seam?.transition
        if (transition == null) {
            core.snackbar("Apply a transition before previewing it.")
            return
        }
        playback.pause()
        playback.seek((seam.timeUs - transition.durationUs / 2 - 250_000L).coerceAtLeast(0L), scrubbing = false)
        playback.toggle()
    }

    fun prepareTransition(leftClipId: String, type: TransitionType, durationUs: Long) {
        core.current.transitionPreviewUnavailableReason?.let {
            core.snackbar(it)
            return
        }
        val seam = transitionSeams(core.current.project).firstOrNull { it.left.id == leftClipId }
        if (seam == null) {
            core.snackbar("That join no longer exists.")
            return
        }
        val transition = Transition(seam.transition?.id ?: core.deps.ids.newId(), seam.left.id, seam.right.id, type, durationUs)
        val outcome = core.execute(org.libreframe.app.studio.domain.edit.PrepareAndSetTransition(transition))
        if (outcome is EditOutcome.Applied) previewTransition(leftClipId)
    }

    private fun openPanel(panel: EditorPanel) {
        val clip = core.current.selectedClip
        if (!PanelRules.isValidFor(panel, clip)) {
            core.snackbar("Select a clip first.")
            return
        }
        core.update { it.copy(panel = panel, expandedTool = PanelRules.owner(panel)) }
    }

    private fun selectIfPresent(clipId: String) {
        core.current.project.trackOf(clipId)?.let { core.selectClip(it.id, clipId) }
    }

    private fun splitSelected(clip: Clip, playheadUs: Long) {
        val newId = core.deps.ids.newId()
        if (core.execute(SplitClip(clip.id, playheadUs, newId)) is EditOutcome.Applied) {
            selectIfPresent(newId)
            core.haptic(HapticKind.SPLIT)
        }
    }

    private fun splitAll(state: EditorUiState, playheadUs: Long) {
        val project = state.project
        // Pre-validated on the current project so one clip that cannot be cut never aborts the whole composite.
        val splits = project.tracks.filterNot { it.locked }.flatMap { track ->
            track.clips.mapNotNull { clip ->
                if (playheadUs <= clip.startInTimelineUs || playheadUs >= clip.endInTimelineUs) return@mapNotNull null
                SplitClip(clip.id, playheadUs, core.deps.ids.newId()).takeIf { it.apply(project) is EditOutcome.Applied }
            }
        }
        if (splits.isEmpty()) {
            core.reject(Rejection.SplitOutsideClip)
            return
        }
        if (core.execute(CompositeCommand("Split all", splits)) is EditOutcome.Applied) {
            splits.firstOrNull { it.clipId == state.selection.clipId }?.let { selectIfPresent(it.newClipId) }
            core.haptic(HapticKind.SPLIT)
        }
    }

    private fun trimToPlayhead(clip: Clip, edge: TrimEdge, playheadUs: Long) {
        val applied = core.execute(TrimClip(clip.id, edge, clip.timelineToSourceUs(playheadUs))) is EditOutcome.Applied
        if (applied && edge == TrimEdge.START) {
            // The kept part now begins at the clip's start; park the playhead on its first frame.
            core.current.project.clip(clip.id)?.let { playback.seek(it.startInTimelineUs, scrubbing = false) }
        }
    }

    private fun resetTrim(clip: Clip) {
        val media = clip.media
        if (media == null) {
            core.snackbar("This clip has no original media to restore.")
            return
        }
        core.execute(
            CompositeCommand(
                "Reset trim",
                listOf(TrimClip(clip.id, TrimEdge.START, 0L), TrimClip(clip.id, TrimEdge.END, media.durationUs)),
            ),
        )
    }

    private fun duplicate(clip: Clip) {
        val newId = core.deps.ids.newId()
        if (core.execute(DuplicateClip(clip.id, newId)) is EditOutcome.Applied) selectIfPresent(newId)
    }

    private fun fitOrFill(clip: Clip, state: EditorUiState, fill: Boolean) {
        val contentAspect = FitFill.contentAspect(clip)
        if (contentAspect == null) {
            core.snackbar("This clip has no picture to fit.")
            return
        }
        val canvasAspect = state.project.aspectRatio.ratio
        val rotation = clip.transform.rotationDegrees
        val scale = if (fill) FitFill.fill(canvasAspect, contentAspect, rotation) else FitFill.fit(canvasAspect, contentAspect, rotation)
        updateTransform(clip) { it.copy(x = 0f, y = 0f, scale = scale) }
    }

    private fun rotate(clip: Clip) {
        updateTransform(clip) { it.copy(rotationDegrees = ((it.rotationDegrees + 90f) % 360f + 360f) % 360f) }
    }

    private fun updateTransform(clip: Clip, change: (Transform) -> Transform) {
        core.execute(SetClipTransform(clip.id, change(clip.transform)))
    }

    /** Clears colour adjustments and geometry; opacity, the filter and speed keep their own controls. */
    private fun resetAdjustments(clip: Clip) {
        core.execute(
            CompositeCommand(
                "Reset adjustments",
                listOf(
                    SetClipTransform(clip.id, Transform.IDENTITY.copy(opacity = clip.transform.opacity)),
                    SetClipEffects(clip.id, clip.effects.copy(adjustments = ColorAdjustments.NONE)),
                ),
            ),
        )
    }

    private fun addText(playheadUs: Long) {
        val plan = core.planner.addText(core.current.project, playheadUs)
        val added = applyPlan(plan) ?: return
        added.firstOrNull()?.let { selectIfPresent(it) }
        openPanel(EditorPanel.TEXT_EDITOR)
    }

    /** Adds a bundled Corto sticker at the playhead and selects it; the library stays open for the next one. */
    fun addSticker(stickerId: String) {
        val graphic = CortoStickers.content(stickerId)
        if (graphic == null) {
            core.snackbar("That sticker isn't available.")
            return
        }
        val chip = actionBar(core.current, core.playhead.positionUs)
            .firstOrNull { it.tool == PrimaryTool.STICKER }
            ?.subActions
            ?.firstOrNull { it.action == SubAction.STICKER_LIBRARY }
        if (chip != null && !chip.enabled) {
            core.snackbar(chip.disabledReason ?: "That isn't available right now.")
            return
        }
        val added = applyPlan(core.planner.addGraphic(core.current.project, graphic, core.playhead.positionUs)) ?: return
        added.firstOrNull()?.let { selectIfPresent(it) }
    }

    private fun extractAudio(clip: Clip) {
        val added = applyPlan(core.planner.extractAudio(core.current.project, clip.id)) ?: return
        added.firstOrNull()?.let { selectIfPresent(it) }
    }

    /** Runs a single-item plan. Returns the new clip ids, or null when nothing was added (the reason is reported). */
    private fun applyPlan(plan: EditPlan): List<String>? {
        val command = plan.command
        if (command == null) {
            plan.rejection?.let { core.reject(it) }
            return null
        }
        if (core.execute(command) !is EditOutcome.Applied) return null
        if (plan.rejection is Rejection.DurationCapExceeded) {
            core.snackbar("Shortened to fit the ${RejectionCopy.capLabel()} project limit.")
            core.haptic(HapticKind.LIMIT_REACHED)
        }
        return plan.addedClipIds
    }
}
