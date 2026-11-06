package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.UUID
import kotlin.math.abs

internal object DissolveEditingFixtures {
    fun project(a: ProjectSource, b: ProjectSource, musicSource: ProjectSource, assets: List<GraphicAsset>): EditProject {
        require(assets.size == 3)
        val clips = listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0,
                ClipVisual(scale = .8, exposureEv = .25, contrast = .8), ClipAudio(false, -6000)),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000,
                ClipVisual(mirrorX = true, exposureEv = -.25, contrast = 1.1), ClipAudio(muted = true)),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000,
                ClipVisual(scale = .8, mirrorY = true, exposureEv = .1, contrast = .9), ClipAudio(false, -12000)),
        )
        val canvas = CanvasVisual(rgb = 0x102030)
        val style = CaptionStyle(fontSize = .08, bold = true, rgb = 0x00ff00,
            alignment = TitleAlignment.START, box = TitleBox(.075, .16, .15, .20))
        val captions = CaptionTrack(id(), listOf(
            CaptionCue(id(), "HH", 500_000, 700_000),
            CaptionCue(id(), "HH", 1_300_000, 1_400_000),
        ), style)
        val title = captions.cues[0].asTitle(style).copy(id = id(), text = "H", startUs = 0,
            endUs = 1_700_000, rgb = 0xffffff)
        val graphics = listOf(
            GraphicOverlay(id(), assets[0].id, 0, 1_700_000, .125, .25, .2),
            GraphicOverlay(id(), assets[1].id, 500_000, 1_000_000, .85, .85, .08, opacity = .5),
            GraphicOverlay(id(), assets[2].id, 0, 1_700_000, .5, .9, .1, opacity = 0.0),
        )
        val music = MusicTrack(id(), musicSource.id, 200_000, 1_550_000, 150_000, -18000, 100_000, 100_000)
        return EditProject(id(), "Editing graph dissolve", EditSequence(id(), listOf(a, b, musicSource),
            clips, canvas, title, music, assets, graphics, captions))
    }

    fun referencePcm(a: ShortArray, b: ShortArray, music: ShortArray): ShortArray {
        val gains = doubleArrayOf(StrictMath.pow(10.0, -.3), 0.0, StrictMath.pow(10.0, -.6))
        val starts = intArrayOf(4800, 9600, 52800)
        val placements = intArrayOf(0, 28800, 62400)
        val musicGain = StrictMath.pow(10.0, -.9)
        return ShortArray(81_600 * 2).also { result ->
            for (frame in 0 until 81_600) for (channel in 0..1) {
                val slot = when { frame < 28_800 -> 0; frame < 62_400 -> 1; else -> 2 }
                val source = if (slot == 1) b else a
                var sample = source[starts[slot] + frame - placements[slot]] / 32768.0 * gains[slot]
                val local = frame - 7200
                if (local in 0 until 64_800) {
                    val fade = when {
                        local < 4800 -> local / 4799.0
                        local >= 60_000 -> (64_799 - local) / 4799.0
                        else -> 1.0
                    }
                    sample += music[(9600 + local) * 2 + channel] / 32768.0 * (musicGain * fade)
                }
                val value = StrictMath.rint(sample * 32768).toInt()
                assertTrue(value in Short.MIN_VALUE..Short.MAX_VALUE)
                result[frame * 2 + channel] = value.toShort()
            }
        }
    }

    fun glyphPoints(project: EditProject): Pair<Pair<Int, Int>, Pair<Int, Int>> {
        val track = requireNotNull(project.sequence.captionTrack)
        val canvas = requireNotNull(project.sequence.canvas)
        return StaticTitleLayout.rasterize(track.cues[0].asTitle(track.style), canvas).use { cue ->
            StaticTitleLayout.rasterize(requireNotNull(project.sequence.staticTitle), canvas).use { existing ->
                var white: Pair<Int, Int>? = null
                var green: Pair<Int, Int>? = null
                for (y in 130 until 235) for (x in 100 until 220) {
                    if ((-2..2).all { dy -> (-2..2).all { dx ->
                            cue.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                        } }) {
                        if (white == null && (-2..2).all { dy -> (-2..2).all { dx ->
                                existing.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                            } }) white = x to y
                        if (green == null && (-2..2).all { dy -> (-2..2).all { dx ->
                                existing.bitmap.getPixel(x + dx, y + dy) ushr 24 == 0
                            } }) green = x to y
                    }
                }
                requireNotNull(white) to requireNotNull(green)
            }
        }
    }

    fun assertAudio(expected: ShortArray, actual: ShortArray, ledger: JSONObject, lastSourceProbeUs: Int = 1_560_000) {
        assertEquals(81_600 * 2, actual.size)
        val errors = JSONArray()
        for ((channel, hz, startUs) in listOf(Triple(0, 550.0, 270_000), Triple(1, 550.0, 270_000),
            Triple(0, 2350.0, 270_000), Triple(1, 3125.0, 490_000), Triple(0, 550.0, lastSourceProbeUs))) {
            val first = (startUs.toLong() * 48_000 / 1_000_000).toInt()
            val reference = amplitude(expected, channel, hz, first, 1200)
            val observed = amplitude(actual, channel, hz, first, 1200)
            assertTrue("Independent reference channel=$channel hz=$hz at=$startUs amplitude=$reference", reference > 1000)
            val error = 20 * StrictMath.log10(observed / reference)
            assertTrue("Shared mix channel=$channel hz=$hz gain error=$error dB", abs(error) <= .5)
            errors.put(JSONObject().put("channel", channel).put("hz", hz).put("errorDb", error))
        }
        assertTrue("Muted source-B carrier must not leak into the global music bus.",
            amplitude(actual, 0, 660.0, 41_280, 1200) < 100)
        val referenceOnset = onset(expected)
        val actualOnset = onset(actual)
        assertTrue(abs(actualOnset - 200_000L) <= 50_000)
        assertTrue(abs(actualOnset - referenceOnset) <= 33_334)
        ledger.put("gainErrors", errors).put("sourceOnsetUs", actualOnset)
            .put("referenceOnsetUs", referenceOnset).put("commonAvGateUs", 50_000)
    }

    fun onset(pcm: ShortArray, hz: Double = 550.0, range: IntRange = 7200..14400): Long {
        for (frame in range step 48) if (amplitude(pcm, 0, hz, frame, 768) >= 900) {
            return frame * 1_000_000L / 48_000
        }
        error("Original source onset is absent from the independently decoded mix.")
    }

    fun amplitude(pcm: ShortArray, channel: Int, hz: Double, first: Int, count: Int): Double {
        var sine = 0.0; var cosine = 0.0; var weights = 0.0
        for (i in 0 until count) {
            val weight = .5 - .5 * StrictMath.cos(2 * StrictMath.PI * i / (count - 1))
            val phase = 2 * StrictMath.PI * hz * i / 48_000
            val sample = pcm[(first + i) * 2 + channel].toDouble()
            sine += sample * weight * StrictMath.sin(phase)
            cosine += sample * weight * StrictMath.cos(phase)
            weights += weight
        }
        return 2 * StrictMath.hypot(sine, cosine) / weights
    }

    private fun id() = UUID.randomUUID().toString()
}
