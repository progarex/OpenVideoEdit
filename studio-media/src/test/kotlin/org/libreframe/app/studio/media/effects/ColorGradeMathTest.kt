package org.libreframe.app.studio.media.effects

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.FilterPresets
import org.libreframe.app.studio.domain.model.FilterSelection

class ColorGradeMathTest {
    private val eps = 1e-5f

    private fun grade(
        adjustments: ColorAdjustments,
        r: Float,
        g: Float,
        b: Float,
        u: Float = 0.5f,
        v: Float = 0.5f,
        blur: FloatArray? = null,
    ): FloatArray {
        val rgb = floatArrayOf(r, g, b)
        ColorGradeMath.gradePixel(rgb, blur, u, v, GradeUniforms.from(adjustments))
        return rgb
    }

    private fun assertRgb(r: Float, g: Float, b: Float, actual: FloatArray, tolerance: Float = eps) {
        assertEquals("red", r, actual[0], tolerance)
        assertEquals("green", g, actual[1], tolerance)
        assertEquals("blue", b, actual[2], tolerance)
    }

    @Test
    fun neutralAdjustmentsPassEveryColourThroughUnchanged() {
        assertEquals(GradeUniforms.IDENTITY, GradeUniforms.from(ColorAdjustments.NONE))
        val levels = floatArrayOf(0f, 0.04f, 0.25f, 0.5f, 0.77f, 1f)
        for (r in levels) for (g in levels) for (b in levels) {
            assertRgb(r, g, b, grade(ColorAdjustments.NONE, r, g, b, u = 0.1f, v = 0.9f))
        }
    }

    @Test
    fun adjustmentRangesMatchTheDocumentedMapping() {
        val max = GradeUniforms.from(
            ColorAdjustments(
                brightness = 1f,
                contrast = 1f,
                saturation = 1f,
                temperature = 1f,
                tint = 1f,
                highlights = 1f,
                shadows = 1f,
                sharpness = 1f,
                vignette = 1f,
            ),
        )
        assertEquals(GradeUniforms(0.5f, 2f, 0.3f, 0.3f, 0.1f, 0.1f, 2f, 1.5f, 1f), max)

        val min = GradeUniforms.from(
            ColorAdjustments(
                brightness = -1f,
                contrast = -1f,
                saturation = -1f,
                temperature = -1f,
                tint = -1f,
                highlights = -1f,
                shadows = -1f,
            ),
        )
        assertEquals(GradeUniforms(-0.5f, 0f, -0.3f, -0.3f, -0.1f, -0.1f, 0f, 0f, 0f), min)

        val outOfRange = GradeUniforms.from(ColorAdjustments(brightness = 5f, sharpness = -3f))
        assertEquals(0.5f, outOfRange.brightness, 0f)
        assertEquals(0f, outOfRange.sharpness, 0f)
    }

    @Test
    fun nanAdjustmentsBecomeNeutralInsteadOfReachingTheGpu() {
        val nan = Float.NaN
        val adjustments = ColorAdjustments(nan, nan, nan, nan, nan, nan, nan, nan, nan)
        assertEquals(GradeUniforms.IDENTITY, GradeUniforms.from(adjustments))
    }

    @Test
    fun brightnessShiftsEveryChannelByHalfTheRangeAtFullStrength() {
        assertRgb(0.7f, 0.8f, 0.9f, grade(ColorAdjustments(brightness = 1f), 0.2f, 0.3f, 0.4f))
        assertRgb(0.1f, 0.2f, 0.3f, grade(ColorAdjustments(brightness = -1f), 0.6f, 0.7f, 0.8f))
    }

    @Test
    fun contrastPivotsAroundMidGrey() {
        val stronger = ColorAdjustments(contrast = 0.5f)
        assertRgb(0.5f, 0.5f, 0.5f, grade(stronger, 0.5f, 0.5f, 0.5f))
        assertRgb(0.65f, 0.35f, 0.5f, grade(stronger, 0.6f, 0.4f, 0.5f))
        assertRgb(0.5f, 0.5f, 0.5f, grade(ColorAdjustments(contrast = -1f), 0.1f, 0.9f, 0.3f))
    }

    @Test
    fun fullDesaturationGivesRec709Luma() {
        val expected = 0.2126f * 0.8f + 0.7152f * 0.2f + 0.0722f * 0.4f
        assertRgb(expected, expected, expected, grade(ColorAdjustments(saturation = -1f), 0.8f, 0.2f, 0.4f))
    }

    @Test
    fun saturationKeepsLumaAndScalesTheDistanceFromGrey() {
        val inputLuma = ColorGradeMath.luma(0.5f, 0.4f, 0.3f)
        for (saturation in floatArrayOf(-0.5f, 0.5f, 1f)) {
            val out = grade(ColorAdjustments(saturation = saturation), 0.5f, 0.4f, 0.3f)
            assertEquals(inputLuma, ColorGradeMath.luma(out[0], out[1], out[2]), eps)
        }
        val doubled = grade(ColorAdjustments(saturation = 1f), 0.5f, 0.4f, 0.3f)
        assertEquals(inputLuma + (0.5f - inputLuma) * 2f, doubled[0], eps)
        assertEquals(inputLuma + (0.3f - inputLuma) * 2f, doubled[2], eps)
    }

    @Test
    fun temperatureWarmsRedUpBlueDownAndLeavesGreen() {
        assertRgb(0.6f, 0.5f, 0.4f, grade(ColorAdjustments(temperature = 1f), 0.5f, 0.5f, 0.5f))
        assertRgb(0.4f, 0.5f, 0.6f, grade(ColorAdjustments(temperature = -1f), 0.5f, 0.5f, 0.5f))
    }

    @Test
    fun tintMovesAlongTheGreenMagentaAxisWithoutChangingLuma() {
        val magenta = grade(ColorAdjustments(tint = 1f), 0.5f, 0.5f, 0.5f)
        assertTrue(magenta[0] > 0.5f && magenta[2] > 0.5f && magenta[1] < 0.5f)
        assertEquals(0.5f, ColorGradeMath.luma(magenta[0], magenta[1], magenta[2]), eps)

        val green = grade(ColorAdjustments(tint = -1f), 0.5f, 0.5f, 0.5f)
        assertTrue(green[0] < 0.5f && green[2] < 0.5f && green[1] > 0.5f)
        assertEquals(0.5f, ColorGradeMath.luma(green[0], green[1], green[2]), eps)
    }

    @Test
    fun shadowsAffectDarkTonesAndHighlightsAffectBrightTones() {
        val liftShadows = ColorAdjustments(shadows = 1f)
        assertEquals(0.1f + 0.3f * 0.81f, grade(liftShadows, 0.1f, 0.1f, 0.1f)[0], eps)
        assertEquals(0.9f + 0.3f * 0.01f, grade(liftShadows, 0.9f, 0.9f, 0.9f)[0], eps)

        val liftHighlights = ColorAdjustments(highlights = 1f)
        assertEquals(0.7f + 0.3f * 0.49f, grade(liftHighlights, 0.7f, 0.7f, 0.7f)[0], eps)
        assertEquals(0.1f + 0.3f * 0.01f, grade(liftHighlights, 0.1f, 0.1f, 0.1f)[0], eps)

        assertEquals(0.2f - 0.3f * 0.64f, grade(ColorAdjustments(shadows = -1f), 0.2f, 0.2f, 0.2f)[0], eps)
    }

    @Test
    fun toneControlsNeverInvertTheGreyRamp() {
        for (shadows in floatArrayOf(-1f, 0f, 1f)) for (highlights in floatArrayOf(-1f, 0f, 1f)) {
            val adjustments = ColorAdjustments(shadows = shadows, highlights = highlights)
            var previous = -1f
            for (step in 0..100) {
                val x = step / 100f
                val out = grade(adjustments, x, x, x)[0]
                assertTrue("shadows=$shadows highlights=$highlights x=$x", out >= previous - 1e-6f)
                previous = out
            }
        }
    }

    @Test
    fun vignetteLeavesTheCentreAndDarkensEveryCornerByItsAmount() {
        val adjustments = ColorAdjustments(vignette = 0.5f)
        assertRgb(0.8f, 0.6f, 0.4f, grade(adjustments, 0.8f, 0.6f, 0.4f, u = 0.5f, v = 0.5f))
        for ((u, v) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)) {
            assertRgb(0.4f, 0.3f, 0.2f, grade(adjustments, 0.8f, 0.6f, 0.4f, u = u, v = v), 1e-4f)
        }
    }

    @Test
    fun vignetteFactorNeverIncreasesTowardsTheCorner() {
        assertEquals(1f, ColorGradeMath.vignetteFactor(0f, 0f, 0f), 0f)
        var previous = 2f
        for (step in 0..50) {
            val d = step / 100f
            val factor = ColorGradeMath.vignetteFactor(0.5f + d, 0.5f + d, 0.6f)
            assertTrue(factor <= previous)
            previous = factor
        }
        assertEquals(0.4f, previous, 1e-4f)
    }

    @Test
    fun sharpenBoostsEdgesAndLeavesFlatAreasAlone() {
        val sharpen = ColorAdjustments(sharpness = 1f)
        val flat = floatArrayOf(0.5f, 0.5f, 0.5f)
        assertRgb(0.5f, 0.5f, 0.5f, grade(sharpen, 0.5f, 0.5f, 0.5f, blur = flat))

        val neighbourMean = floatArrayOf(0.5f, 0.4f, 0.5f)
        assertRgb(0.6f + 1.5f * 0.1f, 0.3f - 1.5f * 0.1f, 0.5f, grade(sharpen, 0.6f, 0.3f, 0.5f, blur = neighbourMean))
        assertRgb(0.6f, 0.3f, 0.5f, grade(sharpen, 0.6f, 0.3f, 0.5f, blur = null))
    }

    @Test
    fun outputIsClampedToTheUnitRange() {
        assertRgb(1f, 1f, 1f, grade(ColorAdjustments(brightness = 1f), 1f, 1f, 1f))
        assertRgb(0f, 0f, 0f, grade(ColorAdjustments(brightness = -1f), 0f, 0f, 0f))
    }

    @Test
    fun randomAdjustmentsAndColoursStayFiniteAndInRange() {
        val random = Random(20240611)
        fun signed() = random.nextFloat() * 2f - 1f
        repeat(5_000) {
            val adjustments = ColorAdjustments(
                brightness = signed(),
                contrast = signed(),
                saturation = signed(),
                temperature = signed(),
                tint = signed(),
                highlights = signed(),
                shadows = signed(),
                sharpness = random.nextFloat(),
                vignette = random.nextFloat(),
            )
            val rgb = floatArrayOf(random.nextFloat(), random.nextFloat(), random.nextFloat())
            val blur = floatArrayOf(random.nextFloat(), random.nextFloat(), random.nextFloat())
            ColorGradeMath.gradePixel(rgb, blur, random.nextFloat(), random.nextFloat(), GradeUniforms.from(adjustments))
            for (channel in rgb) assertTrue("$adjustments -> $channel", channel.isFinite() && channel in 0f..1f)
        }
    }

    @Test
    fun noirPresetIsGreyscaleEverywhere() {
        val noir = ClipEffects(filter = FilterSelection(presetId = "noir", intensity = 1f)).resolved()
        for ((u, v) in listOf(0.5f to 0.5f, 0f to 0f, 0.9f to 0.2f)) {
            val out = grade(noir, 0.9f, 0.3f, 0.1f, u = u, v = v)
            assertEquals(out[0], out[1], eps)
            assertEquals(out[1], out[2], eps)
        }
    }

    @Test
    fun everyPresetAtAnyIntensityStaysFiniteAndInRange() {
        val levels = floatArrayOf(0f, 0.2f, 0.5f, 0.8f, 1f)
        for (preset in FilterPresets.ALL) for (intensity in floatArrayOf(0f, 0.5f, 1f)) {
            val resolved = ClipEffects(filter = FilterSelection(preset.id, intensity)).resolved()
            for (r in levels) for (g in levels) for (b in levels) {
                val out = grade(resolved, r, g, b, u = 0.2f, v = 0.8f, blur = floatArrayOf(g, b, r))
                for (channel in out) {
                    assertTrue("${preset.id}@$intensity $r,$g,$b -> $channel", channel.isFinite() && channel in 0f..1f)
                }
            }
        }
    }

    @Test
    fun presetAtZeroIntensityIsTheIdentity() {
        for (preset in FilterPresets.ALL) {
            val resolved = ClipEffects(filter = FilterSelection(preset.id, 0f)).resolved()
            assertEquals(preset.id, GradeUniforms.IDENTITY, GradeUniforms.from(resolved))
        }
    }

    @Test
    fun everyUniformTheProgramSetsIsDeclaredAndUsedInTheShader() {
        val source = ColorGradeShader.fragmentSource()
        for (name in ColorGradeShader.UNIFORM_NAMES) {
            assertTrue("$name is not declared", Regex("uniform\\s+\\w+\\s+$name\\s*;").containsMatchIn(source))
            assertTrue("$name is declared but never used", Regex("\\b$name\\b").findAll(source).count() >= 2)
        }
    }

    @Test
    fun shaderConstantsMatchTheCpuReferenceAndAreLocaleIndependent() {
        val source = ColorGradeShader.fragmentSource()
        assertFalse("decimal comma in a GLSL literal", Regex("\\d,\\d").containsMatchIn(source))

        val luma = Regex("kLuma = vec3\\(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\\)").find(source)
        assertTrue("kLuma not found", luma != null)
        val (lr, lg, lb) = luma!!.destructured
        assertEquals(ColorGradeMath.LUMA_R, lr.toFloat(), 1e-6f)
        assertEquals(ColorGradeMath.LUMA_G, lg.toFloat(), 1e-6f)
        assertEquals(ColorGradeMath.LUMA_B, lb.toFloat(), 1e-6f)

        val tint = Regex("kTintAxis = vec3\\(1.0, -([0-9.]+), 1.0\\)").find(source)
        assertTrue("kTintAxis not found", tint != null)
        assertEquals(ColorGradeMath.TINT_GREEN, tint!!.groupValues[1].toFloat(), 1e-6f)
        assertEquals(
            0f,
            ColorGradeMath.luma(1f, -ColorGradeMath.TINT_GREEN, 1f),
            1e-6f,
        )
    }
}
