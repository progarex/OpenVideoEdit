package org.libreframe.app.studio.presentation

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.AddClip
import org.libreframe.app.studio.domain.edit.DeleteClip
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.SetClipMuted
import org.libreframe.app.studio.domain.edit.SetClipVolume
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import org.libreframe.app.studio.media.PreviewStatus

/** Restore, selection, panels, plain edits, live previews, trim drags and chip guarding on a fake-backed ViewModel. */
class EditorViewModelTest : ViewModelTestBase() {

    private fun overlayProject() = projectOf(
        listOf(vclip("a", 0, 8 * SEC)),
        overlayTrack("ov", 1, vclip("o", 1 * SEC, 4 * SEC)),
    )

    private fun barWith(action: SubAction, enabled: Boolean, reason: String?): (EditorUiState, Long) -> List<ToolState> =
        { _, _ -> listOf(ToolState(action.tool, expanded = false, subActions = listOf(SubActionState(action, enabled, reason)))) }

    // ---- restore -------------------------------------------------------------------------------------------

    @Test
    fun `a fresh start opens an empty project without a draft banner`() = vmTest {
        assertTrue(project.isEmpty)
        assertFalse(state.draftRestored)
        assertEquals(Selection.None, state.selection)
        assertEquals(listOf(emptySet<String>()), rig.prunes)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a saved draft is restored flagged and not written straight back`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 3 * SEC))),
    ) {
        assertEquals(listOf("a", "b"), project.mainClips.map { it.id })
        assertTrue(state.draftRestored)
        assertEquals(Selection.None, state.selection)
        assertEquals(0L, playheadUs)
        assertFalse(state.canUndo)
        assertEquals(listOf(setOf("file:///a.mp4", "file:///b.mp4")), rig.prunes)
        advance(10_000)
        assertTrue(rig.store.saved.isEmpty())
    }

    @Test
    fun `an empty saved draft is not flagged as restored`() = draftTest(projectOf()) {
        assertFalse(state.draftRestored)
        assertEquals(listOf(emptySet<String>()), rig.prunes)
    }

    @Test
    fun `a new library project takes the id it was opened with`() = vmTest(setup = { projectId = "lib-new" }) {
        assertTrue(project.isEmpty)
        assertEquals("lib-new", project.id)
        assertFalse(state.draftRestored)
    }

    @Test
    fun `opening a saved library project is not announced as a restored draft`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        setup = { projectId = "lib-1" },
    ) {
        assertEquals(listOf("a"), project.mainClips.map { it.id })
        assertFalse(state.draftRestored)
    }

    @Test
    fun `an unreadable draft starts a new project and says the damaged file was kept`() = vmTest(
        setup = { store.loadResult = ProjectLoadResult.Unreadable("bad json", "draft.json.damaged") },
    ) {
        assertTrue(project.isEmpty)
        assertEquals(
            "Your last draft couldn't be opened, so a new project was started. " +
                "The damaged draft was kept aside, not deleted.",
            lastMessage(),
        )
        assertTrue("recordings the damaged draft may reference must not be pruned", rig.prunes.isEmpty())
    }

    @Test
    fun `an unreadable draft without a kept copy gets the short message`() = vmTest(
        setup = { store.loadResult = ProjectLoadResult.Unreadable("bad json", null) },
    ) {
        assertEquals("Your last draft couldn't be opened, so a new project was started.", lastMessage())
    }

    @Test
    fun `a draft from a newer version is left alone and reported`() = vmTest(
        setup = { store.loadResult = ProjectLoadResult.NewerSchema(99) },
    ) {
        assertTrue(project.isEmpty)
        assertTrue(lastMessage()!!.contains("newer version of Corto"))
        assertTrue(lastMessage()!!.contains("kept, not deleted"))
        assertTrue(rig.prunes.isEmpty())
        assertEquals(0, rig.store.clearCount)
    }

    @Test
    fun `a failing load is treated like an unreadable draft`() = vmTest(
        setup = { store.loadThrows = IllegalStateException("io") },
    ) {
        assertTrue(project.isEmpty)
        assertEquals("Your last draft couldn't be opened, so a new project was started.", lastMessage())
        assertTrue(rig.prunes.isEmpty())
    }

    @Test
    fun `intents sent before the draft has loaded apply to the restored project`() {
        val gate = CompletableDeferred<Unit>()
        val saved = projectOf(listOf(vclip("a", 0, 4 * SEC)), name = "Old name")
        vmTest(setup = { store.loadGate = gate; store.loadResult = ProjectLoadResult.Loaded(saved) }) {
            send(EditorIntent.Rename("Trip"))
            assertEquals("Untitled", project.name)
            gate.complete(Unit)
            settle()
            assertEquals("Trip", project.name)
            assertEquals(listOf("a"), project.mainClips.map { it.id })
        }
    }

    @Test
    fun `sources that can no longer be opened are flagged after a restore`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 3 * SEC))),
        setup = { probe.unreadable += "file:///b.mp4" },
    ) {
        assertEquals(setOf("file:///b.mp4"), state.missingSources)
        send(EditorIntent.Edit(DeleteClip("b")))
        assertTrue(state.missingSources.isEmpty())
    }

    @Test
    fun `the preview engine is created once exposed to the UI and released with the model`() = vmTest {
        assertEquals(1, rig.previewsCreated)
        assertSame(preview.player, vm.previewPlayer.value)
        assertFalse(preview.released)
        rig.modelStore.clear()
        assertTrue(preview.released)
    }

    // ---- selection, tools, panels, zoom ---------------------------------------------------------------------

    @Test
    fun `selecting a clip uses its real track even when the intent names another`() = draftTest(overlayProject()) {
        send(EditorIntent.SelectClip("main", "o"))
        assertEquals(Selection("ov", "o"), state.selection)
    }

    @Test
    fun `selecting a clip that does not exist is ignored`() = draftTest(overlayProject()) {
        send(EditorIntent.SelectClip("main", "ghost"))
        assertEquals(Selection.None, state.selection)
    }

    @Test
    fun `selecting a track clears the clip and closes clip panels`() = draftTest(overlayProject()) {
        select("o")
        chip(SubAction.OVERLAY_OPACITY)
        assertEquals(EditorPanel.OPACITY, state.panel)
        send(EditorIntent.SelectTrack("ov"))
        assertEquals(Selection("ov", null), state.selection)
        assertNull(state.panel)
    }

    @Test
    fun `selecting an unknown track is ignored`() = draftTest(overlayProject()) {
        select("o")
        send(EditorIntent.SelectTrack("ghost"))
        assertEquals(Selection("ov", "o"), state.selection)
    }

    @Test
    fun `clearing the selection closes clip panels`() = draftTest(overlayProject()) {
        select("o")
        chip(SubAction.OVERLAY_BLEND)
        assertEquals(EditorPanel.BLEND, state.panel)
        send(EditorIntent.ClearSelection)
        assertEquals(Selection.None, state.selection)
        assertNull(state.panel)
    }

    @Test
    fun `choosing another tool closes a panel that belongs to the previous one`() = draftTest(overlayProject()) {
        select("o")
        chip(SubAction.OVERLAY_OPACITY)
        assertEquals(PrimaryTool.OVERLAY, state.expandedTool)
        send(EditorIntent.ToggleTool(PrimaryTool.ADJUST))
        assertEquals(PrimaryTool.ADJUST, state.expandedTool)
        assertNull(state.panel)
    }

    @Test
    fun `choosing the open tool again collapses the strip and its panel`() = draftTest(overlayProject()) {
        select("o")
        chip(SubAction.OVERLAY_OPACITY)
        send(EditorIntent.ToggleTool(PrimaryTool.OVERLAY))
        assertNull(state.expandedTool)
        assertNull(state.panel)
        send(EditorIntent.ToggleTool(PrimaryTool.OVERLAY))
        assertEquals(PrimaryTool.OVERLAY, state.expandedTool)
    }

    @Test
    fun `zoom is clamped and ignores NaN`() = vmTest {
        send(EditorIntent.SetZoom(1_000f))
        assertEquals(EditorUiState.MAX_DP_PER_SECOND, state.dpPerSecond, 0f)
        send(EditorIntent.SetZoom(1f))
        assertEquals(EditorUiState.MIN_DP_PER_SECOND, state.dpPerSecond, 0f)
        send(EditorIntent.SetZoom(120f))
        send(EditorIntent.SetZoom(Float.NaN))
        assertEquals(120f, state.dpPerSecond, 0f)
    }

    @Test
    fun `a preview error is shown once and stays dismissed until it changes`() = vmTest {
        preview.emit(PreviewStatus(error = "Can't play this video."))
        assertEquals("Can't play this video.", state.previewError)
        send(EditorIntent.DismissPreviewError)
        assertNull(state.previewError)
        preview.emit(PreviewStatus(error = "Can't play this video.", isReady = true))
        assertNull("the same error must not pop up again", state.previewError)
        preview.emit(PreviewStatus(error = "Another problem."))
        assertEquals("Another problem.", state.previewError)
    }

    @Test
    fun `a preview notice is shown while the engine reports it and cleared when it goes away`() = vmTest {
        val notice = "Overlay video layers appear in the exported video, not in this preview."
        preview.emit(PreviewStatus(isReady = true, notice = notice))
        assertEquals(notice, state.previewNotice)
        preview.emit(PreviewStatus(isReady = true, isPlaying = true, notice = notice))
        assertEquals(notice, state.previewNotice)
        preview.emit(PreviewStatus(isReady = true))
        assertNull(state.previewNotice)
    }

    // ---- plain edits ----------------------------------------------------------------------------------------

    @Test
    fun `an edit updates the project the preview and the undo labels`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        preview.calls.clear()
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        assertTrue(project.clip("a")!!.muted)
        assertEquals(listOf("setProject"), preview.calls)
        assertTrue(state.canUndo)
        assertFalse(state.canRedo)
        assertEquals("Mute clip", state.undoLabel)

        send(EditorIntent.Undo)
        assertFalse(project.clip("a")!!.muted)
        assertFalse(state.canUndo)
        assertTrue(state.canRedo)
        assertEquals("Mute clip", state.redoLabel)

        send(EditorIntent.Redo)
        assertTrue(project.clip("a")!!.muted)
        assertEquals(listOf("setProject", "setProject", "setProject"), preview.calls)
        assertSame(project, preview.projects.last())
    }

    @Test
    fun `a rejected edit explains why and changes nothing`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        val before = project
        preview.calls.clear()
        send(EditorIntent.Edit(RejectingCommand(Rejection.ClipNotFound("zz"))))
        assertSame(before, project)
        assertEquals("That clip no longer exists.", lastMessage())
        assertFalse(state.canUndo)
        assertTrue(preview.calls.isEmpty())
        assertTrue(haptics().isEmpty())
    }

    @Test
    fun `an edit that would pass the project limit is refused with a haptic`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_590 * SEC))),
    ) {
        send(EditorIntent.Edit(AddClip(Project.MAIN_TRACK_ID, vclip("big", 3_590 * SEC, 20 * SEC))))
        assertEquals(listOf("a"), project.mainClips.map { it.id })
        assertEquals(RejectionCopy.message(Rejection.DurationCapExceeded(3_610 * SEC, 3_590 * SEC)), lastMessage())
        assertTrue(lastMessage()!!.contains("60:00"))
        assertEquals(listOf(HapticKind.LIMIT_REACHED), haptics())
    }

    @Test
    fun `a command that throws is contained and leaves the project alone`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        val before = project
        send(EditorIntent.Edit(ExplodingCommand()))
        assertSame(before, project)
        assertEquals("Something went wrong with that change. Your project was not modified.", lastMessage())
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        assertTrue("the editor keeps working afterwards", project.clip("a")!!.muted)
    }

    @Test
    fun `the live override is cleared only after the preview has the new project`() = draftTest(overlayProject()) {
        send(EditorIntent.LiveUpdate("o", LiveClipParams(volume = 0.5f)))
        assertEquals("setLive:o:set", preview.calls.last())
        preview.calls.clear()
        send(EditorIntent.Edit(SetClipVolume("o", 0.5f)))
        assertEquals(listOf("setProject", "setLive:o:null"), preview.calls)
        assertEquals(0.5f, project.clip("o")!!.volume, 0f)
    }

    @Test
    fun `live updates for a clip that is gone are ignored`() = draftTest(overlayProject()) {
        preview.calls.clear()
        send(EditorIntent.LiveUpdate("ghost", LiveClipParams(volume = 0.5f)))
        assertTrue(preview.calls.isEmpty())
    }

    @Test
    fun `a live update cleared by the panel is not cleared again after the edit`() = draftTest(overlayProject()) {
        preview.calls.clear()
        send(EditorIntent.LiveUpdate("o", LiveClipParams(volume = 0.5f)), EditorIntent.LiveUpdate("o", null))
        assertEquals(listOf("setLive:o:set", "setLive:o:null"), preview.calls)
        preview.calls.clear()
        send(EditorIntent.Edit(SetClipVolume("o", 0.5f)))
        assertEquals(listOf("setProject"), preview.calls)
    }

    @Test
    fun `a rejected edit also drops the live override`() = draftTest(overlayProject()) {
        send(EditorIntent.LiveUpdate("o", LiveClipParams(volume = 0.5f)))
        preview.calls.clear()
        send(EditorIntent.Edit(RejectingCommand(Rejection.ClipNotFound("o"))))
        assertEquals(listOf("setLive:o:null"), preview.calls)
    }

    @Test
    fun `renaming trims the name and an unchanged name makes no history`() = vmTest {
        send(EditorIntent.Rename("  Summer trip  "))
        assertEquals("Summer trip", project.name)
        send(EditorIntent.Rename("Summer trip"))
        send(EditorIntent.Undo)
        assertEquals("Untitled", project.name)
        assertFalse("only one rename was recorded", state.canUndo)
    }

    @Test
    fun `renaming to a blank name is refused with a reason`() = vmTest {
        send(EditorIntent.Rename("Trip"))
        send(EditorIntent.Rename("   "))
        assertEquals("Trip", project.name)
        assertEquals("The project needs a name.", lastMessage())
    }

    @Test
    fun `adding a track selects it`() = vmTest {
        send(EditorIntent.AddTrack(TrackType.OVERLAY_VIDEO))
        val added = project.tracks.last()
        assertEquals(TrackType.OVERLAY_VIDEO, added.type)
        assertEquals(Selection(added.id, null), state.selection)
        assertTrue(state.canUndo)
    }

    @Test
    fun `a second main track and a fifth text track are refused`() = vmTest {
        send(EditorIntent.AddTrack(TrackType.VIDEO))
        assertEquals(RejectionCopy.message(Rejection.LayerLimit(TrackType.VIDEO, 1)), lastMessage())
        repeat(StudioLimits.MAX_TEXT_TRACKS) { send(EditorIntent.AddTrack(TrackType.TEXT)) }
        val tracks = project.tracks.size
        val selected = state.selection
        clearEffects()
        send(EditorIntent.AddTrack(TrackType.TEXT))
        assertEquals(tracks, project.tracks.size)
        assertEquals(selected, state.selection)
        assertEquals(RejectionCopy.message(Rejection.LayerLimit(TrackType.TEXT, StudioLimits.MAX_TEXT_TRACKS)), lastMessage())
    }

    @Test
    fun `undo drops a selection that no longer exists`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        send(EditorIntent.Edit(AddClip(Project.MAIN_TRACK_ID, vclip("b", 4 * SEC, 2 * SEC))))
        select("b")
        assertEquals(Selection(Project.MAIN_TRACK_ID, "b"), state.selection)
        send(EditorIntent.Undo)
        assertEquals(Selection.None, state.selection)
    }

    // ---- trim handles ----------------------------------------------------------------------------------------

    @Test
    fun `dragging a trim handle only previews until it is released`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC, mediaDurationUs = 8 * SEC)))) {
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 5 * SEC, DragPhase.START))
        assertEquals(TrimPreview("file:///a.mp4", 5 * SEC), state.trimPreview)
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 6 * SEC, DragPhase.MOVE))
        assertEquals(TrimPreview("file:///a.mp4", 6 * SEC), state.trimPreview)
        assertEquals(4 * SEC, project.totalDurationUs)
        assertFalse(state.canUndo)
    }

    @Test
    fun `releasing a trim handle trims once as a single undo step`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC, mediaDurationUs = 8 * SEC)))) {
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 5 * SEC, DragPhase.START))
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 6 * SEC, DragPhase.MOVE))
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 6 * SEC, DragPhase.END))
        assertNull(state.trimPreview)
        assertEquals(6 * SEC, project.totalDurationUs)
        send(EditorIntent.Undo)
        assertEquals(4 * SEC, project.totalDurationUs)
        assertFalse(state.canUndo)
    }

    @Test
    fun `releasing a trim handle beyond the source is refused with a reason`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 10 * SEC, DragPhase.END))
        assertEquals(4 * SEC, project.totalDurationUs)
        assertTrue(lastMessage()!!.startsWith("That goes beyond the original media."))
        assertNull(state.trimPreview)
    }

    @Test
    fun `cancelling a trim drag changes nothing`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC, mediaDurationUs = 8 * SEC)))) {
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 6 * SEC, DragPhase.START))
        send(EditorIntent.TrimDrag("a", TrimEdge.END, 6 * SEC, DragPhase.CANCEL))
        assertNull(state.trimPreview)
        assertEquals(4 * SEC, project.totalDurationUs)
        assertFalse(state.canUndo)
    }

    // ---- chips -----------------------------------------------------------------------------------------------

    @Test
    fun `a disabled chip shows its reason instead of acting`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        actionBar = barWith(SubAction.AUDIO_MUTE, enabled = false, reason = "Nothing to mute here"),
    ) {
        select("a")
        chip(SubAction.AUDIO_MUTE)
        assertEquals("Nothing to mute here", lastMessage())
        assertFalse(project.clip("a")!!.muted)
    }

    @Test
    fun `a disabled chip without a reason uses the fallback message`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        actionBar = barWith(SubAction.AUDIO_MUTE, enabled = false, reason = null),
    ) {
        select("a")
        chip(SubAction.AUDIO_MUTE)
        assertEquals("That isn't available right now.", lastMessage())
    }

    @Test
    fun `the real action bar explains a chip that needs a selection`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)))) {
        chip(SubAction.SPLIT_AT_PLAYHEAD)
        assertEquals(ActionReasons.SELECT_CLIP, lastMessage())
        assertEquals(1, project.mainClips.size)
    }
}
