package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewWindowTest {
    @Test
    fun theSpanIsTheViewportWidthInTime() {
        // 100 dp per second at density 1 is 100 px per second, so 360 px show 3.6 s.
        assertEquals(3_600_000L, ViewWindow.spanUs(360, TimeScale.pxPerUs(100f, 1f)))
        // The same zoom on a 2x screen shows half as much time across the same pixel width.
        assertEquals(1_800_000L, ViewWindow.spanUs(360, TimeScale.pxPerUs(100f, 2f)))
    }

    @Test
    fun theBucketIsAQuarterOfTheSpanWithAFloor() {
        assertEquals(900_000L, ViewWindow.bucketUs(3_600_000L))
        assertEquals(ViewWindow.MIN_BUCKET_US, ViewWindow.bucketUs(200_000L))
        assertEquals(ViewWindow.MIN_BUCKET_US, ViewWindow.bucketUs(0L))
    }

    @Test
    fun theWindowReachesOneAndAHalfSpansEitherSide() {
        assertEquals(5_400_000L, ViewWindow.halfWindowUs(3_600_000L))
        assertEquals(0L, ViewWindow.halfWindowUs(0L))
    }
}
