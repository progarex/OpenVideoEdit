package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.BitSet
import kotlin.math.abs

internal data class ObservedSequenceFrame(
    val timeUs: Long,
    val source: Int,
    val sourceFrame: Int,
    val flash: Boolean,
)

internal data class SequenceDecodeEvidence(
    val frames: List<ObservedSequenceFrame>,
    val audioOffsetsUs: List<Long>,
    val audioChannels: Int,
    val audioCoveredFrames: Long? = null,
)

internal object SequenceRenderOracle {
    private val markerTimesUs = longArrayOf(200_000, 800_000, 1_500_000)

    fun verifySource(context: Context, uri: Uri, source: Int, rotation: Int) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val video = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val format = extractor.getTrackFormat(video)
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            extractor.selectTrack(video)
            var frame = 0
            val cutTimes = mutableListOf<Long>()
            val count = decodeSamples(extractor, format) { codec, index, info ->
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val plane = image.planes[0]
                    val bytes = plane.buffer
                    val base = bytes.position()
                    val crop = image.cropRect
                    fun luma(nx: Int, ny: Int): Int {
                        val x: Int
                        val y: Int
                        when (rotation) {
                            0 -> { x = nx; y = ny }
                            90 -> { x = ny; y = height - 1 - nx }
                            180 -> { x = width - 1 - nx; y = height - 1 - ny }
                            270 -> { x = width - 1 - ny; y = nx }
                            else -> error("Unsupported fixture orientation.")
                        }
                        return bytes.get(base + (crop.top + y) * plane.rowStride +
                            (crop.left + x) * plane.pixelStride).toInt() and 255
                    }
                    val observed = marker(info.presentationTimeUs, ::luma)
                    assertEquals("Fixture source ID is corrupt.", source, observed.source)
                    assertEquals("Fixture itself duplicated/dropped/relabelled frame $frame.", frame, observed.sourceFrame)
                    assertTrue(abs(info.presentationTimeUs - frame * 1_000_000L / 30) <= 1)
                    if (frame in 18..21) cutTimes += info.presentationTimeUs
                    frame++
                } finally {
                    image.close()
                }
            }
            assertEquals(120, count)
            android.util.Log.i(
                "CortoRenderQualification",
                "SOURCE_GRID source=$source rotation=$rotation samples18to21=$cutTimes",
            )
            extractor.unselectTrack(video)
            val audio = (0 until extractor.trackCount).singleOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            if (audio != null) {
                val audioFormat = extractor.getTrackFormat(audio)
                val channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                extractor.selectTrack(audio)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var onsetUs = Long.MIN_VALUE
                decodeSamples(extractor, audioFormat) { codec, index, info ->
                    val bytes = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    bytes.position(info.offset)
                    bytes.limit(info.offset + info.size)
                    repeat(info.size / (channels * 2)) { sample ->
                        repeat(channels) {
                            if (abs(bytes.short.toInt()) >= 1_500 && onsetUs == Long.MIN_VALUE) {
                                onsetUs = info.presentationTimeUs + sample * 1_000_000L / 48_000
                            }
                        }
                    }
                }
                val expectedUs = if (source == 1) 300_000 else 400_000
                assertTrue("Source AAC fixture exceeds the 50 ms A/V bound: $onsetUs",
                    onsetUs != Long.MIN_VALUE && abs(onsetUs - expectedUs) <= 50_000)
                android.util.Log.i("CortoRenderQualification",
                    "SOURCE_AUDIO source=$source offsetUs=${onsetUs - expectedUs}, format=$audioFormat")
            }
        } finally {
            extractor.release()
        }
    }

    fun preview(frame: SequencePresentedFrame): ObservedSequenceFrame {
        assertEquals(1280, frame.width)
        assertEquals(720, frame.height)
        assertTrue(frame.actualPresentationTimeNs >= 0)
        val bytes = frame.rgba
        val base = bytes.position()
        fun gray(x: Int, y: Int): Int {
            val offset = base + y * frame.rowStride + x * frame.pixelStride
            return ((bytes.get(offset).toInt() and 255) +
                (bytes.get(offset + 1).toInt() and 255) +
                (bytes.get(offset + 2).toInt() and 255)) / 3
        }
        val corners = listOf(gray(48, 32), gray(1232, 32), gray(1232, 688), gray(48, 688))
        corners.zipWithNext().forEach { (a, b) ->
            assertTrue("Preview source orientation is not normalized exactly once: $corners", b - a > 25)
        }
        return marker(frame.actualPresentationTimeNs / 1_000, ::gray)
    }

    fun assertPrimaryFrames(frames: List<ObservedSequenceFrame>) {
        assertEquals("Primary fixture must produce exactly 51 identified frames.", 51, frames.size)
        frames.forEachIndexed { index, observed ->
            val expectedSource = if (index in 18..38) 2 else 1
            val expectedFrame = when (index) {
                in 0..17 -> 3 + index
                in 18..38 -> 6 + index - 18
                else -> 33 + index - 39
            }
            assertEquals("Wrong source at output frame $index.", expectedSource, observed.source)
            assertEquals(
                "Wrong source frame at output frame $index: $observed; neighbors=" +
                    frames.subList(maxOf(0, index - 2), minOf(frames.size, index + 3)),
                expectedFrame, observed.sourceFrame,
            )
            assertTrue(
                "Output PTS differs from the rational CFR grid at frame $index: ${observed.timeUs}",
                abs(observed.timeUs - index * 1_000_000L / 30) <= 1_000,
            )
            val expectedFlash = if (expectedSource == 1) expectedFrame in 9..11 || expectedFrame in 39..41
                else expectedFrame in 12..14
            assertEquals("Wrong flash marker at frame $index.", expectedFlash, observed.flash)
        }
    }

    fun decode(
        context: Context, uri: Uri, channels: Int,
        assertFrames: (List<ObservedSequenceFrame>) -> Unit = { assertPrimaryFrames(it) },
        expectedDurationUs: Long = 1_700_000,
        expectedFrameCount: Int = 51,
        verifyPrimaryAudioMarkers: Boolean = true,
        assertPixels: ((Long, (Int, Int) -> Int) -> Unit)? = null,
    ): SequenceDecodeEvidence {
        val extractor = MediaExtractor()
        val frames = mutableListOf<ObservedSequenceFrame>()
        val offsets = mutableListOf<Long>()
        var audioCoveredFrames: Long? = null
        try {
            extractor.setDataSource(context, uri, null)
            assertEquals(if (channels == 0) 1 else 2, extractor.trackCount)
            val video = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val format = extractor.getTrackFormat(video)
            assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
            assertTrue(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)
            assertEquals(MediaFormat.COLOR_STANDARD_BT709, format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
            assertEquals(MediaFormat.COLOR_TRANSFER_SDR_VIDEO, format.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
            assertEquals(MediaFormat.COLOR_RANGE_LIMITED, format.getInteger(MediaFormat.KEY_COLOR_RANGE))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - expectedDurationUs) <= 1)
            assertBaseline31(requireNotNull(format.getByteBuffer("csd-0")))
            extractor.selectTrack(video)
            assertEquals(0L, extractor.sampleTime)
            assertTrue(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
            val count = decodeSamples(extractor, format) { codec, index, info ->
                val image = requireNotNull(codec.getOutputImage(index)) { "Decoder did not expose actual image planes." }
                try {
                    val crop = image.cropRect
                    assertEquals(1280, crop.width())
                    assertEquals(720, crop.height())
                    val plane = image.planes[0]
                    val pixels = plane.buffer
                    val base = pixels.position()
                    fun luma(x: Int, y: Int): Int = pixels.get(
                        base + (crop.top + y) * plane.rowStride + (crop.left + x) * plane.pixelStride,
                    ).toInt() and 255
                    val observedCorners = listOf(luma(48, 32), luma(1232, 32), luma(1232, 688), luma(48, 688))
                    listOf(30, 80, 170, 230).zip(observedCorners).forEach { (expected, observed) ->
                        assertTrue("Decoded SDR patch differs: expected $expected, observed $observed", abs(expected - observed) <= 10)
                    }
                    frames += marker(info.presentationTimeUs, ::luma)
                    assertPixels?.invoke(info.presentationTimeUs, ::luma)
                } finally {
                    image.close()
                }
            }
            assertEquals(expectedFrameCount, count)
            android.util.Log.i(
                "CortoRenderQualification",
                "VIDEO_LEDGER " + frames.joinToString { "${it.timeUs}:${it.source}:${it.sourceFrame}" },
            )
            assertFrames(frames)
            extractor.unselectTrack(video)
            if (channels != 0) {
                val audio = (0 until extractor.trackCount).single {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                }
                val audioFormat = extractor.getTrackFormat(audio)
                assertEquals(48_000, audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                assertEquals(channels, audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                val clock = readPresentationClock(context, uri)
                clock.requireExpectedDuration(expectedDurationUs)
                clock.nativeDomain(audioFormat.getLong(MediaFormat.KEY_DURATION))
                val config = requireNotNull(audioFormat.getByteBuffer("csd-0")).duplicate()
                assertEquals(2, (config.get(config.position()).toInt() and 255) ushr 3)
                if (verifyPrimaryAudioMarkers) {
                    extractor.selectTrack(audio)
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    offsets += decodeAudio(extractor, audioFormat, channels, clock)
                } else {
                    audioCoveredFrames = exactAudioCoverage(context, uri, channels, clock, expectedDurationUs)
                }
            }
        } finally {
            extractor.release()
        }
        return SequenceDecodeEvidence(frames, offsets, channels, audioCoveredFrames)
    }

    internal fun exactAudioCoverage(
        context: Context, uri: Uri, channels: Int, clock: SequenceAacPresentationClock, durationUs: Long,
        inspectSample: ((Int, Int, Short) -> Unit)? = null,
    ): Long {
        assertEquals(0L, durationUs * 48_000 % 1_000_000)
        val expected = (durationUs * 48_000 / 1_000_000).toInt()
        val counter = MediaExtractor()
        val decoder = MediaExtractor()
        try {
            counter.setDataSource(context, uri, null)
            val track = (0 until counter.trackCount).single {
                counter.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            val format = counter.getTrackFormat(track)
            val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            counter.selectTrack(track)
            val firstPacket = counter.sampleTime
            var packets = 0
            while (counter.sampleTrackIndex >= 0) {
                assertTrue(++packets <= 472)
                if (!counter.advance()) break
            }
            decoder.setDataSource(context, uri, null)
            decoder.selectTrack(track)
            assertEquals(firstPacket, decoder.sampleTime)
            val covered = BitSet(expected)
            var consumed = 0L
            var firstDecoded = Long.MIN_VALUE
            var previous = Long.MIN_VALUE
            decodeSamples(decoder, format) { codec, slot, info ->
                if (info.size > 0) {
                    assertEquals(48_000, codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    assertEquals(channels, codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    assertNotNull(codec.getOutputBuffer(slot))
                    assertEquals(0, info.size % (channels * 2))
                    if (firstDecoded == Long.MIN_VALUE) firstDecoded = info.presentationTimeUs
                    assertTrue(info.presentationTimeUs > previous)
                    previous = info.presentationTimeUs
                    val presentation = clock.projectTimeUs(info.presentationTimeUs, domain)
                    val first = Math.floorDiv(presentation * 48_000 + 500_000, 1_000_000).toInt()
                    assertTrue(abs(presentation - first * 1_000_000L / 48_000) <= 2)
                    val count = info.size / (channels * 2)
                    val samples = inspectSample?.let {
                        requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN).apply {
                            position(info.offset); limit(info.offset + info.size)
                        }
                    }
                    repeat(count) { offset ->
                        val frame = first + offset
                        if (frame in 0 until expected) {
                            assertFalse("Decoder duplicated project sample $frame.", covered[frame])
                            covered.set(frame)
                        }
                        if (samples != null) repeat(channels) { channel ->
                            val value = samples.short
                            if (frame in 0 until expected) inspectSample.invoke(frame, channel, value)
                        }
                    }
                    consumed += count
                }
            }
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            android.util.Log.i("CortoAudioCoverage", "durationUs=$durationUs channels=$channels domain=$domain " +
                "expectedFrames=$expected coveredFrames=${covered.cardinality()} packets=$packets consumedFrames=$consumed " +
                "firstPacketPtsUs=$firstPacket firstDecodedPtsUs=$firstDecoded delayFrames=$delay paddingFrames=$padding " +
                "firstMissing=${covered.nextClearBit(0)} lastCovered=${covered.length() - 1}")
            clock.requireNativeConsumption(domain, delay, padding, packets, consumed, firstPacket, firstDecoded)
            assertEquals("Native decoded PCM coverage is incomplete; missing samples cannot be synthesized.",
                expected, covered.cardinality())
            return covered.cardinality().toLong()
        } finally {
            decoder.release()
            counter.release()
        }
    }

    private fun marker(timeUs: Long, pixel: (Int, Int) -> Int): ObservedSequenceFrame {
        var bits = 0
        for (bit in 0 until 10) if (pixel(178 + bit * 100, 312) > 120) bits = bits or (1 shl bit)
        return ObservedSequenceFrame(timeUs, bits ushr 8, bits and 255, pixel(640, 570) > 180)
    }

    private fun assertBaseline31(config: ByteBuffer) {
        val bytes = ByteArray(config.remaining()).also { config.duplicate().get(it) }
        val sps = bytes.indices.firstOrNull { index ->
            index + 3 < bytes.size && bytes[index].toInt() and 31 == 7 &&
                index > 0 && bytes[index - 1] == 1.toByte()
        } ?: error("No independently inspectable AVC SPS.")
        assertEquals("Output is not AVC Baseline.", 66, bytes[sps + 1].toInt() and 255)
        assertEquals("Output is not AVC Level 3.1.", 31, bytes[sps + 3].toInt() and 255)
    }

    private fun readPresentationClock(context: Context, uri: Uri): SequenceAacPresentationClock {
        val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use {
            SequenceAacPresentationClock.inspect(it.channel)
        }
    }

    internal fun decodeAudio(
        extractor: MediaExtractor, format: MediaFormat, channels: Int,
        presentationClock: SequenceAacPresentationClock? = null,
    ): List<Long> {
        val onsets = Array(3) { LongArray(channels) { -1 } }
        val crossings = Array(3) { IntArray(channels) }
        val samples = Array(3) { IntArray(channels) }
        val previous = Array(3) { IntArray(channels) }
        var decodedEndUs = Long.MIN_VALUE
        var decodedFrames = 0L
        var firstDecodedPtsUs = Long.MIN_VALUE
        val pcmLedger = mutableListOf<String>()
        var encodedPackets = 0
        var firstEncodedPtsUs = Long.MIN_VALUE
        if (presentationClock != null) {
            while (extractor.sampleTrackIndex >= 0) {
                if (encodedPackets == 0) firstEncodedPtsUs = extractor.sampleTime
                check(++encodedPackets <= 472) { "AAC access units exceed the bounded profile." }
                if (!extractor.advance()) break
            }
            extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }
        val count = decodeSamples(extractor, format) { codec, index, info ->
            val bytes = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
            bytes.position(info.offset)
            bytes.limit(info.offset + info.size)
            val frameCount = info.size / (channels * 2)
            if (decodedFrames == 0L) firstDecodedPtsUs = info.presentationTimeUs
            decodedFrames += frameCount
            if (pcmLedger.size < 128) pcmLedger += "${info.presentationTimeUs}:$frameCount"
            decodedEndUs = info.presentationTimeUs + frameCount * 1_000_000L / 48_000
            repeat(frameCount) { frame ->
                val time = info.presentationTimeUs + frame * 1_000_000L / 48_000
                repeat(channels) { channel ->
                    val value = bytes.short.toInt()
                    for (marker in 0..2) {
                        if (onsets[marker][channel] < 0 && time in
                            (markerTimesUs[marker] - 100_000)..(markerTimesUs[marker] + 100_000) && abs(value) >= 1_500
                        ) onsets[marker][channel] = time
                        val onset = onsets[marker][channel]
                        if (onset >= 0 && time >= onset + 20_000 && time < onset + 60_000) {
                            if (samples[marker][channel] > 0 && previous[marker][channel] < 0 && value >= 0) {
                                crossings[marker][channel]++
                            }
                            samples[marker][channel]++
                            previous[marker][channel] = value
                        }
                    }
                }
            }
        }
        val rawOffsetsUs = onsets.mapIndexed { marker, channelOnsets ->
            channelOnsets.map { it - markerTimesUs[marker] }
        }
        android.util.Log.i("CortoRenderQualification",
            "AAC_PCM_CLOCK channels=$channels format=$format decodedFrames=$decodedFrames " +
                "decodedEndUs=$decodedEndUs buffers=$count ptsAndFrameCounts=$pcmLedger " +
                "onsetsUs=${onsets.map { it.toList() }} " +
                "offsetsUs=${onsets.mapIndexed { marker, channelOnsets ->
                    channelOnsets.map { it - markerTimesUs[marker] }
                }}")
        if (presentationClock != null) {
            val domain = presentationClock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            presentationClock.requireNativeConsumption(
                domain, delay, padding, encodedPackets, decodedFrames, firstEncodedPtsUs, firstDecodedPtsUs,
            )
            val rawEndUs = decodedEndUs
            decodedEndUs = presentationClock.projectTimeUs(decodedEndUs, domain)
            for (channelOnsets in onsets) for (channel in channelOnsets.indices) {
                if (channelOnsets[channel] >= 0) {
                    channelOnsets[channel] = presentationClock.projectTimeUs(channelOnsets[channel], domain)
                }
            }
            android.util.Log.i("CortoRenderQualification",
                "AAC_EDITED_PCM_CLOCK domain=$domain parsedMediaTimeTicks=${presentationClock.mediaTimeTicks} " +
                    "decoderDelay=$delay decoderPadding=$padding packets=$encodedPackets " +
                    "decodedFrames=$decodedFrames rawFirstPtsUs=$firstDecodedPtsUs " +
                    "presentationFirstUs=${presentationClock.projectTimeUs(firstDecodedPtsUs, domain)} " +
                    "rawEndUs=$rawEndUs presentationEndUs=$decodedEndUs rawOffsetsUs=$rawOffsetsUs " +
                    "presentationOffsetsUs=${onsets.mapIndexed { marker, channelOnsets ->
                        channelOnsets.map { it - markerTimesUs[marker] }
                    }}")
        }
        assertTrue("AAC track did not decode through EOS.", count > 0)
        assertTrue("Decoded AAC end differs from the project clock by more than one packet: $decodedEndUs",
            abs(decodedEndUs - 1_700_000) <= 21_334)
        return buildList {
            for (marker in 0..2) for (channel in 0 until channels) {
                assertTrue("Missing decoded tone $marker, channel $channel.", onsets[marker][channel] >= 0)
                val offset = onsets[marker][channel] - markerTimesUs[marker]
                assertTrue("A/V displacement exceeds 50 ms: $offset us.", abs(offset) <= 50_000)
                assertTrue(samples[marker][channel] > 1_000)
                val hz = crossings[marker][channel] * 48_000.0 / samples[marker][channel]
                val expectedHz = if (channel == 0) listOf(550, 660, 550)[marker] else listOf(990, 1100, 990)[marker]
                assertTrue("Incorrect source/channel tone: expected $expectedHz Hz, observed $hz", abs(hz - expectedHz) <= 60)
                add(offset)
            }
        }
    }
}
