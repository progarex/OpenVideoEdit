package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

class ClipGhostsTest {
    private fun select(
        project: Project,
        centreUs: Long,
        spanUs: Long,
        selected: String? = null,
        missing: Set<String> = emptySet(),
    ): List<GhostClip> = ClipGhosts.select(
        project = project,
        lanes = LaneLayout.build(project, 1f),
        clipIndexes = project.tracks.associate { it.id to ClipIndex(it.clips) },
        selectedClipId = selected,
        missingSources = missing,
        centreUs = centreUs,
        spanUs = spanUs,
    )

    @Test
    fun aNodeIsAsWideAsItsClipButNeverWiderThanTheViewport() {
        assertEquals(100, ClipGhosts.widthPx(100.4, 360))
        assertEquals(360, ClipGhosts.widthPx(5000.0, 360))
        assertEquals(1, ClipGhosts.widthPx(0.2, 360))
    }

    @Test
    fun aNodeCoversTheVisiblePartOfItsClip() {
        // Fully visible clips keep their position.
        assertEquals(50, ClipGhosts.leftPx(50.0, 250.0, 200))
        assertEquals(400, ClipGhosts.leftPx(400.0, 600.0, 200))
        // A long clip spanning the viewport edge is pinned to the viewport's left edge.
        assertEquals(0, ClipGhosts.leftPx(-500.0, 1500.0, 360))
        // A clip that ends just inside the view keeps its right edge on the clip's right edge.
        assertEquals(-160, ClipGhosts.leftPx(-4000.0, 200.0, 360))
        // Clips entirely off-screen keep their true off-screen position.
        assertEquals(-300, ClipGhosts.leftPx(-300.0, -100.0, 200))
        assertEquals(100, ClipGhosts.leftPx(100.0, 5000.0, 360))
    }

    @Test
    fun onlyClipsWithinOneAndAHalfViewsOfTheCentreGetANode() {
        val project = projectOf(mainTrack(*Array(5) { videoClip("m${it + 1}", it * 10 * SEC, 10 * SEC) }))
        // Centre 25 s, span 10 s: the window is 10..40 s, so m1 (ends at 10 s) and m5 (starts at 40 s) are out.
        assertEquals(listOf("m2", "m3", "m4"), select(project, 25 * SEC, 10 * SEC).map { it.clip.id })
    }

    @Test
    fun theNodesAreCappedAndTheOnesNearestTheCentreWin() {
        val clips = List(200) { videoClip("c$it", it * SEC, SEC) }
        val project = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, clips))
        val ghosts = select(project, 100 * SEC, 200 * SEC)
        assertEquals(ClipGhosts.MAX_GHOSTS, ghosts.size)
        assertEquals(List(ClipGhosts.MAX_GHOSTS) { "c${52 + it}" }, ghosts.map { it.clip.id })
    }

    @Test
    fun nodesAreListedLaneByLaneInStartOrder() {
        val project = projectOf(
            mainTrack(videoClip("m", 0L, 10 * SEC)),
            track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o2", 6 * SEC, 2 * SEC), videoClip("o1", 0L, 5 * SEC))),
            track("tx", TrackType.TEXT, 1000, listOf(textClip("t", 2 * SEC, 2 * SEC))),
        )
        val ghosts = select(project, 5 * SEC, 10 * SEC)
        assertEquals(listOf("t", "o1", "o2", "m"), ghosts.map { it.clip.id })
        assertEquals(listOf("tx", "ov", "ov", Project.MAIN_TRACK_ID), ghosts.map { it.trackId })
        assertEquals(
            listOf(TrackType.TEXT, TrackType.OVERLAY_VIDEO, TrackType.OVERLAY_VIDEO, TrackType.VIDEO),
            ghosts.map { it.type },
        )
    }

    @Test
    fun selectionAndMissingSourcesAreMarked() {
        val project = projectOf(mainTrack(videoClip("m1", 0L, 4 * SEC), videoClip("m2", 4 * SEC, 4 * SEC), videoClip("m3", 8 * SEC, 4 * SEC)))
        val ghosts = select(project, 6 * SEC, 12 * SEC, selected = "m3", missing = setOf("content://media/m2"))
        assertEquals(setOf("m3"), ghosts.filter { it.selected }.map { it.clip.id }.toSet())
        assertEquals(setOf("m2"), ghosts.filter { it.sourceMissing }.map { it.clip.id }.toSet())
    }

    @Test
    fun mainClipsOfferMovesOnlyWhereTheOrderCanChange() {
        val project = projectOf(mainTrack(videoClip("m1", 0L, 4 * SEC), videoClip("m2", 4 * SEC, 4 * SEC), videoClip("m3", 8 * SEC, 4 * SEC)))
        val byId = select(project, 6 * SEC, 12 * SEC).associateBy { it.clip.id }
        assertFalse(byId.getValue("m1").canMoveEarlier)
        assertTrue(byId.getValue("m1").canMoveLater)
        assertTrue(byId.getValue("m2").canMoveEarlier)
        assertTrue(byId.getValue("m2").canMoveLater)
        assertTrue(byId.getValue("m3").canMoveEarlier)
        assertFalse(byId.getValue("m3").canMoveLater)

        val single = select(projectOf(mainTrack(videoClip("only", 0L, 4 * SEC))), 2 * SEC, 4 * SEC).single()
        assertFalse(single.canMoveEarlier)
        assertFalse(single.canMoveLater)
    }

    @Test
    fun anOverlayClipAtTheOriginCannotMoveEarlier() {
        val project = projectOf(
            mainTrack(videoClip("m", 0L, 20 * SEC)),
            track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o", 0L, 2 * SEC))),
        )
        val ghost = select(project, 5 * SEC, 10 * SEC).first { it.clip.id == "o" }
        assertFalse(ghost.canMoveEarlier)
        assertTrue(ghost.canMoveLater)
    }

    @Test
    fun aLockedTrackOffersNoMoves() {
        val project = projectOf(
            mainTrack(videoClip("m", 0L, 20 * SEC)),
            track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o", 5 * SEC, 2 * SEC)), locked = true),
        )
        val ghost = select(project, 5 * SEC, 10 * SEC).first { it.clip.id == "o" }
        assertTrue(ghost.locked)
        assertFalse(ghost.canMoveEarlier)
        assertFalse(ghost.canMoveLater)
    }

    @Test
    fun anEmptyProjectHasNoNodes() {
        assertTrue(select(projectOf(mainTrack()), 0L, 10 * SEC).isEmpty())
    }
}
