package org.libreframe.app.studio.shell

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.ui.common.SpeedScale
import org.libreframe.app.studio.ui.common.formatPercent
import org.libreframe.app.studio.ui.common.formatSeconds
import org.libreframe.app.studio.ui.common.formatSigned
import org.libreframe.app.studio.ui.common.formatSpeed
import org.libreframe.app.studio.ui.common.spokenDuration
import org.libreframe.app.studio.ui.missingSourcesMessage
import org.libreframe.app.studio.ui.topbar.RemainingTone
import org.libreframe.app.studio.ui.topbar.remainingTone

private const val S = StudioLimits.US_PER_SECOND

class FormattingTest {
    @Test
    fun percentIsWholeNumber() {
        assertEquals("35%", formatPercent(0.35f))
        assertEquals("0%", formatPercent(0f))
        assertEquals("200%", formatPercent(2f))
    }

    @Test
    fun signedValuesUseARealMinusAndNeverNegativeZero() {
        assertEquals("+25", formatSigned(0.25f))
        assertEquals("\u221210", formatSigned(-0.1f))
        assertEquals("0", formatSigned(0f))
        assertEquals("0", formatSigned(0.004f))
        assertEquals("0", formatSigned(-0.004f))
    }

    @Test
    fun speedDropsTrailingZerosAndFollowsTheLocale() {
        assertEquals("0.5\u00D7", formatSpeed(0.5f, Locale.US))
        assertEquals("1\u00D7", formatSpeed(1f, Locale.US))
        assertEquals("2.25\u00D7", formatSpeed(2.25f, Locale.US))
        assertEquals("0.33\u00D7", formatSpeed(0.333f, Locale.US))
        assertEquals("0,5\u00D7", formatSpeed(0.5f, Locale.GERMANY))
    }

    @Test
    fun secondsHaveOneDecimal() {
        assertEquals("1.5 s", formatSeconds(1_500_000L, Locale.US))
        assertEquals("0.0 s", formatSeconds(0L, Locale.US))
    }

    @Test
    fun spokenDurationPluralisesEachUnit() {
        assertEquals("0 seconds", spokenDuration(0L))
        assertEquals("1 second", spokenDuration(S))
        assertEquals("1 minute", spokenDuration(60 * S))
        assertEquals("2 minutes 5 seconds", spokenDuration(125 * S))
        assertEquals("55 minutes 12 seconds", spokenDuration((55 * 60 + 12) * S))
        assertEquals("0 seconds", spokenDuration(-5 * S))
    }

    @Test
    fun speedScaleEndpointsAndCentre() {
        assertEquals(0f, SpeedScale.toPosition(0.25f), 1e-6f)
        assertEquals(1f, SpeedScale.toPosition(4f), 1e-6f)
        assertEquals(0.5f, SpeedScale.toPosition(1f), 1e-6f)
        assertEquals(0f, SpeedScale.toPosition(0.01f), 1e-6f)
        assertEquals(1f, SpeedScale.toPosition(40f), 1e-6f)
    }

    @Test
    fun speedScalePresetsAreFixedPoints() {
        SpeedScale.presets.forEach { preset ->
            assertEquals("preset $preset", preset, SpeedScale.toSpeed(SpeedScale.toPosition(preset)), 0f)
        }
    }

    @Test
    fun speedScaleMagnetPullsNearbyPositionsToThePreset() {
        assertEquals(1f, SpeedScale.toSpeed(0.5f + 0.01f), 0f)
        assertEquals(1f, SpeedScale.toSpeed(0.5f - 0.01f), 0f)
        assertEquals(2f, SpeedScale.toSpeed(0.75f + 0.02f), 0f)
        assertTrue(SpeedScale.toSpeed(0.5f + 0.06f) > 1.05f)
    }

    @Test
    fun speedScaleStaysInRangeIsMonotonicAndRoundedToHundredths() {
        assertEquals(StudioLimits.MIN_SPEED, SpeedScale.toSpeed(-1f), 0f)
        assertEquals(StudioLimits.MAX_SPEED, SpeedScale.toSpeed(2f), 0f)
        var previous = 0f
        for (step in 0..200) {
            val speed = SpeedScale.toSpeed(step / 200f)
            assertTrue("monotonic at $step", speed >= previous)
            assertTrue("range at $step", speed in StudioLimits.MIN_SPEED..StudioLimits.MAX_SPEED)
            val hundredths = speed * 100f
            assertTrue("rounded at $step", abs(hundredths - hundredths.roundToInt()) < 1e-3f)
            previous = speed
        }
    }

    @Test
    fun remainingToneChangesAtTwoMinutesAndAtZero() {
        assertEquals(RemainingTone.Empty, remainingTone(0L))
        assertEquals(RemainingTone.Empty, remainingTone(-1L))
        assertEquals(RemainingTone.Low, remainingTone(1L))
        assertEquals(RemainingTone.Low, remainingTone(120 * S - 1))
        assertEquals(RemainingTone.Normal, remainingTone(120 * S))
        assertEquals(RemainingTone.Normal, remainingTone(StudioLimits.MAX_PROJECT_DURATION_US))
    }

    @Test
    fun missingSourcesMessageCountsFiles() {
        assertTrue(missingSourcesMessage(1).startsWith("1 media file is no longer accessible"))
        assertTrue(missingSourcesMessage(3).startsWith("3 media files are no longer accessible"))
        assertTrue(missingSourcesMessage(2).contains("add the videos again"))
    }
}
