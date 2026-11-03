package org.libreframe.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.BitSet
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

internal data class EnvelopeMarker(
    val name: String, val channel: Int, val hz: Int, val nominalUs: Long,
    val componentUs: Long, val expectedUs: Long, val threshold: Double, val sourceOnlyUs: Long?,
)

internal data class EnvelopeWindow(
    val name: String, val channel: Int, val hz: Int, val firstUs: Long, val endUs: Long,
    val baseline: Double, val expected: Double,
)

/** No PCM, signals capturing PCM, images, or codec handles escape reference preparation. */
internal data class RenderEnvelopeReference(
    val pcmSha256: String, val sourceHashes: Map<String, String>,
    val markers: List<EnvelopeMarker>, val windows: List<EnvelopeWindow>,
)

internal object RenderEnvelopeOracle {
    const val RATE = 48_000
    const val FRAMES = 480_000
    const val VIDEO_FRAMES = 300
    private const val DURATION_US = 10_000_000L
    private const val PLACEMENT_US = 33_334L
    private const val AV_US = 50_000L
    private const val DB_TOLERANCE = .5

    fun prepare(context: Context, project: EditProject, ledger: JSONObject): RenderEnvelopeReference {
        assertEquals(DURATION_US, project.outputDurationUs)
        assertEquals(10, project.sequence.clips.size)
        assertEquals(2, project.videoSources.size)
        assertEquals(3, project.sources.size)
        val hashes = hashes(context, project)
        val inputs = project.sources.associate { source ->
            if (source in project.videoSources) verifyVideo(context, Uri.parse(source.uri), null, source, ledger)
            source.id to inputPcm(context, source, ledger)
        }
        val music = requireNotNull(project.sequence.musicTrack)
        assertEquals(16_000L, music.projectStartUs)
        assertEquals(9_984_000L, music.sourceEndUs)
        assertEquals(0L, music.sourceStartUs)
        assertEquals(-12000, music.gainMilliDb)
        assertEquals(600_000L, music.fadeInUs); assertEquals(600_000L, music.fadeOutUs)
        val clips = project.sequence.clips
        clips.forEachIndexed { index, clip ->
            assertEquals(index * 1_000_000L, clip.projectStartUs)
            assertEquals(if (index % 2 == 0) 100_000L else 200_000L, clip.sourceStartUs)
            assertEquals(clip.sourceStartUs + 1_000_000, clip.sourceEndUs)
            assertEquals(project.videoSources[index % 2].id, clip.sourceId)
            assertFalse(clip.audio.muted)
            assertEquals(if (index % 2 == 0) -6000 else -9000, clip.audio.gainMilliDb)
        }
        val sourceBase = Signal { frame, channel ->
            val clip = clips[frame / RATE]
            inputs.getValue(clip.sourceId)[((clip.sourceStartUs * RATE / 1_000_000).toInt() +
                frame % RATE) * 2 + channel] / 32768.0
        }
        val sourceScaled = Signal { frame, channel ->
            sourceBase.sample(frame, channel) * StrictMath.pow(10.0, clips[frame / RATE].audio.gainMilliDb / 20_000.0)
        }
        val musicBase = Signal { frame, channel ->
            val local = frame - 768
            if (local in 0 until 479_232) inputs.getValue(music.sourceId)[local * 2 + channel] / 32768.0 else 0.0
        }
        val musicScaled = Signal { frame, channel ->
            val local = frame - 768
            val envelope = when {
                local !in 0 until 479_232 -> 0.0
                local < 28_800 -> local / 28_799.0
                local >= 450_432 -> (479_231 - local) / 28_799.0
                else -> 1.0
            }
            musicBase.sample(frame, channel) * (StrictMath.pow(10.0, -12000 / 20_000.0) * envelope)
        }
        val samples = ShortArray(FRAMES * 2)
        val digest = MessageDigest.getInstance("SHA-256")
        val block = ByteBuffer.allocate(16 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until FRAMES) for (channel in 0..1) {
            val value = sourceScaled.sample(frame, channel) + musicScaled.sample(frame, channel)
            assertTrue("Independent preflight clips at frame=$frame channel=$channel; report, never normalize.",
                value in -1.0..(32767.0 / 32768))
            val quantized = StrictMath.rint(value * 32768).toInt().toShort()
            samples[frame * 2 + channel] = quantized
            block.putShort(quantized)
            if (!block.hasRemaining()) { block.flip(); digest.update(block); block.clear() }
        }
        block.flip(); digest.update(block)
        val mixed = Quantized(samples)
        data class Candidate(val name: String, val channel: Int, val hz: Int, val nominal: Long, val component: Signal)
        val candidates = buildList {
            for (clip in 0 until 10) for (channel in 0..1) add(Candidate(
                "source-clip-$clip-channel-$channel", channel,
                if (clip % 2 == 0) { if (channel == 0) 550 else 990 } else { if (channel == 0) 660 else 1100 },
                clip * 1_000_000L + 200_000, sourceScaled))
            for (channel in 0..1) RenderEnvelopeFixtures.musicPulses(channel).forEachIndexed { index, pulse ->
                add(Candidate("music-channel-$channel-pulse-$index", channel,
                    if (channel == 0) 2350 else 3125, pulse.first, musicScaled))
            }
        }
        val markers = candidates.map {
            val threshold = threshold(it.component, it.channel, it.hz, it.nominal)
            val component = requireNotNull(onset(it.component, it.channel, it.hz, it.nominal, threshold))
            val expected = requireNotNull(onset(mixed, it.channel, it.hz, it.nominal, threshold))
            val sourceOnly = if (it.name.startsWith("music-"))
                onset(sourceScaled, it.channel, it.hz, it.nominal, threshold) else null
            assertTrue("${it.name}: independent mixed marker is ambiguous.", abs(expected - component) <= 1_000)
            if (it.name.startsWith("music-")) assertNull("Source-only sound falsely detects ${it.name}.", sourceOnly)
            EnvelopeMarker(it.name, it.channel, it.hz, it.nominal, component, expected, threshold, sourceOnly)
        }
        data class Window(val name: String, val channel: Int, val hz: Int, val first: Long, val end: Long, val base: Signal)
        val candidatesWindows = buildList {
            for (clip in 0 until 10) for (channel in 0..1) add(Window(
                "source-gain-$clip-channel-$channel", channel,
                if (clip % 2 == 0) { if (channel == 0) 550 else 990 } else { if (channel == 0) 660 else 1100 },
                clip * 1_000_000L + 260_000, clip * 1_000_000L + 290_000, sourceBase))
            for (seam in 1..9) {
                val us = seam * 1_000_000L
                add(Window("music-continuity-across-seam-$seam", 0, 2350, us - 10_000, us + 10_000, musicBase))
                add(Window("music-after-seam-$seam", 1, 3125, us + 60_000, us + 90_000, musicBase))
            }
            add(Window("music-fade-in-early", 0, 2350, 110_000, 140_000, musicBase))
            add(Window("music-fade-in-late", 0, 2350, 230_000, 260_000, musicBase))
            add(Window("music-fade-out-left", 0, 2350, 9_730_000, 9_770_000, musicBase))
            add(Window("music-fade-out-right-early", 1, 3125, 9_870_000, 9_900_000, musicBase))
            add(Window("music-fade-out-right-late", 1, 3125, 9_930_000, 9_960_000, musicBase))
        }
        val windows = candidatesWindows.map {
            val baseline = amplitude(it.base, it.channel, it.hz, it.first, it.end)
            assertTrue("${it.name}: reference carrier missing.", baseline > .0001)
            EnvelopeWindow(it.name, it.channel, it.hz, it.first, it.end, baseline,
                amplitude(mixed, it.channel, it.hz, it.first, it.end))
        }
        ledger.put("independentPcmSha256", hex(digest.digest())).put("sourceHashesBefore", JSONObject(hashes))
            .put("oracleMemory", JSONObject().put("inputPcmBytesWhilePreparing", inputs.values.sumOf { it.size.toLong() * 2 })
                .put("quantizedMixPcmBytesWhilePreparing", samples.size.toLong() * 2).put("hashBlockBytes", block.capacity())
                .put("retainedInputPcmBytesDuringProduction", 0).put("retainedMixPcmBytesDuringProduction", 0)
                .put("fullLengthDoubleArrays", 0).put("returnedPayload", "hashes and scalar marker/window receipts only"))
            .put("tolerances", JSONObject().put("videoPtsUs", 1).put("markerPlacementUs", PLACEMENT_US)
                .put("commonAvUs", AV_US).put("gainFadeDb", DB_TOLERANCE).put("onsetWindowFrames", 384)
                .put("onsetHopFrames", 48).put("onsetThresholdFraction", .20))
        return RenderEnvelopeReference(ledger.getString("independentPcmSha256"), hashes, markers, windows)
    }

    fun verify(context: Context, destination: Uri, project: EditProject, reference: RenderEnvelopeReference, ledger: JSONObject) {
        verifyVideo(context, destination, project, null, ledger)
        val output = Quantized(outputPcm(context, destination, ledger))
        val videoFrames = ledger.getJSONArray("decodedVideoFrames")
        ledger.put("commonAvClockPolicy",
            "Decoded video PTS plus the fixture's predetermined subframe project-time offset; " +
                "source markers also require their actual decoded flash. The input fixture's AAC offset remains " +
                "part of the 50 ms bound. No observed-audio alignment or priming adjustment.")
        val markerRows = JSONArray().also { ledger.put("markers", it) }
        reference.markers.forEach {
            val observed = requireNotNull(onset(output, it.channel, it.hz, it.nominalUs, it.threshold)) {
                "No decoded marker ${it.name} at ${it.nominalUs} us."
            }
            val displacement = observed - it.expectedUs
            val videoFrame = (it.nominalUs * 30 / 1_000_000).toInt().coerceIn(0, VIDEO_FRAMES - 1)
            val scheduledVideoUs = cfr(videoFrame)
            val decodedVideo = videoFrames.getJSONObject(videoFrame)
            val decodedVideoUs = decodedVideo.getLong("ptsUs")
            val subframeUs = it.nominalUs - scheduledVideoUs
            assertTrue("Fixture event does not belong to its predetermined video interval.", subframeUs in 0..33_334)
            if (it.name.startsWith("source-")) {
                assertEquals("Source A/V markers must coincide with the authored flash.", 0L, subframeUs)
                assertTrue("Source A/V marker has no actual decoded flash.", decodedVideo.getBoolean("flash"))
            }
            val videoEventUs = decodedVideoUs + subframeUs
            val av = observed - videoEventUs
            val legacyNearestFrame = ((it.nominalUs * 30 + 500_000) / 1_000_000).toInt().coerceIn(0, VIDEO_FRAMES - 1)
            markerRows.put(JSONObject().put("name", it.name).put("channel", it.channel).put("frequencyHz", it.hz)
                .put("nominalUs", it.nominalUs).put("independentComponentUs", it.componentUs)
                .put("independentExpectedUs", it.expectedUs).put("sourceOnlyUs", it.sourceOnlyUs ?: JSONObject.NULL)
                .put("threshold", it.threshold).put("observedUs", observed).put("placementOffsetUs", displacement)
                .put("videoFrameIndex", videoFrame).put("scheduledVideoFrameUs", scheduledVideoUs)
                .put("videoFrameUs", decodedVideoUs).put("videoAnchorIsFlash", decodedVideo.getBoolean("flash"))
                .put("fixtureEventOffsetWithinFrameUs", subframeUs).put("videoEventProjectUs", videoEventUs)
                .put("rawAudioMinusVideoFrameUs", observed - decodedVideoUs)
                .put("legacyNearestFrameOffsetUs", observed - cfr(legacyNearestFrame))
                .put("commonAvOffsetUs", av))
            assertTrue("${it.name}: placement offset=$displacement exceeds one frame.", abs(displacement) <= PLACEMENT_US)
            assertTrue("${it.name}: common A/V offset=$av exceeds 50 ms.", abs(av) <= AV_US)
        }
        val rows = JSONArray().also { ledger.put("gainFadeWindows", it) }
        reference.windows.forEach {
            val actual = amplitude(output, it.channel, it.hz, it.firstUs, it.endUs)
            val expectedDb = 20 * log10(it.expected / it.baseline)
            val observedDb = 20 * log10(actual / it.baseline)
            val error = observedDb - expectedDb
            rows.put(JSONObject().put("name", it.name).put("channel", it.channel).put("frequencyHz", it.hz)
                .put("firstUs", it.firstUs).put("endUs", it.endUs).put("baselineAmplitude", it.baseline)
                .put("expectedAmplitude", it.expected).put("observedAmplitude", actual)
                .put("expectedDb", expectedDb).put("observedDb", observedDb).put("errorDb", error))
            assertTrue("${it.name}: decoded gain/fade error=$error dB.", error.isFinite() && abs(error) <= DB_TOLERANCE)
        }
        assertOriginals(context, project, reference.sourceHashes, ledger)
    }

    fun hashes(context: Context, project: EditProject) =
        project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }

    fun assertOriginals(context: Context, project: EditProject, expected: Map<String, String>, ledger: JSONObject) {
        val actual = hashes(context, project)
        ledger.put("sourceHashesAfter", JSONObject(actual))
        assertEquals("An original changed.", expected, actual)
    }

    fun size(context: Context, uri: Uri): Long =
        requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")).use { Os.fstat(it.fileDescriptor).st_size }

    private fun inputPcm(context: Context, source: ProjectSource, ledger: JSONObject): ShortArray =
        extracting(context, Uri.parse(source.uri)) { extractor ->
            val audio = track(extractor, "audio/mp4a-latm")
            val format = extractor.getTrackFormat(audio)
            assertAudioFormat(format)
            assertTrue(source.durationUs in 1L..DURATION_US)
            if (extractor.trackCount == 1) {
                assertEquals(9_984_000L, source.durationUs)
                assertEquals(source.durationUs, format.getLong(MediaFormat.KEY_DURATION))
                val clock = readClock(context, Uri.parse(source.uri))
                assertEquals(0L, clock.mediaTimeTicks)
                assertEquals(1, clock.mediaRateInteger); assertEquals(0, clock.mediaRateFraction)
                assertTrue(abs(clock.presentationDurationUs - source.durationUs) <= 21_334)
                listOf(MediaFormat.KEY_ENCODER_DELAY, MediaFormat.KEY_ENCODER_PADDING).forEach {
                    assertTrue(!format.containsKey(it) || format.getInteger(it) == 0)
                }
            } else assertEquals(DURATION_US, source.durationUs)
            val capacity = ((source.durationUs * RATE + 999_999) / 1_000_000 + 8192).toInt()
            assertTrue(capacity <= 488_192)
            val samples = ShortArray(capacity * 2)
            var used = 0
            extractor.selectTrack(audio)
            assertEquals("Input decoder must use fresh zero-origin AAC access units.", 0L, extractor.sampleTime)
            val buffers = decodeSamples(extractor, format) { codec, index, info ->
                assertPcmFormat(codec.outputFormat)
                assertEquals(0, info.size % 4)
                assertTrue("Input PCM clock discontinuity.", abs(info.presentationTimeUs - used * 1_000_000L / RATE) <= 2)
                val bytes = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                bytes.position(info.offset); bytes.limit(info.offset + info.size)
                assertTrue("Input decoder exceeded unchanged 8192-frame drain allowance.", info.size / 4 <= capacity - used)
                repeat(info.size / 4) {
                    samples[used * 2] = bytes.short; samples[used * 2 + 1] = bytes.short; used++
                }
            }
            assertTrue("Whole source was not decoded to EOS.", used >= source.durationUs * RATE / 1_000_000)
            assertTrue(buffers <= 472)
            val rows = ledger.optJSONArray("independentInputPcm") ?: JSONArray().also { ledger.put("independentInputPcm", it) }
            rows.put(JSONObject().put("sourceId", source.id).put("declaredDurationUs", source.durationUs)
                .put("actualAudioTrackDurationUs", format.getLong(MediaFormat.KEY_DURATION))
                .put("decodedFrames", used).put("capacityFrames", capacity).put("buffers", buffers)
                .put("decodePolicy", "fresh extractor; no seek; PCM16 stereo; drain EOS including native AAC padding"))
            samples
        }

    private fun verifyVideo(
        context: Context, uri: Uri, project: EditProject?, source: ProjectSource?, ledger: JSONObject,
    ) = extracting(context, uri) { extractor ->
        assertEquals(2, extractor.trackCount)
        val video = track(extractor, "video/avc")
        val format = extractor.getTrackFormat(video)
        assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
        assertEquals(DURATION_US, format.getLong(MediaFormat.KEY_DURATION))
        assertTrue(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)
        assertTrue(format.keys.none { it.startsWith("crypto") || it.contains("hdr", true) })
        val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
        val bytes = ByteArray(config.remaining()).also(config::get)
        val sps = bytes.indices.firstOrNull {
            it > 0 && it + 3 < bytes.size && bytes[it].toInt() and 31 == 7 && bytes[it - 1] == 1.toByte()
        } ?: throw AssertionError("AVC SPS absent.")
        assertEquals(66, bytes[sps + 1].toInt() and 255); assertEquals(31, bytes[sps + 3].toInt() and 255)
        extractor.selectTrack(video)
        var index = 0
        val frames = JSONArray()
        val sourceNumber = source?.let { if (it.displayName.contains("-a.")) 1 else 2 }
        val count = decodeSamples(extractor, format) { codec, slot, info ->
            assertTrue(index < VIDEO_FRAMES)
            val image = requireNotNull(codec.getOutputImage(slot))
            try {
                val plane = image.planes[0]; val pixels = plane.buffer; val base = pixels.position(); val crop = image.cropRect
                fun luma(x: Int, y: Int) = pixels.get(base + (crop.top + y) * plane.rowStride +
                    (crop.left + x) * plane.pixelStride).toInt() and 255
                var bits = 0
                repeat(10) { if (luma(178 + it * 100, 312) > 120) bits = bits or (1 shl it) }
                val expectedSource = sourceNumber ?: (index / 30 % 2 + 1)
                val expectedFrame = if (project == null) index and 255
                    else (if (index / 30 % 2 == 0) 3 else 6) + index % 30
                assertEquals("Wrong source at decoded frame $index.", expectedSource, bits ushr 8)
                assertEquals("Wrong source time at decoded frame $index.", expectedFrame, bits and 255)
                assertTrue("Decoded frame $index PTS=${info.presentationTimeUs} is off the rational grid.",
                    abs(info.presentationTimeUs - cfr(index)) <= 1)
                val flashFrame = if (project == null) index else expectedFrame
                val expectedFlash = if (expectedSource == 1) flashFrame in 9..11 || flashFrame in 39..41
                    else flashFrame in 12..14
                val observedFlash = luma(640, 570) > 180
                assertEquals("Wrong flash marker at frame $index.", expectedFlash, observedFlash)
                frames.put(JSONObject().put("index", index).put("ptsUs", info.presentationTimeUs)
                    .put("source", bits ushr 8).put("sourceFrame", bits and 255).put("flash", observedFlash))
            } finally { image.close() }
            index++
        }
        assertEquals(VIDEO_FRAMES, count); assertEquals(VIDEO_FRAMES, index)
        if (project != null) {
            ledger.put("decodedVideoFrames", frames).put("verifiedCutOutputFrames", JSONArray((1..9).map { it * 30 }))
            for ((key, expected) in listOf(MediaFormat.KEY_COLOR_STANDARD to 1,
                    MediaFormat.KEY_COLOR_TRANSFER to 3, MediaFormat.KEY_COLOR_RANGE to 2))
                assertEquals(expected, format.getInteger(key))
        } else {
            val rows = ledger.optJSONArray("independentSourceVideo") ?: JSONArray().also { ledger.put("independentSourceVideo", it) }
            rows.put(JSONObject().put("sourceId", source!!.id).put("decodedFrames", count)
                .put("durationUs", format.getLong(MediaFormat.KEY_DURATION))
                .put("frameIdPolicy", "8-bit modulo256 over source EOS; selected output uses only sourceframes3..35"))
        }
    }

    private fun outputPcm(context: Context, uri: Uri, ledger: JSONObject): ShortArray {
        val clock = readClock(context, uri)
        clock.requireExpectedDuration(DURATION_US)
        return extracting(context, uri) { counter ->
            val audio = track(counter, "audio/mp4a-latm")
            val format = counter.getTrackFormat(audio)
            assertAudioFormat(format)
            val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            counter.selectTrack(audio)
            val firstPacket = counter.sampleTime
            var packets = 0
            var negativePackets = 0
            val packetPts = JSONArray()
            while (counter.sampleTrackIndex >= 0) {
                assertTrue(++packets <= 472)
                if (counter.sampleTime < 0) negativePackets++
                packetPts.put(counter.sampleTime)
                if (!counter.advance()) break
            }
            val row = JSONObject().put("domain", domain.name).put("presentationDurationUs", clock.presentationDurationUs)
                .put("rawDurationUs", clock.rawDurationUs).put("mediaTimeTicks", clock.mediaTimeTicks)
                .put("freshFirstPacketPtsUs", firstPacket).put("negativePrerollPackets", negativePackets)
                .put("packetPtsUs", packetPts)
                .put("policy", "fresh independent counter and decoder extractors; preserve negative preroll/native delay metadata; projectTimeUs once; no seek/alignment/silence fill")
            ledger.put("outputAudioClock", row)
            val samples = ShortArray(FRAMES * 2)
            val covered = BitSet(FRAMES)
            var decoded = 0L
            var firstDecoded = Long.MIN_VALUE
            val buffers = JSONArray().also { row.put("buffers", it) }
            extracting(context, uri) { extractor ->
                extractor.selectTrack(audio)
                assertEquals(firstPacket, extractor.sampleTime)
                decodeSamples(extractor, format) { codec, index, info ->
                    assertPcmFormat(codec.outputFormat)
                    assertEquals(0, info.size % 4)
                    if (decoded == 0L) firstDecoded = info.presentationTimeUs
                    val presentation = clock.projectTimeUs(info.presentationTimeUs, domain)
                    val first = Math.floorDiv(presentation * RATE + 500_000, 1_000_000).toInt()
                    assertTrue(abs(presentation - first * 1_000_000L / RATE) <= 2)
                    val count = info.size / 4
                    val bytes = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    bytes.position(info.offset); bytes.limit(info.offset + info.size)
                    assertTrue(buffers.length() < 472)
                    buffers.put(JSONObject().put("nativePtsUs", info.presentationTimeUs).put("projectPtsUs", presentation)
                        .put("firstProjectFrame", first).put("frames", count).put("decoder", codec.name))
                    repeat(count) { offset ->
                        val frame = first + offset
                        val left = bytes.short; val right = bytes.short
                        if (frame in 0 until FRAMES) {
                            assertFalse("Native decoder duplicated PCM frame $frame.", covered[frame])
                            covered.set(frame); samples[frame * 2] = left; samples[frame * 2 + 1] = right
                        }
                    }
                    decoded += count
                }
            }
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            row.put("encoderDelayFrames", delay).put("encoderPaddingFrames", padding).put("packets", packets)
                .put("decodedFrames", decoded).put("coveredProjectFrames", covered.cardinality())
                .put("firstCoveredFrame", covered.nextSetBit(0)).put("lastCoveredFrame", covered.length() - 1)
                .put("firstMissingFrame", covered.nextClearBit(0).let { if (it < FRAMES) it else -1 })
                .put("resultPcmBytes", samples.size.toLong() * 2).put("coverageLogicalBytes", (FRAMES + 7) / 8)
            clock.requireNativeConsumption(domain, delay, padding, packets, decoded, firstPacket, firstDecoded)
            assertEquals("No PCM shortfall may be filled with silence.", FRAMES, covered.cardinality())
            samples
        }
    }

    private fun interface Signal { fun sample(frame: Int, channel: Int): Double }
    private class Quantized(private val samples: ShortArray) : Signal {
        override fun sample(frame: Int, channel: Int) = samples[frame * 2 + channel] / 32768.0
    }
    private fun threshold(signal: Signal, channel: Int, hz: Int, nominal: Long): Double {
        val low = maxOf(0, ((nominal - 100_000) * RATE / 1_000_000).toInt())
        val high = minOf(FRAMES, ((nominal + 100_000) * RATE / 1_000_000).toInt())
        val peak = (low until high - 384 step 48).maxOf { amplitudeFrames(signal, channel, hz, it, it + 384) }
        assertTrue("Reference marker $hz Hz absent near $nominal us.", peak > .0001)
        return peak * .20
    }
    private fun onset(signal: Signal, channel: Int, hz: Int, nominal: Long, threshold: Double): Long? {
        val low = maxOf(0, ((nominal - 100_000) * RATE / 1_000_000).toInt())
        val high = minOf(FRAMES, ((nominal + 100_000) * RATE / 1_000_000).toInt())
        for (frame in low until high - 384 step 48)
            if (amplitudeFrames(signal, channel, hz, frame, frame + 384) >= threshold)
                return (frame + 192) * 1_000_000L / RATE
        return null
    }
    private fun amplitude(signal: Signal, channel: Int, hz: Int, first: Long, end: Long) =
        amplitudeFrames(signal, channel, hz, (first * RATE / 1_000_000).toInt(), (end * RATE / 1_000_000).toInt())
    private fun amplitudeFrames(signal: Signal, channel: Int, hz: Int, first: Int, end: Int): Double {
        var real = 0.0; var imaginary = 0.0; var weights = 0.0
        for (frame in first until end) {
            val weight = .5 - .5 * cos(2 * PI * (frame - first) / (end - first - 1))
            val phase = 2 * PI * hz * frame / RATE
            val value = signal.sample(frame, channel)
            real += value * weight * cos(phase); imaginary += value * weight * sin(phase); weights += weight
        }
        return 2 * sqrt(real * real + imaginary * imaginary) / weights
    }
    private fun assertAudioFormat(format: MediaFormat) {
        assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME))
        assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
        assertEquals(2, (config.get(config.position()).toInt() and 255) ushr 3)
    }
    private fun assertPcmFormat(format: MediaFormat) {
        assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        assertTrue(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
    }
    private fun readClock(context: Context, uri: Uri) =
        ParcelFileDescriptor.AutoCloseInputStream(requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))).use {
            SequenceAacPresentationClock.inspect(it.channel)
        }
    private fun track(extractor: MediaExtractor, mime: String) = (0 until extractor.trackCount).single {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime
    }
    private inline fun <T> extracting(context: Context, uri: Uri, body: (MediaExtractor) -> T): T {
        val extractor = MediaExtractor()
        try { extractor.setDataSource(context, uri, null); return body(extractor) } finally { extractor.release() }
    }
    private fun cfr(frame: Int) = (frame * 1_000_000L + 15) / 30
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}
