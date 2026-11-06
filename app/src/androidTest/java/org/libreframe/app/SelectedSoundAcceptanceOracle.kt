package org.libreframe.app

import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.BitSet
import kotlin.math.abs

internal object SelectedSoundAcceptanceOracle {
    const val DURATION_US = 400_000L
    const val PCM_FRAMES = 19_200

    fun reference(project: EditProject, source: ShortArray, music: ShortArray): ShortArray {
        val clips = project.sequence.clips
        assertEquals(3, clips.size)
        assertEquals(listOf(0L, 100_000L, 300_000L), clips.map { it.projectStartUs })
        assertEquals(listOf(ClipSpeed.NORMAL, ClipSpeed.HALF, ClipSpeed.NORMAL), clips.map { it.speed })
        clips.forEach { assertEquals(300_000L, it.sourceStartUs); assertEquals(400_000L, it.sourceEndUs) }
        val track = requireNotNull(project.sequence.musicTrack)
        assertEquals(0L, track.sourceStartUs); assertEquals(DURATION_US, track.sourceEndUs)
        assertEquals(0L, track.projectStartUs); assertEquals(-18_000, track.gainMilliDb)
        assertEquals(0L, track.fadeInUs); assertEquals(0L, track.fadeOutUs)
        val gain = clips.map { if (it.audio.muted) 0.0 else StrictMath.pow(10.0, it.audio.gainMilliDb / 20_000.0) }
        val musicGain = StrictMath.pow(10.0, -.9)
        return ShortArray(PCM_FRAMES * 2).also { result ->
            for (frame in 0 until PCM_FRAMES) for (channel in 0..1) {
                val slot = when { frame < 4800 -> 0; frame < 14400 -> 1; else -> 2 }
                val local = frame - intArrayOf(0, 4800, 14400)[slot]
                val first = 14400 + if (slot == 1) local / 2 else local
                val a = source[first * 2 + channel] / 32768.0
                val b = source[minOf(first + 1, 19199) * 2 + channel] / 32768.0
                val sampled = if (slot == 1 && local % 2 == 1) a + (b - a) * .5 else a
                val mixed = sampled * gain[slot] + music[frame * 2 + channel] / 32768.0 * musicGain
                val narrowed = StrictMath.rint(mixed * 32768).toInt()
                assertTrue(narrowed in Short.MIN_VALUE..Short.MAX_VALUE)
                result[frame * 2 + channel] = narrowed.toShort()
            }
        }
    }

    fun hash(pcm: ShortArray): String {
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach(bytes::putShort)
        return MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun decode(file: File, ledger: JSONObject): ShortArray {
        val clock = SequenceAacPresentationClock.inspect(file)
        clock.requireExpectedDuration(DURATION_US)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            val format = extractor.getTrackFormat(track)
            assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            extractor.selectTrack(track)
            val result = ShortArray(PCM_FRAMES * 2)
            val covered = BitSet(PCM_FRAMES)
            decodeSamples(extractor, format) { codec, slot, info ->
                if (info.size > 0) {
                    assertEquals(0, info.size % 4)
                    val bytes = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    bytes.position(info.offset); bytes.limit(info.offset + info.size)
                    val presentation = clock.projectTimeUs(info.presentationTimeUs, domain)
                    val first = Math.floorDiv(presentation * 48_000 + 500_000, 1_000_000).toInt()
                    assertTrue(abs(presentation - first * 1_000_000L / 48_000) <= 2)
                    repeat(info.size / 4) { offset ->
                        val left = bytes.short; val right = bytes.short
                        val frame = first + offset
                        if (frame in 0 until PCM_FRAMES) {
                            assertFalse(covered[frame])
                            covered.set(frame)
                            result[frame * 2] = left; result[frame * 2 + 1] = right
                        }
                    }
                }
            }
            assertEquals(PCM_FRAMES, covered.cardinality())
            ledger.put("decodedStereoFrames", covered.cardinality()).put("audioClockDomain", domain.name)
            return result
        } finally { extractor.release() }
    }

    fun assertOutput(reference: ShortArray, actual: ShortArray, ledger: JSONObject) {
        val checks = JSONArray()
        for (channel in 0..1) {
            val hz = if (channel == 0) 550.0 else 990.0
            for ((name, frequency, startUs, count) in listOf(
                Window("untouched-prefix", hz, 20_000, 2400),
                Window("selected-half-speed-gain", hz / 2, 140_000, 2400),
            )) {
                val first = (startUs.toLong() * 48_000 / 1_000_000).toInt()
                val expected = amplitude(reference, channel, frequency, first, count)
                val observed = amplitude(actual, channel, frequency, first, count)
                assertTrue("$name/$channel must contain an audible independent reference.", expected > 1000)
                val errorDb = 20 * StrictMath.log10(observed / expected)
                assertTrue("$name/$channel gain error $errorDb dB", abs(errorDb) <= .5)
                checks.put(JSONObject().put("name", name).put("channel", channel).put("errorDb", errorDb))
            }
            val muted = amplitude(actual, channel, hz, 15_000, 1200)
            assertTrue("The muted suffix leaked its original source carrier: $muted", muted < 100)
        }
        val musicExpected = amplitude(reference, 0, 2350.0, 11_520, 2400)
        val musicActual = amplitude(actual, 0, 2350.0, 11_520, 2400)
        assertTrue("The unchanged project-clock music marker must be present.", musicExpected > 500)
        val musicErrorDb = 20 * StrictMath.log10(musicActual / musicExpected)
        assertTrue("Unchanged music gain error $musicErrorDb dB", abs(musicErrorDb) <= .5)
        ledger.put("gainChecks", checks).put("musicGainErrorDb", musicErrorDb)
    }

    private data class Window(val name: String, val frequency: Double, val startUs: Int, val count: Int)

    private fun amplitude(pcm: ShortArray, channel: Int, hz: Double, first: Int, count: Int): Double {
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
}
