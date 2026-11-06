package org.libreframe.app.studio.media.effects

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StraightAlphaTest {
    private val red = 0xFFFF0000.toInt()
    private val clear = 0x00000000

    @Test
    fun transparentNeighboursOfAnOpaquePixelTakeItsColourAndStayTransparent() {
        val pixels = IntArray(9) { clear }
        pixels[4] = red
        StraightAlpha.dilate(pixels, 3, 3)
        for (i in pixels.indices) {
            if (i == 4) {
                assertEquals(red, pixels[i])
            } else {
                assertEquals("pixel $i", 0x00FF0000, pixels[i])
            }
        }
    }

    @Test
    fun transparentPixelTakesTheMostOpaqueNeighbour() {
        val faint = 0x10_00FF00
        val strong = 0xC0_0000FF.toInt()
        val pixels = intArrayOf(faint, clear, strong)
        StraightAlpha.dilate(pixels, 3, 1)
        assertEquals(0x00_0000FF, pixels[1])
        assertEquals(faint, pixels[0])
        assertEquals(strong, pixels[2])
    }

    @Test
    fun dilationReachesOnlyOnePixelAndNeverCascades() {
        val pixels = intArrayOf(red, clear, clear, clear, clear)
        StraightAlpha.dilate(pixels, 5, 1)
        assertArrayEquals(intArrayOf(red, 0x00FF0000, clear, clear, clear), pixels)
    }

    @Test
    fun fullyTransparentImagesAreLeftAlone() {
        val pixels = IntArray(12) { clear }
        StraightAlpha.dilate(pixels, 4, 3)
        assertArrayEquals(IntArray(12) { clear }, pixels)
    }

    @Test
    fun partiallyTransparentPixelsAreNeverModified() {
        val half = 0x80_336699.toInt()
        val pixels = intArrayOf(half, red, half, red)
        val before = pixels.copyOf()
        StraightAlpha.dilate(pixels, 2, 2)
        assertArrayEquals(before, pixels)
    }

    @Test
    fun cornersAndEdgesIgnoreNeighboursOutsideTheImage() {
        val pixels = intArrayOf(clear, clear, clear, red)
        StraightAlpha.dilate(pixels, 2, 2)
        assertArrayEquals(intArrayOf(0x00FF0000, 0x00FF0000, 0x00FF0000, red), pixels)
    }

    @Test
    fun tooSmallPixelArrayIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { StraightAlpha.dilate(IntArray(3), 2, 2) }
    }
}
