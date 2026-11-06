package org.libreframe.app.studio.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.ui.common.TrackPiece
import org.libreframe.app.studio.ui.common.sliderOriginFraction
import org.libreframe.app.studio.ui.common.sliderTrackPieces

class SliderTrackTest {
    private val width = 300f
    private val gap = 10f

    @Test
    fun signedRangeFillsFromItsZero() {
        assertEquals(0.5f, sliderOriginFraction(-1f, 1f), 0f)
        assertEquals(0.25f, sliderOriginFraction(-1f, 3f), 0f)
    }

    @Test
    fun unsignedRangesFillFromTheStart() {
        assertEquals(0f, sliderOriginFraction(0f, 1f), 0f)
        assertEquals(0f, sliderOriginFraction(0.03f, 0.25f), 0f)
        assertEquals(0f, sliderOriginFraction(0f, 0f), 0f)
    }

    @Test
    fun signedRangeAtZeroHasNoActivePiece() {
        val pieces = sliderTrackPieces(width, valueX = 150f, originX = 150f, gap = gap)
        assertEquals(listOf(TrackPiece(0f, 140f, false), TrackPiece(160f, 300f, false)), pieces)
    }

    @Test
    fun positiveValueFillsFromZeroUpToTheThumbGap() {
        val pieces = sliderTrackPieces(width, valueX = 220f, originX = 150f, gap = gap)
        assertEquals(
            listOf(TrackPiece(0f, 150f, false), TrackPiece(150f, 210f, true), TrackPiece(230f, 300f, false)),
            pieces,
        )
    }

    @Test
    fun negativeValueFillsBackToZeroFromTheThumbGap() {
        val pieces = sliderTrackPieces(width, valueX = 60f, originX = 150f, gap = gap)
        assertEquals(
            listOf(TrackPiece(0f, 50f, false), TrackPiece(70f, 150f, true), TrackPiece(150f, 300f, false)),
            pieces,
        )
    }

    @Test
    fun thumbJustPastZeroKeepsTheGapInsteadOfOverlapping() {
        val pieces = sliderTrackPieces(width, valueX = 154f, originX = 150f, gap = gap)
        assertEquals(listOf(TrackPiece(0f, 144f, false), TrackPiece(164f, 300f, false)), pieces)
        assertTrue(pieces.none { it.active })
    }

    @Test
    fun unsignedValueFillsFromTheStart() {
        val pieces = sliderTrackPieces(width, valueX = 100f, originX = 0f, gap = gap)
        assertEquals(listOf(TrackPiece(0f, 90f, true), TrackPiece(110f, 300f, false)), pieces)
    }

    @Test
    fun unsignedEndsDropTheEmptyPieces() {
        assertEquals(listOf(TrackPiece(10f, 300f, false)), sliderTrackPieces(width, 0f, 0f, gap))
        assertEquals(listOf(TrackPiece(0f, 290f, true)), sliderTrackPieces(width, width, 0f, gap))
    }

    @Test
    fun outOfRangePositionsAreClamped() {
        assertEquals(sliderTrackPieces(width, width, 0f, gap), sliderTrackPieces(width, 900f, -40f, gap))
        assertEquals(sliderTrackPieces(width, 0f, 0f, gap), sliderTrackPieces(width, -20f, 0f, gap))
    }

    @Test
    fun piecesNeverOverlapOrLeaveTheTrack() {
        for (value in 0..300 step 7) {
            for (origin in listOf(0f, 150f, 75f)) {
                val pieces = sliderTrackPieces(width, value.toFloat(), origin, gap)
                pieces.forEach { assertTrue("$it", it.start >= 0f && it.end <= width && it.start < it.end) }
                pieces.zipWithNext().forEach { (a, b) -> assertTrue("$a then $b", a.end <= b.start) }
            }
        }
    }
}
