package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import kotlin.math.abs

internal object FourAudioAcceptanceOracle {
    fun reference(a: ShortArray, b: ShortArray, first: ShortArray, second: ShortArray,
                  dissolveBase: Boolean = false): ShortArray {
        val baseGain = StrictMath.pow(10.0, -.3)
        val pipGain = StrictMath.pow(10.0, -.6)
        val musicGain = StrictMath.pow(10.0, -.9)
        return ShortArray(81_600 * 2).also { result ->
            for (frame in 0 until 81_600) for (channel in 0..1) {
                var sample = if (!dissolveBase || frame < 28_800) {
                    a[4800 + frame] / 32768.0 * baseGain
                } else if (frame < 62_400) 0.0 else {
                    a[52_800 + frame - 62_400] / 32768.0 * pipGain
                }
                val pip = frame - 14_400
                if (pip in 0 until 57_600) sample += b[9600 + pip] / 32768.0 * pipGain
                val primary = frame - 7200
                if (primary in 0 until 64_800) {
                    sample += first[(9600 + primary) * 2 + channel] / 32768.0 * (musicGain * fade(primary, 64_800))
                }
                val secondary = frame - 9600
                if (secondary in 0 until 57_600) {
                    sample += second[(4800 + secondary) * 2 + channel] / 32768.0 * (musicGain * fade(secondary, 57_600))
                }
                val value = StrictMath.rint(sample * 32768).toInt()
                assertTrue(value in Short.MIN_VALUE..Short.MAX_VALUE)
                result[frame * 2 + channel] = value.toShort()
            }
        }
    }

    fun assertOutput(expected: ShortArray, actual: ShortArray, ledger: JSONObject) {
        assertEquals(81_600 * 2, actual.size)
        val windows = listOf(
            Triple(0, 550.0, 270_000), Triple(1, 550.0, 270_000),
            Triple(0, 660.0, 570_000), Triple(1, 660.0, 570_000),
            Triple(0, 2350.0, 270_000), Triple(1, 3125.0, 490_000),
            Triple(0, 1750.0, 370_000), Triple(1, 4200.0, 620_000),
        )
        val errors = JSONArray()
        for ((channel, hz, startUs) in windows) {
            val first = (startUs.toLong() * 48_000 / 1_000_000).toInt()
            val reference = DissolveEditingFixtures.amplitude(expected, channel, hz, first, 1200)
            val observed = DissolveEditingFixtures.amplitude(actual, channel, hz, first, 1200)
            assertTrue("Independent channel=$channel hz=$hz reference=$reference", reference > 1000)
            val error = 20 * StrictMath.log10(observed / reference)
            assertTrue("Four-lane channel=$channel hz=$hz gain error=$error dB", abs(error) <= .5)
            errors.put(JSONObject().put("channel", channel).put("hz", hz).put("errorDb", error))
        }
        for ((name, hz, nominal, range) in listOf(
            Onset("base", 550.0, 200_000, 7200..14400),
            Onset("PiP", 660.0, 500_000, 21_600..28_800),
        )) {
            val reference = DissolveEditingFixtures.onset(expected, hz, range)
            val observed = DissolveEditingFixtures.onset(actual, hz, range)
            assertTrue("$name A/V offset ${observed - nominal} us", abs(observed - nominal) <= 50_000)
            assertTrue("$name differs from original reference by ${observed - reference} us",
                abs(observed - reference) <= 33_334)
            ledger.put("${name}OnsetUs", observed).put("${name}ReferenceOnsetUs", reference)
        }
        ledger.put("fourLaneGainErrors", errors).put("fourDistinctCarriersVerified", true)
    }

    private data class Onset(val name: String, val hz: Double, val nominalUs: Int, val search: IntRange)

    private fun fade(frame: Int, total: Int): Double = when {
        frame < 4800 -> frame / 4799.0
        frame >= total - 4800 -> (total - 1 - frame) / 4799.0
        else -> 1.0
    }

}
