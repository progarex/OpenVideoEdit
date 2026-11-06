package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.ReorderMainClip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

class MoveDragSessionTest {
    // 100 px per second with time 0 at x = 0; density 1, so the 8 dp snap threshold is 80 ms.
    private val scale = TimeScale(pxPerUs = 100.0 / SEC, playheadUs = 0L, centrePx = 0f)

    // Lanes top to bottom: ov3 (locked) 0..52, ov2 54..106, ov1 108..160, main 162..226.
    private val project: Project = projectOf(
        mainTrack(videoClip("a", 0L, 4 * SEC), videoClip("b", 4 * SEC, 4 * SEC), videoClip("c", 8 * SEC, 4 * SEC)),
        track("ov1", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o1", 2 * SEC, 2 * SEC))),
        track("ov2", TrackType.OVERLAY_VIDEO, 2, listOf(videoClip("x", 5 * SEC, 2 * SEC))),
        track("ov3", TrackType.OVERLAY_VIDEO, 3, locked = true),
    )

    private val lanes = LaneLayout.build(project, 1f)

    private fun session(clipId: String, downXPx: Float, playheadUs: Long = 0L): MoveDragSession =
        MoveDragSession.create(project, clipId, lanes, scale, playheadUs, 1f, downXPx)!!

    @Test
    fun theLaneGeometryMatchesWhatTheseTestsAssume() {
        assertEquals(listOf("ov3", "ov2", "ov1", Project.MAIN_TRACK_ID), lanes.lanes.map { it.trackId })
        assertEquals(54f, lanes.lane("ov2")!!.top)
        assertEquals(108f, lanes.lane("ov1")!!.top)
        assertEquals(160f, lanes.lane("ov1")!!.bottom)
    }

    @Test
    fun aFreeClipFollowsTheFingerKeepingItsGrabPoint() {
        val s = session("o1", downXPx = 300f)
        val drag = s.update(1050f, 134f)
        assertEquals(9_500_000L, drag.ghostStartUs)
        assertEquals(2 * SEC, drag.durationUs)
        assertEquals("ov1", drag.fromTrackId)
        assertEquals("ov1", drag.targetTrackId)
        assertNull(drag.snapUs)
        assertNull(drag.insertionUs)
        val command = s.commit() as MoveClip
        assertEquals("o1", command.clipId)
        assertEquals("ov1", command.toTrackId)
        assertEquals(9_500_000L, command.toStartUs)
    }

    @Test
    fun aFreeClipSnapsItsStartToANeighbouringEdge() {
        val s = session("o1", downXPx = 300f)
        val drag = s.update(895f, 134f)
        assertEquals(8 * SEC, drag.ghostStartUs)
        assertEquals(8 * SEC, drag.snapUs)
        assertEquals(8 * SEC, (s.commit() as MoveClip).toStartUs)
    }

    @Test
    fun aFreeClipSnapsItsEndToThePlayhead() {
        val s = session("o1", downXPx = 300f, playheadUs = 11 * SEC)
        // Desired start 9.05 s puts the end at 11.05 s, within 80 ms of the playhead.
        val drag = s.update(1005f, 134f)
        assertEquals(9 * SEC, drag.ghostStartUs)
        assertEquals(11 * SEC, drag.snapUs)
    }

    @Test
    fun aFreeClipHopsToTheLaneUnderTheFingerAndAvoidsTheClipThere() {
        val s = session("o1", downXPx = 300f)
        val drag = s.update(650f, 80f)
        assertEquals("ov2", drag.targetTrackId)
        // The span 5.5..7.5 s overlaps "x" (5..7 s); the nearest free start is right after it.
        assertEquals(7 * SEC, drag.ghostStartUs)
        assertNull(drag.snapUs)
        val command = s.commit() as MoveClip
        assertEquals("ov2", command.toTrackId)
        assertEquals(7 * SEC, command.toStartUs)
    }

    @Test
    fun lockedAndForeignLanesAreNeverTargets() {
        val s = session("o1", downXPx = 300f)
        // y = 20 is over the locked overlay lane, so the nearest eligible one (ov2) is used.
        assertEquals("ov2", s.update(300f, 20f).targetTrackId)
        // y = 200 is over the main track, which a free clip cannot join; ov1 is the nearest overlay lane.
        assertEquals("ov1", s.update(300f, 200f).targetTrackId)
    }

    @Test
    fun releasingWithoutMovingChangesNothing() {
        val s = session("o1", downXPx = 300f)
        assertNull(s.commit())
        s.update(300f, 134f)
        assertNull(s.commit())
    }

    @Test
    fun aFreeClipCannotBePlacedBeforeTheOrigin() {
        val s = session("o1", downXPx = 300f)
        val drag = s.update(-500f, 134f)
        assertEquals(0L, drag.ghostStartUs)
        assertEquals(0L, (s.commit() as MoveClip).toStartUs)
    }

    @Test
    fun aMainClipDraggedPastItsNeighboursPlansAReorder() {
        val s = session("a", downXPx = 200f)
        val drag = s.update(1100f, 190f)
        assertEquals(2, s.reorderIndex)
        assertEquals(9 * SEC, drag.ghostStartUs)
        assertEquals(12 * SEC, drag.insertionUs)
        assertEquals(Project.MAIN_TRACK_ID, drag.targetTrackId)
        val command = s.commit() as ReorderMainClip
        assertEquals("a", command.clipId)
        assertEquals(2, command.toIndex)
    }

    @Test
    fun aMainClipDraggedBackToItsSlotKeepsTheOriginalOrder() {
        val s = session("a", downXPx = 200f)
        val drag = s.update(250f, 190f)
        assertEquals(0, s.reorderIndex)
        assertEquals(0L, drag.insertionUs)
        assertNull(s.commit())
    }

    @Test
    fun aMainClipCanBeDroppedBeforeTheFirstOne() {
        val s = session("c", downXPx = 1000f)
        val drag = s.update(100f, 190f)
        assertEquals(0L, drag.insertionUs)
        val command = s.commit() as ReorderMainClip
        assertEquals("c", command.clipId)
        assertEquals(0, command.toIndex)
    }

    @Test
    fun theMainGhostStaysWithinTheTimeline() {
        val s = session("c", downXPx = 1000f)
        // The clip is 4 s long, so its centre may reach either end of the 12 s timeline.
        assertEquals(10 * SEC, s.update(5000f, 190f).ghostStartUs)
        assertEquals(-2 * SEC, s.update(-5000f, 190f).ghostStartUs)
    }

    @Test
    fun noSessionForAClipThatIsGone() {
        assertNull(MoveDragSession.create(project, "gone", lanes, scale, 0L, 1f, 0f))
        assertNotNull(MoveDragSession.create(project, "o1", lanes, scale, 0L, 1f, 0f))
    }

    @Test
    fun theInitialPreviewIsTheOriginalSlot() {
        val free = session("o1", downXPx = 300f).drag
        assertEquals(2 * SEC, free.ghostStartUs)
        assertNull(free.insertionUs)
        assertNull(free.snapUs)
        val main = session("b", downXPx = 500f).drag
        assertEquals(4 * SEC, main.ghostStartUs)
        assertEquals(4 * SEC, main.insertionUs)
    }
}
