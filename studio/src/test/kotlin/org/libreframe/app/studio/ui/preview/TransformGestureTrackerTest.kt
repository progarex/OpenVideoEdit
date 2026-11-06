package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Transform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class TransformGestureTrackerTest {
    // 400 x 200 px canvas; the 0.5 x 0.5 element is 200 x 100 px; slop 8 px; snap threshold 6 px.
    private val canvas = Rect(100f, 50f, 500f, 250f)
    private val centre = canvas.center
    private val element = ElementBox(0.5f, 0.5f)

    private fun tracker(
        mode: GestureMode,
        start: Transform = Transform(),
        pivot: Offset = centre,
        down: Offset = centre,
    ) = TransformGestureTracker(start, element, canvas, mode, pivot, down, touchSlop = 8f, snapThreshold = 6f)

    private fun TransformGestureTracker.pan(dx: Float, dy: Float = 0f) = onTransform(Offset(dx, dy), 1f, 0f, 0f, 1)

    /** Stage position of a point [radius] away from the pivot at a clockwise [degrees] from straight up. */
    private fun onCircle(radius: Float, degrees: Float): Offset {
        val radians = degrees * PI / 180.0
        return Offset((centre.x + radius * sin(radians)).toFloat(), (centre.y - radius * cos(radians)).toFloat())
    }

    // ---- one-finger body drag ------------------------------------------------------------------------------------

    @Test
    fun bodyDrag_staysQuietUntilThePanCrossesTheSlop_thenIncludesEverythingSoFar() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        assertNull(tracker.pan(3f))
        assertNull(tracker.pan(4f))
        assertFalse(tracker.engaged)

        val step = tracker.pan(4f)
        assertNotNull(step)
        assertTrue(tracker.engaged)
        assertEquals(0.1f + 11f / 400f, step!!.transform.x, 1e-4f)
        assertEquals(0.1f, step.transform.y, 1e-4f)
        assertFalse(step.snapped)
    }

    @Test
    fun bodyDrag_followsTheFingerAcrossEvents() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        tracker.pan(12f)
        val step = tracker.pan(19f, -10f)!!
        assertEquals(0.1f + 31f / 400f, step.transform.x, 1e-4f)
        assertEquals(0.1f - 10f / 200f, step.transform.y, 1e-4f)
        assertEquals(step.transform, tracker.latest)
    }

    @Test
    fun bodyDrag_clampsWithoutWindUp() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        val far = tracker.pan(10_000f)!!
        // 8 % of the 200 px wide element must stay on the 400 px canvas: 0.5 + 0.25 - 0.04 = 0.71.
        assertEquals(0.71f, far.transform.x, 1e-4f)
        val back = tracker.pan(-10_000f)!!
        assertEquals(0.1f, back.transform.x, 1e-4f)
        assertFalse(tracker.changed)
    }

    @Test
    fun bodyDrag_snapsToTheCentreAndTicksOnceWhenTheSnapEngages() {
        // y = 0 already sits on the centre guide at the start, so it must not tick.
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f))
        val away = tracker.pan(-12f)!!
        assertEquals(listOf(SnapGuide(GuideKind.CENTER_Y)), away.guides)
        assertFalse(away.snapped)

        val onCentre = tracker.pan(-25f)!!
        assertEquals(0f, onCentre.transform.x, 1e-6f)
        assertTrue(SnapGuide(GuideKind.CENTER_X) in onCentre.guides)
        assertTrue(onCentre.snapped)

        val stillOnCentre = tracker.pan(-1f)!!
        assertEquals(0f, stillOnCentre.transform.x, 1e-6f)
        assertFalse(stillOnCentre.snapped)

        val left = tracker.pan(-40f)!!
        assertEquals(listOf(SnapGuide(GuideKind.CENTER_Y)), left.guides)
        assertFalse(left.snapped)
    }

    @Test
    fun bodyDrag_snapsTheEdgeToTheCanvasEdge() {
        // The 200 px wide element starts with its centre 40 px right of the canvas centre; -136 px leaves its left
        // edge 4 px inside the canvas edge.
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.3f))
        val step = tracker.pan(-136f)!!
        assertTrue(SnapGuide(GuideKind.LEFT_EDGE) in step.guides)
        assertEquals(-0.5f + 0.25f, step.transform.x, 1e-4f)
    }

    @Test
    fun bodyDrag_neverTouchesRotation() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, rotationDegrees = 2f))
        val step = tracker.pan(30f)!!
        assertEquals(2f, step.transform.rotationDegrees, 0f)
        assertFalse(step.guides.any { it.kind == GuideKind.ROTATION })
    }

    @Test
    fun bodyDrag_returningToTheStartIsNotAChange() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        tracker.pan(20f)
        tracker.pan(-20f)
        assertTrue(tracker.engaged)
        assertFalse(tracker.changed)
    }

    @Test
    fun bodyDrag_aTapSizedWobbleNeverEngages() {
        val tracker = tracker(GestureMode.BODY)
        assertNull(tracker.pan(3f, 3f))
        assertNull(tracker.pan(-2f, 1f))
        assertFalse(tracker.engaged)
        assertFalse(tracker.changed)
    }

    // ---- pinch and twist -----------------------------------------------------------------------------------------

    @Test
    fun pinch_scalesAboutTheCentreAndAccumulates() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        val first = tracker.onTransform(Offset.Zero, 1.1f, 0f, 100f, 2)!!
        assertEquals(1.1f, first.transform.scale, 1e-3f)
        val second = tracker.onTransform(Offset.Zero, 1.1f, 0f, 110f, 2)!!
        assertEquals(1.21f, second.transform.scale, 1e-3f)
        assertEquals(0.1f, second.transform.x, 1e-4f)
        assertEquals(0.1f, second.transform.y, 1e-4f)
        assertTrue(tracker.multiTouch)
    }

    @Test
    fun pinch_doesNotDragTheElementOntoAGuide() {
        // 4 px from the centre, well inside the snap threshold, but the fingers are not panning.
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.01f, y = 0.3f))
        val step = tracker.onTransform(Offset(1f, 0f), 1.2f, 0f, 100f, 2)!!
        assertEquals(0.01f + 1f / 400f, step.transform.x, 1e-4f)
        assertFalse(step.guides.any { it.kind == GuideKind.CENTER_X })
    }

    @Test
    fun pinchWithAPan_snapsThePosition() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.3f))
        val step = tracker.onTransform(Offset(-38f, 0f), 1.02f, 0f, 100f, 2)!!
        assertEquals(0f, step.transform.x, 1e-6f)
        assertTrue(SnapGuide(GuideKind.CENTER_X) in step.guides)
    }

    @Test
    fun twist_isIgnoredUntilTheMotionCrossesTheSlop_thenKeepsEverythingSoFar() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f, rotationDegrees = 20f))
        assertNull(tracker.onTransform(Offset.Zero, 1f, 1f, 100f, 2))
        val step = tracker.onTransform(Offset.Zero, 1f, 4f, 100f, 2)!!
        assertEquals(25f, step.transform.rotationDegrees, 1e-3f)
    }

    @Test
    fun twist_snapsToTheDetentAndTicksOnlyWhenItEngages() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f, rotationDegrees = 30f))
        val into = tracker.onTransform(Offset.Zero, 1f, 13f, 100f, 2)!!
        assertEquals(45f, into.transform.rotationDegrees, 1e-3f)
        assertEquals(listOf(SnapGuide(GuideKind.ROTATION, 45f)), into.guides)
        assertTrue(into.snapped)

        val holding = tracker.onTransform(Offset.Zero, 1f, -0.5f, 100f, 2)!!
        assertEquals(45f, holding.transform.rotationDegrees, 1e-3f)
        assertFalse(holding.snapped)

        val out = tracker.onTransform(Offset.Zero, 1f, -10f, 100f, 2)!!
        assertEquals(32.5f, out.transform.rotationDegrees, 1e-3f)
        assertTrue(out.guides.isEmpty())
        assertFalse(out.snapped)
    }

    @Test
    fun twist_ticksWhenItReturnsToUpright() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f, rotationDegrees = 20f))
        val away = tracker.onTransform(Offset.Zero, 1f, 10f, 100f, 2)!!
        assertEquals(30f, away.transform.rotationDegrees, 1e-3f)
        val upright = tracker.onTransform(Offset.Zero, 1f, -29f, 100f, 2)!!
        assertEquals(0f, upright.transform.rotationDegrees, 1e-3f)
        assertEquals(listOf(SnapGuide(GuideKind.ROTATION, 0f)), upright.guides)
        assertTrue(upright.snapped)
    }

    @Test
    fun aSecondFingerThatLiftsLeavesAPlainPanBehind() {
        val tracker = tracker(GestureMode.BODY, Transform(x = 0.1f, y = 0.1f))
        tracker.onTransform(Offset.Zero, 1.2f, 0f, 100f, 2)
        val step = tracker.onTransform(Offset(40f, 0f), 1f, 0f, 0f, 1)!!
        assertEquals(1.2f, step.transform.scale, 1e-3f)
        assertEquals(0.1f + 40f / 400f, step.transform.x, 1e-4f)
    }

    // ---- rotation handle -----------------------------------------------------------------------------------------

    @Test
    fun rotateHandle_accumulatesTheTurnAroundThePivot() {
        val radius = 100f
        val tracker = tracker(GestureMode.ROTATE_HANDLE, Transform(x = 0.1f, y = 0.1f), down = onCircle(radius, 0f))
        // A fraction of a degree is below the slop: still quiet.
        assertNull(tracker.onHandleMove(onCircle(radius, 1f)))
        var last: GestureStep? = null
        for (degrees in 10..90 step 10) last = tracker.onHandleMove(onCircle(radius, degrees.toFloat()))
        val step = last!!
        assertEquals(90f, step.transform.rotationDegrees, 1e-3f)
        assertEquals(listOf(SnapGuide(GuideKind.ROTATION, 90f)), step.guides)
        assertEquals(0.1f, step.transform.x, 1e-4f)
    }

    @Test
    fun rotateHandle_followsTheShortestTurnAcrossTheWrapAround() {
        val tracker = tracker(GestureMode.ROTATE_HANDLE, down = onCircle(100f, 170f))
        val step = tracker.onHandleMove(onCircle(100f, 190f))!!
        assertEquals(20f, step.transform.rotationDegrees, 1e-3f)
        assertTrue(step.guides.isEmpty())
    }

    @Test
    fun rotateHandle_turnsAntiClockwiseWithNegativeAngles() {
        val tracker = tracker(GestureMode.ROTATE_HANDLE, Transform(x = 0.1f, y = 0.1f), down = onCircle(100f, 0f))
        tracker.onHandleMove(onCircle(100f, -10f))
        val step = tracker.onHandleMove(onCircle(100f, -20f))!!
        assertEquals(-20f, step.transform.rotationDegrees, 1e-3f)
    }

    @Test
    fun rotateHandle_neverSnapsThePosition() {
        val tracker = tracker(GestureMode.ROTATE_HANDLE, Transform(x = 0.01f, y = 0.005f), down = onCircle(100f, 0f))
        val step = tracker.onHandleMove(onCircle(100f, 30f))!!
        assertEquals(0.01f, step.transform.x, 1e-4f)
        assertEquals(0.005f, step.transform.y, 1e-4f)
    }

    // ---- corner handle -------------------------------------------------------------------------------------------

    @Test
    fun cornerHandle_scalesByTheDistanceRatio() {
        val tracker = tracker(GestureMode.CORNER_HANDLE, Transform(x = 0.005f), down = centre + Offset(100f, 0f))
        val step = tracker.onHandleMove(centre + Offset(200f, 0f))!!
        assertEquals(2f, step.transform.scale, 1e-3f)
        // No guides while scaling, even a position that is a hair from the centre.
        assertEquals(0.005f, step.transform.x, 1e-4f)
        assertTrue(step.guides.isEmpty())
    }

    @Test
    fun cornerHandle_respectsTheScaleLimits() {
        val tracker = tracker(GestureMode.CORNER_HANDLE, down = centre + Offset(100f, 0f))
        assertEquals(8f, tracker.onHandleMove(centre + Offset(1_000f, 0f))!!.transform.scale, 1e-3f)
        assertEquals(0.05f, tracker.onHandleMove(centre)!!.transform.scale, 1e-3f)
    }

    @Test
    fun cornerHandle_staysQuietInsideTheSlop() {
        val tracker = tracker(GestureMode.CORNER_HANDLE, down = centre + Offset(100f, 0f))
        assertNull(tracker.onHandleMove(centre + Offset(104f, 3f)))
        assertFalse(tracker.engaged)
    }

    // ---- modes do not leak into each other -----------------------------------------------------------------------

    @Test
    fun handleModesIgnoreBodySamples_andTheBodyIgnoresHandleSamples() {
        assertNull(tracker(GestureMode.ROTATE_HANDLE).pan(50f))
        assertNull(tracker(GestureMode.CORNER_HANDLE).pan(50f))
        assertNull(tracker(GestureMode.BODY).onHandleMove(centre + Offset(50f, 0f)))
    }
}
