package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class TitleShapeOracleTest {
    private val width = 40
    private val height = 20

    @Test fun onePixelPerAxisOffsetPassesButTwoPixelsFailWithoutAlignmentSearch() {
        val reference = letters()
        assertTrue(compare(reference, shifted(reference, 1, 1)).matches)
        val two = compare(reference, shifted(reference, 2, 0))
        assertFalse(two.matches)
        assertEquals(2, two.maximumBoundsDelta)
    }

    @Test fun missingOrBrokenStrokeFailsEvenWhenOuterBoundsAreUnchanged() {
        val reference = letters()
        val missing = reference.copyOf()
        for (y in 2..14) for (x in 8..9) if (y !in 7..8) missing[y * width + x] = false
        val lost = compare(reference, missing)
        assertEquals(lost.referenceBounds, lost.decodedBounds)
        assertFalse(lost.matches)
        assertTrue(lost.missingReferenceContourPixels > 0 || lost.extraDecodedContourPixels > 0)
        val broken = reference.copyOf()
        for (y in 9..12) for (x in 2..3) broken[y * width + x] = false
        val gap = compare(reference, broken)
        assertEquals(gap.referenceBounds, gap.decodedBounds)
        assertFalse(gap.matches)
    }

    @Test fun filledHoleAndOversizedInkAreRejectedRatherThanComparingOnlyBoundingBoxes() {
        val ring = BooleanArray(width * height)
        for (y in 2..15) for (x in 2..14) if (x !in 6..10 || y !in 6..11) ring[y * width + x] = true
        val filled = ring.copyOf()
        for (y in 6..11) for (x in 6..10) filled[y * width + x] = true
        val hole = compare(ring, filled)
        assertEquals(hole.referenceBounds, hole.decodedBounds)
        assertFalse(hole.matches)
        assertTrue(hole.missingReferenceContourPixels > 0)
        val oversized = letters().also { it[10 * width + 38] = true }
        assertFalse(compare(letters(), oversized).matches)
    }

    @Test fun inactiveFramesRequireBothMasksToBeEmpty() {
        val empty = BooleanArray(width * height)
        assertTrue(compare(empty, empty).matches)
        assertFalse(compare(empty, letters()).matches)
        assertFalse(compare(letters(), empty).matches)
    }

    private fun letters(): BooleanArray = BooleanArray(width * height).also { pixels ->
        for (start in listOf(2, 20)) {
            for (y in 2..14) for (x in start..start + 7) {
                if (x <= start + 1 || x >= start + 6 || y in 7..8) pixels[y * width + x] = true
            }
        }
    }
    private fun shifted(mask: BooleanArray, dx: Int, dy: Int): BooleanArray = BooleanArray(mask.size).also { output ->
        mask.forEachIndexed { i, ink ->
            val x = i % width + dx; val y = i / width + dy
            if (ink && x in 0 until width && y in 0 until height) output[y * width + x] = true
        }
    }
    private fun compare(reference: BooleanArray, decoded: BooleanArray) =
        TitleShapeOracle.compare(width, height, reference, decoded)
}
