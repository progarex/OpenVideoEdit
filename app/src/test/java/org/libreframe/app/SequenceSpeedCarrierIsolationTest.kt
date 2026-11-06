package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class SequenceSpeedCarrierIsolationTest {
    @Test fun existingF35CarriersStayBelowTheUnchangedDetectorThresholdForBothSourceChannelsAtEverySpeed() {
        for (speed in ClipSpeed.entries) for (channel in 0..1) {
            val hz = (if (channel == 0) 550.0 else 990.0) * speed.numerator / speed.denominator
            val musicHz = if (channel == 0) 2350.0 else 3125.0
            val maximum = sourceOnlyMaximum(hz, musicHz, 4800 * speed.denominator / speed.numerator)
            println("SOURCE_ONLY_MUSIC_ISOLATION speed=$speed channel=$channel sourceHz=$hz musicHz=$musicHz " +
                "maximumProjection=$maximum threshold=900")
            assertTrue(maximum < 900)
        }
        assertTrue(sourceOnlyMaximum(2200.0, 3125.0, 2400) < 900)
    }

    @Test fun old660HzDetectorReallyCanMisclassifyTheNormal550HzSourceAttack() {
        assertTrue(sourceOnlyMaximum(550.0, 660.0, 4800) >= 900)
    }

    private fun sourceOnlyMaximum(sourceHz: Double, musicHz: Double, activeFrames: Int): Double {
        val size = 768
        val wave = DoubleArray(activeFrames + 2 * size) { frame ->
            if (frame in size until size + activeFrames)
                12_000 * StrictMath.pow(10.0, -.3) *
                    StrictMath.sin(2 * StrictMath.PI * sourceHz * (frame - size) / 48_000)
            else 0.0
        }
        val sine = DoubleArray(size)
        val cosine = DoubleArray(size)
        var weights = 0.0
        for (i in 0 until size) {
            val weight = .5 - .5 * StrictMath.cos(2 * StrictMath.PI * i / (size - 1))
            sine[i] = weight * StrictMath.sin(2 * StrictMath.PI * musicHz * i / 48_000)
            cosine[i] = weight * StrictMath.cos(2 * StrictMath.PI * musicHz * i / 48_000)
            weights += weight
        }
        var maximum = 0.0
        for (first in 0..wave.size - size step 48) {
            var s = 0.0; var c = 0.0
            for (i in 0 until size) {
                s += wave[first + i] * sine[i]
                c += wave[first + i] * cosine[i]
            }
            maximum = maxOf(maximum, 2 * StrictMath.hypot(s, c) / weights)
        }
        return maximum
    }
}
