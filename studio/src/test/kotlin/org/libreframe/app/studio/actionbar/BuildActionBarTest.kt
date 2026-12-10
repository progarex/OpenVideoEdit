package org.libreframe.app.studio.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.presentation.ActionReasons
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.RecordingUiState
import org.libreframe.app.studio.presentation.Selection
import org.libreframe.app.studio.presentation.SubAction
import org.libreframe.app.studio.presentation.SubActionState
import org.libreframe.app.studio.presentation.buildActionBar

private const val S = 1_000_000L
private const val MIN = StudioLimits.MIN_CLIP_DURATION_US

private fun media(id: String, seconds: Long, hasAudio: Boolean = true, hasVideo: Boolean = true) = MediaInfo(
    uri = "content://media/$id",
    displayName = "$id.mp4",
    durationUs = seconds * S,
    width = 1920,
    height = 1080,
    hasVideo = hasVideo,
    hasAudio = hasAudio,
)

private fun videoClip(id: String, startS: Long, seconds: Long, hasAudio: Boolean = true) = Clip(
    id = id,
    media = media(id, seconds, hasAudio),
    startInTimelineUs = startS * S,
    sourceInUs = 0L,
    sourceOutUs = seconds * S,
)

private fun audioClip(id: String, startS: Long, seconds: Long) = Clip(
    id = id,
    media = media(id, seconds, hasAudio = true, hasVideo = false),
    startInTimelineUs = startS * S,
    sourceInUs = 0L,
    sourceOutUs = seconds * S,
)

private fun textClip(id: String, startS: Long, seconds: Long) = Clip(
    id = id,
    startInTimelineUs = startS * S,
    sourceInUs = 0L,
    sourceOutUs = seconds * S,
    text = TextContent(),
)

private fun mainOnly(vararg clips: Clip) = Project(id = "p", tracks = listOf(Track("main", TrackType.VIDEO, 0, "Main", clips = clips.toList())))

/** main: a [0,10) b [10,20); overlay o1 [2,8); text t1 [3,6); audio m1 [0,8). */
private fun sampleProject(mainLocked: Boolean = false) = Project(
    id = "p",
    tracks = listOf(
        Track("main", TrackType.VIDEO, 0, "Main", locked = mainLocked, clips = listOf(videoClip("a", 0, 10), videoClip("b", 10, 10))),
        Track("ov1", TrackType.OVERLAY_VIDEO, 1, "Overlay 1", clips = listOf(videoClip("o1", 2, 6))),
        Track("tx1", TrackType.TEXT, StudioLimits.TEXT_Z_BASE, "Text 1", clips = listOf(textClip("t1", 3, 3))),
        Track("au1", TrackType.AUDIO, 0, "Audio 1", clips = listOf(audioClip("m1", 0, 8))),
    ),
)

private fun Project.replaceClip(clipId: String, change: (Clip) -> Clip): Project = copy(
    tracks = tracks.map { track -> track.copy(clips = track.clips.map { if (it.id == clipId) change(it) else it }) },
)

private fun stateOf(
    project: Project = sampleProject(),
    clipId: String? = null,
    expanded: PrimaryTool? = null,
    recording: RecordingUiState? = null,
) = EditorUiState(
    project = project,
    selection = clipId?.let { Selection(project.trackOf(it)?.id, it) } ?: Selection.None,
    expandedTool = expanded,
    recording = recording,
)

private fun actionsAtUs(state: EditorUiState, playheadUs: Long): Map<SubAction, SubActionState> =
    buildActionBar(state, playheadUs).flatMap { it.subActions }.associateBy { it.action }

private fun actions(state: EditorUiState, playheadS: Double = 5.0): Map<SubAction, SubActionState> =
    actionsAtUs(state, (playheadS * S).toLong())

private fun Map<SubAction, SubActionState>.assertEnabled(vararg wanted: SubAction) {
    wanted.forEach { assertTrue("$it should be enabled but was: ${getValue(it).disabledReason}", getValue(it).enabled) }
}

private fun Map<SubAction, SubActionState>.assertDisabled(reason: String, vararg wanted: SubAction) {
    wanted.forEach {
        val s = getValue(it)
        assertFalse("$it should be disabled", s.enabled)
        assertEquals("reason of $it", reason, s.disabledReason)
    }
}

class BuildActionBarTest {
    private val clipDependent = SubAction.entries - setOf(
        SubAction.MEDIA_APPEND, SubAction.MEDIA_INSERT, SubAction.SPLIT_ALL, SubAction.OVERLAY_ADD, SubAction.TEXT_ADD,
        SubAction.AUDIO_ADD_MUSIC, SubAction.AUDIO_RECORD, SubAction.ADJUST_CANVAS,
        SubAction.STICKER_LIBRARY, SubAction.STICKER_IMPORT, SubAction.STICKER_PICTURE,
    )

    @Test
    fun transitionsNeedAMainClipAndAJoinButLeaveHandleReviewToThePanel() {
        actions(stateOf(clipId = "a")).assertEnabled(SubAction.TRANSITION_EDIT)
        actions(stateOf(clipId = "b")).assertEnabled(SubAction.TRANSITION_EDIT)
        actions(stateOf(clipId = "o1")).assertDisabled(
            "Select a clip on the main video track", SubAction.TRANSITION_EDIT,
        )
        actions(stateOf(mainOnly(videoClip("only", 0, 5)), clipId = "only")).assertDisabled(
            "Add a second video to create a transition", SubAction.TRANSITION_EDIT,
        )
    }

    @Test
    fun structure_hasEveryToolInOrderWithAllItsSubActions() {
        val bar = buildActionBar(stateOf(expanded = PrimaryTool.AUDIO), 0L)
        assertEquals(PrimaryTool.entries, bar.map { it.tool })
        bar.forEach { tool -> assertEquals(SubAction.of(tool.tool), tool.subActions.map { it.action }) }
        assertEquals(listOf(PrimaryTool.AUDIO), bar.filter { it.expanded }.map { it.tool })
        assertTrue(buildActionBar(stateOf(), 0L).none { it.expanded })
    }

    @Test
    fun nothingSelected_clipActionsAreDisabledWithAReason_andAlwaysOnActionsStayEnabled() {
        val bar = actions(stateOf())
        bar.assertDisabled(ActionReasons.SELECT_CLIP, *clipDependent.toTypedArray())
        bar.assertEnabled(
            SubAction.MEDIA_APPEND, SubAction.MEDIA_INSERT, SubAction.OVERLAY_ADD, SubAction.TEXT_ADD,
            SubAction.AUDIO_ADD_MUSIC, SubAction.AUDIO_RECORD, SubAction.ADJUST_CANVAS,
            SubAction.STICKER_LIBRARY, SubAction.STICKER_IMPORT, SubAction.STICKER_PICTURE,
        )
        assertTrue(bar.values.none { it.checked })
    }

    @Test
    fun everyDisabledActionExplainsItself_andEnabledOnesDoNot() {
        val states = listOf(null, "a", "o1", "t1", "m1").map { actions(stateOf(clipId = it)) }
        states.flatMap { it.values }.forEach {
            if (it.enabled) assertNull(it.disabledReason) else assertTrue("${it.action} has no reason", !it.disabledReason.isNullOrBlank())
        }
    }

    @Test
    fun addMedia_isDisabledAtTheCap_andWhenTheMainTrackIsLocked() {
        assertEquals("Project is at the 60:00 limit", ActionReasons.CAP_REACHED)
        val atCap = actions(stateOf(mainOnly(videoClip("big", 0, 3_600))), playheadS = 100.0)
        atCap.assertDisabled(ActionReasons.CAP_REACHED, SubAction.MEDIA_APPEND, SubAction.MEDIA_INSERT)

        val locked = actions(stateOf(sampleProject(mainLocked = true)))
        locked.assertDisabled(ActionReasons.TRACK_LOCKED, SubAction.MEDIA_APPEND, SubAction.MEDIA_INSERT)
    }

    @Test
    fun split_needsThePlayheadStrictlyInsideWithBothHalvesAtLeastTheMinimum() {
        val state = stateOf(clipId = "a")
        actions(state, 5.0).assertEnabled(SubAction.SPLIT_AT_PLAYHEAD)
        actions(state, 0.0).assertDisabled(ActionReasons.PLAYHEAD_INSIDE_CLIP, SubAction.SPLIT_AT_PLAYHEAD)
        actions(state, 10.0).assertDisabled(ActionReasons.PLAYHEAD_INSIDE_CLIP, SubAction.SPLIT_AT_PLAYHEAD)
        actions(state, 12.0).assertDisabled(ActionReasons.PLAYHEAD_INSIDE_CLIP, SubAction.SPLIT_AT_PLAYHEAD)

        actionsAtUs(state, MIN - 1).assertDisabled(ActionReasons.TOO_CLOSE_TO_EDGE, SubAction.SPLIT_AT_PLAYHEAD)
        actionsAtUs(state, MIN).assertEnabled(SubAction.SPLIT_AT_PLAYHEAD)
        actionsAtUs(state, 10 * S - MIN).assertEnabled(SubAction.SPLIT_AT_PLAYHEAD)
        actionsAtUs(state, 10 * S - MIN + 1).assertDisabled(ActionReasons.TOO_CLOSE_TO_EDGE, SubAction.SPLIT_AT_PLAYHEAD)
    }

    @Test
    fun splitAll_needsAnyUnlockedSplittableClipUnderThePlayhead() {
        actions(stateOf(), 5.0).assertEnabled(SubAction.SPLIT_ALL)
        actions(stateOf(), 30.0).assertDisabled(ActionReasons.PLAYHEAD_INSIDE_A_CLIP, SubAction.SPLIT_ALL)
        // 15 s only crosses clip "b" on the main track; once that track is locked nothing can be split.
        actions(stateOf(sampleProject(mainLocked = true)), 15.0).assertDisabled(ActionReasons.TRACK_LOCKED, SubAction.SPLIT_ALL)
        // At 5 s the unlocked overlay/text/audio clips are splittable even though the main track is locked.
        actions(stateOf(sampleProject(mainLocked = true)), 5.0).assertEnabled(SubAction.SPLIT_ALL)
    }

    @Test
    fun trimToPlayhead_keepsAtLeastTheMinimumDuration() {
        val state = stateOf(clipId = "a")
        actions(state, 5.0).assertEnabled(SubAction.TRIM_START_TO_PLAYHEAD, SubAction.TRIM_END_TO_PLAYHEAD)
        actions(state, 12.0).assertDisabled(
            ActionReasons.PLAYHEAD_INSIDE_CLIP, SubAction.TRIM_START_TO_PLAYHEAD, SubAction.TRIM_END_TO_PLAYHEAD,
        )

        // 50 ms after the clip start: "Start here" keeps 9.95 s, "End here" would keep only 50 ms.
        val nearStart = actionsAtUs(state, MIN / 2)
        nearStart.assertEnabled(SubAction.TRIM_START_TO_PLAYHEAD)
        nearStart.assertDisabled(ActionReasons.TRIM_TOO_SHORT, SubAction.TRIM_END_TO_PLAYHEAD)

        val nearEnd = actionsAtUs(state, 10 * S - MIN / 2)
        nearEnd.assertEnabled(SubAction.TRIM_END_TO_PLAYHEAD)
        nearEnd.assertDisabled(ActionReasons.TRIM_TOO_SHORT, SubAction.TRIM_START_TO_PLAYHEAD)

        actionsAtUs(state, MIN).assertEnabled(SubAction.TRIM_END_TO_PLAYHEAD)
    }

    @Test
    fun trimReset_needsATrimmedMediaClip() {
        assertEquals(ActionReasons.NOT_TRIMMED, actions(stateOf(clipId = "a"))[SubAction.TRIM_RESET]?.disabledReason)
        assertEquals(ActionReasons.NOT_TRIMMED, actions(stateOf(clipId = "t1"))[SubAction.TRIM_RESET]?.disabledReason)

        val trimmedIn = sampleProject().replaceClip("a") { it.copy(sourceInUs = S) }
        actions(stateOf(trimmedIn, "a")).assertEnabled(SubAction.TRIM_RESET)

        val trimmedOut = sampleProject().replaceClip("a") { it.copy(sourceOutUs = 9 * S) }
        actions(stateOf(trimmedOut, "a")).assertEnabled(SubAction.TRIM_RESET)
    }

    @Test
    fun duplicateAndDelete_workOnAnySelectedUnlockedClip_includingTheMainTrack() {
        listOf("a", "o1", "t1", "m1").forEach {
            actions(stateOf(clipId = it)).assertEnabled(SubAction.DUPLICATE, SubAction.DELETE)
        }
    }

    @Test
    fun lockedTrack_disablesEveryMutationOfItsClips() {
        val bar = actions(stateOf(sampleProject(mainLocked = true), "a"), 5.0)
        bar.assertDisabled(ActionReasons.TRACK_LOCKED, *clipDependent.toTypedArray())
        bar.assertEnabled(SubAction.TEXT_ADD, SubAction.ADJUST_CANVAS, SubAction.OVERLAY_ADD)
    }

    @Test
    fun overlayActions_needAVideoOrOverlayClip() {
        val visual = arrayOf(SubAction.OVERLAY_OPACITY, SubAction.OVERLAY_BLEND, SubAction.OVERLAY_FIT, SubAction.OVERLAY_FILL)
        actions(stateOf(clipId = "o1")).assertEnabled(*visual)
        actions(stateOf(clipId = "a")).assertEnabled(*visual)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_VISUAL, *visual)
        actions(stateOf(clipId = "m1")).assertDisabled(ActionReasons.SELECT_VISUAL, *visual)
    }

    @Test
    fun overlayAdd_isDisabledOnlyWhenEveryOverlayLayerIsBusyAtThePlayhead() {
        fun withLayers(busy: Int, free: Int): Project {
            val layers = (1..(busy + free)).map { i ->
                val clips = if (i <= busy) listOf(videoClip("ov$i", 0, 20)) else emptyList()
                Track("ovx$i", TrackType.OVERLAY_VIDEO, i, "Overlay $i", clips = clips)
            }
            val base = mainOnly(videoClip("a", 0, 30))
            return base.copy(tracks = base.tracks + layers)
        }

        actions(stateOf(withLayers(busy = 6, free = 0)), 5.0).assertDisabled(ActionReasons.overlayLayersBusy(6), SubAction.OVERLAY_ADD)
        actions(stateOf(withLayers(busy = 5, free = 1)), 5.0).assertEnabled(SubAction.OVERLAY_ADD)
        actions(stateOf(withLayers(busy = 6, free = 0)), 25.0).assertEnabled(SubAction.OVERLAY_ADD)

        val atCap = stateOf(mainOnly(videoClip("big", 0, 3_600)))
        actions(atCap, 3_600.0).assertDisabled(ActionReasons.PLAYHEAD_AT_CAP, SubAction.OVERLAY_ADD)
    }

    @Test
    fun textActions_needATextClip() {
        actions(stateOf(clipId = "t1")).assertEnabled(SubAction.TEXT_EDIT, SubAction.TEXT_ANIMATION, SubAction.TEXT_ADD)
        actions(stateOf(clipId = "a")).assertDisabled(ActionReasons.SELECT_TEXT, SubAction.TEXT_EDIT, SubAction.TEXT_ANIMATION)
    }

    @Test
    fun audioExtract_needsAVideoClipThatHasAudio() {
        actions(stateOf(clipId = "a")).assertEnabled(SubAction.AUDIO_EXTRACT)
        actions(stateOf(clipId = "o1")).assertEnabled(SubAction.AUDIO_EXTRACT)
        actions(stateOf(clipId = "m1")).assertDisabled(ActionReasons.SELECT_VIDEO, SubAction.AUDIO_EXTRACT)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_VIDEO, SubAction.AUDIO_EXTRACT)

        val silent = sampleProject().replaceClip("a") { it.copy(media = it.media?.copy(hasAudio = false)) }
        actions(stateOf(silent, "a")).assertDisabled(ActionReasons.NO_AUDIO, SubAction.AUDIO_EXTRACT)
    }

    @Test
    fun volumeFadeMute_needAClipWithAudio_andMuteReflectsTheClip() {
        val audible = arrayOf(SubAction.AUDIO_VOLUME, SubAction.AUDIO_FADE, SubAction.AUDIO_MUTE)
        actions(stateOf(clipId = "m1")).assertEnabled(*audible)
        actions(stateOf(clipId = "a")).assertEnabled(*audible)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_AUDIO_CLIP, *audible)

        val silent = sampleProject().replaceClip("a") { it.copy(media = it.media?.copy(hasAudio = false)) }
        actions(stateOf(silent, "a")).assertDisabled(ActionReasons.NO_AUDIO, *audible)

        assertFalse(actions(stateOf(clipId = "a")).getValue(SubAction.AUDIO_MUTE).checked)
        val muted = sampleProject().replaceClip("a") { it.copy(muted = true) }
        val bar = actions(stateOf(muted, "a"))
        assertTrue(bar.getValue(SubAction.AUDIO_MUTE).checked)
        assertFalse(bar.getValue(SubAction.AUDIO_VOLUME).checked)
    }

    @Test
    fun record_isDisabledWhileRecording_andAudioAddsNeedARoomyLaneBeforeTheCap() {
        actions(stateOf()).assertEnabled(SubAction.AUDIO_RECORD, SubAction.AUDIO_ADD_MUSIC)
        val recording = stateOf(recording = RecordingUiState(1_500))
        actions(recording).assertDisabled(ActionReasons.ALREADY_RECORDING, SubAction.AUDIO_RECORD)
        actions(recording).assertEnabled(SubAction.AUDIO_ADD_MUSIC)

        val lanes = (1..6).map { Track("au$it", TrackType.AUDIO, it, clips = listOf(audioClip("m$it", 0, 30))) }
        val base = mainOnly(videoClip("a", 0, 30))
        val full = stateOf(base.copy(tracks = base.tracks + lanes))
        actions(full, 5.0).assertDisabled(ActionReasons.audioTracksBusy(6), SubAction.AUDIO_ADD_MUSIC, SubAction.AUDIO_RECORD)
        actions(full, 40.0).assertEnabled(SubAction.AUDIO_ADD_MUSIC, SubAction.AUDIO_RECORD)

        val capped = stateOf(mainOnly(videoClip("big", 0, 3_600)))
        actions(capped, 3_600.0).assertDisabled(ActionReasons.PLAYHEAD_AT_CAP, SubAction.AUDIO_ADD_MUSIC, SubAction.AUDIO_RECORD)
    }

    @Test
    fun adjust_needsAVisualClip_andFlipsReflectTheTransform() {
        val visual = arrayOf(SubAction.ADJUST_COLOR, SubAction.ADJUST_CROP)
        val placed = arrayOf(SubAction.ADJUST_ROTATE, SubAction.ADJUST_FLIP_H, SubAction.ADJUST_FLIP_V)
        actions(stateOf(clipId = "a")).assertEnabled(*visual, *placed)
        actions(stateOf(clipId = "o1")).assertEnabled(*visual, *placed)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_VISUAL, *visual)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_PLACED, *placed)
        actions(stateOf(clipId = "m1")).assertDisabled(ActionReasons.SELECT_VISUAL, *visual, SubAction.ADJUST_RESET)
        actions(stateOf(clipId = "m1")).assertDisabled(ActionReasons.SELECT_PLACED, *placed)

        val flipped = sampleProject().replaceClip("a") { it.copy(transform = Transform(flipHorizontal = true)) }
        val bar = actions(stateOf(flipped, "a"))
        assertTrue(bar.getValue(SubAction.ADJUST_FLIP_H).checked)
        assertFalse(bar.getValue(SubAction.ADJUST_FLIP_V).checked)
    }

    @Test
    fun adjustReset_needsSomethingToReset() {
        actions(stateOf(clipId = "a")).assertDisabled(ActionReasons.NOTHING_TO_RESET, SubAction.ADJUST_RESET)

        val changes: List<(Clip) -> Clip> = listOf(
            { c -> c.copy(transform = Transform(rotationDegrees = 90f)) },
            { c -> c.copy(transform = Transform(flipVertical = true)) },
            { c -> c.copy(transform = Transform(crop = CropRect(left = 0.1f))) },
            { c -> c.copy(transform = Transform(x = 0.2f)) },
            { c -> c.copy(transform = Transform(scale = 1.5f)) },
            { c -> c.copy(effects = ClipEffects(adjustments = ColorAdjustments(brightness = 0.2f))) },
        )
        changes.forEach { change ->
            actions(stateOf(sampleProject().replaceClip("a", change), "a")).assertEnabled(SubAction.ADJUST_RESET)
        }

        val onlyOpacity = sampleProject().replaceClip("a") { it.copy(transform = Transform(opacity = 0.5f)) }
        actions(stateOf(onlyOpacity, "a")).assertDisabled(ActionReasons.NOTHING_TO_RESET, SubAction.ADJUST_RESET)
    }

    @Test
    fun speed_checksTheMatchingPreset_andCustomOtherwise() {
        fun checked(speed: Float): Set<SubAction> {
            val project = sampleProject().replaceClip("a") { it.copy(speed = speed) }
            return actions(stateOf(project, "a")).values.filter { it.checked }.map { it.action }.toSet()
        }
        assertEquals(setOf(SubAction.SPEED_NORMAL), checked(1f))
        assertEquals(setOf(SubAction.SPEED_HALF), checked(0.5f))
        assertEquals(setOf(SubAction.SPEED_DOUBLE), checked(2f))
        assertEquals(setOf(SubAction.SPEED_CUSTOM), checked(1.5f))
        assertEquals(setOf(SubAction.SPEED_CUSTOM), checked(0.25f))

        val speeds = arrayOf(SubAction.SPEED_HALF, SubAction.SPEED_NORMAL, SubAction.SPEED_DOUBLE, SubAction.SPEED_CUSTOM)
        actions(stateOf(clipId = "m1")).assertEnabled(*speeds)
        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_TIMED_CLIP, *speeds)
    }

    @Test
    fun effects_intensityAndRemoveNeedAnAppliedFilter() {
        val bar = actions(stateOf(clipId = "a"))
        bar.assertEnabled(SubAction.EFFECT_FILTERS)
        bar.assertDisabled(ActionReasons.APPLY_FILTER_FIRST, SubAction.EFFECT_INTENSITY, SubAction.EFFECT_REMOVE)

        val none = sampleProject().replaceClip("a") { it.copy(effects = ClipEffects(filter = FilterSelection("none", 1f))) }
        actions(stateOf(none, "a")).assertDisabled(ActionReasons.APPLY_FILTER_FIRST, SubAction.EFFECT_INTENSITY, SubAction.EFFECT_REMOVE)

        val vivid = sampleProject().replaceClip("a") { it.copy(effects = ClipEffects(filter = FilterSelection("vivid", 0.6f))) }
        actions(stateOf(vivid, "a")).assertEnabled(SubAction.EFFECT_FILTERS, SubAction.EFFECT_INTENSITY, SubAction.EFFECT_REMOVE)

        actions(stateOf(clipId = "t1")).assertDisabled(ActionReasons.SELECT_VISUAL, SubAction.EFFECT_FILTERS)
    }

    @Test
    fun selectionOfAClipThatNoLongerExists_isTreatedAsNoSelection() {
        val state = stateOf().copy(selection = Selection("main", "gone"))
        actions(state).assertDisabled(ActionReasons.SELECT_CLIP, SubAction.SPLIT_AT_PLAYHEAD, SubAction.DELETE)
    }

    // ---- stickers and pictures ---------------------------------------------------------------------------------

    @Test
    fun stickerChips_addAnytime_whileOpacityAndAnimationNeedASticker() {
        val project = withSticker()
        val adds = arrayOf(SubAction.STICKER_LIBRARY, SubAction.STICKER_IMPORT, SubAction.STICKER_PICTURE)
        val styling = arrayOf(SubAction.STICKER_OPACITY, SubAction.STICKER_ANIMATION)
        actions(stateOf(project)).assertEnabled(*adds)
        actions(stateOf(project)).assertDisabled(ActionReasons.SELECT_CLIP, *styling)
        actions(stateOf(project, "s1")).assertEnabled(*adds, *styling)
        actions(stateOf(project, "a")).assertDisabled(ActionReasons.SELECT_GRAPHIC, *styling)
        actions(stateOf(project, "t1")).assertDisabled(ActionReasons.SELECT_GRAPHIC, *styling)
    }

    @Test
    fun aSticker_rotatesFlipsSplitsAndDeletes_butHasNoSpeedSoundColorOrCrop() {
        val bar = actions(stateOf(withSticker(), "s1"), 4.0)
        bar.assertEnabled(
            SubAction.ADJUST_ROTATE, SubAction.ADJUST_FLIP_H, SubAction.ADJUST_FLIP_V,
            SubAction.SPLIT_AT_PLAYHEAD, SubAction.DUPLICATE, SubAction.DELETE,
            SubAction.TRIM_START_TO_PLAYHEAD, SubAction.TRIM_END_TO_PLAYHEAD,
        )
        bar.assertDisabled(
            ActionReasons.SELECT_TIMED_CLIP,
            SubAction.SPEED_HALF, SubAction.SPEED_NORMAL, SubAction.SPEED_DOUBLE, SubAction.SPEED_CUSTOM,
        )
        bar.assertDisabled(ActionReasons.SELECT_VISUAL, SubAction.ADJUST_COLOR, SubAction.ADJUST_CROP, SubAction.EFFECT_FILTERS)
        bar.assertDisabled(ActionReasons.SELECT_VISUAL, SubAction.OVERLAY_OPACITY, SubAction.OVERLAY_BLEND)
        bar.assertDisabled(ActionReasons.SELECT_AUDIO_CLIP, SubAction.AUDIO_VOLUME, SubAction.AUDIO_FADE, SubAction.AUDIO_MUTE)
        bar.assertDisabled(ActionReasons.SELECT_VIDEO, SubAction.AUDIO_EXTRACT)

        val flipped = withSticker().replaceClip("s1") { it.copy(transform = it.transform.copy(flipHorizontal = true)) }
        assertTrue(actions(stateOf(flipped, "s1")).getValue(SubAction.ADJUST_FLIP_H).checked)
    }

    @Test
    fun stickerAdds_needAFreeVisibleUnlockedLaneBeforeTheCap() {
        fun withLanes(busy: Int, hiddenFree: Boolean = false): Project {
            val lanes = (1..busy).map { i ->
                Track("gx$i", TrackType.GRAPHIC, StudioLimits.GRAPHIC_Z_BASE + i, "Stickers $i", clips = listOf(stickerClip("g$i", 0, 20)))
            }
            val base = mainOnly(videoClip("a", 0, 30))
            val all = if (hiddenFree) {
                lanes.dropLast(1) + Track("gh", TrackType.GRAPHIC, StudioLimits.GRAPHIC_Z_BASE + 9, "Hidden", hidden = true)
            } else {
                lanes
            }
            return base.copy(tracks = base.tracks + all)
        }
        val adds = arrayOf(SubAction.STICKER_LIBRARY, SubAction.STICKER_IMPORT, SubAction.STICKER_PICTURE)
        val max = StudioLimits.MAX_GRAPHIC_TRACKS

        actions(stateOf(withLanes(busy = max)), 5.0).assertDisabled(ActionReasons.stickerLayersBusy(max), *adds)
        actions(stateOf(withLanes(busy = max - 1)), 5.0).assertEnabled(*adds)
        actions(stateOf(withLanes(busy = max)), 25.0).assertEnabled(*adds)
        // A hidden lane is never filled with a new sticker (it would be invisible), so it does not count as free.
        actions(stateOf(withLanes(busy = max, hiddenFree = true)), 5.0).assertDisabled(ActionReasons.stickerLayersBusy(max), *adds)

        val atCap = stateOf(mainOnly(videoClip("big", 0, 3_600)))
        actions(atCap, 3_600.0).assertDisabled(ActionReasons.PLAYHEAD_AT_CAP, *adds)
    }
}

private fun stickerClip(id: String, startS: Long, seconds: Long) = Clip(
    id = id,
    startInTimelineUs = startS * S,
    sourceInUs = 0L,
    sourceOutUs = seconds * S,
    transform = Transform(scale = StudioLimits.DEFAULT_STICKER_SCALE),
    graphic = CortoStickers.content("hello"),
)

/** [sampleProject] plus a sticker s1 [2,7) on its own lane. */
private fun withSticker(): Project {
    val base = sampleProject()
    val lane = Track("gr1", TrackType.GRAPHIC, StudioLimits.GRAPHIC_Z_BASE, "Stickers 1", clips = listOf(stickerClip("s1", 2, 5)))
    return base.copy(tracks = base.tracks + lane)
}
