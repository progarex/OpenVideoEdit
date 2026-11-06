package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType

class TrimDragSessionTest {
    // 100 px per second with time 0 at x = 0, so the 8 dp snap threshold is 80 ms.
    private val scale = TimeScale(pxPerUs = 100.0 / SEC, playheadUs = 0L, centrePx = 0f)

    private val a = videoClip("a", 0L, 4 * SEC, mediaDurationUs = 10 * SEC)
    private val b = videoClip("b", 4 * SEC, 4 * SEC)
    private val project = projectOf(mainTrack(a, b))

    private fun start(
        clipId: String,
        edge: TrimEdge,
        downXPx: Float,
        inProject: Project = project,
        playheadUs: Long = 0L,
    ): TrimDragSession = TrimDragSession.create(inProject, clipId, edge, scale, playheadUs, 1f, downXPx)!!

    @Test
    fun theFingerKeepsItsDistanceFromTheGrabbedEdge() {
        val session = start("a", TrimEdge.END, downXPx = 410f)
        val drag = session.update(310f)
        assertEquals(3 * SEC, session.sourceUs)
        assertEquals(0L, drag.startUs)
        assertEquals(3 * SEC, drag.endUs)
        assertEquals(-SEC, drag.rippleDeltaUs)
        assertEquals("a", drag.clipId)
        assertEquals(Project.MAIN_TRACK_ID, drag.trackId)
        assertEquals(TrimEdge.END, drag.edge)
        assertTrue(session.changed)
        assertFalse(session.limited)
        assertNull(session.snap)
        assertNull(drag.snapUs)
        assertNull(drag.limitMessage)
    }

    @Test
    fun nothingChangesUntilTheEdgeMoves() {
        val session = start("a", TrimEdge.END, downXPx = 400f)
        assertEquals(4 * SEC, session.initialSourceUs)
        assertEquals(session.initialSourceUs, session.sourceUs)
        assertFalse(session.changed)
        session.update(400f)
        assertFalse(session.changed)
        session.update(300f)
        assertTrue(session.changed)
        session.update(400f)
        assertFalse(session.changed)
    }

    @Test
    fun theEdgeSnapsToANeighbouringEdgeWithinTheThreshold() {
        val session = start("a", TrimEdge.END, downXPx = 400f)
        val drag = session.update(795f)
        assertEquals(8 * SEC, session.sourceUs)
        assertEquals(8 * SEC, drag.endUs)
        assertEquals(8 * SEC, drag.snapUs)
        assertEquals(8 * SEC, session.snap?.positionUs)
        assertFalse(session.limited)
    }

    @Test
    fun theEdgeSnapsToThePlayhead() {
        val session = start("a", TrimEdge.END, downXPx = 400f, playheadUs = 6 * SEC)
        val drag = session.update(603f)
        assertEquals(6 * SEC, session.sourceUs)
        assertEquals(6 * SEC, drag.snapUs)
    }

    @Test
    fun theEdgeDoesNotSnapBeyondTheThreshold() {
        val session = start("a", TrimEdge.END, downXPx = 400f)
        val drag = session.update(785f)
        assertEquals(7_850_000L, session.sourceUs)
        assertNull(drag.snapUs)
        assertNull(session.snap)
    }

    @Test
    fun dragPastTheEndOfTheSourceStopsThereAndSaysSo() {
        val session = start("a", TrimEdge.END, downXPx = 400f)
        val drag = session.update(1200f)
        assertEquals(10 * SEC, session.sourceUs)
        assertEquals(10 * SEC, drag.endUs)
        assertTrue(session.limited)
        assertNull(session.snap)
        assertEquals("End of source", drag.limitMessage)
    }

    @Test
    fun dragBelowTheMinimumLengthStopsThere() {
        val session = start("a", TrimEdge.END, downXPx = 400f)
        val drag = session.update(5f)
        assertEquals(StudioLimits.MIN_CLIP_DURATION_US, session.sourceUs)
        assertEquals(StudioLimits.MIN_CLIP_DURATION_US, drag.endUs)
        assertTrue(session.limited)
        assertNull(session.snap)
        assertEquals("Minimum length", drag.limitMessage)
    }

    @Test
    fun aMainTrackStartTrimKeepsTheEndAndShowsNoRipple() {
        val session = start("a", TrimEdge.START, downXPx = 0f)
        val drag = session.update(100f)
        assertEquals(SEC, session.sourceUs)
        assertEquals(SEC, drag.startUs)
        assertEquals(4 * SEC, drag.endUs)
        assertEquals(0L, drag.rippleDeltaUs)
        assertEquals(TrimEdge.START, session.edgeOfClip)
    }

    @Test
    fun theSourcePositionFollowsTheClipSpeed() {
        val fast = videoClip("fast", 0L, 5 * SEC, speed = 2f)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(fast)))
        val session = start("fast", TrimEdge.END, downXPx = 500f, inProject = p)
        val drag = session.update(300f)
        assertEquals(6 * SEC, session.sourceUs)
        assertEquals(3 * SEC, drag.endUs)
        assertEquals(0L, drag.rippleDeltaUs)
    }

    @Test
    fun aFreeTrackStartTrimStopsAtTheNeighbouringClip() {
        val first = videoClip("o1", 0L, 3 * SEC)
        val second = videoClip("o2", 4 * SEC, 4 * SEC, sourceInUs = 10 * SEC)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(first, second)))
        val session = start("o2", TrimEdge.START, downXPx = 400f, inProject = p)
        val drag = session.update(200f)
        assertEquals(9 * SEC, session.sourceUs)
        assertEquals(3 * SEC, drag.startUs)
        assertEquals(8 * SEC, drag.endUs)
        assertTrue(session.limited)
        assertEquals("Neighbouring clip", drag.limitMessage)
    }

    @Test
    fun aFreeTrackStartTrimStopsAtTheTimelineOrigin() {
        val clip = videoClip("o", SEC, 2 * SEC, sourceInUs = 5 * SEC)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(clip)))
        val session = start("o", TrimEdge.START, downXPx = 100f, inProject = p)
        val drag = session.update(-100f)
        assertEquals(0L, drag.startUs)
        assertEquals(4 * SEC, session.sourceUs)
        assertEquals("Timeline start", drag.limitMessage)
    }

    @Test
    fun aLockedTrackNeverChanges() {
        val clip = videoClip("o", 0L, 4 * SEC)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(clip), locked = true))
        val session = start("o", TrimEdge.END, downXPx = 400f, inProject = p)
        session.update(200f)
        assertEquals(4 * SEC, session.sourceUs)
        assertFalse(session.changed)
        session.update(900f)
        assertFalse(session.changed)
    }

    @Test
    fun noSessionForAClipThatIsGone() {
        assertNull(TrimDragSession.create(project, "gone", TrimEdge.END, scale, 0L, 1f, 0f))
        assertNotNull(TrimDragSession.create(project, "a", TrimEdge.END, scale, 0L, 1f, 0f))
    }
}
