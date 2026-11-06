package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeScaleZoomTest {
    @Test
    fun playheadStaysAtTheCentreAndTimeMapsLinearly() {
        val scale = TimeScale(TimeScale.pxPerUs(64f, 2f), playheadUs = 5 * SEC, centrePx = 400f)
        assertEquals(400f, scale.xOf(5 * SEC), 0.001f)
        assertEquals(528f, scale.xOf(6 * SEC), 0.001f)
        assertEquals(272f, scale.xOf(4 * SEC), 0.001f)
        assertEquals(128f, scale.pxFor(SEC), 0.001f)
        assertEquals(SEC, scale.durationFor(128f))
    }

    @Test
    fun timeAtInvertsXOf() {
        val scale = TimeScale(TimeScale.pxPerUs(96f, 2.75f), playheadUs = 83_456_789L, centrePx = 540f)
        for (t in longArrayOf(0L, 1L, 999_999L, 40 * SEC, 83_456_789L, 3_600 * SEC)) {
            assertEquals("t=$t", t, scale.timeAtD(scale.xOfD(t)))
        }
    }

    @Test
    fun sixtyMinutesAtMaxZoomKeepsSubPixelAccuracy() {
        val scale = TimeScale(TimeScale.pxPerUs(640f, 3f), playheadUs = 3_599 * SEC, centrePx = 540f)
        // 0.5 s at 640 dp/s on a 3x display is 960 px to the right of the centre.
        assertEquals(540f + 960f, scale.xOf(3_599 * SEC + 500_000L), 0.01f)
        // A frame (1/30 s) is still resolvable ~3.1 million px away from the origin.
        val frame = scale.xOf(3_599 * SEC + 33_333L) - scale.xOf(3_599 * SEC)
        assertEquals(64f, frame, 0.05f)
    }

    @Test
    fun zoomIsClampedAndStepsByOneAndAHalf() {
        assertEquals(64f, TimelineZoom.clamp(Float.NaN), 0f)
        assertEquals(8f, TimelineZoom.clamp(0.5f), 0f)
        assertEquals(640f, TimelineZoom.clamp(10_000f), 0f)
        assertEquals(96f, TimelineZoom.zoomIn(64f), 0.001f)
        assertEquals(64f / 1.5f, TimelineZoom.zoomOut(64f), 0.001f)
        assertEquals(640f, TimelineZoom.zoomIn(500f), 0f)
        assertEquals(8f, TimelineZoom.zoomOut(9f), 0f)
    }

    @Test
    fun zoomButtonsDisableAtTheLimits() {
        assertFalse(TimelineZoom.canZoomIn(640f))
        assertTrue(TimelineZoom.canZoomIn(639f))
        assertFalse(TimelineZoom.canZoomOut(8f))
        assertTrue(TimelineZoom.canZoomOut(9f))
    }

    @Test
    fun pinchScalesTheZoomAtGestureStart() {
        assertEquals(128f, TimelineZoom.pinch(64f, 2f), 0.001f)
        assertEquals(8f, TimelineZoom.pinch(64f, 0.01f), 0f)
        assertEquals(640f, TimelineZoom.pinch(64f, 100f), 0f)
        assertEquals(64f, TimelineZoom.pinch(64f, Float.NaN), 0f)
    }
}
