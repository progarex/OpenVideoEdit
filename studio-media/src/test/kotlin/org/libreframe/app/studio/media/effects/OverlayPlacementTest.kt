package org.libreframe.app.studio.media.effects

import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Transform

class OverlayPlacementTest {
    private val anim = TitleAnimState()

    private fun place(
        transform: Transform = Transform(),
        content: TextContent = TextContent(),
        localUs: Long = 1_000_000L,
        clipUs: Long = 3_000_000L,
        canvasHeightPx: Int = 1000,
        frameScale: Float = 1f,
        rasterPixelsPerRefUnit: Float = 1f,
    ) = OverlayPlacement.compute(
        transform,
        content,
        localUs,
        clipUs,
        canvasHeightPx,
        frameScale,
        rasterPixelsPerRefUnit,
        anim,
    )

    @Test
    fun centreOffsetMapsToNdcWithYUp() {
        val p = place(Transform(x = 0.25f, y = 0.1f))
        assertEquals(0.5f, p.anchorX, 1e-6f)
        assertEquals(-0.2f, p.anchorY, 1e-6f)
        assertEquals(1f, p.alpha, 0f)
    }

    @Test
    fun scaleFollowsUserScaleOutputRatioAndRasterDensity() {
        val exact = place(Transform(scale = 2f), canvasHeightPx = 1920, frameScale = 0.5f, rasterPixelsPerRefUnit = 1.92f)
        assertEquals(1f, exact.scaleX, 1e-5f)
        assertEquals(1f, exact.scaleY, 1e-5f)

        val coarser = place(Transform(scale = 2f), canvasHeightPx = 1920, frameScale = 0.5f, rasterPixelsPerRefUnit = 0.96f)
        assertEquals(2f, coarser.scaleX, 1e-5f)
    }

    @Test
    fun rotationUsesMedia3CounterClockwiseSign() {
        assertEquals(-30f, place(Transform(rotationDegrees = 30f)).rotationDegreesCcw, 1e-6f)
        assertEquals(45f, place(Transform(rotationDegrees = -45f)).rotationDegreesCcw, 1e-6f)
    }

    @Test
    fun opacityMultipliesTheAnimationAlpha() {
        val fadeIn = TextContent(animationIn = TextAnimation.FADE)
        val p = place(Transform(opacity = 0.5f), fadeIn, localUs = 200_000L)
        assertEquals(0.5f * 0.875f, p.alpha, 1e-6f)
    }

    @Test
    fun invisibleTitlesAreHidden() {
        val fadeIn = TextContent(animationIn = TextAnimation.FADE)
        assertEquals(OverlayPlacement.HIDDEN, place(localUs = -1L))
        assertEquals(OverlayPlacement.HIDDEN, place(localUs = 3_000_000L))
        assertEquals(OverlayPlacement.HIDDEN, place(Transform(opacity = 0f)))
        assertEquals(OverlayPlacement.HIDDEN, place(content = fadeIn, localUs = 0L))
    }

    @Test
    fun flipsMirrorTheScaleSign() {
        val horizontal = place(Transform(flipHorizontal = true))
        assertTrue(horizontal.scaleX < 0f && horizontal.scaleY > 0f)
        val vertical = place(Transform(flipVertical = true))
        assertTrue(vertical.scaleX > 0f && vertical.scaleY < 0f)
        val both = place(Transform(flipHorizontal = true, flipVertical = true))
        assertTrue(both.scaleX < 0f && both.scaleY < 0f)
        assertEquals(1f, -both.scaleX, 1e-6f)
    }

    @Test
    fun slideInMovesTheTitleDownTheScreen() {
        val slide = TextContent(animationIn = TextAnimation.SLIDE)
        val p = place(content = slide, localUs = 100_000L)
        // ease-out cubic at a quarter of the window: 1 - 0.75^3
        assertEquals(0.578125f, p.alpha, 1e-5f)
        assertEquals(-2f * 0.08f * (1f - 0.578125f), p.anchorY, 1e-5f)
    }

    @Test
    fun popShrinksTheDrawnScale() {
        val pop = TextContent(animationIn = TextAnimation.POP)
        val p = place(content = pop, localUs = 100_000L)
        assertEquals(0.5f + 0.5f * 0.578125f, p.scaleX, 1e-5f)
    }

    @Test
    fun nonFiniteAndOutOfRangeTransformValuesAreSanitised() {
        val broken = place(
            Transform(
                x = Float.NaN,
                y = Float.POSITIVE_INFINITY,
                scale = Float.NaN,
                rotationDegrees = Float.NaN,
                opacity = Float.NaN,
            ),
        )
        assertEquals(0f, broken.anchorX, 0f)
        assertEquals(0f, broken.anchorY, 0f)
        assertEquals(1f, broken.scaleX, 0f)
        assertEquals(0f, broken.rotationDegreesCcw, 0f)
        assertEquals(1f, broken.alpha, 0f)

        assertEquals(Transform.MAX_SCALE, place(Transform(scale = 100f)).scaleX, 1e-6f)
        assertEquals(Transform.MIN_SCALE, place(Transform(scale = 0.001f)).scaleX, 1e-6f)
    }

    @Test
    fun rasterScaleQuantisesToQuarterOctaves() {
        assertEquals(1f, titleRasterBin(1f), 1e-6f)
        assertEquals(1f, titleRasterBin(1.05f), 1e-6f)
        assertEquals(2f.pow(0.25f), titleRasterBin(1.12f), 1e-5f)
        assertEquals(16f, titleRasterBin(1000f), 1e-5f)
        assertEquals(1f / 16f, titleRasterBin(0f), 1e-6f)
        assertEquals(1f, titleRasterBin(Float.NaN), 1e-6f)

        var ideal = 0.07f
        while (ideal < 15f) {
            val ratio = titleRasterBin(ideal) / ideal
            assertTrue("bin ratio $ratio at $ideal", ratio in 0.90f..1.10f)
            ideal *= 1.013f
        }
    }
}
