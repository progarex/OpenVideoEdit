package org.libreframe.app.studio.media.engine

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Transform

class OverlayMathTest {
    private fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        (m[0] * x + m[4] * y + m[12]) to (m[1] * x + m[5] * y + m[13])

    @Test
    fun identityTransformIsTheIdentityPlacement() {
        assertEquals(Placement.IDENTITY, Placement.from(Transform()))
        assertTrue(Placement.from(Transform()).isIdentity)
        assertArrayEquals(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            Placement.IDENTITY.matrix(1280, 720),
            1e-6f,
        )
    }

    @Test
    fun domainConventionsAreConvertedToMedia3Conventions() {
        val p = Placement.from(Transform(x = 0.25f, y = 0.1f, scale = 0.5f, rotationDegrees = 30f, opacity = 0.4f))
        assertEquals(0.5f, p.anchorX, 1e-6f)
        assertEquals(-0.2f, p.anchorY, 1e-6f)
        assertEquals(0.5f, p.scale, 1e-6f)
        assertEquals(-30f, p.rotationDegreesCcw, 1e-6f)
        assertEquals(0.4f, p.alpha, 1e-6f)
    }

    @Test
    fun outOfRangeAndNonFiniteValuesAreSanitised() {
        val high = Placement.from(Transform(scale = 100f, opacity = 3f))
        assertEquals(Transform.MAX_SCALE, high.scale, 0f)
        assertEquals(1f, high.alpha, 0f)

        val low = Placement.from(Transform(scale = 0f, opacity = -1f))
        assertEquals(Transform.MIN_SCALE, low.scale, 0f)
        assertEquals(0f, low.alpha, 0f)

        val nan = Placement.from(Transform(x = Float.NaN, y = Float.POSITIVE_INFINITY, scale = Float.NaN, rotationDegrees = Float.NaN, opacity = Float.NaN))
        assertEquals(Placement.IDENTITY, nan)
    }

    @Test
    fun matrixAppliesScaleThenTranslation() {
        val m = Placement(anchorX = 0.5f, anchorY = -0.2f, scale = 0.5f, rotationDegreesCcw = 0f, alpha = 1f).matrix(1000, 1000)
        assertEquals(0.5f, m[0], 1e-6f)
        assertEquals(0.5f, m[5], 1e-6f)
        assertEquals(0.5f, m[12], 1e-6f)
        assertEquals(-0.2f, m[13], 1e-6f)
        val corner = apply(m, 1f, 1f)
        assertEquals(1f, corner.first, 1e-6f)
        assertEquals(0.3f, corner.second, 1e-6f)
    }

    @Test
    fun clockwiseQuarterTurnOnAWideCanvasRotatesInPixelSpace() {
        val m = Placement.from(Transform(rotationDegrees = 90f)).matrix(1280, 720)
        // Right-edge midpoint goes to the bottom-edge direction: 640 px right becomes 640 px down = -1.7778 NDC-y.
        val right = apply(m, 1f, 0f)
        assertEquals(0f, right.first, 1e-5f)
        assertEquals(-1.7778f, right.second, 1e-3f)
        // Top-edge midpoint (360 px up) goes 360 px to the right = 0.5625 NDC-x.
        val top = apply(m, 0f, 1f)
        assertEquals(0.5625f, top.first, 1e-5f)
        assertEquals(0f, top.second, 1e-5f)
    }

    @Test
    fun rotationNeverShearsTheLayer() {
        val width = 1920
        val height = 1080
        val s = 0.8f
        val phi = -37f
        val m = Placement(0f, 0f, s, phi, 1f).matrix(width, height)
        // Pixel-space linear part is D * M * D^-1 with D = diag(w/2, h/2); it must be s * rotation(phi).
        val p00 = m[0]
        val p01 = m[4] * width / height
        val p10 = m[1] * height / width
        val p11 = m[5]
        val rad = Math.toRadians(phi.toDouble())
        assertEquals(s * cos(rad).toFloat(), p00, 1e-5f)
        assertEquals(s * cos(rad).toFloat(), p11, 1e-5f)
        assertEquals(-s * sin(rad).toFloat(), p01, 1e-5f)
        assertEquals(s * sin(rad).toFloat(), p10, 1e-5f)
    }

    @Test
    fun matricesAreFreshArrays() {
        val placement = Placement.IDENTITY
        val a = placement.matrix(100, 100)
        a[0] = 7f
        assertEquals(1f, placement.matrix(100, 100)[0], 0f)
    }

    @Test
    fun opacityMatrixScalesRgbOnly() {
        val m = opacityMatrix(0.5f)
        assertEquals(0.5f, m[0], 0f)
        assertEquals(0.5f, m[5], 0f)
        assertEquals(0.5f, m[10], 0f)
        assertEquals(1f, m[15], 0f)
        assertEquals(0f, m[12], 0f)
        assertEquals(1f, opacityMatrix(Float.NaN)[0], 0f)
        assertEquals(1f, opacityMatrix(5f)[0], 0f)
        assertEquals(0f, opacityMatrix(-1f)[0], 0f)
    }

    @Test
    fun fullCropNeedsNoEffect() {
        assertNull(cropToNdc(CropRect()))
    }

    @Test
    fun cropMapsToMedia3NdcWithYUp() {
        val ndc = cropToNdc(CropRect(left = 0.25f, top = 0.1f, right = 0.75f, bottom = 0.9f))
        assertNotNull(ndc)
        assertEquals(-0.5f, ndc!!.left, 1e-6f)
        assertEquals(0.5f, ndc.right, 1e-6f)
        assertEquals(-0.8f, ndc.bottom, 1e-6f)
        assertEquals(0.8f, ndc.top, 1e-6f)
    }

    @Test
    fun degenerateCropsStayAtLeastOnePercentAndOrdered() {
        for (crop in listOf(
            CropRect(0.6f, 0f, 0.6f, 1f),
            CropRect(0.8f, 0.8f, 0.2f, 0.2f),
            CropRect(Float.NaN, Float.NaN, Float.NaN, Float.NaN),
            CropRect(-2f, 0.2f, 0.5f, 3f),
            CropRect(0.995f, 0.995f, 1f, 1f),
        )) {
            val ndc = cropToNdc(crop)
            assertNotNull(ndc)
            assertTrue("$crop -> $ndc", ndc!!.right - ndc.left >= 0.0199f)
            assertTrue("$crop -> $ndc", ndc.top - ndc.bottom >= 0.0199f)
            assertTrue(ndc.left >= -1f && ndc.right <= 1f && ndc.bottom >= -1f && ndc.top <= 1f)
        }
    }

    @Test
    fun preScaleOnlyDownscalesAndKeepsAspect() {
        assertEquals(1280 to 720, preScaleSize(1920, 1080, CropRect(), CANVAS_720))
        assertNull(preScaleSize(640, 360, CropRect(), CANVAS_720))
        assertNull(preScaleSize(1280, 720, CropRect(), CANVAS_720))
        assertNull(preScaleSize(0, 0, CropRect(), CANVAS_720))

        // The right half of a 4K frame is 1920x2160 -> fitted into 1280x720 -> 640x720.
        assertEquals(640 to 720, preScaleSize(3840, 2160, CropRect(left = 0.5f), CANVAS_720))

        val portrait = preScaleSize(1080, 1920, CropRect(), CANVAS_720)
        assertNotNull(portrait)
        assertEquals(720, portrait!!.second)
        assertTrue(portrait.first % 2 == 0 && portrait.first in 402..406)
    }

    // ---- Geometry contract shared with the preview handles: canvas pixels, y DOWN, rotation CLOCKWISE ----

    private data class Px(val x: Float, val y: Float)

    private fun fitFactor(canvas: Canvas, clipW: Int, clipH: Int): Float =
        minOf(canvas.width.toFloat() / clipW, canvas.height.toFloat() / clipH)

    /** Where a corner (-1/+1 per axis) of the clip must land, written straight from the Transform documentation. */
    private fun contractCorner(canvas: Canvas, clipW: Int, clipH: Int, t: Transform, cornerX: Int, cornerY: Int): Px {
        val fit = fitFactor(canvas, clipW, clipH)
        val dx = cornerX * clipW * fit / 2f * t.scale
        val dy = cornerY * clipH * fit / 2f * t.scale
        val rad = Math.toRadians(t.rotationDegrees.toDouble())
        val rx = dx * cos(rad) - dy * sin(rad)
        val ry = dx * sin(rad) + dy * cos(rad)
        return Px(
            (canvas.width / 2f + t.x * canvas.width + rx).toFloat(),
            (canvas.height / 2f + t.y * canvas.height + ry).toFloat(),
        )
    }

    /** The same corner through the production path: fitted corner in layer NDC -> Placement matrix -> canvas pixels. */
    private fun renderedCorner(canvas: Canvas, clipW: Int, clipH: Int, t: Transform, cornerX: Int, cornerY: Int): Px {
        val fit = fitFactor(canvas, clipW, clipH)
        val ndcX = cornerX * clipW * fit / canvas.width
        val ndcY = -cornerY * clipH * fit / canvas.height
        val (outX, outY) = apply(Placement.from(t).matrix(canvas.width, canvas.height), ndcX, ndcY)
        return Px(canvas.width / 2f + outX * canvas.width / 2f, canvas.height / 2f - outY * canvas.height / 2f)
    }

    @Test
    fun quarterTurnOfAFourByThreeClipLandsWhereTheUserSeesIt() {
        // A 4:3 clip fits a 1280x720 canvas as 960x720; turned 90 degrees clockwise it is a 720x960 portrait that stays
        // centred and overflows the canvas vertically.
        val canvas = Canvas(1280, 720)
        val t = Transform(rotationDegrees = 90f)
        val expected = mapOf(
            (-1 to -1) to Px(1000f, -120f), // top-left travels to the top-right
            (1 to -1) to Px(1000f, 840f), // top-right -> bottom-right
            (1 to 1) to Px(280f, 840f), // bottom-right -> bottom-left
            (-1 to 1) to Px(280f, -120f), // bottom-left -> top-left
        )
        for ((corner, px) in expected) {
            val got = renderedCorner(canvas, 640, 480, t, corner.first, corner.second)
            assertEquals("x of $corner", px.x, got.x, 0.5f)
            assertEquals("y of $corner", px.y, got.y, 0.5f)
        }
    }

    @Test
    fun scaleOffsetAndQuarterTurnComposeInTheDocumentedOrder() {
        // Scale about the clip centre, rotate about the same centre, THEN offset (x/y are canvas fractions, y down).
        val canvas = Canvas(1280, 720)
        val t = Transform(x = 0.2f, y = 0.1f, scale = 0.5f, rotationDegrees = 90f)
        // Fitted 960x720 -> 480x360 -> turned: 360 wide, 480 tall, centred at (640 + 256, 360 + 72) = (896, 432).
        val topLeft = renderedCorner(canvas, 640, 480, t, -1, -1)
        val bottomRight = renderedCorner(canvas, 640, 480, t, 1, 1)
        assertEquals(896f + 180f, topLeft.x, 0.5f)
        assertEquals(432f - 240f, topLeft.y, 0.5f)
        assertEquals(896f - 180f, bottomRight.x, 0.5f)
        assertEquals(432f + 240f, bottomRight.y, 0.5f)
    }

    @Test
    fun rotationPivotsAboutTheClipCentreNotTheCanvasCentre() {
        val canvas = Canvas(1280, 720)
        val t = Transform(x = 0.25f, y = -0.2f, scale = 0.5f, rotationDegrees = 90f)
        val corners = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (cx, cy) -> renderedCorner(canvas, 640, 480, t, cx, cy) }
        assertEquals(640f + 0.25f * 1280f, corners.map { it.x }.average().toFloat(), 0.5f)
        assertEquals(360f - 0.2f * 720f, corners.map { it.y }.average().toFloat(), 0.5f)
    }

    @Test
    fun pipelineMatchesTheContractForNonSquareClipsAcrossCanvasesRotationsScalesAndOffsets() {
        val canvases = listOf(Canvas(1280, 720), Canvas(720, 1280), Canvas(1080, 1080))
        val clips = listOf(640 to 480, 1080 to 1920, 1920 to 1080, 800 to 800)
        val transforms = listOf(
            Transform(rotationDegrees = 90f),
            Transform(rotationDegrees = 90f, scale = 0.6f, x = 0.2f, y = 0.1f),
            Transform(rotationDegrees = 270f, scale = 0.5f, x = 0.2f, y = -0.15f),
            Transform(rotationDegrees = 180f, scale = 2f),
            Transform(rotationDegrees = -37f, scale = 0.75f, x = -0.3f, y = 0.25f),
            Transform(rotationDegrees = 12.5f, scale = 3f, x = 0.6f, y = -0.45f),
        )
        for (canvas in canvases) for ((w, h) in clips) for (t in transforms) for (cx in intArrayOf(-1, 1)) for (cy in intArrayOf(-1, 1)) {
            val want = contractCorner(canvas, w, h, t, cx, cy)
            val got = renderedCorner(canvas, w, h, t, cx, cy)
            val label = "$canvas clip ${w}x$h $t corner ($cx,$cy)"
            assertEquals("x: $label", want.x, got.x, 0.6f)
            assertEquals("y: $label", want.y, got.y, 0.6f)
        }
    }

    @Test
    fun theCompositorRotationFormulaAgreesWithThePlacementMatrix() {
        // Media3's OverlayMatrixProvider (used for multi-layer export) computes
        //   anchor * overlayAspect * scale * aspectCorrectedRotation(ccw)
        // for a canvas-sized layer frame. Re-derive it from the same Placement fields and compare with matrix().
        val canvas = Canvas(1280, 720)
        val p = Placement.from(Transform(x = 0.2f, y = 0.1f, scale = 0.6f, rotationDegrees = 90f, opacity = 0.5f))
        val aspect = canvas.height.toFloat() / canvas.width
        val rad = Math.toRadians(p.rotationDegreesCcw.toDouble())
        val ndcPoint = 0.7f to -0.4f
        val scaledX = p.scale * ndcPoint.first
        val scaledY = p.scale * ndcPoint.second
        // Rotate in pixel-proportional space: undo the aspect on x, rotate, re-apply it.
        val unAspectX = scaledX / aspect
        val rotatedX = (unAspectX * cos(rad) - scaledY * sin(rad)).toFloat() * aspect
        val rotatedY = (unAspectX * sin(rad) + scaledY * cos(rad)).toFloat()
        val viaCompositor = (rotatedX + p.anchorX) to (rotatedY + p.anchorY)
        val viaMatrix = apply(p.matrix(canvas.width, canvas.height), ndcPoint.first, ndcPoint.second)
        assertEquals(viaCompositor.first, viaMatrix.first, 1e-4f)
        assertEquals(viaCompositor.second, viaMatrix.second, 1e-4f)
    }
}
