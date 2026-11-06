package org.libreframe.app

import org.junit.Assert.assertTrue

internal object PipEditingFixtures {
    fun project(a: ProjectSource, b: ProjectSource, music: ProjectSource, assets: List<GraphicAsset>): EditProject {
        val full = DissolveEditingFixtures.project(a, b, music, assets)
        val sequence = full.sequence
        return full.copy(name = "Video overlay acceptance", sequence = EditSequence(sequence.id, listOf(a, music),
            listOf(sequence.clips.first().copy(sourceEndUs = 1_800_000)), sequence.canvas, sequence.staticTitle,
            sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack))
    }

    fun referencePcm(a: ShortArray, music: ShortArray): ShortArray {
        val sourceGain = StrictMath.pow(10.0, -.3)
        val musicGain = StrictMath.pow(10.0, -.9)
        return ShortArray(81_600 * 2).also { result ->
            for (frame in 0 until 81_600) for (channel in 0..1) {
                var sample = a[4800 + frame] / 32768.0 * sourceGain
                val local = frame - 7200
                if (local in 0 until 64_800) {
                    val fade = when {
                        local < 4800 -> local / 4799.0
                        local >= 60_000 -> (64_799 - local) / 4799.0
                        else -> 1.0
                    }
                    sample += music[(9600 + local) * 2 + channel] / 32768.0 * (musicGain * fade)
                }
                val narrowed = StrictMath.rint(sample * 32768).toInt()
                assertTrue(narrowed in Short.MIN_VALUE..Short.MAX_VALUE)
                result[frame * 2 + channel] = narrowed.toShort()
            }
        }
    }

}
