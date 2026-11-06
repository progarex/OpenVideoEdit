package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

class TrackCommandsTest {
    private fun Project.withTracks(type: TrackType, count: Int): Project =
        (1..count).fold(this) { p, i -> p.ok(AddTrack("${type.name}$i", type)) }

    private fun Project.zOf(id: String) = track(id)!!.zIndex

    // ---- AddTrack -----------------------------------------------------------------------------------------

    @Test
    fun overlayTracksStackUpwardsFromOne() {
        val p = project().withTracks(TrackType.OVERLAY_VIDEO, 2)
        assertEquals(1, p.zOf("OVERLAY_VIDEO1"))
        assertEquals(2, p.zOf("OVERLAY_VIDEO2"))
        assertEquals("Overlay 1", p.track("OVERLAY_VIDEO1")!!.name)
        assertEquals("Overlay 2", p.track("OVERLAY_VIDEO2")!!.name)
    }

    @Test
    fun textTracksLiveInTheirOwnBandAboveEveryOverlay() {
        val p = project().withTracks(TrackType.OVERLAY_VIDEO, 6).withTracks(TrackType.TEXT, 2)
        assertEquals(1000, p.zOf("TEXT1"))
        assertEquals(1001, p.zOf("TEXT2"))
        assertEquals("Text 1", p.track("TEXT1")!!.name)
        assertTrue(p.tracks.filter { it.type == TrackType.OVERLAY_VIDEO }.all { it.zIndex < 1000 })
    }

    @Test
    fun audioLanesAscendFromZero() {
        val p = project().withTracks(TrackType.AUDIO, 3)
        assertEquals(listOf(0, 1, 2), listOf("AUDIO1", "AUDIO2", "AUDIO3").map { p.zOf(it) })
        assertEquals("Audio 3", p.track("AUDIO3")!!.name)
        assertEquals(listOf("AUDIO1", "AUDIO2", "AUDIO3"), p.audioTracks.map { it.id })
    }

    @Test
    fun everyTrackTypeHasItsOwnLimit() {
        val limits = mapOf(TrackType.OVERLAY_VIDEO to 6, TrackType.TEXT to 4, TrackType.AUDIO to 6)
        for ((type, max) in limits) {
            val full = project().withTracks(type, max)
            assertEquals("$type", Rejection.LayerLimit(type, max), full.rejection(AddTrack("extra", type)))
        }
    }

    @Test
    fun theLimitsAreIndependentPerType() {
        val p = project().withTracks(TrackType.OVERLAY_VIDEO, 6).withTracks(TrackType.AUDIO, 6).withTracks(TrackType.TEXT, 4)
        assertEquals(1 + 6 + 6 + 4, p.tracks.size)
    }

    @Test
    fun thereIsOnlyOneMainTrack() {
        assertEquals(Rejection.LayerLimit(TrackType.VIDEO, 1), project().rejection(AddTrack("m2", TrackType.VIDEO)))
    }

    @Test
    fun aTrackIdCannotBeReused() {
        val p = project().ok(AddTrack("t", TrackType.OVERLAY_VIDEO))
        assertTrue(p.rejection(AddTrack("t", TrackType.AUDIO)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(AddTrack(Project.MAIN_TRACK_ID, TrackType.AUDIO)) is Rejection.InvalidArgument)
    }

    @Test
    fun aGivenNameIsTrimmedAndBoundedAndABlankOneFallsBackToTheDefault() {
        val p = project()
            .ok(AddTrack("a", TrackType.OVERLAY_VIDEO, "  Picture in picture  "))
            .ok(AddTrack("b", TrackType.OVERLAY_VIDEO, "x".repeat(60)))
            .ok(AddTrack("c", TrackType.OVERLAY_VIDEO, "   "))
        assertEquals("Picture in picture", p.track("a")!!.name)
        assertEquals(40, p.track("b")!!.name.length)
        assertEquals("Overlay 1", p.track("c")!!.name)
    }

    @Test
    fun defaultNamesReuseTheFirstFreeNumberButZIndexKeepsGrowing() {
        val p = project()
            .withTracks(TrackType.OVERLAY_VIDEO, 2)
            .ok(DeleteTrack("OVERLAY_VIDEO1"))
            .ok(AddTrack("new", TrackType.OVERLAY_VIDEO))
        assertEquals("Overlay 1", p.track("new")!!.name)
        assertEquals(3, p.zOf("new"))
    }

    // ---- DeleteTrack --------------------------------------------------------------------------------------

    @Test
    fun deletingATrackRemovesItAndItsClips() {
        val p = project(listOf(vclip("m", 0, 5 * SEC)), overlay("t", 1, vclip("o", 0, 20 * SEC)))
        val after = p.ok(DeleteTrack("t"))
        assertEquals(listOf(Project.MAIN_TRACK_ID), after.tracks.map { it.id })
        assertEquals(5 * SEC, after.totalDurationUs)
    }

    @Test
    fun theMainTrackLockedTracksAndUnknownTracksCannotBeDeleted() {
        val p = project(emptyList(), overlay("t", 1, locked = true))
        assertEquals(Rejection.MainTrackProtected, p.rejection(DeleteTrack(Project.MAIN_TRACK_ID)))
        assertEquals(Rejection.TrackLocked("Overlay 1"), p.rejection(DeleteTrack("t")))
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(DeleteTrack("nope")))
    }

    // ---- ReorderTrack -------------------------------------------------------------------------------------

    @Test
    fun overlayLanesMoveUpTowardsHigherZIndex() {
        val p = project(emptyList(), overlay("o1", 1), overlay("o2", 2))
        val up = p.ok(ReorderTrack("o1", moveUp = true))
        assertEquals(2, up.zOf("o1"))
        assertEquals(1, up.zOf("o2"))

        val down = up.ok(ReorderTrack("o1", moveUp = false))
        assertEquals(p, down)
    }

    @Test
    fun textLanesFollowTheSameVisualDirectionAsOverlays() {
        val p = project(emptyList(), titles("t1", 1000), titles("t2", 1001))
        val up = p.ok(ReorderTrack("t1", moveUp = true))
        assertEquals(1001, up.zOf("t1"))
        assertEquals(1000, up.zOf("t2"))
    }

    @Test
    fun audioLanesMoveUpTowardsLowerZIndex() {
        val p = project(emptyList(), audio("a1", 0), audio("a2", 1))
        val up = p.ok(ReorderTrack("a2", moveUp = true))
        assertEquals(0, up.zOf("a2"))
        assertEquals(1, up.zOf("a1"))
        assertEquals(listOf("a2", "a1"), up.audioTracks.map { it.id })
    }

    @Test
    fun reorderingAtTheEndOfALaneStackChangesNothing() {
        val overlays = project(emptyList(), overlay("o1", 1), overlay("o2", 2))
        assertEquals(overlays, overlays.ok(ReorderTrack("o2", moveUp = true)))
        assertEquals(overlays, overlays.ok(ReorderTrack("o1", moveUp = false)))
        val lanes = project(emptyList(), audio("a1", 0), audio("a2", 1))
        assertEquals(lanes, lanes.ok(ReorderTrack("a1", moveUp = true)))
        assertEquals(lanes, lanes.ok(ReorderTrack("a2", moveUp = false)))
    }

    @Test
    fun reorderingOnlyEverSwapsWithinTheSameType() {
        val p = project(emptyList(), overlay("o1", 1), titles("t1", 1000), audio("a1", 0))
        for (id in listOf("o1", "t1", "a1")) {
            assertEquals(p, p.ok(ReorderTrack(id, moveUp = true)))
            assertEquals(p, p.ok(ReorderTrack(id, moveUp = false)))
        }
    }

    @Test
    fun theMainTrackNeverMovesAndLockedTracksRefuse() {
        val p = project(emptyList(), overlay("o1", 1), overlay("o2", 2, locked = true))
        assertEquals(p, p.ok(ReorderTrack(Project.MAIN_TRACK_ID, moveUp = true)))
        assertEquals(Rejection.TrackLocked("Overlay 2"), p.rejection(ReorderTrack("o2", moveUp = false)))
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(ReorderTrack("nope", moveUp = true)))
    }

    // ---- SetTrackFlags ------------------------------------------------------------------------------------

    @Test
    fun onlyTheGivenFlagsChange() {
        val p = project(emptyList(), audio("a", 0))
        val after = p.ok(SetTrackFlags("a", muted = true, solo = true))
        val track = after.track("a")!!
        assertTrue(track.muted && track.solo)
        assertTrue(!track.hidden && !track.locked)

        val cleared = after.ok(SetTrackFlags("a", muted = false))
        assertTrue(!cleared.track("a")!!.muted && cleared.track("a")!!.solo)
    }

    @Test
    fun flagsCanBeChangedOnALockedTrackSoItCanBeUnlocked() {
        val p = project(emptyList(), overlay("o", 1, vclip("c", 0, 5 * SEC), locked = true))
        assertTrue(p.ok(SetTrackFlags("o", locked = false)).track("o")!!.locked.not())
        assertTrue(p.ok(SetTrackFlags("o", hidden = true)).track("o")!!.hidden)
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(SetTrackFlags("nope", muted = true)))
    }

    // ---- SetTrackVolume -----------------------------------------------------------------------------------

    @Test
    fun trackVolumeIsClampedToZeroThroughTwo() {
        val p = project(emptyList(), audio("a", 0))
        assertEquals(0.5f, p.ok(SetTrackVolume("a", 0.5f)).track("a")!!.volume, 0f)
        assertEquals(2f, p.ok(SetTrackVolume("a", 7f)).track("a")!!.volume, 0f)
        assertEquals(0f, p.ok(SetTrackVolume("a", -3f)).track("a")!!.volume, 0f)
    }

    @Test
    fun trackVolumeRejectsNonNumbersNonAudioTracksAndLockedTracks() {
        val p = project(emptyList(), audio("a", 0), audio("l", 1, locked = true), overlay("o", 1))
        assertTrue(p.rejection(SetTrackVolume("a", Float.NaN)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetTrackVolume("a", Float.POSITIVE_INFINITY)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetTrackVolume("o", 1f)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetTrackVolume(Project.MAIN_TRACK_ID, 1f)) is Rejection.InvalidArgument)
        assertEquals(Rejection.TrackLocked("Audio 2"), p.rejection(SetTrackVolume("l", 1f)))
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(SetTrackVolume("nope", 1f)))
    }

    @Test
    fun trackVolumeDragsMergeIntoOneUndoStepThroughTheEditor() {
        val editor = TimelineEditor(project(emptyList(), audio("a", 0)))
        editor.execute(SetTrackVolume("a", 0.9f, mergeKey = "tv:a:1"))
        editor.execute(SetTrackVolume("a", 0.3f, mergeKey = "tv:a:1"))
        assertEquals("Track volume", editor.undoLabel)
        editor.undo()
        assertEquals(1f, editor.project.track("a")!!.volume, 0f)
        assertTrue(!editor.canUndo)
    }
}
