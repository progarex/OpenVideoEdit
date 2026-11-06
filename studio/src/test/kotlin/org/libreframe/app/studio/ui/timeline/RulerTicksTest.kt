package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulerTicksTest {
    private fun collect(spec: RulerSpec, from: Long, to: Long): List<Pair<Long, Boolean>> {
        val out = ArrayList<Pair<Long, Boolean>>()
        spec.forEachTick(from, to) { t, major -> out += t to major }
        return out
    }

    @Test
    fun defaultZoomUsesSecondMajorsWithFifthSecondMinors() {
        val spec = RulerTicks.spec(64f)
        assertEquals(RulerLevel.SECOND, spec.level)
        assertEquals(1_000_000.0, spec.majorStepUs, 0.001)
        assertEquals(200_000.0, spec.minorStepUs, 0.001)
        assertEquals(5, spec.majorEvery)
    }

    @Test
    fun maxZoomShowsFramesAtThirtyFps() {
        val spec = RulerTicks.spec(640f, fps = 30)
        assertEquals(RulerLevel.FRAME, spec.level)
        assertEquals(3, spec.majorEvery)
        assertEquals(1_000_000.0 / 30.0, spec.minorStepUs, 0.001)
    }

    @Test
    fun frameMajorsAlwaysDivideTheFrameRate() {
        for (fps in intArrayOf(24, 25, 30, 50, 60)) {
            val spec = RulerTicks.spec(640f, fps)
            if (spec.level == RulerLevel.FRAME) {
                val framesPerMajor = Math.round(spec.majorStepUs / (1_000_000.0 / fps)).toInt()
                assertEquals("fps=$fps", 0, fps % framesPerMajor)
            }
        }
    }

    @Test
    fun minimumZoomStaysAtTenSecondMajorsSoTheMinuteLevelIsUnreachable() {
        val spec = RulerTicks.spec(8f)
        assertEquals(RulerLevel.SECOND, spec.level)
        assertEquals(10_000_000.0, spec.majorStepUs, 0.001)
    }

    @Test
    fun spacingNeverDropsBelowTheMinimumAtAnyZoom() {
        for (dp in floatArrayOf(8f, 12f, 20f, 32f, 48f, 64f, 100f, 150f, 250f, 400f, 640f)) {
            for (fps in intArrayOf(24, 30)) {
                val spec = RulerTicks.spec(dp, fps)
                val dpPerUs = dp / 1_000_000.0
                assertTrue("major dp=$dp fps=$fps", spec.majorStepUs * dpPerUs >= RulerTicks.MIN_MAJOR_DP - 1e-6)
                assertTrue("minor dp=$dp fps=$fps", spec.minorStepUs * dpPerUs >= RulerTicks.MIN_MINOR_DP - 1e-6)
            }
        }
    }

    @Test
    fun ticksCoverTheWindowWithMajorsEveryFifth() {
        val ticks = collect(RulerTicks.spec(64f), 0L, 3 * SEC)
        assertEquals((0..15).map { it * 200_000L }, ticks.map { it.first })
        assertEquals(listOf(0L, SEC, 2 * SEC, 3 * SEC), ticks.filter { it.second }.map { it.first })
    }

    @Test
    fun ticksAreClampedToTheProjectRange() {
        val spec = RulerTicks.spec(64f)
        assertEquals(0L, collect(spec, -5 * SEC, SEC).first().first)
        val last = collect(spec, 3_599 * SEC, 4_000 * SEC).last().first
        assertEquals(3_600 * SEC, last)
        assertTrue(collect(spec, 4_000 * SEC, 5_000 * SEC).isEmpty())
    }

    @Test
    fun tickCountIsBounded() {
        var count = 0
        RulerSpec(RulerLevel.FRAME, 1.0, 5, 30).forEachTick(0L, 3_600 * SEC) { _, _ -> count++ }
        assertEquals(RulerTicks.MAX_TICKS, count)
    }

    @Test
    fun frameGridTimesAreExactAtWholeSeconds() {
        val spec = RulerTicks.spec(640f, 30)
        val times = collect(spec, 0L, 2 * SEC).map { it.first }
        assertTrue(times.contains(SEC))
        assertTrue(times.contains(2 * SEC))
    }

    @Test
    fun labelsReadSecondsFramesAndTenths() {
        val seconds = RulerTicks.spec(64f)
        assertEquals("0:00", seconds.label(0L))
        assertEquals("0:01", seconds.label(SEC))
        assertEquals("1:00", seconds.label(60 * SEC))

        val frames = RulerTicks.spec(640f, 30)
        assertEquals("5f", frames.label(166_667L))
        assertEquals("0:01", frames.label(SEC))

        val halves = RulerTicks.spec(120f)
        assertEquals("0:01.5", halves.label(1_500_000L))
    }

    @Test
    fun nominalFpsRoundsAndFallsBack() {
        assertEquals(30, RulerTicks.nominalFps(29.97f))
        assertEquals(24, RulerTicks.nominalFps(23.976f))
        assertEquals(30, RulerTicks.nominalFps(0f))
        assertEquals(30, RulerTicks.nominalFps(Float.NaN))
        assertEquals(120, RulerTicks.nominalFps(500f))
    }
}
