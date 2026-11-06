package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.DeleteTrack
import org.libreframe.app.studio.domain.edit.ReorderTrack
import org.libreframe.app.studio.domain.edit.SetTrackFlags
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.Selection
import org.libreframe.app.studio.ui.timeline.TrackActionKind.DELETE
import org.libreframe.app.studio.ui.timeline.TrackActionKind.HIDE
import org.libreframe.app.studio.ui.timeline.TrackActionKind.LOCK
import org.libreframe.app.studio.ui.timeline.TrackActionKind.MOVE_DOWN
import org.libreframe.app.studio.ui.timeline.TrackActionKind.MOVE_UP
import org.libreframe.app.studio.ui.timeline.TrackActionKind.MUTE
import org.libreframe.app.studio.ui.timeline.TrackActionKind.SOLO

class TrackActionsTest {
    // Lane order top to bottom: tx, ov2, ov1, main, au1, au2.
    private val project: Project = projectOf(
        mainTrack(videoClip("m", 0L, 4 * SEC)),
        track("ov1", TrackType.OVERLAY_VIDEO, 1),
        track("ov2", TrackType.OVERLAY_VIDEO, 2),
        track("tx", TrackType.TEXT, 1000),
        track("au1", TrackType.AUDIO, 0),
        track("au2", TrackType.AUDIO, 1),
    )

    private val lanes = LaneLayout.build(project, 1f)

    private fun actions(id: String, inProject: Project = project): List<TrackAction> {
        val laneLayout = if (inProject === project) lanes else LaneLayout.build(inProject, 1f)
        return TrackActions.forTrack(inProject.track(id)!!, laneLayout.lane(id))
    }

    private fun kinds(id: String): List<TrackActionKind> = actions(id).map { it.kind }

    private fun flagsOf(action: TrackAction): SetTrackFlags = (action.intent as EditorIntent.Edit).command as SetTrackFlags

    @Test
    fun theLanesRunTextOverlaysMainThenAudio() {
        assertEquals(listOf("tx", "ov2", "ov1", Project.MAIN_TRACK_ID, "au1", "au2"), lanes.lanes.map { it.trackId })
    }

    @Test
    fun eachTrackTypeOffersOnlyTheActionsThatApplyToIt() {
        assertEquals(listOf(MUTE, HIDE, LOCK), kinds(Project.MAIN_TRACK_ID))
        assertEquals(listOf(HIDE, LOCK, DELETE), kinds("tx"))
        assertEquals(listOf(MUTE, HIDE, LOCK, MOVE_DOWN, DELETE), kinds("ov2"))
        assertEquals(listOf(MUTE, HIDE, LOCK, MOVE_UP, DELETE), kinds("ov1"))
        assertEquals(listOf(MUTE, SOLO, LOCK, MOVE_DOWN, DELETE), kinds("au1"))
        assertEquals(listOf(MUTE, SOLO, LOCK, MOVE_UP, DELETE), kinds("au2"))
    }

    @Test
    fun theFlagActionsToggleTheCurrentValue() {
        val off = actions("ov1")
        assertEquals(listOf("Mute", "Hide", "Lock"), off.take(3).map { it.label })
        assertEquals(true, flagsOf(off[0]).muted)
        assertEquals(true, flagsOf(off[1]).hidden)
        assertEquals(true, flagsOf(off[2]).locked)
        off.take(3).forEach { assertEquals("ov1", flagsOf(it).trackId) }

        val on = projectOf(
            mainTrack(),
            track("ov1", TrackType.OVERLAY_VIDEO, 1, muted = true, hidden = true, locked = true),
            track("au1", TrackType.AUDIO, 0, solo = true),
        )
        val overlay = actions("ov1", on)
        assertEquals(listOf("Unmute", "Show", "Unlock"), overlay.take(3).map { it.label })
        assertEquals(false, flagsOf(overlay[0]).muted)
        assertEquals(false, flagsOf(overlay[1]).hidden)
        assertEquals(false, flagsOf(overlay[2]).locked)
        val solo = actions("au1", on).first { it.kind == SOLO }
        assertEquals("Solo off", solo.label)
        assertEquals(false, flagsOf(solo).solo)
        assertEquals("Solo", actions("au1").first { it.kind == SOLO }.label)
        assertEquals(true, flagsOf(actions("au1").first { it.kind == SOLO }).solo)
    }

    @Test
    fun aFlagActionChangesNothingButItsOwnFlag() {
        val flags = flagsOf(actions("ov1").first { it.kind == HIDE })
        assertNull(flags.muted)
        assertNull(flags.locked)
        assertNull(flags.solo)
        assertEquals(true, flags.hidden)
    }

    @Test
    fun structuralActionsCarryTheEditorCommands() {
        val up = actions("ov1").first { it.kind == MOVE_UP }
        assertEquals("Move up", up.label)
        val reorderUp = (up.intent as EditorIntent.Edit).command as ReorderTrack
        assertEquals("ov1", reorderUp.trackId)
        assertTrue(reorderUp.moveUp)

        val down = actions("ov2").first { it.kind == MOVE_DOWN }
        assertEquals("Move down", down.label)
        assertFalse(((down.intent as EditorIntent.Edit).command as ReorderTrack).moveUp)

        val delete = actions("tx").first { it.kind == DELETE }
        assertEquals("Delete track", delete.label)
        assertEquals("tx", ((delete.intent as EditorIntent.Edit).command as DeleteTrack).trackId)
    }

    @Test
    fun aLockedTrackKeepsOnlyTheFlagActionsEnabled() {
        val locked = projectOf(
            mainTrack(),
            track("ov1", TrackType.OVERLAY_VIDEO, 1, locked = true),
            track("ov2", TrackType.OVERLAY_VIDEO, 2),
        )
        val list = actions("ov1", locked)
        assertEquals(listOf(MUTE, HIDE, LOCK, MOVE_UP, DELETE), list.map { it.kind })
        val enabled = list.associate { it.kind to it.enabled }
        assertTrue(enabled.getValue(MUTE))
        assertTrue(enabled.getValue(HIDE))
        assertTrue(enabled.getValue(LOCK))
        assertFalse(enabled.getValue(MOVE_UP))
        assertFalse(enabled.getValue(DELETE))
        assertEquals("Unlock", list.first { it.kind == LOCK }.label)
    }

    @Test
    fun anUnlockedTrackHasEveryActionEnabled() {
        assertTrue(actions("ov2").all { it.enabled })
        assertTrue(actions("au1").all { it.enabled })
    }

    @Test
    fun aTrackWithoutALaneOffersNoMoves() {
        val kinds = TrackActions.forTrack(project.track("ov1")!!, null).map { it.kind }
        assertEquals(listOf(MUTE, HIDE, LOCK, DELETE), kinds)
    }

    @Test
    fun theAddTrackMenuShowsUsageAndDisablesFullTypes() {
        val choices = AddTrackChoices.of(project)
        assertEquals(listOf(TrackType.OVERLAY_VIDEO, TrackType.TEXT, TrackType.GRAPHIC, TrackType.AUDIO), choices.map { it.type })
        assertEquals(listOf("Overlay (2/6)", "Text (1/4)", "Stickers (0/4)", "Audio (2/6)"), choices.map { it.label })
        assertTrue(choices.all { it.enabled })

        val full = projectOf(
            mainTrack(),
            *Array(StudioLimits.MAX_OVERLAY_TRACKS) { track("o$it", TrackType.OVERLAY_VIDEO, it + 1) },
            *Array(StudioLimits.MAX_TEXT_TRACKS) { track("t$it", TrackType.TEXT, 1000 + it) },
            *Array(StudioLimits.MAX_GRAPHIC_TRACKS) { track("g$it", TrackType.GRAPHIC, StudioLimits.GRAPHIC_Z_BASE + it) },
        )
        val limited = AddTrackChoices.of(full)
        assertEquals("Overlay (6/6)", limited[0].label)
        assertFalse(limited[0].enabled)
        assertEquals("Text (4/4)", limited[1].label)
        assertFalse(limited[1].enabled)
        assertEquals("Stickers (4/4)", limited[2].label)
        assertFalse(limited[2].enabled)
        assertEquals("Audio (0/6)", limited[3].label)
        assertTrue(limited[3].enabled)
    }

    @Test
    fun headersFollowTheLaneOrderAndMarkTheSelectedTrack() {
        val headers = TrackActions.headers(project, lanes, Selection(trackId = "ov1"))
        assertEquals(lanes.lanes.map { it.trackId }, headers.map { it.trackId })
        assertEquals(listOf("ov1"), headers.filter { it.selected }.map { it.trackId })
        assertEquals(
            listOf("Text 1", "Overlay 2", "Overlay 1", "Main", "Audio 1", "Audio 2"),
            headers.map { it.name },
        )
        assertEquals("Overlay 1 track", headers.first { it.trackId == "ov1" }.description)
        assertEquals("Main video track", headers.first { it.isMain }.description)
        assertEquals(
            actions("ov1").map { it.kind to it.label },
            headers.first { it.trackId == "ov1" }.actions.map { it.kind to it.label },
        )
        assertTrue(TrackActions.headers(project, lanes, Selection.None).none { it.selected })
    }

    @Test
    fun headersCarryTheTrackFlags() {
        val flagged = projectOf(
            mainTrack(),
            track("au1", TrackType.AUDIO, 0, muted = true, locked = true, solo = true),
            track("ov1", TrackType.OVERLAY_VIDEO, 1, hidden = true),
        )
        val headers = TrackActions.headers(flagged, LaneLayout.build(flagged, 1f), Selection.None)
        val audio = headers.first { it.trackId == "au1" }
        assertTrue(audio.muted && audio.locked && audio.solo)
        assertFalse(audio.hidden)
        assertTrue(headers.first { it.trackId == "ov1" }.hidden)
        assertEquals("Audio 1 track, muted, solo, locked", audio.description)
    }
}
