package org.libreframe.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.BitSet
import java.util.UUID
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class SequenceSpeedAudioTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun stereoNaturalPitchAndFixedProjectMusicTitleHaveIndependentPcmAndNativeClockProof() {
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val qualifiedSource = SequenceSpeedAudioFixtures.alignedSource(context)
        val video = qualifiedSource.source
        val musicSource = try { MusicAudioFixtures.acceptanceSource(context) } catch (error: Throwable) {
            if (Uri.parse(video.uri) !in previous) MediaAccess(context).releaseRead(Uri.parse(video.uri))
            throw error
        }
        val hashes = listOf(video, musicSource).associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        val root = File(context.cacheDir, "speed-audio-${id()}").apply { check(mkdirs()) }
        val workspaces = mutableListOf<RenderWorkspace>()
        try {
            val sourcePcm = qualifiedSource.pcm
            val musicPcm = MusicAudioFixtures.decode(context, musicSource)
            val musicFacts = inspectMusicSource(musicSource, musicPcm)
            val title = StaticTitle(id(), "Clock", 100_000, 500_000, box = TitleBox(.05, .1, .3, .15))
            val music = MusicTrack(id(), musicSource.id, 0, 400_000, 50_000, -12_000, 10_000, 10_000)
            val titlePoint = StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
                var point: Pair<Int, Int>? = null
                loop@ for (y in 74 until 175) for (x in 66 until 440) {
                    if ((-1..1).all { dy -> (-1..1).all { dx ->
                            raster.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                        } }) {
                        point = x to y
                        break@loop
                    }
                }
                requireNotNull(point)
            }
            for (speed in ClipSpeed.entries) {
                val duration = 1_200_000L * speed.denominator / speed.numerator
                val count = (duration * 48_000 / 1_000_000).toInt()
                Log.i("CortoSpeedAudio", "BEGIN rate=$speed durationUs=$duration expectedStereoFrames=$count")
                val clip = SequenceClip(id(), video.id, 100_000, 1_300_000, 0,
                    audio = ClipAudio(false, -6000), speed = speed)
                val project = EditProject(id(), "Speed source/music", EditSequence(id(), listOf(video, musicSource),
                    listOf(clip), CanvasVisual(), title, music))
                val expected = reference(sourcePcm, musicPcm, speed, count)
                val sourceOnly = reference(sourcePcm, musicPcm, speed, count, includeMusic = false)
                val negativeProjections = JSONArray()
                for (channel in 0..1) {
                    val musicHz = if (channel == 0) 2350.0 else 3125.0
                    val negative = maximumProjection(sourceOnly, channel, musicHz)
                    assertTrue("Source-only $speed/$channel leaks into the isolated music detector: ${negative.first}",
                        negative.first < 900)
                    negativeProjections.put(JSONObject().put("channel", channel).put("musicHz", musicHz)
                        .put("sourceHz", (if (channel == 0) 550.0 else 990.0) * speed.numerator / speed.denominator)
                        .put("maximumSourceOnlyProjection", negative.first).put("atProjectUs", negative.second)
                        .put("unchangedThreshold", 900))
                    Log.i("CortoSpeedAudio", "SOURCE_ONLY_NEGATIVE rate=$speed channel=$channel musicHz=$musicHz " +
                        "maximumProjection=${negative.first} atProjectUs=${negative.second} threshold=900")
                }
                File(context.filesDir, "sequence-speed-carrier-negative-${speed.name}.json").writeText(JSONObject()
                    .put("speed", speed.name).put("sourceSha256", hashes.getValue(video.uri))
                    .put("musicSha256", hashes.getValue(musicSource.uri)).put("musicSourceFacts", musicFacts)
                    .put("threshold", 900).put("negativeProjections", negativeProjections).toString())
                val plan = SequenceRenderPlanner(context).plan(project, 9)
                assertEquals(pcmHash(expected), plan.audioMixProof!!.analysis.pcmSha256)
                assertEquals(count.toLong(), plan.audioMixProof.analysis.frameCount)
                val output = File(root, "${speed.name}.mp4").apply { check(createNewFile()) }
                val workspace = RenderWorkspace(id(), project.sources.map { it.id }).also(workspaces::add)
                val trace = SequenceRenderTrace()
                Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace, trace, { false })
                val frameCount = (duration * 30 / 1_000_000).toInt()
                val decodedVideo = SequenceRenderOracle.decode(context, Uri.fromFile(output), 2, { frames ->
                    assertEquals(frameCount, frames.size)
                    frames.forEachIndexed { index, frame ->
                        assertEquals(1, frame.source)
                        assertEquals(3 + index * speed.numerator / speed.denominator, frame.sourceFrame)
                        assertTrue(abs(frame.timeUs - index * 1_000_000L / 30) <= 1)
                    }
                }, duration, frameCount, false, { time, luma ->
                    val white = luma(titlePoint.first, titlePoint.second) >= 210
                    assertEquals("Project-clock title at $time/$speed", time in 100_000 until 500_000, white)
                })
                assertEquals(count.toLong(), requireNotNull(decodedVideo.audioCoveredFrames))
                val ledger = JSONObject().put("speed", speed.name).put("durationUs", duration)
                    .put("qualifiedSourceFacts", qualifiedSource.facts)
                    .put("musicSourceFacts", musicFacts)
                    .put("noMusicNegativeProjections", negativeProjections)
                    .put("musicFixture", "existing-original-F35-2350-left-3125-right")
                    .put("musicMarkerPolicy", "Fixed project250000us: source200000us plus unchanged placement50000us; " +
                        "right source450000us marker is outside unchanged [0,400000) trim and must remain absent.")
                    .put("musicVisualAnchor", JSONObject().put("projectUs", 250_000)
                        .put("nativeFrameBeforeUs", decodedVideo.frames.last { it.timeUs <= 250_000 }.timeUs)
                        .put("nativeFrameAtOrAfterUs", decodedVideo.frames.first { it.timeUs >= 250_000 }.timeUs))
                    .put("expectedPcmSha256", pcmHash(expected)).put("preparedPcmSha256", plan.audioMixProof.analysis.pcmSha256)
                    .put("pcmAlgorithm", SEQUENCE_RETIME_PCM_PROFILE).put("titleStartUs", title.startUs)
                    .put("titleEndUs", title.endUs).put("musicProjectStartUs", music.projectStartUs)
                val actual = decodeOutput(output, count, ledger)
                val markers = JSONArray().also { ledger.put("markers", it) }
                for (channel in 0..1) {
                    val hz = (if (channel == 0) 550.0 else 990.0) * speed.numerator / speed.denominator
                    val nominal = 200_000L * speed.denominator / speed.numerator
                    verifyTone(expected, actual, channel, hz, nominal, markers, "source-$channel")
                }
                verifyTone(expected, actual, 0, 2350.0, 250_000, markers, "fixed-music-left")
                val absentRight = maximumProjection(actual, 1, 3125.0)
                assertTrue("The out-of-trim right music marker was rendered: ${absentRight.first}", absentRight.first < 900)
                ledger.put("outOfTrimRightMusicMaximumProjection", absentRight.first)
                val resources = trace.snapshot()
                assertEquals(0L, resources.pcmBytes)
                assertTrue(resources.maxPcmBlockFrames <= 4096)
                assertTrue(resources.peakPcmBytes <= 7_811_072)
                assertTrue(resources.activeResources.values.all { it == 0 })
                ledger.put("peakTrackedPcmBytes", resources.peakPcmBytes)
                    .put("maxPcmBlockFrames", resources.maxPcmBlockFrames)
                for ((uri, hash) in hashes) assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri)))
                File(context.filesDir, "sequence-speed-audio-${speed.name}.json").writeText(ledger.toString())
            }
        } finally {
            for (workspace in workspaces) Media3SequenceRenderer(context).cleanup(workspace)
            for (source in listOf(video, musicSource)) if (Uri.parse(source.uri) !in previous)
                MediaAccess(context).releaseRead(Uri.parse(source.uri))
            check(root.deleteRecursively())
        }
    }

    private fun inspectMusicSource(source: ProjectSource, pcm: ShortArray): JSONObject {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(source.uri), null)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            val format = extractor.getTrackFormat(track)
            assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            extractor.selectTrack(track)
            val markers = JSONArray()
            for (channel in 0..1) {
                val nominal = if (channel == 0) 9600 else 21_600
                val onset = ((nominal - 2400)..(nominal + 4800)).first {
                    abs(pcm[it * 2 + channel].toInt()) >= 1500
                }
                if (channel == 1) assertTrue("Right music marker must be outside the unchanged source trim.", onset >= 19_200)
                val hz = if (channel == 0) 2350.0 else 3125.0
                val window = if (channel == 0) 14_400 else 26_400
                val strongest = (-4..4).map { hz + it * 5 }.maxBy { amplitude(pcm, channel, it, window, 1200) }
                assertTrue(abs(strongest - hz) <= 15)
                markers.put(JSONObject().put("channel", channel).put("hz", hz).put("observedHz", strongest)
                    .put("nominalSourceUs", nominal * 1_000_000L / 48_000)
                    .put("nativeSourceOnsetUs", onset * 1_000_000L / 48_000)
                    .put("insideAuthoredSourceTrim", onset < 19_200))
            }
            val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(Uri.parse(source.uri), "r"))
            val clock = android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use {
                SequenceAacPresentationClock.inspect(it.channel)
            }
            val result = JSONObject().put("uri", source.uri).put("sampleRate", 48_000).put("channels", 2)
                .put("sourceSha256", SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
                .put("firstPacketPtsUs", extractor.sampleTime).put("nativeDurationUs", format.getLong(MediaFormat.KEY_DURATION))
                .put("independentlyDecodedFrames", pcm.size / 2).put("markers", markers)
                .put("editPresent", clock.explicitEdit).put("editMediaTimeTicks", clock.mediaTimeTicks)
                .put("mediaDurationTicks", clock.mediaDurationTicks).put("audioTimescale", clock.audioTimescale)
            Log.i("CortoSpeedAudio", "MUSIC_SOURCE_FACTS $result")
            return result
        } finally { extractor.release() }
    }

    private fun reference(
        source: ShortArray, music: ShortArray, speed: ClipSpeed, frames: Int, includeMusic: Boolean = true,
    ): ShortArray {
        val rawKernel = DoubleArray(17) { tap ->
            val t = tap - 8
            (if (t == 0) .45 else StrictMath.sin(2.0 * StrictMath.PI * .225 * t) / (StrictMath.PI * t)) *
                (.5 + .5 * StrictMath.cos(StrictMath.PI * t / 8))
        }
        val sum = rawKernel.sum()
        val kernel = DoubleArray(17) { rawKernel[it] / sum }
        val result = ShortArray(frames * 2)
        val sourceGain = StrictMath.pow(10.0, -.3)
        val musicGain = StrictMath.pow(10.0, -.6)
        for (frame in 0 until frames) for (channel in 0..1) {
            fun sourceAt(index: Long): Double = source[(index.coerceIn(4800, 62_399) * 2 + channel).toInt()] / 32768.0
            val denominator = speed.denominator * 1_000_000L
            val numerator = 100_000L * speed.denominator * 48_000 + frame * 1_000_000L * speed.numerator
            val index = numerator / denominator
            val fraction = numerator % denominator
            fun interpolated(offset: Int): Double {
                val a = sourceAt(index + offset)
                return if (fraction == 0L) a else
                    a + (sourceAt(index + offset + 1) - a) * fraction.toDouble() / denominator
            }
            val sourceValue = when (speed) {
                ClipSpeed.NORMAL -> source[(4800 + frame) * 2 + channel] / 32768.0
                ClipSpeed.HALF -> interpolated(0)
                ClipSpeed.DOUBLE -> kernel.indices.sumOf { kernel[it] * interpolated(it - 8) }
            }
            val local = frame - 2400
            val fade = when {
                local !in 0 until 19_200 -> 0.0
                local < 480 -> local / 479.0
                local >= 18_720 -> (19_199 - local) / 479.0
                else -> 1.0
            }
            val value = sourceValue * sourceGain +
                if (!includeMusic || fade == 0.0) 0.0 else music[local * 2 + channel] / 32768.0 * (musicGain * fade)
            val pcm = StrictMath.rint(value * 32768).toInt()
            check(pcm in -32768..32767)
            result[frame * 2 + channel] = pcm.toShort()
        }
        return result
    }

    private fun maximumProjection(pcm: ShortArray, channel: Int, hz: Double): Pair<Double, Long> {
        val size = 768
        val sine = DoubleArray(size)
        val cosine = DoubleArray(size)
        var weights = 0.0
        for (i in 0 until size) {
            val weight = .5 - .5 * StrictMath.cos(2 * StrictMath.PI * i / (size - 1))
            val phase = 2 * StrictMath.PI * hz * i / 48_000
            sine[i] = weight * StrictMath.sin(phase)
            cosine[i] = weight * StrictMath.cos(phase)
            weights += weight
        }
        var maximum = 0.0
        var at = 0
        for (first in 0..(pcm.size / 2 - size) step 48) {
            var s = 0.0; var c = 0.0
            for (i in 0 until size) {
                val sample = pcm[(first + i) * 2 + channel].toDouble()
                s += sample * sine[i]; c += sample * cosine[i]
            }
            val value = 2 * StrictMath.hypot(s, c) / weights
            if (value > maximum) { maximum = value; at = first }
        }
        return maximum to at * 1_000_000L / 48_000
    }

    private fun decodeOutput(file: File, frameCount: Int, ledger: JSONObject): ShortArray {
        val clock = SequenceAacPresentationClock.inspect(file)
        val duration = frameCount * 1_000_000L / 48_000
        clock.requireExpectedDuration(duration)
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
            val firstPacket = extractor.sampleTime
            var packets = 0
            val counter = MediaExtractor()
            try {
                counter.setDataSource(file.path)
                counter.selectTrack(track)
                assertEquals(firstPacket, counter.sampleTime)
                while (counter.sampleTrackIndex >= 0) {
                    assertTrue(++packets <= 472)
                    if (!counter.advance()) break
                }
            } finally {
                counter.release()
            }
            assertEquals(firstPacket, extractor.sampleTime)
            val result = ShortArray(frameCount * 2)
            val covered = BitSet(frameCount)
            var decoded = 0L
            var firstDecoded = Long.MIN_VALUE
            val buffers = JSONArray()
            decodeSamples(extractor, format) { codec, slot, info ->
                if (info.size > 0) {
                    if (firstDecoded == Long.MIN_VALUE) firstDecoded = info.presentationTimeUs
                    assertEquals(0, info.size % 4)
                    val bytes = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    bytes.position(info.offset); bytes.limit(info.offset + info.size)
                    val presentation = clock.projectTimeUs(info.presentationTimeUs, domain)
                    val first = Math.floorDiv(presentation * 48_000 + 500_000, 1_000_000).toInt()
                    assertTrue(abs(presentation - first * 1_000_000L / 48_000) <= 2)
                    val count = info.size / 4
                    buffers.put(JSONObject().put("nativePtsUs", info.presentationTimeUs)
                        .put("projectPtsUs", presentation).put("firstProjectFrame", first).put("frames", count))
                    repeat(count) { offset ->
                        val left = bytes.short; val right = bytes.short
                        val frame = first + offset
                        if (frame in 0 until frameCount) {
                            assertFalse(covered[frame])
                            covered.set(frame)
                            result[frame * 2] = left; result[frame * 2 + 1] = right
                        }
                    }
                    decoded += count
                }
            }
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            clock.requireNativeConsumption(domain, delay, padding, packets, decoded, firstPacket, firstDecoded)
            assertEquals(frameCount, covered.cardinality())
            ledger.put("audioClock", JSONObject().put("domain", domain.name).put("packets", packets)
                .put("decodedFrames", decoded).put("coveredProjectFrames", covered.cardinality())
                .put("encoderDelayFrames", delay).put("encoderPaddingFrames", padding).put("buffers", buffers))
            return result
        } finally { extractor.release() }
    }

    private fun verifyTone(reference: ShortArray, actual: ShortArray, channel: Int, hz: Double,
                           nominalUs: Long, markers: JSONArray, name: String) {
        fun onset(pcm: ShortArray): Int {
            val start = maxOf(0, ((nominalUs - 75_000) * 48_000 / 1_000_000).toInt())
            val end = minOf(pcm.size / 2 - 768, ((nominalUs + 75_000) * 48_000 / 1_000_000).toInt())
            for (frame in start..end step 48) if (amplitude(pcm, channel, hz, frame, 768) >= 900) return frame
            throw AssertionError("$name/$hz Hz carrier onset missing near $nominalUs.")
        }
        val expected = onset(reference)
        val observed = onset(actual)
        val commonOffset = observed * 1_000_000L / 48_000 - nominalUs
        val encoderOffset = (observed - expected) * 1_000_000L / 48_000
        assertTrue("$name common A/V offset $commonOffset us", abs(commonOffset) <= 50_000)
        assertTrue("$name additional codec offset $encoderOffset us", abs(encoderOffset) <= 50_000)
        val window = 1200
        val expectedAmplitude = amplitude(reference, channel, hz, expected + 480, window)
        val observedAmplitude = amplitude(actual, channel, hz, observed + 480, window)
        val gainError = 20 * StrictMath.log10(observedAmplitude / expectedAmplitude)
        assertTrue("$name gain error $gainError dB", abs(gainError) <= .5)
        val strongest = (-6..6).map { hz + it * 5 }.maxBy {
            amplitude(actual, channel, it, observed + 480, window)
        }
        assertTrue("$name pitch $strongest Hz, expected $hz", abs(strongest - hz) <= 15)
        markers.put(JSONObject().put("name", name).put("channel", channel).put("hz", hz)
            .put("nominalUs", nominalUs).put("independentReferenceOnsetUs", expected * 1_000_000L / 48_000)
            .put("actualOnsetUs", observed * 1_000_000L / 48_000).put("commonAvOffsetUs", commonOffset)
            .put("additionalCodecOffsetUs", encoderOffset).put("gainErrorDb", gainError).put("observedHz", strongest))
    }

    private fun amplitude(pcm: ShortArray, channel: Int, hz: Double, first: Int, count: Int): Double {
        var sine = 0.0; var cosine = 0.0; var weights = 0.0
        for (i in 0 until count) {
            val weight = .5 - .5 * StrictMath.cos(2 * StrictMath.PI * i / (count - 1))
            val angle = 2 * StrictMath.PI * hz * i / 48_000
            val sample = pcm[(first + i) * 2 + channel] * weight
            sine += sample * StrictMath.sin(angle); cosine += sample * StrictMath.cos(angle); weights += weight
        }
        return 2 * StrictMath.hypot(sine, cosine) / weights
    }

    private fun pcmHash(pcm: ShortArray): String {
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach(bytes::putShort)
        return MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") { "%02x".format(it) }
    }
    private fun id() = UUID.randomUUID().toString()
}
