package org.libreframe.app.studio.media.effects

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.media.TextLayoutMetrics

private const val OUT_W = 640
private const val OUT_H = 360
private const val GRADE_W = 32
private const val GRADE_H = 24
private val BOX_COLOR = 0xFF8899AA.toInt()

/**
 * Device check of the effects stage: the colour-grade shader against its CPU twin, the straight-alpha overlay blend that
 * the title rasters depend on, and real [TitleOverlay] frames (placement, rotation sense, timing, live edits) rendered
 * through Media3's own [OverlayEffect] into an offscreen framebuffer and read back.
 */
@OptIn(markerClass = [UnstableApi::class])
@RunWith(AndroidJUnit4::class)
class EffectsInstrumentedTest {

    // ---- colour grade -------------------------------------------------------------------------------------------

    private val gradeArgb: IntArray by lazy {
        IntArray(GRADE_W * GRADE_H) { i ->
            val x = i % GRADE_W
            val row = i / GRADE_W
            Color.argb(255, x * 255 / (GRADE_W - 1), row * 255 / (GRADE_H - 1), ((x * 7 + row * 13) % 17) * 15)
        }
    }

    @Test
    fun gradeShaderMatchesCpuReference() {
        val cases = listOf(
            Triple("identity", ClipEffects(), 1),
            Triple(
                "full chain",
                ClipEffects(
                    ColorAdjustments(
                        brightness = 0.1f, contrast = 0.2f, saturation = -0.3f, temperature = 0.4f, tint = -0.3f,
                        highlights = 0.2f, shadows = -0.2f, vignette = 0.5f,
                    ),
                ),
                2,
            ),
            Triple("sharpen", ClipEffects(ColorAdjustments(contrast = 0.1f, sharpness = 0.6f)), 3),
            Triple("preset blend", ClipEffects(ColorAdjustments(brightness = -0.1f), FilterSelection("pop", 0.7f)), 3),
        )
        for ((label, effects, tolerance) in cases) {
            withGrade(effects) { render -> assertMatchesReference(render(), effects, tolerance, label) }
        }
    }

    @Test
    fun noirIsGreyAndLiveParamsApplyOnTheNextFrame() {
        val noir = ClipEffects(filter = FilterSelection("noir", 1f))
        val live = LiveParams()
        withGrade(ClipEffects(), live) { render ->
            assertMatchesReference(render(), ClipEffects(), 1, "before the live override")

            live.params = LiveClipParams(effects = noir)
            val grey = render()
            for (row in 0 until GRADE_H) {
                for (x in 0 until GRADE_W) {
                    val r = grey.fromBottom(x, row, 0)
                    assertTrue("noir pixel ($x,$row) is not grey", abs(r - grey.fromBottom(x, row, 1)) <= 1 && abs(r - grey.fromBottom(x, row, 2)) <= 1)
                }
            }
            assertMatchesReference(grey, noir, 3, "noir through the live override")

            live.params = null
            assertMatchesReference(render(), ClipEffects(), 1, "after the live override is cleared")
        }
    }

    private fun <T> withGrade(effects: ClipEffects, live: LiveParams = LiveParams(), block: (render: () -> Pixels) -> T): T {
        val clip = Clip(id = "grade", startInTimelineUs = 0L, sourceInUs = 0L, sourceOutUs = 1_000_000L, effects = effects)
        return GlTarget(GRADE_W, GRADE_H).use { target ->
            val bitmap = Bitmap.createBitmap(gradeArgb, GRADE_W, GRADE_H, Bitmap.Config.ARGB_8888)
            val input = target.texture(bitmap)
            bitmap.recycle()
            val program = ColorGradeShaderProgram(clip, live)
            try {
                program.configure(GRADE_W, GRADE_H)
                block {
                    target.beginFrame()
                    program.drawFrame(input, 0L)
                    target.readPixels()
                }
            } finally {
                program.release()
            }
        }
    }

    private fun assertMatchesReference(actual: Pixels, effects: ClipEffects, tolerance: Int, label: String) {
        val expected = expectedGrade(effects)
        var worst = 0
        var where = ""
        for (row in 0 until GRADE_H) {
            for (x in 0 until GRADE_W) {
                for (channel in 0..2) {
                    val want = expected[(row * GRADE_W + x) * 3 + channel]
                    val got = actual.fromBottom(x, row, channel)
                    if (abs(got - want) > worst) {
                        worst = abs(got - want)
                        where = "x=$x row=$row channel=$channel expected=$want actual=$got"
                    }
                }
            }
        }
        assertTrue("$label: worst channel error $worst > $tolerance ($where)", worst <= tolerance)
    }

    private fun expectedGrade(effects: ClipEffects): IntArray {
        val uniforms = GradeUniforms.from(effects.resolved())
        val out = IntArray(GRADE_W * GRADE_H * 3)
        val rgb = FloatArray(3)
        val blur = FloatArray(3)
        for (row in 0 until GRADE_H) {
            for (x in 0 until GRADE_W) {
                for (c in 0..2) {
                    rgb[c] = gradeChannel(x, row, c)
                    blur[c] = 0.25f * (
                        gradeChannel(x + 1, row, c) + gradeChannel(x - 1, row, c) +
                            gradeChannel(x, row + 1, c) + gradeChannel(x, row - 1, c)
                        )
                }
                ColorGradeMath.gradePixel(rgb, blur, (x + 0.5f) / GRADE_W, (row + 0.5f) / GRADE_H, uniforms)
                for (c in 0..2) out[(row * GRADE_W + x) * 3 + c] = (rgb[c] * 255f).roundToInt()
            }
        }
        return out
    }

    // Clamped like the texture's CLAMP_TO_EDGE wrap.
    private fun gradeChannel(x: Int, row: Int, channel: Int): Float {
        val argb = gradeArgb[row.coerceIn(0, GRADE_H - 1) * GRADE_W + x.coerceIn(0, GRADE_W - 1)]
        val value = when (channel) {
            0 -> Color.red(argb)
            1 -> Color.green(argb)
            else -> Color.blue(argb)
        }
        return value / 255f
    }

    // ---- overlay compositing ------------------------------------------------------------------------------------

    @Test
    fun overlayShaderBlendsStraightAlphaBitmaps() {
        val colors = IntArray(16 * 12) { i ->
            val x = i % 16
            val y = i / 16
            when {
                y < 6 && x < 8 -> Color.argb(128, 255, 0, 0)
                y < 6 -> Color.argb(255, 0, 0, 255)
                x < 8 -> Color.argb(0, 0, 255, 0)
                else -> Color.argb(64, 255, 255, 255)
            }
        }
        val straight = StraightAlpha.fromPremultiplied(Bitmap.createBitmap(colors, 16, 12, Bitmap.Config.ARGB_8888))
        val background = intArrayOf(40, 200, 100)
        val pixels = GlTarget(32, 24).use { target ->
            val backgroundTexture = target.solidTexture(Color.rgb(background[0], background[1], background[2]))
            val overlay = BitmapOverlay.createStaticBitmapOverlay(straight)
            val program = OverlayEffect(listOf<TextureOverlay>(overlay)).toGlShaderProgram(appContext, false)
            try {
                program.configure(32, 24)
                target.beginFrame()
                program.drawFrame(backgroundTexture, 0L)
                target.readPixels()
            } finally {
                program.release()
            }
        }
        straight.recycle()

        // The 16x12 overlay is centred, one texel per output pixel: x 8..24, y 6..18 (top-down).
        fun expect(x: Int, y: Int, alpha: Int, r: Int, g: Int, b: Int) {
            val overlayRgb = intArrayOf(r, g, b)
            for (c in 0..2) {
                val want = (overlayRgb[c] * alpha + background[c] * (255 - alpha)) / 255.0
                assertEquals("pixel ($x,$y) channel $c", want, pixels.fromTop(x, y, c).toDouble(), 2.0)
            }
        }
        expect(11, 8, 128, 255, 0, 0)
        expect(19, 8, 255, 0, 0, 255)
        expect(11, 14, 0, 0, 255, 0)
        expect(19, 14, 64, 255, 255, 255)
        expect(2, 2, 0, 0, 0, 0)
        expect(30, 22, 0, 0, 0, 0)
    }

    // ---- title raster and measurement ---------------------------------------------------------------------------

    @Test
    fun titleRasterIsStraightAlphaWithDilatedEdges() {
        val colour = 0xFF3366CC.toInt()
        val content = TextContent(text = "Hello", sizeFraction = 0.1f, colorArgb = colour)
        val layout = TextLayoutEngine.layout(content, 1280, 720)
        val raster = TextLayoutEngine.rasterise(layout, 0.72f)
        val bitmap = raster.bitmap
        try {
            assertFalse("raster must be non-premultiplied", bitmap.isPremultiplied)
            assertTrue(bitmap.hasAlpha())
            assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
            assertEquals(0.72f, raster.pixelsPerRefUnit, 1e-6f)
            assertEquals(ceil(layout.rasterRefWidth * 0.72f).toInt(), bitmap.width)
            assertEquals(ceil(layout.rasterRefHeight * 0.72f).toInt(), bitmap.height)

            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            var solid = 0
            var dilated = 0
            for (argb in pixels) {
                val alpha = argb ushr 24
                val rgb = argb and 0xFFFFFF
                if (alpha == 255 && rgb == (colour and 0xFFFFFF)) solid++
                if (alpha == 0 && rgb != 0) dilated++
                if (alpha >= 128) {
                    for (shift in intArrayOf(16, 8, 0)) {
                        val want = (colour shr shift) and 0xFF
                        val got = (argb shr shift) and 0xFF
                        assertTrue("opaque-ish pixel keeps the straight colour: want $want, got $got", abs(want - got) <= 2)
                    }
                }
            }
            assertTrue("glyph interior pixels exist", solid > 20)
            assertTrue("transparent edge texels carry the glyph colour", dilated > 20)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun measureUsesTheRasterLayoutAndIsCached() {
        val content = TextContent(text = "Measure me\nTwo lines", sizeFraction = 0.08f)
        val measured = TextLayoutMetrics.measure(content, 1280, 720)
        val layout = TextLayoutEngine.layout(content, 1280, 720)
        assertEquals(layout.boxWidth * 0.72f, measured.widthPx, 1e-3f)
        assertEquals(layout.boxHeight * 0.72f, measured.heightPx, 1e-3f)

        val restyled = content.copy(colorArgb = 0xFFFF0000.toInt(), animationIn = TextAnimation.POP, strokeWidthFraction = 0.01f)
        assertEquals("style-only changes keep the cached box", measured, TextLayoutMetrics.measure(restyled, 1280, 720))

        val half = TextLayoutMetrics.measure(content, 640, 360)
        assertEquals(measured.widthPx / 2f, half.widthPx, 0.01f)
        assertEquals(measured.heightPx / 2f, half.heightPx, 0.01f)

        val oneLine = TextLayoutMetrics.measure(content.copy(text = "Measure me"), 1280, 720)
        assertTrue("two lines are taller than one", measured.heightPx > oneLine.heightPx * 1.5f)
        assertEquals(0f, TextLayoutMetrics.measure(content, 0, 720).widthPx, 0f)
    }

    // ---- real title frames -----------------------------------------------------------------------------------------

    @Test
    fun titleBoxHugsMeasuredBoundsAndIsCentred() {
        val content = TextContent(text = "Hello", sizeFraction = 0.12f, backgroundColorArgb = BOX_COLOR)
        val measured = TextLayoutMetrics.measure(content, OUT_W, OUT_H)
        val ink = renderTitle(title(content), 500_000L).ink()
        assertEquals("box width", measured.widthPx.toDouble(), ink.width.toDouble(), 3.0)
        assertEquals("box height", measured.heightPx.toDouble(), ink.height.toDouble(), 3.0)
        assertEquals("centre x", OUT_W / 2.0, ink.centerX, 2.0)
        assertEquals("centre y", OUT_H / 2.0, ink.centerY, 2.0)
    }

    @Test
    fun titleFollowsPositionScaleAndFrameScale() {
        val content = TextContent(text = "Hello", sizeFraction = 0.12f, backgroundColorArgb = BOX_COLOR)
        val base = renderTitle(title(content), 500_000L).ink()

        val moved = renderTitle(title(content, Transform(x = 0.25f, y = -0.1f)), 500_000L).ink()
        assertEquals(OUT_W / 2.0 + 0.25 * OUT_W, moved.centerX, 2.0)
        assertEquals(OUT_H / 2.0 - 0.1 * OUT_H, moved.centerY, 2.0)
        assertEquals(base.width.toDouble(), moved.width.toDouble(), 2.0)

        val doubled = renderTitle(title(content, Transform(scale = 2f)), 500_000L).ink()
        assertEquals(2.0 * base.width, doubled.width.toDouble(), 4.0)
        assertEquals(2.0 * base.height, doubled.height.toDouble(), 4.0)

        // A title authored on a half-size preview canvas must keep its relative size in the full-size output.
        val exported = renderTitle(title(content), 500_000L, canvasW = OUT_W / 2, canvasH = OUT_H / 2).ink()
        assertEquals(base.width.toDouble(), exported.width.toDouble(), 3.0)
        assertEquals(base.height.toDouble(), exported.height.toDouble(), 3.0)
        assertEquals(2.0 * TextLayoutMetrics.measure(content, OUT_W / 2, OUT_H / 2).widthPx, exported.width.toDouble(), 4.0)
    }

    @Test
    fun titleRotationIsClockwiseAsTheDomainDefinesIt() {
        // Four letters over one: the ink mass sits in the upper part of the box.
        val content = TextContent(text = "HHHH\nH", sizeFraction = 0.15f)
        val upright = renderTitle(title(content), 500_000L).ink()
        val clockwise = renderTitle(title(content, Transform(rotationDegrees = 90f)), 500_000L).ink()
        val counter = renderTitle(title(content, Transform(rotationDegrees = -90f)), 500_000L).ink()

        assertTrue("upright box is wider than tall", upright.width > upright.height)
        assertTrue("ink sits above the box centre when upright", upright.meanY < upright.centerY - 4.0)
        assertEquals(upright.centerX, upright.meanX, 2.0)

        assertTrue("a quarter turn swaps the box", clockwise.height > clockwise.width)
        assertTrue("clockwise: the top moves to the right", clockwise.meanX > clockwise.centerX + 4.0)
        assertEquals(clockwise.centerY, clockwise.meanY, 2.0)
        assertTrue("counter-clockwise: the top moves to the left", counter.meanX < counter.centerX - 4.0)
    }

    @Test
    fun titleTimingFollowsCompositionTime() {
        val content = TextContent(
            text = "HHHH",
            sizeFraction = 0.2f,
            animationIn = TextAnimation.FADE,
            animationOut = TextAnimation.FADE,
            animationDurationUs = 400_000L,
        )
        val clip = title(content, startUs = 1_000_000L, durationUs = 2_000_000L)
        GlTarget(OUT_W, OUT_H).use { target ->
            TitleRig(target, clip).use { rig ->
                fun peakAt(us: Long) = rig.render(us).brightest()
                fun expectedPeak(localUs: Long): Int {
                    val state = TitleAnimState()
                    TextAnimator.evaluate(content, localUs, clip.durationUs, state)
                    return (255f * state.alpha).roundToInt()
                }

                assertEquals("before the clip", 0, peakAt(0L))
                assertEquals("first instant of the clip", 0, peakAt(1_000_000L))
                for (localUs in listOf(100_000L, 200_000L, 300_000L, 800_000L, 1_700_000L, 1_900_000L)) {
                    assertEquals("local $localUs us", expectedPeak(localUs).toDouble(), peakAt(1_000_000L + localUs).toDouble(), 4.0)
                }
                assertEquals("the clip end is exclusive", 0, peakAt(3_000_000L))
                assertEquals("after the clip", 0, peakAt(4_000_000L))
                assertEquals("seeking back before the clip", 0, peakAt(500_000L))
            }
        }
    }

    @Test
    fun rotatedTitleOverBrightBackgroundHasNoDarkFringe() {
        val content = TextContent(text = "Hello", sizeFraction = 0.15f)
        val pixels = renderTitle(
            title(content, Transform(rotationDegrees = 20f, scale = 0.9f)),
            500_000L,
            background = Color.rgb(200, 200, 200),
        )
        assertTrue("the title is drawn", pixels.brightest() >= 250)
        assertTrue("no pixel is darker than the background", pixels.darkest() >= 197)
    }

    @Test
    fun titleReadsLiveParamsEveryFrame() {
        val content = TextContent(text = "Hello", sizeFraction = 0.12f)
        val live = LiveParams()
        GlTarget(OUT_W, OUT_H).use { target ->
            TitleRig(target, title(content), live).use { rig ->
                val first = rig.render(500_000L).ink()
                assertEquals(OUT_W / 2.0, first.centerX, 2.0)

                live.params = LiveClipParams(transform = Transform(x = -0.25f))
                val moved = rig.render(500_000L)
                assertEquals(OUT_W / 2.0 - 0.25 * OUT_W, moved.ink().centerX, 2.0)
                assertEquals(255.0, moved.brightest().toDouble(), 1.0)

                live.params = LiveClipParams(transform = Transform(x = -0.25f, opacity = 0.5f))
                assertEquals(128.0, rig.render(500_000L).brightest().toDouble(), 3.0)

                live.params = LiveClipParams(text = content.copy(text = "Hello world"))
                val longer = rig.render(500_000L).ink()
                assertTrue("re-rasterised text is wider", longer.width > first.width + 20)
                // The replaced raster is recycled one frame later; drawing on must stay safe and stable.
                assertEquals(longer.width.toDouble(), rig.render(540_000L).ink().width.toDouble(), 1.0)

                live.params = null
                assertEquals(first.width.toDouble(), rig.render(580_000L).ink().width.toDouble(), 1.0)
            }
        }
    }

    private fun title(
        content: TextContent,
        transform: Transform = Transform(),
        startUs: Long = 0L,
        durationUs: Long = 2_000_000L,
    ) = Clip(
        id = "title",
        startInTimelineUs = startUs,
        sourceInUs = 0L,
        sourceOutUs = durationUs,
        transform = transform,
        text = content,
    )

    private fun renderTitle(
        clip: Clip,
        presentationUs: Long,
        canvasW: Int = OUT_W,
        canvasH: Int = OUT_H,
        background: Int = Color.BLACK,
    ): Pixels = GlTarget(OUT_W, OUT_H).use { target ->
        TitleRig(target, clip, LiveParams(), canvasW, canvasH, background).use { it.render(presentationUs) }
    }

    private val appContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** One [TitleOverlay] in Media3's real overlay shader, drawn over a flat background. */
    private inner class TitleRig(
        private val target: GlTarget,
        clip: Clip,
        live: LiveParams = LiveParams(),
        canvasW: Int = OUT_W,
        canvasH: Int = OUT_H,
        background: Int = Color.BLACK,
    ) : Closeable {
        private val program: BaseGlShaderProgram =
            OverlayEffect(listOf<TextureOverlay>(TitleOverlay(clip, canvasW, canvasH, live))).toGlShaderProgram(appContext, false)
        private val backgroundTexture: Int

        init {
            program.configure(target.width, target.height)
            backgroundTexture = target.solidTexture(background)
        }

        fun render(presentationUs: Long): Pixels {
            target.beginFrame()
            program.drawFrame(backgroundTexture, presentationUs)
            return target.readPixels()
        }

        override fun close() = program.release()
    }
}

/** A throw-away GLES2 context drawing into an RGBA8 texture that can be read back. */
private class GlTarget(val width: Int, val height: Int) : Closeable {
    private val display: EGLDisplay = GlUtil.getDefaultEglDisplay()
    private val context: EGLContext = GlUtil.createEglContext(display)
    private val surface: EGLSurface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
    private val framebuffer: Int

    init {
        framebuffer = GlUtil.createFboForTexture(GlUtil.createTexture(width, height, false))
    }

    fun texture(bitmap: Bitmap): Int = GlUtil.createTexture(bitmap)

    fun solidTexture(color: Int): Int {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return texture(bitmap).also { bitmap.recycle() }
    }

    fun beginFrame() {
        GlUtil.focusFramebuffer(display, context, surface, framebuffer, width, height)
        GlUtil.clearFocusedBuffers()
    }

    fun readPixels(): Pixels {
        val buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        GlUtil.checkGlError()
        val bytes = ByteArray(buffer.capacity())
        buffer.rewind()
        buffer.get(bytes)
        return Pixels(width, height, bytes)
    }

    override fun close() {
        GlUtil.destroyEglContext(display, context)
        GlUtil.destroyEglSurface(display, surface)
    }
}

private class Ink(
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
    val meanX: Double,
    val meanY: Double,
) {
    val width: Int get() = maxX - minX + 1
    val height: Int get() = maxY - minY + 1
    val centerX: Double get() = (minX + maxX + 1) / 2.0
    val centerY: Double get() = (minY + maxY + 1) / 2.0
}

private class Pixels(val width: Int, val height: Int, private val rgba: ByteArray) {
    /** [channel] 0..3 (R, G, B, A) of column [x] in [row], counted from the BOTTOM of the picture (GL order). */
    fun fromBottom(x: Int, row: Int, channel: Int): Int = rgba[(row * width + x) * 4 + channel].toInt() and 0xFF

    /** [channel] 0..3 (R, G, B, A) of column [x] in row [y], counted from the TOP of the picture. */
    fun fromTop(x: Int, y: Int, channel: Int): Int = fromBottom(x, height - 1 - y, channel)

    private fun peak(x: Int, y: Int): Int = maxOf(fromTop(x, y, 0), fromTop(x, y, 1), fromTop(x, y, 2))

    private fun lowest(x: Int, y: Int): Int = minOf(fromTop(x, y, 0), fromTop(x, y, 1), fromTop(x, y, 2))

    fun brightest(): Int {
        var best = 0
        for (y in 0 until height) for (x in 0 until width) best = maxOf(best, peak(x, y))
        return best
    }

    fun darkest(): Int {
        var worst = 255
        for (y in 0 until height) for (x in 0 until width) worst = minOf(worst, lowest(x, y))
        return worst
    }

    /** Bounds and centroid of the pixels brighter than [threshold]; fails when nothing was drawn. */
    fun ink(threshold: Int = 64): Ink {
        var count = 0
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        var sumX = 0.0
        var sumY = 0.0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (peak(x, y) <= threshold) continue
                count++
                minX = minOf(minX, x)
                maxX = maxOf(maxX, x)
                minY = minOf(minY, y)
                maxY = maxOf(maxY, y)
                sumX += x + 0.5
                sumY += y + 0.5
            }
        }
        check(count > 0) { "nothing brighter than $threshold was drawn" }
        return Ink(minX, maxX, minY, maxY, sumX / count, sumY / count)
    }
}
