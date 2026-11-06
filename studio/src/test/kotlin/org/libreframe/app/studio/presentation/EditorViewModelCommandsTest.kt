package org.libreframe.app.studio.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.ReorderMainClip
import org.libreframe.app.studio.domain.edit.SetClipBlendMode
import org.libreframe.app.studio.domain.edit.SetClipVolume
import org.libreframe.app.studio.domain.edit.SetTrackFlags
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform

/** Sub-action chips and timeline edits driven through the real action bar and the real domain commands and planner. */
class EditorViewModelCommandsTest : ViewModelTestBase() {

    private fun mainOnly() = projectOf(listOf(vclip("a", 0, 8 * SEC)))

    private fun twoMain() = projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 3 * SEC)))

    private fun overlayProject(locked: Boolean = false) = projectOf(
        listOf(vclip("a", 0, 8 * SEC)),
        overlayTrack("ov", 1, vclip("o", 1 * SEC, 4 * SEC), locked = locked),
    )

    private fun Session.chipState(action: SubAction): SubActionState =
        buildActionBar(state, playheadUs).first { it.tool == action.tool }.subActions.first { it.action == action }

    private fun enabledBar(action: SubAction): (EditorUiState, Long) -> List<ToolState> =
        { _, _ -> listOf(ToolState(action.tool, expanded = false, subActions = listOf(SubActionState(action, enabled = true)))) }

    private fun Session.pickers(): List<PickerKind> = effects.filterIsInstance<EditorEffect.LaunchPicker>().map { it.kind }

    // ---- split, delete, duplicate -----------------------------------------------------------------------------

    @Test
    fun `split cuts the selected clip at the playhead selects the second half and gives a haptic`() = draftTest(mainOnly()) {
        select("a")
        seek(3 * SEC)
        chip(SubAction.SPLIT_AT_PLAYHEAD)

        val (first, second) = project.mainClips
        assertEquals("a", first.id)
        assertEquals(3 * SEC, first.durationUs)
        assertEquals(3 * SEC, second.startInTimelineUs)
        assertEquals(5 * SEC, second.durationUs)
        assertEquals(Selection(Project.MAIN_TRACK_ID, second.id), state.selection)
        assertEquals(listOf(HapticKind.SPLIT), haptics())
        assertEquals("Split clip", state.undoLabel)

        send(EditorIntent.Undo)
        assertEquals(listOf("a"), project.mainClips.map { it.id })
        assertEquals(8 * SEC, project.mainClips.single().durationUs)
    }

    @Test
    fun `split at the very start of the clip explains where the playhead must be`() = draftTest(mainOnly()) {
        select("a")
        chip(SubAction.SPLIT_AT_PLAYHEAD)
        assertEquals(ActionReasons.PLAYHEAD_INSIDE_CLIP, lastMessage())
        assertEquals(listOf("a"), project.mainClips.map { it.id })
        assertTrue(haptics().isEmpty())
    }

    @Test
    fun `split too close to the clip edge is refused with its own reason`() = draftTest(mainOnly()) {
        select("a")
        seek(50_000L)
        chip(SubAction.SPLIT_AT_PLAYHEAD)
        assertEquals(ActionReasons.TOO_CLOSE_TO_EDGE, lastMessage())
        assertEquals(listOf("a"), project.mainClips.map { it.id })
    }

    @Test
    fun `split all cuts every unlocked track under the playhead as one undo step`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 8 * SEC)),
            overlayTrack("ov", 1, vclip("o", 1 * SEC, 5 * SEC)),
            overlayTrack("lk", 2, vclip("l", 2 * SEC, 4 * SEC), locked = true),
        ),
    ) {
        select("a")
        seek(3 * SEC)
        chip(SubAction.SPLIT_ALL)

        assertEquals(2, project.mainClips.size)
        assertEquals(2, project.track("ov")!!.clips.size)
        assertEquals("a locked track is left alone", 1, project.track("lk")!!.clips.size)
        val selected = project.clip(state.selection.clipId!!)!!
        assertEquals("the selection follows to the second half", 3 * SEC, selected.startInTimelineUs)
        assertEquals(Project.MAIN_TRACK_ID, project.trackOf(selected.id)!!.id)
        assertEquals(listOf(HapticKind.SPLIT), haptics())
        assertEquals("Split all", state.undoLabel)

        send(EditorIntent.Undo)
        assertEquals(1, project.mainClips.size)
        assertEquals(1, project.track("ov")!!.clips.size)
        assertFalse(state.canUndo)
    }

    @Test
    fun `split all with nothing under the playhead says so`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        seek(4 * SEC)
        chip(SubAction.SPLIT_ALL)
        assertEquals(ActionReasons.PLAYHEAD_INSIDE_A_CLIP, lastMessage())
        assertTrue(haptics().isEmpty())
    }

    @Test
    fun `split all where only locked tracks could be cut says the track is locked`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 2 * SEC)),
            overlayTrack("lk", 1, vclip("l", 1 * SEC, 5 * SEC), locked = true),
        ),
    ) {
        seek(3 * SEC)
        chip(SubAction.SPLIT_ALL)
        assertEquals(ActionReasons.TRACK_LOCKED, lastMessage())
        assertEquals(1, project.track("lk")!!.clips.size)
    }

    @Test
    fun `delete removes the selected clip closes the gap and clears the selection`() = draftTest(twoMain()) {
        select("a")
        chip(SubAction.DELETE)
        assertEquals(listOf("b"), project.mainClips.map { it.id })
        assertEquals(0L, project.mainClips.single().startInTimelineUs)
        assertEquals(Selection.None, state.selection)

        send(EditorIntent.Undo)
        assertEquals(listOf("a", "b"), project.mainClips.map { it.id })
    }

    @Test
    fun `duplicate puts a copy right after the clip and selects it`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        select("a")
        chip(SubAction.DUPLICATE)
        val (original, copy) = project.mainClips
        assertEquals("a", original.id)
        assertNotEquals("a", copy.id)
        assertEquals(4 * SEC, copy.startInTimelineUs)
        assertEquals(original.media, copy.media)
        assertEquals(Selection(Project.MAIN_TRACK_ID, copy.id), state.selection)
    }

    // ---- adjust, mute, speed ----------------------------------------------------------------------------------

    @Test
    fun `rotate turns the clip a quarter at a time and wraps after four taps`() = draftTest(mainOnly()) {
        select("a")
        val angles = List(4) {
            chip(SubAction.ADJUST_ROTATE)
            project.clip("a")!!.transform.rotationDegrees
        }
        assertEquals(listOf(90f, 180f, 270f, 0f), angles)
    }

    @Test
    fun `flip toggles each axis on its own and the chip shows when it is on`() = draftTest(mainOnly()) {
        select("a")
        chip(SubAction.ADJUST_FLIP_H)
        assertTrue(project.clip("a")!!.transform.flipHorizontal)
        assertFalse(project.clip("a")!!.transform.flipVertical)
        assertTrue(chipState(SubAction.ADJUST_FLIP_H).checked)
        assertFalse(chipState(SubAction.ADJUST_FLIP_V).checked)

        chip(SubAction.ADJUST_FLIP_V)
        chip(SubAction.ADJUST_FLIP_H)
        assertFalse(project.clip("a")!!.transform.flipHorizontal)
        assertTrue(project.clip("a")!!.transform.flipVertical)
    }

    @Test
    fun `mute toggles the clip sound and the chip shows it`() = draftTest(mainOnly()) {
        select("a")
        assertFalse(chipState(SubAction.AUDIO_MUTE).checked)
        chip(SubAction.AUDIO_MUTE)
        assertTrue(project.clip("a")!!.muted)
        assertTrue(chipState(SubAction.AUDIO_MUTE).checked)
        chip(SubAction.AUDIO_MUTE)
        assertFalse(project.clip("a")!!.muted)
    }

    @Test
    fun `mute on a silent clip explains that it has no audio`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC, hasAudio = false))),
    ) {
        select("a")
        chip(SubAction.AUDIO_MUTE)
        assertEquals(ActionReasons.NO_AUDIO, lastMessage())
        assertFalse(project.clip("a")!!.muted)
    }

    @Test
    fun `speed chips retime the clip and mark the active one`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        select("a")
        assertTrue(chipState(SubAction.SPEED_NORMAL).checked)

        chip(SubAction.SPEED_HALF)
        assertEquals(0.5f, project.clip("a")!!.speed)
        assertEquals(8 * SEC, project.clip("a")!!.durationUs)
        assertTrue(chipState(SubAction.SPEED_HALF).checked)

        chip(SubAction.SPEED_DOUBLE)
        assertEquals(2 * SEC, project.clip("a")!!.durationUs)
        assertTrue(chipState(SubAction.SPEED_DOUBLE).checked)

        chip(SubAction.SPEED_NORMAL)
        assertEquals(4 * SEC, project.clip("a")!!.durationUs)
        assertFalse(chipState(SubAction.SPEED_HALF).checked)
    }

    @Test
    fun `custom speed opens the speed panel and expands its tool without touching the clip`() = draftTest(mainOnly()) {
        select("a")
        val before = project
        chip(SubAction.SPEED_CUSTOM)
        assertEquals(EditorPanel.SPEED, state.panel)
        assertEquals(PrimaryTool.SPEED, state.expandedTool)
        assertEquals(before, project)
        assertFalse(state.canUndo)
    }

    // ---- trim chips -------------------------------------------------------------------------------------------

    @Test
    fun `trim start keeps the later part and parks the playhead on its first frame`() = draftTest(mainOnly()) {
        select("a")
        seek(3 * SEC)
        chip(SubAction.TRIM_START_TO_PLAYHEAD)
        val clip = project.clip("a")!!
        assertEquals(3 * SEC, clip.sourceInUs)
        assertEquals(0L, clip.startInTimelineUs)
        assertEquals(5 * SEC, clip.durationUs)
        assertEquals(0L, playheadUs)
    }

    @Test
    fun `trim end keeps the earlier part and leaves the playhead where it was`() = draftTest(mainOnly()) {
        select("a")
        seek(3 * SEC)
        chip(SubAction.TRIM_END_TO_PLAYHEAD)
        val clip = project.clip("a")!!
        assertEquals(0L, clip.sourceInUs)
        assertEquals(3 * SEC, clip.sourceOutUs)
        assertEquals(3 * SEC, playheadUs)
    }

    @Test
    fun `reset trim restores the whole media range in one undo step`() = draftTest(mainOnly()) {
        select("a")
        seek(3 * SEC)
        chip(SubAction.TRIM_START_TO_PLAYHEAD)
        seek(2 * SEC)
        chip(SubAction.TRIM_END_TO_PLAYHEAD)
        assertEquals(3 * SEC, project.clip("a")!!.sourceInUs)
        assertEquals(5 * SEC, project.clip("a")!!.sourceOutUs)

        chip(SubAction.TRIM_RESET)
        assertEquals(0L, project.clip("a")!!.sourceInUs)
        assertEquals(8 * SEC, project.clip("a")!!.sourceOutUs)
        assertEquals("Reset trim", state.undoLabel)

        send(EditorIntent.Undo)
        assertEquals(3 * SEC, project.clip("a")!!.sourceInUs)
        assertEquals(5 * SEC, project.clip("a")!!.sourceOutUs)
    }

    @Test
    fun `reset trim on an untouched clip says it is not trimmed`() = draftTest(mainOnly()) {
        select("a")
        chip(SubAction.TRIM_RESET)
        assertEquals(ActionReasons.NOT_TRIMMED, lastMessage())
        assertFalse(state.canUndo)
    }

    // ---- fit, fill, reset adjustments -------------------------------------------------------------------------

    private fun portraitWith(overlay: Clip): Project =
        projectOf(listOf(vclip("a", 0, 8 * SEC)), overlayTrack("ov", 1, overlay)).copy(aspectRatio = AspectRatio.R9_16)

    @Test
    fun `fill and fit centre a landscape overlay on a portrait canvas and keep its opacity`() = draftTest(
        portraitWith(vclip("o", 1 * SEC, 4 * SEC).copy(transform = Transform(x = 0.2f, y = -0.1f, scale = 0.5f, opacity = 0.7f))),
    ) {
        select("o")
        chip(SubAction.OVERLAY_FILL)
        var transform = project.clip("o")!!.transform
        assertEquals(0f, transform.x)
        assertEquals(0f, transform.y)
        assertEquals(3.1605f, transform.scale, 0.001f)
        assertEquals(0.7f, transform.opacity)

        chip(SubAction.OVERLAY_FIT)
        transform = project.clip("o")!!.transform
        assertEquals(1f, transform.scale, 0.0001f)
        assertEquals(0f, transform.x)
        assertEquals(0.7f, transform.opacity)
    }

    @Test
    fun `fit on a clip without a picture says so`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), textTrack("t", 1, tclip("x", 0, 3 * SEC))),
        actionBar = enabledBar(SubAction.OVERLAY_FIT),
    ) {
        select("x")
        chip(SubAction.OVERLAY_FIT)
        assertEquals("This clip has no picture to fit.", lastMessage())
        assertFalse(state.canUndo)
    }

    private val tweaked: Clip = vclip("a", 0, 8 * SEC).copy(
        speed = 2f,
        transform = Transform(
            x = 0.2f,
            y = -0.1f,
            scale = 1.5f,
            rotationDegrees = 90f,
            opacity = 0.6f,
            flipHorizontal = true,
            flipVertical = true,
            crop = CropRect(0.1f, 0.1f, 0.9f, 0.9f),
        ),
        effects = ClipEffects(ColorAdjustments(brightness = 0.3f, vignette = 0.2f), FilterSelection("vivid", 0.8f)),
    )

    @Test
    fun `reset adjustments clears colour and geometry but keeps opacity filter and speed as one step`() =
        draftTest(projectOf(listOf(tweaked))) {
            select("a")
            chip(SubAction.ADJUST_RESET)
            val clip = project.clip("a")!!
            assertEquals(Transform.IDENTITY.copy(opacity = 0.6f), clip.transform)
            assertEquals(ColorAdjustments.NONE, clip.effects.adjustments)
            assertEquals(FilterSelection("vivid", 0.8f), clip.effects.filter)
            assertEquals(2f, clip.speed)
            assertEquals("Reset adjustments", state.undoLabel)
            assertFalse("nothing is left for a second reset", chipState(SubAction.ADJUST_RESET).enabled)

            send(EditorIntent.Undo)
            assertEquals(tweaked, project.clip("a"))
            assertFalse(state.canUndo)
        }

    @Test
    fun `reset adjustments is off when only opacity filter and speed are set`() = draftTest(
        projectOf(
            listOf(
                vclip("a", 0, 8 * SEC).copy(
                    speed = 2f,
                    transform = Transform(opacity = 0.5f),
                    effects = ClipEffects(filter = FilterSelection("noir", 1f)),
                ),
            ),
        ),
    ) {
        select("a")
        val reset = chipState(SubAction.ADJUST_RESET)
        assertFalse(reset.enabled)
        assertEquals(ActionReasons.NOTHING_TO_RESET, reset.disabledReason)
        chip(SubAction.ADJUST_RESET)
        assertEquals(ActionReasons.NOTHING_TO_RESET, lastMessage())
        assertFalse(state.canUndo)
    }

    @Test
    fun `remove filter resets only the filter choice`() = draftTest(projectOf(listOf(tweaked))) {
        select("a")
        chip(SubAction.EFFECT_REMOVE)
        val clip = project.clip("a")!!
        assertEquals(FilterSelection(), clip.effects.filter)
        assertEquals(tweaked.effects.adjustments, clip.effects.adjustments)
        assertEquals(tweaked.transform, clip.transform)
    }

    // ---- panels -----------------------------------------------------------------------------------------------

    @Test
    fun `panel chips open their panel and expand their tool and closing the panel keeps the tool open`() = draftTest(mainOnly()) {
        select("a")
        chip(SubAction.ADJUST_COLOR)
        assertEquals(EditorPanel.COLOR, state.panel)
        assertEquals(PrimaryTool.ADJUST, state.expandedTool)

        send(EditorIntent.ClosePanel)
        assertNull(state.panel)
        assertEquals(PrimaryTool.ADJUST, state.expandedTool)
    }

    @Test
    fun `each panel chip opens its own panel under the tool that owns it`() = draftTest(mainOnly()) {
        select("a")
        val expected = mapOf(
            SubAction.OVERLAY_OPACITY to EditorPanel.OPACITY,
            SubAction.OVERLAY_BLEND to EditorPanel.BLEND,
            SubAction.AUDIO_VOLUME to EditorPanel.VOLUME,
            SubAction.AUDIO_FADE to EditorPanel.FADE,
            SubAction.ADJUST_COLOR to EditorPanel.COLOR,
            SubAction.ADJUST_CROP to EditorPanel.CROP,
            SubAction.ADJUST_CANVAS to EditorPanel.CANVAS,
            SubAction.SPEED_CUSTOM to EditorPanel.SPEED,
            SubAction.EFFECT_FILTERS to EditorPanel.FILTERS,
        )
        expected.forEach { (action, panel) ->
            chip(action)
            assertEquals("panel for $action", panel, state.panel)
            assertEquals("tool for $action", action.tool, state.expandedTool)
        }
    }

    @Test
    fun `the canvas panel opens without a selected clip`() = draftTest(mainOnly()) {
        chip(SubAction.ADJUST_CANVAS)
        assertEquals(EditorPanel.CANVAS, state.panel)
        assertEquals(PrimaryTool.ADJUST, state.expandedTool)
    }

    @Test
    fun `text chips open the text panels for a text clip and refuse other clips`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), textTrack("t", 1, tclip("x", 0, 3 * SEC))),
    ) {
        select("a")
        chip(SubAction.TEXT_EDIT)
        assertEquals(ActionReasons.SELECT_TEXT, lastMessage())
        assertNull(state.panel)

        select("x")
        chip(SubAction.TEXT_EDIT)
        assertEquals(EditorPanel.TEXT_EDITOR, state.panel)
        chip(SubAction.TEXT_ANIMATION)
        assertEquals(EditorPanel.TEXT_ANIMATION, state.panel)
        assertEquals(PrimaryTool.TEXT, state.expandedTool)
    }

    // ---- text, audio, pickers ---------------------------------------------------------------------------------

    @Test
    fun `add text creates a three second clip at the playhead selects it and opens the editor`() =
        draftTest(projectOf(listOf(vclip("a", 0, 6 * SEC)))) {
            seek(1 * SEC)
            chip(SubAction.TEXT_ADD)
            val track = project.tracksOf(TrackType.TEXT).single()
            val clip = track.clips.single()
            assertTrue(clip.isText)
            assertEquals(1 * SEC, clip.startInTimelineUs)
            assertEquals(StudioLimits.DEFAULT_TEXT_DURATION_US, clip.durationUs)
            assertEquals(Selection(track.id, clip.id), state.selection)
            assertEquals(EditorPanel.TEXT_EDITOR, state.panel)
            assertEquals(PrimaryTool.TEXT, state.expandedTool)
            assertEquals("Add text", state.undoLabel)

            send(EditorIntent.Undo)
            assertTrue("the track and the clip go together", project.tracksOf(TrackType.TEXT).isEmpty())
        }

    @Test
    fun `add text at the end of a nearly full project is shortened and says so`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_599 * SEC))),
    ) {
        seek(3_598 * SEC)
        chip(SubAction.TEXT_ADD)
        val clip = project.tracksOf(TrackType.TEXT).single().clips.single()
        assertEquals(2 * SEC, clip.durationUs)
        assertEquals("Shortened to fit the 60:00 project limit.", lastMessage())
        assertTrue(HapticKind.LIMIT_REACHED in haptics())
        assertEquals(EditorPanel.TEXT_EDITOR, state.panel)
    }

    @Test
    fun `extract audio mutes the video selects the new audio clip and is one undo step`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
    ) {
        select("a")
        chip(SubAction.AUDIO_EXTRACT)
        val audioTrack = project.audioTracks.single()
        val audio = audioTrack.clips.single()
        val video = project.clip("a")!!
        assertTrue(video.muted)
        assertFalse(audio.muted)
        assertEquals(video.media, audio.media)
        assertEquals(video.sourceInUs, audio.sourceInUs)
        assertEquals(video.sourceOutUs, audio.sourceOutUs)
        assertEquals(video.startInTimelineUs, audio.startInTimelineUs)
        assertEquals(Selection(audioTrack.id, audio.id), state.selection)

        send(EditorIntent.Undo)
        assertTrue(project.audioTracks.isEmpty())
        assertFalse(project.clip("a")!!.muted)
    }

    @Test
    fun `extract audio from a silent clip explains that it has no audio`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC, hasAudio = false))),
    ) {
        select("a")
        chip(SubAction.AUDIO_EXTRACT)
        assertEquals(ActionReasons.NO_AUDIO, lastMessage())
        assertTrue(project.audioTracks.isEmpty())
    }

    @Test
    fun `the add chips ask the host for the matching picker`() = vmTest {
        chip(SubAction.MEDIA_APPEND)
        chip(SubAction.MEDIA_INSERT)
        chip(SubAction.OVERLAY_ADD)
        chip(SubAction.AUDIO_ADD_MUSIC)
        assertEquals(
            listOf(PickerKind.VIDEOS_APPEND, PickerKind.VIDEOS_AT_PLAYHEAD, PickerKind.OVERLAY_VIDEO, PickerKind.AUDIO_FILE),
            pickers(),
        )
    }

    @Test
    fun `adding media to a locked main track explains it and opens no picker`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))).let { p ->
            p.copy(tracks = p.tracks.map { if (it.isMain) it.copy(locked = true) else it })
        },
    ) {
        chip(SubAction.MEDIA_APPEND)
        assertEquals(ActionReasons.TRACK_LOCKED, lastMessage())
        assertTrue(pickers().isEmpty())
    }

    @Test
    fun `adding media to a full project says the limit was reached`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_600 * SEC))),
    ) {
        chip(SubAction.MEDIA_INSERT)
        assertEquals(ActionReasons.CAP_REACHED, lastMessage())
        assertTrue(pickers().isEmpty())
    }

    // ---- locked tracks and refused edits ----------------------------------------------------------------------

    @Test
    fun `a chip on a clip of a locked track says the track is locked`() = draftTest(overlayProject(locked = true)) {
        select("o")
        chip(SubAction.DELETE)
        assertEquals(ActionReasons.TRACK_LOCKED, lastMessage())
        assertEquals(1, project.track("ov")!!.clips.size)
    }

    @Test
    fun `an edit on a locked track is refused with the track name`() = draftTest(overlayProject(locked = true)) {
        send(EditorIntent.Edit(SetClipVolume("o", 0.5f)))
        assertEquals("\u201COverlay 1\u201D is locked. Unlock it to edit.", lastMessage())
        assertEquals(1f, project.clip("o")!!.volume)
    }

    @Test
    fun `a locked track can still be unlocked`() = draftTest(overlayProject(locked = true)) {
        send(EditorIntent.Edit(SetTrackFlags("ov", locked = false)))
        assertFalse(project.track("ov")!!.locked)
        assertTrue(messages().isEmpty())
    }

    @Test
    fun `a blend mode the renderer cannot draw is refused with a clear reason`() = draftTest(overlayProject()) {
        send(EditorIntent.Edit(SetClipBlendMode("o", BlendMode.SCREEN)))
        assertEquals("Screen blending isn't supported yet.", lastMessage())
        assertEquals(BlendMode.NORMAL, project.clip("o")!!.blendMode)
    }

    // ---- timeline gestures that arrive as edits ---------------------------------------------------------------

    @Test
    fun `moving an overlay clip arrives as an edit and is one undo step`() = draftTest(overlayProject()) {
        send(EditorIntent.Edit(MoveClip("o", "ov", 2 * SEC)))
        assertEquals(2 * SEC, project.clip("o")!!.startInTimelineUs)
        assertEquals("Move clip", state.undoLabel)

        send(EditorIntent.Undo)
        assertEquals(1 * SEC, project.clip("o")!!.startInTimelineUs)
    }

    @Test
    fun `an overlay clip can move to another overlay track`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 8 * SEC)),
            overlayTrack("ov1", 1, vclip("o", 1 * SEC, 2 * SEC)),
            overlayTrack("ov2", 2),
        ),
    ) {
        send(EditorIntent.Edit(MoveClip("o", "ov2", 1 * SEC)))
        assertEquals("ov2", project.trackOf("o")!!.id)
        assertTrue(project.track("ov1")!!.clips.isEmpty())
    }

    @Test
    fun `moving a main track clip is refused because that track is reordered instead`() = draftTest(twoMain()) {
        send(EditorIntent.Edit(MoveClip("a", Project.MAIN_TRACK_ID, 2 * SEC)))
        assertEquals("Clips on the main track are reordered, not moved.", lastMessage())
        assertEquals(0L, project.clip("a")!!.startInTimelineUs)
    }

    @Test
    fun `reordering the main track moves the clip and packs the rest without gaps`() = draftTest(twoMain()) {
        send(EditorIntent.Edit(ReorderMainClip("a", 1)))
        assertEquals(listOf("b", "a"), project.mainClips.map { it.id })
        assertEquals(listOf(0L, 3 * SEC), project.mainClips.map { it.startInTimelineUs })

        send(EditorIntent.Undo)
        assertEquals(listOf("a", "b"), project.mainClips.map { it.id })
    }

    @Test
    fun `a move onto another clip is refused as an overlap`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 8 * SEC)),
            overlayTrack("ov", 1, vclip("o1", 0, 2 * SEC), vclip("o2", 3 * SEC, 2 * SEC)),
        ),
    ) {
        send(EditorIntent.Edit(MoveClip("o2", "ov", 1 * SEC)))
        assertTrue(lastMessage()!!.startsWith("Another clip is already there."))
        assertEquals(3 * SEC, project.clip("o2")!!.startInTimelineUs)
    }

    @Test
    fun `moving a clip before the start of the project is refused`() = draftTest(overlayProject()) {
        send(EditorIntent.Edit(MoveClip("o", "ov", -1L)))
        assertTrue(lastMessage()!!.contains("can't start before"))
        assertEquals(1 * SEC, project.clip("o")!!.startInTimelineUs)
    }

    @Test
    fun `moving a clip to a track of another kind is refused`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 8 * SEC)),
            overlayTrack("ov", 1, vclip("o", 1 * SEC, 2 * SEC)),
            audioTrack("au", 0),
        ),
    ) {
        send(EditorIntent.Edit(MoveClip("o", "au", 1 * SEC)))
        assertTrue(lastMessage()!!.startsWith("That clip can't go on this kind of track."))
        assertEquals("ov", project.trackOf("o")!!.id)
    }

    @Test
    fun `an accessibility trim arrives as an edit and is checked against the source`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC, mediaDurationUs = 8 * SEC))),
    ) {
        send(EditorIntent.Edit(TrimClip("a", TrimEdge.END, 6 * SEC)))
        assertEquals(6 * SEC, project.clip("a")!!.sourceOutUs)
        assertTrue(messages().isEmpty())

        send(EditorIntent.Edit(TrimClip("a", TrimEdge.END, 9 * SEC)))
        assertTrue(lastMessage()!!.startsWith("That goes beyond the original media."))
        assertEquals(6 * SEC, project.clip("a")!!.sourceOutUs)
    }

    @Test
    fun `a trim that would push the project past the limit is refused with a haptic`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_595 * SEC, mediaDurationUs = 3_700 * SEC))),
    ) {
        send(EditorIntent.Edit(TrimClip("a", TrimEdge.END, 3_650 * SEC)))
        assertEquals(3_595 * SEC, project.totalDurationUs)
        assertTrue(lastMessage()!!.contains("60:00"))
        assertEquals(listOf(HapticKind.LIMIT_REACHED), haptics())
    }
}
