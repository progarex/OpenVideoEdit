package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

class TimelineHitTestTest {
    // 1 dp = 1 px, 100 px per second, centre at x = 0: x(t) = t / 10_000.
    private val scale = TimeScale(pxPerUs = 1e-4, playheadUs = 0L, centrePx = 0f)
    private val density = 1f

    private fun hit(project: Project, x: Float, y: Float = 10f, selected: String? = null): TimelineHit {
        val lanes = LaneLayout.build(project, density)
        val indexes = project.tracks.associate { it.id to ClipIndex(it.clips) }
        return TimelineHitTest.hit(x, y, project, lanes, { indexes[it] }, scale, density, selected)
    }

    private val a = videoClip("a", 2 * SEC, 3 * SEC) // x 200..500
    private val b = videoClip("b", 5 * SEC, 3 * SEC) // x 500..800

    @Test
    fun selectedClipHandlesSitOnBothEdgesWithA48dpZone() {
        val project = projectOf(mainTrack(a, b))
        assertEquals(TimelineHit.Handle("main", "a", TrimEdge.START), hit(project, 180f, selected = "a"))
        assertEquals(TimelineHit.Handle("main", "a", TrimEdge.START), hit(project, 223f, selected = "a"))
        assertEquals(TimelineHit.Handle("main", "a", TrimEdge.END), hit(project, 477f, selected = "a"))
        assertEquals(TimelineHit.ClipBody("main", "a"), hit(project, 230f, selected = "a"))
    }

    @Test
    fun theSelectedClipHandleWinsOverTheNeighbouringBody() {
        val project = projectOf(mainTrack(a, b))
        assertEquals(TimelineHit.Handle("main", "a", TrimEdge.END), hit(project, 510f, selected = "a"))
        assertEquals(TimelineHit.ClipBody("main", "b"), hit(project, 530f, selected = "a"))
    }

    @Test
    fun unselectedAndLockedClipsOfferNoHandles() {
        val project = projectOf(mainTrack(a, b))
        assertEquals(TimelineHit.ClipBody("main", "a"), hit(project, 210f))
        val locked = projectOf(track("main", TrackType.VIDEO, 0, listOf(a, b), locked = true))
        assertEquals(TimelineHit.ClipBody("main", "a"), hit(locked, 210f, selected = "a"))
    }

    @Test
    fun emptyLaneAndBelowAreDistinguished() {
        val project = projectOf(mainTrack(a))
        assertEquals(TimelineHit.EmptyLane("main"), hit(project, 100f))
        assertEquals(TimelineHit.EmptyLane("main"), hit(project, 195f))
        assertEquals(TimelineHit.Below, hit(project, 300f, y = 500f))
        assertEquals(TimelineHit.Below, hit(project, 300f, y = -5f))
    }

    @Test
    fun veryShortClipsKeepATwelveDpMinimumHitHalfWidth() {
        val tiny = videoClip("tiny", 10 * SEC, 100_000L) // x 1000..1010
        val project = projectOf(mainTrack(tiny))
        assertEquals(TimelineHit.ClipBody("main", "tiny"), hit(project, 990f))
        assertEquals(TimelineHit.ClipBody("main", "tiny"), hit(project, 1020f))
        assertEquals(TimelineHit.EmptyLane("main"), hit(project, 960f))
    }

    @Test
    fun tinySelectedClipPicksTheNearerHandle() {
        val tiny = videoClip("tiny", 10 * SEC, 200_000L) // x 1000..1020
        val project = projectOf(mainTrack(tiny))
        assertEquals(TimelineHit.Handle("main", "tiny", TrimEdge.START), hit(project, 1005f, selected = "tiny"))
        assertEquals(TimelineHit.Handle("main", "tiny", TrimEdge.END), hit(project, 1015f, selected = "tiny"))
        assertEquals(TimelineHit.Handle("main", "tiny", TrimEdge.START), hit(project, 970f, selected = "tiny"))
        assertEquals(TimelineHit.Handle("main", "tiny", TrimEdge.END), hit(project, 1050f, selected = "tiny"))
        assertNull(TimelineHitTest.handleAt(tiny, 1100f, scale, density))
    }

    @Test
    fun handlesUseDensityScaledTargets() {
        val dense = TimeScale(pxPerUs = 2e-4, playheadUs = 0L, centrePx = 0f) // 200 px per second at 2x density
        // Clip x = 400..1000 at 2x: zone half-width is 48 px (24 dp).
        assertEquals(TrimEdge.START, TimelineHitTest.handleAt(a, 355f, dense, 2f))
        assertNull(TimelineHitTest.handleAt(a, 340f, dense, 2f))
    }
}
