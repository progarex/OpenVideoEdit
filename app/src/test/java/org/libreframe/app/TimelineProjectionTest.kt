package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class TimelineProjectionTest {
    private val times = listOf(0L, 33_333, 66_666, 100_000, 133_333, 166_666,
        200_000, 233_333, 266_666, 300_000, 333_333, 366_666)
    private val projection = TimelineProjection(400_000, times)

    @Test fun drawnSampleCoordinatesRoundTripToIntegerFrames() {
        times.forEachIndexed { index, time ->
            val pixel = projection.pixelForTime(time, 12f, 317f, projection.fitted)
            assertEquals(time, projection.timeForPixel(pixel, 12f, 317f, projection.fitted))
            assertEquals(index, projection.frameForPixel(pixel, 12f, 317f, projection.fitted))
        }
        val dragged = (0..400).map { projection.frameForPixel(12f + it, 12f, 400f, projection.fitted) }
        assertTrue(dragged.all { it in 0..11 })
        assertTrue(dragged.zipWithNext().all { (a, b) -> a <= b })
        assertEquals(9, projection.frameForPixel(312f, 12f, 400f, projection.fitted))
    }

    @Test fun seamsSelectTheNewClipAndProjectEndRemainsExclusive() {
        assertEquals(2, projection.frameForTime(99_999))
        assertEquals(3, projection.frameForTime(100_000))
        assertEquals(8, projection.frameForTime(299_999))
        assertEquals(9, projection.frameForTime(300_000))
        assertEquals(11, projection.frameForTime(399_999))
        assertEquals(11, projection.frameForTime(400_000))
        assertEquals(11, projection.frameForTime(Long.MAX_VALUE))
        assertEquals(0, projection.frameForTime(Long.MIN_VALUE))
        assertEquals(399_999L, projection.timeForPixel(412f, 12f, 400f, projection.fitted))
        assertEquals(11, projection.frameForPixel(900f, 12f, 400f, projection.fitted))
        assertEquals(400_000L, projection.frameEndUs(11))
    }

    @Test fun zoomKeepsThePlayheadAtTheSamePixelWithoutChangingItsFrame() {
        val before = projection.fitted
        val after = projection.zoom(before, 300_000, true)
        assertEquals(TimelineViewport(150_000, 200_000), after)
        val xBefore = projection.pixelForTime(300_000, 12f, 400f, before)
        val xAfter = projection.pixelForTime(300_000, 12f, 400f, after)
        assertEquals(312f, xBefore, 0f)
        assertEquals(xBefore, xAfter, 0f)
        assertEquals(9, projection.frameForPixel(xAfter, 12f, 400f, after))
        assertEquals(before, projection.zoom(after, 300_000, false))
    }

    @Test fun boundedZoomAndPanClampAtProjectEdgesAndKeepOriginalClock() {
        var viewport = projection.fitted
        repeat(30) { viewport = projection.zoom(viewport, 366_666, true) }
        assertEquals(66_667L, viewport.spanUs)
        assertTrue(366_666 in viewport.startUs..viewport.endUs)
        repeat(30) { viewport = projection.pan(viewport, -1) }
        assertEquals(0L, viewport.startUs)
        repeat(30) { viewport = projection.pan(viewport, 1) }
        assertEquals(400_000L, viewport.endUs)
        assertEquals(viewport, projection.pan(viewport, 1))
        assertEquals(times, projection.frameTimesUs)
        assertEquals(TimelineViewport(0, 400_000), projection.zoom(projection.fitted, 0, false))
    }

    @Test fun restoredViewportAndRequestedFrameClampAfterAProjectBecomesShorter() {
        val shorter = TimelineProjection(100_000, times.take(3))
        assertEquals(TimelineViewport(0, 100_000), shorter.clamp(TimelineViewport(Long.MAX_VALUE, Long.MAX_VALUE)))
        assertEquals(TimelineViewport(33_333, 66_667), shorter.clamp(TimelineViewport(350_000, 1)))
        assertEquals(TimelineViewport(0, 66_667), shorter.clamp(TimelineViewport(-500, -1)))
        assertEquals(66_666L, shorter.frameTime(11))
        assertEquals(0L, shorter.frameTime(-1))
        assertEquals(2, shorter.frameForPixel(400f, 0f, 400f, shorter.clamp(projection.fitted)))
    }

    @Test fun zoomAfterPanningAwayBringsThePlayheadBackIntoView() {
        val after = projection.zoom(TimelineViewport(0, 100_000), 300_000, true)
        assertTrue(300_000 in after.startUs..after.endUs)
        assertEquals(TimelineViewport(266_666, 66_667), after)
    }

    @Test fun unsupportedGeometryAndNonFiniteTouchesCannotBecomeRequests() {
        assertThrows(IllegalArgumentException::class.java) { TimelineProjection(0, emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { TimelineProjection(10_000_001, emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { TimelineProjection(100, listOf(0, 100)) }
        assertThrows(IllegalArgumentException::class.java) { TimelineProjection(100, listOf(0, 20, 20)) }
        assertThrows(IllegalArgumentException::class.java) { projection.frameForPixel(Float.NaN, 0f, 400f, projection.fitted) }
        assertThrows(IllegalArgumentException::class.java) { projection.frameForPixel(10f, 0f, 0f, projection.fitted) }
        assertEquals(TimelineViewport(0, 1), TimelineProjection(1, listOf(0)).clamp(TimelineViewport(100, 0)))
        assertThrows(IllegalArgumentException::class.java) { TimelineProjection(100, emptyList()).frameForTime(0) }
    }
}
