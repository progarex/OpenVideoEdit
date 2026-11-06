package org.libreframe.app.studio.panels

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.ExportCodec
import org.libreframe.app.studio.domain.model.ExportResolution
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.ui.panels.alphaOf
import org.libreframe.app.studio.ui.panels.approximateLook
import org.libreframe.app.studio.ui.panels.elapsedLabel
import org.libreframe.app.studio.ui.panels.initialTextSelection
import org.libreframe.app.studio.ui.panels.needsDeviceSupportNote
import org.libreframe.app.studio.ui.panels.outputSummary
import org.libreframe.app.studio.ui.panels.withAlpha

private fun project(ratio: AspectRatio) = Project(id = "p", aspectRatio = ratio)

class ExportHelpersTest {
    @Test
    fun defaultSettingsNeedNoDeviceSupportWarning() {
        assertFalse(needsDeviceSupportNote(ExportSettings()))
        assertFalse(needsDeviceSupportNote(ExportSettings(ExportResolution.P720, 24, ExportCodec.H264)))
    }

    @Test
    fun demandingSettingsGetTheDeviceSupportWarning() {
        assertTrue(needsDeviceSupportNote(ExportSettings(resolution = ExportResolution.P2160)))
        assertTrue(needsDeviceSupportNote(ExportSettings(frameRate = 60)))
        assertTrue(needsDeviceSupportNote(ExportSettings(codec = ExportCodec.H265)))
    }

    @Test
    fun outputSummaryFollowsTheCanvasAndTheShortSide() {
        assertEquals("Output: 1920\u00D71080, 30 fps, H.264", outputSummary(project(AspectRatio.R16_9), ExportSettings()))
        assertEquals("Output: 1080\u00D71920, 30 fps, H.264", outputSummary(project(AspectRatio.R9_16), ExportSettings()))
        assertEquals("Output: 1080\u00D71080, 30 fps, H.264", outputSummary(project(AspectRatio.R1_1), ExportSettings()))
        assertEquals("Output: 720\u00D7900, 24 fps, H.264", outputSummary(project(AspectRatio.R4_5), ExportSettings(ExportResolution.P720, 24)))
        assertEquals("Output: 3840\u00D72160, 60 fps, H.265 (HEVC)", outputSummary(project(AspectRatio.R16_9), ExportSettings(ExportResolution.P2160, 60, ExportCodec.H265)))
    }

    @Test
    fun outputSizesAreAlwaysEven() {
        AspectRatio.entries.forEach { ratio ->
            ExportResolution.entries.forEach { resolution ->
                val (w, h) = ratio.sizeForShortSide(resolution.shortSide)
                assertEquals("$ratio $resolution width", 0, w % 2)
                assertEquals("$ratio $resolution height", 0, h % 2)
            }
        }
    }

    @Test
    fun elapsedTimeReadsAsMinutesAndSeconds() {
        assertEquals("0:00", elapsedLabel(0L))
        assertEquals("0:09", elapsedLabel(9_400L))
        assertEquals("1:05", elapsedLabel(65_000L))
        assertEquals("61:01", elapsedLabel(3_661_000L))
    }
}

class TextHelpersTest {
    @Test
    fun withAlphaReplacesOnlyTheAlphaByte() {
        assertEquals(0x80336699.toInt(), withAlpha(0xFF336699.toInt(), 0x80))
        assertEquals(0x00336699, withAlpha(0xFF336699.toInt(), 0))
        assertEquals(0xFF336699.toInt(), withAlpha(0x00336699, 0xFF))
    }

    @Test
    fun withAlphaClampsOutOfRangeValues() {
        assertEquals(0xFF336699.toInt(), withAlpha(0x00336699, 300))
        assertEquals(0x00336699, withAlpha(0xFF336699.toInt(), -5))
    }

    @Test
    fun alphaOfReadsTheTopByteUnsigned() {
        assertEquals(0x80, alphaOf(0x80336699.toInt()))
        assertEquals(0, alphaOf(0x00FFFFFF))
        assertEquals(255, alphaOf(-1))
    }

    @Test
    fun theFreshTitlePlaceholderIsPreselected() {
        assertEquals(TextRange(0, "Your text".length), initialTextSelection("Your text"))
    }

    @Test
    fun editedTextStartsWithTheCursorAtTheEnd() {
        assertEquals(TextRange(5), initialTextSelection("Hello"))
        assertEquals(TextRange(0), initialTextSelection(""))
    }
}

class FilterTileLookTest {
    private val samples = listOf(
        Color(0.8f, 0.3f, 0.2f),
        Color(0.1f, 0.5f, 0.9f),
        Color(0.5f, 0.5f, 0.5f),
        Color(0f, 0f, 0f),
        Color(1f, 1f, 1f),
    )

    private fun assertColor(expected: Color, actual: Color, message: String = "") {
        assertEquals("$message red", expected.red, actual.red, 1e-4f)
        assertEquals("$message green", expected.green, actual.green, 1e-4f)
        assertEquals("$message blue", expected.blue, actual.blue, 1e-4f)
    }

    @Test
    fun noAdjustmentLeavesTheSwatchUntouched() {
        samples.forEach { assertColor(it, approximateLook(it, ColorAdjustments()), "$it") }
    }

    @Test
    fun brightnessLightensAndDarkens() {
        val base = Color(0.4f, 0.4f, 0.4f)
        assertTrue(approximateLook(base, ColorAdjustments(brightness = 0.5f)).red > base.red)
        assertTrue(approximateLook(base, ColorAdjustments(brightness = -0.5f)).red < base.red)
    }

    @Test
    fun fullyDesaturatedSwatchIsGray() {
        val gray = approximateLook(Color(0.8f, 0.3f, 0.2f), ColorAdjustments(saturation = -1f))
        assertEquals(gray.red, gray.green, 1e-4f)
        assertEquals(gray.green, gray.blue, 1e-4f)
    }

    @Test
    fun warmthMovesRedUpAndBlueDown() {
        val base = Color(0.5f, 0.5f, 0.5f)
        val warm = approximateLook(base, ColorAdjustments(temperature = 1f))
        assertTrue(warm.red > base.red)
        assertTrue(warm.blue < base.blue)
        val cool = approximateLook(base, ColorAdjustments(temperature = -1f))
        assertTrue(cool.red < base.red)
        assertTrue(cool.blue > base.blue)
    }

    @Test
    fun resultsStayOpaqueAndInGamut() {
        val extreme = ColorAdjustments(1f, 1f, 1f, 1f, 1f, 1f, 1f)
        val crushed = ColorAdjustments(-1f, -1f, -1f, -1f, -1f, -1f, -1f)
        samples.forEach { sample ->
            listOf(extreme, crushed).forEach { adjustments ->
                val look = approximateLook(sample, adjustments)
                assertEquals(1f, look.alpha, 0f)
                listOf(look.red, look.green, look.blue).forEach { assertTrue(it in 0f..1f) }
            }
        }
    }
}
