package org.libreframe.app.studio.media.effects

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.Transform

class GraphicPlacementTest {
    private val anim = TitleAnimState()
    private val sticker = checkNotNull(CortoStickers.content("hello"))
    private val picture = GraphicContent(GraphicKind.PICTURE, uri = "content://media/7", widthPx = 4000, heightPx = 3000)

    private fun place(
        transform: Transform = Transform(),
        graphic: GraphicContent = sticker,
        localUs: Long = 1_000_000L,
        clipUs: Long = 3_000_000L,
        canvasW: Int = 1280,
        canvasH: Int = 720,
        frameScale: Float = 1f,
        bitmapW: Int = 512,
        bitmapH: Int = 512,
    ) = OverlayPlacement.computeGraphic(transform, graphic, localUs, clipUs, canvasW, canvasH, frameScale, bitmapW, bitmapH, anim)

    @Test
    fun scaleOneContainFitsTheBitmapInTheCanvas() {
        // Square sticker on a 16:9 canvas: the height limits it.
        assertEquals(720f / 512f, place().scaleX, 1e-5f)
        // 4:3 picture on 16:9: the height limits it too, whatever resolution it was decoded at.
        val full = place(graphic = picture, bitmapW = 2048, bitmapH = 1536)
        assertEquals(720f / 1536f, full.scaleX, 1e-5f)
        assertEquals(full.scaleX, full.scaleY, 0f)
        // Portrait canvas: the width limits the square sticker.
        assertEquals(720f / 512f, place(canvasW = 720, canvasH = 1280).scaleX, 1e-5f)
    }

    @Test
    fun userScaleAndOutputRatioMultiplyTheFit() {
        val p = place(Transform(scale = 0.5f), frameScale = 1.5f)
        assertEquals(0.5f * 1.5f * 720f / 512f, p.scaleX, 1e-5f)
    }

    @Test
    fun positionRotationAndFlipsFollowTheTitleConventions() {
        val p = place(Transform(x = 0.25f, y = 0.1f, rotationDegrees = 30f, flipHorizontal = true))
        assertEquals(0.5f, p.anchorX, 1e-6f)
        assertEquals(-0.2f, p.anchorY, 1e-6f)
        assertEquals(-30f, p.rotationDegreesCcw, 1e-6f)
        assertTrue(p.scaleX < 0f && p.scaleY > 0f)
    }

    @Test
    fun opacityAndTheGraphicsOwnAnimationSetTheAlpha() {
        val fading = sticker.copy(animationIn = TextAnimation.FADE)
        val p = place(Transform(opacity = 0.5f), fading, localUs = 200_000L)
        assertEquals(0.5f * 0.875f, p.alpha, 1e-6f)
        val pop = sticker.copy(animationIn = TextAnimation.POP)
        assertEquals((0.5f + 0.5f * 0.578125f) * 720f / 512f, place(graphic = pop, localUs = 100_000L).scaleX, 1e-4f)
    }

    @Test
    fun outsideTheClipOrWithoutPixelsItIsHidden() {
        assertEquals(OverlayPlacement.HIDDEN, place(localUs = -1L))
        assertEquals(OverlayPlacement.HIDDEN, place(localUs = 3_000_000L))
        assertEquals(OverlayPlacement.HIDDEN, place(Transform(opacity = 0f)))
        assertEquals(OverlayPlacement.HIDDEN, place(bitmapW = 0))
        assertEquals(OverlayPlacement.HIDDEN, place(bitmapH = -4))
        assertEquals(OverlayPlacement.HIDDEN, place(canvasW = 0))
    }

    @Test
    fun importLimitsRefuseUnreadableHugeAndOversizedImages() {
        assertNull(GraphicLimits.refusal(4000, 3000, 12L * 1024 * 1024))
        assertNotNull(GraphicLimits.refusal(0, 3000, 1L))
        assertEquals("This image is larger than 40 MB.", GraphicLimits.refusal(10, 10, StudioLimits.MAX_GRAPHIC_FILE_BYTES + 1))
        assertEquals(
            "This image is wider or taller than ${StudioLimits.MAX_GRAPHIC_SIDE_PX} pixels.",
            GraphicLimits.refusal(StudioLimits.MAX_GRAPHIC_SIDE_PX + 1, 100, 1L),
        )
        assertEquals(
            "This image has too many pixels (over 120 megapixels).",
            GraphicLimits.refusal(12_000, 12_000, 1L),
        )
        assertNull(GraphicLimits.refusal(StudioLimits.MAX_GRAPHIC_SIDE_PX, 100, StudioLimits.MAX_GRAPHIC_FILE_BYTES))
    }

    @Test
    fun decodeSizeFollowsTheCanvasUpToTheCap() {
        assertEquals(1280, GraphicLimits.decodeSide(1280, 720))
        assertEquals(1920, GraphicLimits.decodeSide(1080, 1920))
        assertEquals(GraphicLimits.MAX_DECODE_SIDE_PX, GraphicLimits.decodeSide(3840, 2160))
        assertEquals(64, GraphicLimits.decodeSide(0, 0))

        assertEquals(1, GraphicLimits.sampleSize(512, 512, 1280))
        assertEquals(1, GraphicLimits.sampleSize(2048, 1536, 2048))
        assertEquals(2, GraphicLimits.sampleSize(4000, 3000, 2048))
        assertEquals(4, GraphicLimits.sampleSize(4000, 3000, 1280))
        assertEquals(8, GraphicLimits.sampleSize(16_000, 7_500, 2048))
        assertEquals(1, GraphicLimits.sampleSize(0, 0, 2048))
    }

    @Test
    fun exifQuarterTurnsSwapTheDisplayedSides() {
        val upright = ImageHeader(4000, 3000, ImageHeader.EXIF_NORMAL, 1L, "a.jpg")
        assertEquals(4000, upright.width)
        assertEquals(3000, upright.height)
        for (orientation in 2..4) assertEquals(4000, upright.copy(orientation = orientation).width)
        for (orientation in 5..8) {
            val turned = upright.copy(orientation = orientation)
            assertEquals(3000, turned.width)
            assertEquals(4000, turned.height)
        }
    }

    @Test
    fun bandedDilationEqualsTheWholeImageResult() {
        val width = 7
        val height = 23
        val random = java.util.Random(42)
        val source = IntArray(width * height) {
            when (random.nextInt(4)) {
                0 -> 0
                1 -> 0x00_123456
                2 -> (random.nextInt(255) + 1 shl 24) or (random.nextInt() and 0xFFFFFF)
                else -> 0xFF_000000.toInt() or (random.nextInt() and 0xFFFFFF)
            }
        }
        val whole = source.copyOf().also { StraightAlpha.dilate(it, width, height) }

        // Same band walk as StraightAlpha.dilateInPlace, with a 5-row band.
        val band = 5
        val banded = source.copyOf()
        var start = 0
        while (start < height) {
            val end = minOf(height, start + band)
            val top = maxOf(0, start - 1)
            val rows = minOf(height, end + 1) - top
            val buffer = IntArray(width * rows)
            System.arraycopy(banded, top * width, buffer, 0, width * rows)
            StraightAlpha.dilateRows(buffer, width, rows, start - top, end - top)
            System.arraycopy(buffer, (start - top) * width, banded, start * width, width * (end - start))
            start = end
        }
        assertArrayEquals(whole, banded)
    }
}
