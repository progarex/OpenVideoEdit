package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.Selection

class GestureMathTest {
    private val none = Selection.None

    @Test
    fun tappingAClipSelectsItUnlessItIsAlreadySelected() {
        val hit = TimelineHit.ClipBody("main", "a")
        assertEquals(EditorIntent.SelectClip("main", "a"), TapIntents.forHit(hit, none))
        assertEquals(EditorIntent.SelectClip("main", "a"), TapIntents.forHit(hit, Selection("main", "b")))
        assertNull(TapIntents.forHit(hit, Selection("main", "a")))
    }

    @Test
    fun tappingAnEmptyLaneSelectsItAndASecondTapDeselectsIt() {
        val hit = TimelineHit.EmptyLane("ov")
        assertEquals(EditorIntent.SelectTrack("ov"), TapIntents.forHit(hit, none))
        assertEquals(EditorIntent.ClearSelection, TapIntents.forHit(hit, Selection(trackId = "ov")))
        // A clip selected on the same lane, or any other track, is replaced by the lane selection.
        assertEquals(EditorIntent.SelectTrack("ov"), TapIntents.forHit(hit, Selection("ov", "o1")))
        assertEquals(EditorIntent.SelectTrack("ov"), TapIntents.forHit(hit, Selection(trackId = "main")))
    }

    @Test
    fun tappingBelowTheLanesClearsAnySelection() {
        assertNull(TapIntents.forHit(TimelineHit.Below, none))
        assertEquals(EditorIntent.ClearSelection, TapIntents.forHit(TimelineHit.Below, Selection(trackId = "ov")))
        assertEquals(EditorIntent.ClearSelection, TapIntents.forHit(TimelineHit.Below, Selection("ov", "o1")))
    }

    @Test
    fun tappingAHandleDoesNothing() {
        assertNull(TapIntents.forHit(TimelineHit.Handle("ov", "o1", TrimEdge.START), none))
        assertNull(TapIntents.forHit(TimelineHit.Handle("ov", "o1", TrimEdge.END), Selection("ov", "o1")))
    }

    private val hundredPxPerSecond = 100.0 / SEC

    @Test
    fun dragRightMovesThePlayheadEarlierAndDragLeftMovesItLater() {
        assertEquals(9 * SEC, ScrubMath.targetUs(10 * SEC, 100f, 200f, hundredPxPerSecond, 20 * SEC))
        assertEquals(13 * SEC, ScrubMath.targetUs(10 * SEC, 300f, 0f, hundredPxPerSecond, 20 * SEC))
        assertEquals(10 * SEC, ScrubMath.targetUs(10 * SEC, 150f, 150f, hundredPxPerSecond, 20 * SEC))
    }

    @Test
    fun scrubbingStaysInsideTheTimeline() {
        assertEquals(0L, ScrubMath.targetUs(10 * SEC, 0f, 5000f, hundredPxPerSecond, 20 * SEC))
        assertEquals(20 * SEC, ScrubMath.targetUs(10 * SEC, 5000f, 0f, hundredPxPerSecond, 20 * SEC))
        assertEquals(0L, ScrubMath.targetUs(0L, 0f, -500f, hundredPxPerSecond, -1L))
    }

    @Test
    fun pinchFactorsAccumulateFromTheStartingZoom() {
        val zoom = PinchZoom(64f)
        assertEquals(96f, zoom.apply(1.5f), 0.01f)
        assertEquals(144f, zoom.apply(1.5f), 0.01f)
        assertEquals(144f, zoom.dpPerSecond, 0.01f)
    }

    @Test
    fun reversingAPinchAfterAClampActsAtOnce() {
        val zoom = PinchZoom(400f)
        assertEquals(640f, zoom.apply(2f), 0.01f)
        // Without re-synchronising, the overshoot (x2) would first have to be undone before the zoom moved.
        assertEquals(320f, zoom.apply(0.5f), 0.01f)

        val out = PinchZoom(10f)
        assertEquals(8f, out.apply(0.1f), 0.01f)
        assertEquals(16f, out.apply(2f), 0.01f)
    }

    @Test
    fun invalidPinchFactorsAreIgnored() {
        val zoom = PinchZoom(64f)
        assertEquals(64f, zoom.apply(Float.NaN), 0f)
        assertEquals(64f, zoom.apply(0f), 0f)
        assertEquals(64f, zoom.apply(-2f), 0f)
        assertEquals(128f, zoom.apply(2f), 0.01f)
        assertEquals(128f, zoom.apply(Float.NaN), 0.01f)
    }
}
