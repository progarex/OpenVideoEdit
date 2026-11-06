package org.libreframe.app.studio.media.effects

import org.junit.Assert.assertEquals
import org.junit.Test
import org.libreframe.app.studio.domain.model.StudioLimits

class GainRampTest {
    private val second = 1_000_000.0

    @Test
    fun withoutFadesTheGainIsUnity() {
        for (position in doubleArrayOf(-5.0, 0.0, 0.5 * second, second, 7 * second)) {
            assertEquals(1f, GainRamp.fade(position, 5_000_000L, 0L, 0L), 0f)
        }
    }

    @Test
    fun fadeInRisesLinearlyOverItsLength() {
        val fadeIn = 1_000_000L
        assertEquals(0f, GainRamp.fade(0.0, 5_000_000L, fadeIn, 0L), 0f)
        assertEquals(0.25f, GainRamp.fade(0.25 * second, 5_000_000L, fadeIn, 0L), 1e-6f)
        assertEquals(0.5f, GainRamp.fade(0.5 * second, 5_000_000L, fadeIn, 0L), 1e-6f)
        assertEquals(1f, GainRamp.fade(second, 5_000_000L, fadeIn, 0L), 0f)
        assertEquals(1f, GainRamp.fade(3 * second, 5_000_000L, fadeIn, 0L), 0f)
    }

    @Test
    fun fadeOutFallsLinearlyToTheClipEnd() {
        val fadeOut = 1_000_000L
        assertEquals(1f, GainRamp.fade(4 * second, 5_000_000L, 0L, fadeOut), 0f)
        assertEquals(0.5f, GainRamp.fade(4.5 * second, 5_000_000L, 0L, fadeOut), 1e-6f)
        assertEquals(0f, GainRamp.fade(5 * second, 5_000_000L, 0L, fadeOut), 0f)
    }

    @Test
    fun overlappingFadesTakeTheSmallerRamp() {
        val duration = 1_000_000L
        assertEquals(0.25f, GainRamp.fade(0.25 * second, duration, duration, duration), 1e-6f)
        assertEquals(0.5f, GainRamp.fade(0.5 * second, duration, duration, duration), 1e-6f)
        assertEquals(0.25f, GainRamp.fade(0.75 * second, duration, duration, duration), 1e-6f)
    }

    @Test
    fun aFadeLongerThanTheClipNeverReachesFullGain() {
        assertEquals(0.25f, GainRamp.fade(second, 1_000_000L, 4_000_000L, 0L), 1e-6f)
    }

    @Test
    fun positionsOutsideTheClipAreSilentWhenAFadeIsSet() {
        assertEquals(0f, GainRamp.fade(-1.0, 5_000_000L, 1_000_000L, 0L), 0f)
        assertEquals(0f, GainRamp.fade(6 * second, 5_000_000L, 0L, 1_000_000L), 0f)
    }

    @Test
    fun steadyGainMultipliesVolumeAndTrackGain() {
        assertEquals(1f, GainRamp.steadyGain(1f, 1f, false), 0f)
        assertEquals(0.25f, GainRamp.steadyGain(0.5f, 0.5f, false), 0f)
        assertEquals(2f, GainRamp.steadyGain(2f, 1f, false), 0f)
    }

    @Test
    fun steadyGainClampsVolumeToTheDomainRange() {
        assertEquals(StudioLimits.MAX_VOLUME, GainRamp.steadyGain(9f, 1f, false), 0f)
        assertEquals(0f, GainRamp.steadyGain(-1f, 1f, false), 0f)
    }

    @Test
    fun mutedNanAndNegativeGainsAreSilence() {
        assertEquals(0f, GainRamp.steadyGain(1f, 1f, true), 0f)
        assertEquals(0f, GainRamp.steadyGain(Float.NaN, 1f, false), 0f)
        assertEquals(0f, GainRamp.steadyGain(1f, Float.NaN, false), 0f)
        assertEquals(0f, GainRamp.steadyGain(1f, -0.5f, false), 0f)
    }
}
