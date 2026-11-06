package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.port.Waveform

class TilesWaveformTest {
    private fun cells(origin: Double, end: Double, viewLeft: Float, viewRight: Float, cell: Float): List<Triple<Int, Float, Float>> {
        val out = ArrayList<Triple<Int, Float, Float>>()
        CellGrid.forEachCell(origin, end, viewLeft, viewRight, cell) { i, l, r -> out += Triple(i, l, r) }
        return out
    }

    @Test
    fun cellsStartAtTheClipEdgeAndTheLastOneIsClipped() {
        val result = cells(100.0, 350.0, 0f, 1000f, 100f)
        assertEquals(listOf(0, 1, 2), result.map { it.first })
        assertEquals(listOf(100f, 200f, 300f), result.map { it.second })
        assertEquals(350f, result.last().third, 0f)
    }

    @Test
    fun cellsAreCulledToTheViewportEvenWhenTheClipStartsFarOffscreen() {
        val result = cells(-10_000.0, 10_000.0, 0f, 300f, 100f)
        assertEquals(listOf(100, 101, 102), result.map { it.first })
        assertEquals(listOf(0f, 100f, 200f), result.map { it.second })
        assertTrue(cells(100.0, 400.0, 500f, 600f, 100f).isEmpty())
        assertTrue(cells(100.0, 100.0, 0f, 600f, 100f).isEmpty())
    }

    @Test
    fun tileSizeFollowsTheAspectRatioWithinBounds() {
        assertEquals(177.78f, ThumbnailTiles.tileWidthPx(100f, 16f / 9f), 0.01f)
        assertEquals(50f, ThumbnailTiles.tileWidthPx(100f, 0.1f), 0.001f)
        assertEquals(200f, ThumbnailTiles.tileWidthPx(100f, 10f), 0.001f)
        assertEquals(177.78f, ThumbnailTiles.tileWidthPx(100f, Float.NaN), 0.01f)
    }

    @Test
    fun requestHeightIsBucketedToSixteenPixels() {
        assertEquals(112, ThumbnailTiles.requestHeightPx(100f))
        assertEquals(16, ThumbnailTiles.requestHeightPx(16f))
        assertEquals(16, ThumbnailTiles.requestHeightPx(1f))
        assertEquals(16, ThumbnailTiles.requestHeightPx(0f))
    }

    @Test
    fun quantisationStepIsTheLargestLadderStepNotAboveATile() {
        assertEquals(1_000_000L, ThumbnailTiles.stepFor(1_300_000L))
        assertEquals(50_000L, ThumbnailTiles.stepFor(90_000L))
        assertEquals(10_000L, ThumbnailTiles.stepFor(10_000L))
        assertEquals(300_000_000L, ThumbnailTiles.stepFor(400_000_000L))
    }

    @Test
    fun adjacentTilesNeverShareAKey() {
        val clip = videoClip("v", 0L, 60 * SEC)
        val keys = (0..5).map { ThumbnailTiles.sourceTimeUs(clip, it, 1_300_000.0) }
        assertEquals(listOf(0L, SEC, 3 * SEC, 4 * SEC, 5 * SEC, 7 * SEC), keys)
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun sourceTimeIsClampedIntoTheClipsSourceRange() {
        val clip = videoClip("v", 0L, 3 * SEC, sourceInUs = 2_300_000L)
        assertEquals(2_300_000L, ThumbnailTiles.sourceTimeUs(clip, 0, SEC.toDouble()))
        assertEquals(clip.sourceOutUs - 1L, ThumbnailTiles.sourceTimeUs(clip, 10, SEC.toDouble()))
    }

    @Test
    fun tilesAdvanceBySpeedScaledSourceTime() {
        val clip = videoClip("fast", 0L, 10 * SEC, speed = 2f)
        assertEquals(4 * SEC, ThumbnailTiles.sourceTimeUs(clip, 2, SEC.toDouble()))
    }

    @Test
    fun waveformBarTakesTheMaximumPeakOfItsSourceRange() {
        val waveform = Waveform(10, floatArrayOf(0.1f, 0.5f, 0.2f, 0.9f, 0.3f))
        assertEquals(0.1f, WaveformBars.peak(waveform, 0.0, 100_000.0), 0f)
        assertEquals(0.9f, WaveformBars.peak(waveform, 0.0, 400_000.0), 0f)
        assertEquals(0.2f, WaveformBars.peak(waveform, 250_000.0, 260_000.0), 0f)
        assertEquals(0.1f, WaveformBars.peak(waveform, -100_000.0, 100_000.0), 0f)
    }

    @Test
    fun waveformPastTheEndOrWithoutDataIsSilent() {
        assertEquals(0f, WaveformBars.peak(Waveform(10, floatArrayOf(0.5f)), 600_000.0, 700_000.0), 0f)
        assertEquals(0f, WaveformBars.peak(Waveform(10, FloatArray(0)), 0.0, 1_000_000.0), 0f)
        assertEquals(0f, WaveformBars.peak(Waveform(0, floatArrayOf(0.5f)), 0.0, 1_000_000.0), 0f)
    }

    @Test
    fun silenceStaysAThinBaselineAndFullScaleFillsTheLane() {
        assertEquals(0.06f, WaveformBars.barFraction(0f), 0.0001f)
        assertEquals(1f, WaveformBars.barFraction(1f), 0.0001f)
        assertEquals(1f, WaveformBars.barFraction(5f), 0.0001f)
        assertEquals(0.06f, WaveformBars.barFraction(-1f), 0.0001f)
    }

    @Test
    fun quietAbsolutePeaksAreLiftedByThePerceptualCurve() {
        // A -28 dBFS source (peak 0.04) would be a 10 % sliver on a linear scale.
        assertEquals(0.06f + 0.94f * 0.2f, WaveformBars.barFraction(0.04f), 0.0001f)
        assertTrue(WaveformBars.barFraction(0.04f) > 0.2f)
        assertTrue(WaveformBars.barFraction(0.0001f) < 0.07f)
    }

    @Test
    fun louderPeaksNeverDrawShorterBars() {
        var previous = WaveformBars.barFraction(0f)
        for (step in 1..100) {
            val fraction = WaveformBars.barFraction(step / 100f)
            assertTrue("peak ${step / 100f}", fraction > previous)
            previous = fraction
        }
    }
}
