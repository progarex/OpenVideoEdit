package org.libreframe.app

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.transformer.Codec
import androidx.media3.transformer.DefaultCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File
import java.util.UUID
import kotlin.math.abs

/**
 * Native, unmuxed AAC evidence. No packet, priming sample, or timestamp is removed/relabelled.
 * Delay is inferred from two isolated impulses, never from a codec name or a framing constant.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(markerClass = [UnstableApi::class])
class SequenceAacClockTest {
    @Test
    fun nativeMonoImpulseClockIncludesInputOutputAndEosLedger() = qualify(1)

    @Test
    fun nativeStereoImpulseClockIncludesInputOutputAndEosLedger() = qualify(2)

    @Test
    fun ownedMonoStageHasCanonicalEditedDurationAndUnchangedPcmOracle() = inspectOwnedStage(1)

    @Test
    fun ownedStereoStageHasCanonicalEditedDurationAndUnchangedPcmOracle() = inspectOwnedStage(2)

    @Test
    fun unknownCodecAndUnmeasuredLayoutsCannotInventDrainage() {
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAacCodec.presentationPrimingFrames("unmeasured.aac.encoder", RATE, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAacCodec.presentationPrimingFrames("c2.android.aac.encoder", 44_100, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAacCodec.presentationPrimingFrames("c2.android.aac.encoder", RATE, 6)
        }
    }

    @Test
    fun presentationMappingUsesTheActualEditAndRejectsUnprovenNativeConsumption() {
        val clock = SequenceAacPresentationClock(10_000, 17_000, 17_000, 17_000,
            48_000, 82_080, 480, true, 1, 1, 0)
        clock.requireExpectedDuration(1_700_000)
        val raw = clock.nativeDomain(1_710_000)
        assertEquals(0L, clock.projectTimeUs(10_000, raw))
        assertEquals(10_000L, clock.projectTimeUs(10_000, clock.nativeDomain(1_700_000)))
        assertThrows(IllegalArgumentException::class.java) { clock.nativeDomain(1_709_999) }
        assertThrows(IllegalArgumentException::class.java) {
            clock.requireNativeConsumption(raw, 480, 0, 80, 81_920, 0, 10_000)
        }
        clock.requireNativeConsumption(raw, 480, 0, 80, 81_440, 0, 10_000)
        val zero = clock.copy(mediaDurationTicks = 81_600, mediaTimeTicks = 0, explicitEdit = false, editVersion = null)
        zero.requireExpectedDuration(1_700_000)
        assertEquals(10_000L, zero.projectTimeUs(10_000, zero.nativeDomain(1_700_000)))
    }

    private fun inspectOwnedStage(channels: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val sources = mutableListOf<ProjectSource>()
        val root = File(context.cacheDir, "aac-stage-proof-${UUID.randomUUID()}").apply { check(mkdirs()) }
        var workspace: RenderWorkspace? = null
        var originalHashes: List<String>? = null
        try {
            sources += SequenceRenderFixtures.source(context, 1, channels = channels)
            sources += SequenceRenderFixtures.source(context, 2, channels = channels)
            val project = SequenceRenderFixtures.sequence(sources[0], sources[1])
            val before = sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            originalHashes = before
            val approval = RenderApproval(SequenceRenderPlanner(context).plan(project, 0), confirmed = true)
            val owned = RenderWorkspace(UUID.randomUUID().toString(), sources.map { it.id })
            workspace = owned
            val destination = File(root, "output.mp4").apply { check(createNewFile()) }
            var executionReturned = false
            try {
                Media3SequenceRenderer(context)
                    .execute(approval, Uri.fromFile(destination), owned, { false })
                executionReturned = true
            } catch (error: IllegalArgumentException) {
                // Inspect the owned stage after this exact production rejection, not a different
                // export implementation or a disabled output verifier.
                if (!error.message.orEmpty().startsWith(
                        "Encoded AAC duration differs from the end-exclusive project clock")) throw error
                Log.i(TAG, "AAC_STAGE_PRODUCTION_REJECTION channels=$channels message=${error.message}")
            }
            val stage = RenderWorkspaceFiles(context, owned).stage
            assertTrue("The diagnostic may inspect only its surviving owned stage.", stage.isFile)
            val container = SequenceAacPresentationClock.inspect(stage)
            container.requireExpectedDuration(approval.plan.schedule.durationUs)
            Log.i(TAG, "AAC_STAGE_BOX_CLOCK api=${Build.VERSION.SDK_INT} channels=$channels " +
                "executionReturned=$executionReturned approvedUs=${approval.plan.schedule.durationUs} " +
                "movieTimescale=${container.movieTimescale} presentationTicks=${container.presentationTicks} " +
                "tkhdTicks=${container.trackHeaderTicks} audioTimescale=${container.audioTimescale} " +
                "mdhdTicks=${container.mediaDurationTicks} editMediaTimeTicks=${container.mediaTimeTicks}")
            assertEquals(approval.plan.schedule.durationUs * container.movieTimescale,
                container.presentationTicks * 1_000_000)
            assertEquals(container.presentationTicks, container.trackHeaderTicks)
            assertEquals("Measured priming must be explicit in the container edit, not discarded access units.",
                6144L - 4096, container.mediaTimeTicks)
            assertEquals(48_000L, container.audioTimescale)
            assertEquals("Raw media must contain exactly presentation plus declared priming.",
                approval.plan.schedule.durationUs * container.audioTimescale,
                (container.mediaDurationTicks - container.mediaTimeTicks) * 1_000_000)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(stage.path)
                val audio = (0 until extractor.trackCount).single {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MIME
                }
                val format = extractor.getTrackFormat(audio)
                assertEquals(channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                val rawDurationUs = container.mediaDurationTicks * 1_000_000 / container.audioTimescale
                val presentationUs = container.presentationTicks * 1_000_000 / container.movieTimescale
                val extractedDurationUs = format.getLong(MediaFormat.KEY_DURATION)
                Log.i(TAG, "AAC_STAGE_CONTAINER " + JSONObject()
                    .put("api", Build.VERSION.SDK_INT).put("channels", channels)
                    .put("executionReturned", executionReturned).put("format", format.toString())
                    .put("movieTimescale", container.movieTimescale)
                    .put("presentationTicks", container.presentationTicks)
                    .put("trackHeaderTicks", container.trackHeaderTicks)
                    .put("audioTimescale", container.audioTimescale)
                    .put("mediaDurationTicks", container.mediaDurationTicks)
                    .put("mediaTimeTicks", container.mediaTimeTicks)
                    .put("rawDurationUs", rawDurationUs).put("presentationUs", presentationUs)
                    .put("stageSha256", SequenceRenderFixtures.hash(context, Uri.fromFile(stage))))
                assertTrue("Platform duration must identify one of the independently verified container clocks.",
                    extractedDurationUs == rawDurationUs || extractedDurationUs == presentationUs)
                extractor.selectTrack(audio)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                // The existing 50 ms, channel/frequency, and decoded-end assertions remain exact.
                val offsets = SequenceRenderOracle.decodeAudio(extractor, format, channels, container)
                assertEquals(3 * channels, offsets.size)
            } finally {
                extractor.release()
            }
            assertEquals(before, sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
        } finally {
            try {
                try {
                    originalHashes?.let { hashes ->
                        assertEquals(hashes, sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
                    }
                } finally {
                    workspace?.let { Media3SequenceRenderer(context).cleanup(it) }
                }
            } finally {
                for (uri in sources.map { Uri.parse(it.uri) }.distinct()) {
                    if (uri !in previousGrants) MediaAccess(context).releaseRead(uri)
                }
                check(root.deleteRecursively())
            }
        }
    }

    private fun qualify(channels: Int) {
        val runs = mutableListOf<Run>()
        // Exact AAC frames and a genuinely partial final frame, with different queue boundaries.
        for (frames in listOf(12_288, 12_345)) {
            for (chunkFrames in listOf(257, 1024, 4096)) {
                val raw = encode(channels, frames, chunkFrames)
                val rawDecoded = decode(raw)
                val rawPeaks = measure(raw, rawDecoded)
                val interior = rawPeaks.filter { it.inputFrame != frames - 1L }
                assertTrue("An interior diagnostic impulse was not decoded.", interior.all { abs(it.amplitude) > 1000 })
                val delays = interior.map { it.outputFrame - it.inputFrame }.distinct()
                assertEquals("Interior impulses/channels disagree about native delay.", 1, delays.size)
                val measuredDelay = delays.single()
                assertTrue("Native sample delay is outside the bounded probe.", measuredDelay in 0..3072)
                assertEquals("The production priming receipt disagrees with native decoded samples.",
                    measuredDelay.toInt(), SequenceAacCodec.presentationPrimingFrames(raw.encoder, RATE, channels))
                // Empty encoder EOS is not a guarantee that all delayed PCM is flushed. Test that
                // independently, then supply explicitly labelled zeros using the measured delay.
                val flushed = encode(channels, frames, chunkFrames, measuredDelay.toInt())
                val flushedDecoded = decode(flushed)
                val flushedPeaks = measure(flushed, flushedDecoded)
                val wrapped = encodeViaQualifiedCodec(raw.encoder, channels, frames, chunkFrames, measuredDelay.toInt())
                val wrappedDecoded = decode(wrapped)
                val wrappedPeaks = measure(wrapped, wrappedDecoded)
                for ((run, decoded, peaks) in listOf(
                    Triple(raw, rawDecoded, rawPeaks), Triple(flushed, flushedDecoded, flushedPeaks),
                    Triple(wrapped, wrappedDecoded, wrappedPeaks),
                )) {
                    report(channels, frames, chunkFrames, measuredDelay, run, decoded, peaks)
                    if (run.transport == "SequenceAacCodec") {
                        val errors = packetClockErrors(run)
                        assertTrue("Measured EOS drainage changed a nonterminal native AAC packet clock: $errors",
                            errors.dropLast(1).all { abs(it) <= 1 })
                        assertTrue("Terminal AAC timestamp exceeds one native packet: $errors",
                            abs(errors.last()) <= 21_334)
                    }
                    assertEquals("Encoder must acknowledge exactly one input EOS.", 1,
                        run.input.count { it.eos })
                    assertEquals("Encoder must produce exactly one output EOS.", 1,
                        run.packets.count { it.buffer.eos })
                    assertEquals("Decoder must produce exactly one output EOS.", 1,
                        decoded.buffers.count { it.eos })
                    assertEquals(frames + run.framingFrames + run.flushFrames, run.input.sumOf { it.frames }.toInt())
                    assertTrue("Native decoder lost PCM before EOS.", decoded.frameCount >= frames)
                    if (run.flushFrames != 0) {
                        assertTrue("Measured-delay zero drainage did not retain the final source sample.",
                            peaks.all { abs(it.amplitude) > 1000 })
                        assertEquals("Drainage changed the measured impulse delay.",
                            listOf(measuredDelay), peaks.map { it.outputFrame - it.inputFrame }.distinct())
                    }
                }
                runs += raw.copy(measuredDelayFrames = measuredDelay)
            }
        }
        assertEquals("Queue chunking or final framing changed the measured native delay.",
            1, runs.map { it.measuredDelayFrames }.distinct().size)
    }

    private fun report(
        channels: Int, frames: Int, chunkFrames: Int, measuredDelay: Long,
        run: Run, decoded: Decoded, peaks: List<Peak>,
    ) {
        val runId = "api${Build.VERSION.SDK_INT}-c$channels-f$frames-q$chunkFrames-z${run.flushFrames}-${run.transport}-a${run.framingFrames}"
        val record = JSONObject()
            .put("runId", runId)
            .put("api", Build.VERSION.SDK_INT)
            .put("channels", channels)
            .put("inputFrames", frames)
            .put("flushZeroFrames", run.flushFrames)
            .put("framingZeroFrames", run.framingFrames)
            .put("chunkFrames", chunkFrames)
            .put("encoder", run.encoder)
            .put("transport", run.transport)
            .put("reportedPrimingFrames", run.reportedPrimingFrames)
            .put("encoderFormat", run.format.toString())
            .put("encoderDelay", integer(run.format, MediaFormat.KEY_ENCODER_DELAY))
            .put("encoderPadding", integer(run.format, MediaFormat.KEY_ENCODER_PADDING))
            .put("decoder", decoded.decoder)
            .put("decoderFormat", decoded.format.toString())
            .put("decodedFrames", decoded.frameCount)
            .put("nativePacketClockErrorsUs", JSONArray(packetClockErrors(run)))
            .put("measuredInteriorDelayFrames", measuredDelay)
            .put("sourceTailRetained", peaks.filter { it.inputFrame == frames - 1L }
                .all { abs(it.amplitude) > 1000 && it.outputFrame - it.inputFrame == measuredDelay })
        Log.i(TAG, "NATIVE_AAC_RUN $record")
        logLedger(runId, "input", run.input)
        if (run.callerInput.isNotEmpty()) logLedger(runId, "caller-real", run.callerInput)
        logLedger(runId, "encoded", run.packets.map { it.buffer })
        logLedger(runId, "decoded", decoded.buffers)
        for (peak in peaks) {
            val neighborhood = decoded.blocks.flatMap { block ->
                (0 until block.buffer.frames.toInt()).mapNotNull { frame ->
                    val absolute = block.buffer.frameStart + frame
                    if (absolute in (peak.outputFrame - 8)..(peak.outputFrame + 8)) {
                        block.pcm[frame * run.channels + peak.channel].toInt()
                    } else null
                }
            }
            Log.i(TAG, "NATIVE_AAC_PEAK " +
                JSONObject().put("channel", peak.channel).put("inputFrame", peak.inputFrame)
                    .put("runId", runId)
                    .put("outputFrame", peak.outputFrame).put("outputTimeUs", peak.timeUs)
                    .put("frameDelay", peak.outputFrame - peak.inputFrame)
                    .put("timeDelayUs", peak.timeUs - timeUs(peak.inputFrame))
                    .put("amplitude", peak.amplitude)
                    .put("rawNeighborhood", JSONArray(neighborhood)))
        }
    }

    private data class Buffer(
        val ptsUs: Long,
        val bytes: Int,
        val flags: Int,
        val frames: Long = 0,
        val frameStart: Long = 0,
    ) {
        val eos get() = flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
    }

    private data class Packet(val buffer: Buffer, val bytes: ByteArray)
    private data class Run(
        val channels: Int,
        val frames: Int,
        val flushFrames: Int,
        val encoder: String,
        val format: MediaFormat,
        val input: List<Buffer>,
        val packets: List<Packet>,
        val measuredDelayFrames: Long? = null,
        val transport: String = "MediaCodec",
        val reportedPrimingFrames: Int? = null,
        val framingFrames: Int = 0,
        val callerInput: List<Buffer> = emptyList(),
    )

    private data class PcmBlock(val buffer: Buffer, val pcm: ShortArray)
    private data class Decoded(
        val decoder: String,
        val format: MediaFormat,
        val blocks: List<PcmBlock>,
        val buffers: List<Buffer>,
        val frameCount: Long,
    )

    private data class Peak(
        val channel: Int,
        val inputFrame: Long,
        val outputFrame: Long,
        val timeUs: Long,
        val amplitude: Int,
    )

    private fun encode(channels: Int, frames: Int, chunkFrames: Int, flushFrames: Int = 0): Run {
        val codec = MediaCodec.createEncoderByType(MIME)
        var started = false
        try {
            codec.configure(MediaFormat.createAudioFormat(MIME, RATE, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, SequenceRenderLimits.AUDIO_BITRATE)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            started = true
            val input = mutableListOf<Buffer>()
            val packets = mutableListOf<Packet>()
            var outputFormat: MediaFormat? = null
            var frame = 0
            val suppliedFrames = frames + flushFrames
            var inputEnded = false
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Native AAC encoder did not reach EOS." }
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val bytes = requireNotNull(codec.getInputBuffer(index)).apply {
                            clear()
                            order(ByteOrder.LITTLE_ENDIAN)
                        }
                        val count = minOf(chunkFrames, suppliedFrames - frame, bytes.remaining() / (channels * 2))
                        check(count > 0 || frame == suppliedFrames)
                        if (frame == suppliedFrames) {
                            val flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            codec.queueInputBuffer(index, 0, 0, timeUs(frame.toLong()), flags)
                            input += Buffer(timeUs(frame.toLong()), 0, flags, frameStart = frame.toLong())
                            inputEnded = true
                        } else {
                            repeat(count) { offset ->
                                repeat(channels) { channel ->
                                    bytes.putShort(signal(frame + offset, channel, frames))
                                }
                            }
                            val size = count * channels * 2
                            codec.queueInputBuffer(index, 0, size, timeUs(frame.toLong()), 0)
                            input += Buffer(timeUs(frame.toLong()), size, 0, count.toLong(), frame.toLong())
                            frame += count
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    check(outputFormat == null)
                    outputFormat = codec.outputFormat
                } else if (index >= 0) {
                    try {
                        val bytes = ByteArray(info.size)
                        if (info.size > 0) requireNotNull(codec.getOutputBuffer(index)).duplicate().apply {
                            position(info.offset)
                            limit(info.offset + info.size)
                            get(bytes)
                        }
                        packets += Packet(Buffer(info.presentationTimeUs, info.size, info.flags), bytes)
                        check(packets.size <= MAX_PACKETS && packets.sumOf { it.bytes.size } <= MAX_ENCODED_BYTES)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            return Run(channels, frames, flushFrames, codec.name, requireNotNull(outputFormat), input, packets)
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                }
            }
        } finally {
            try {
                if (started) codec.stop()
            } finally {
                codec.release()
            }
        }
    }

    private fun encodeViaQualifiedCodec(
        name: String, channels: Int, frames: Int, chunkFrames: Int, measuredDrainFrames: Int,
    ): Run {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val requested = MediaFormat.createAudioFormat(MIME, RATE, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, SequenceRenderLimits.AUDIO_BITRATE)
        }
        val configuration = Format.Builder().setSampleMimeType(MIME).setSampleRate(RATE)
            .setChannelCount(channels).setAverageBitrate(SequenceRenderLimits.AUDIO_BITRATE).build()
        val delegate = DefaultCodec(context, configuration, requested, name, false, null)
        val submitted = mutableListOf<Buffer>()
        val callerSubmitted = mutableListOf<Buffer>()
        val expectedFramingFrames = (1024 - frames % 1024) % 1024
        val totalNativeFrames = frames + expectedFramingFrames + measuredDrainFrames
        val capturedPcm = ShortArray(totalNativeFrames * channels)
        var submittedFrames = 0
        val capture = object : Codec by delegate {
            override fun queueInputBuffer(inputBuffer: DecoderInputBuffer) {
                val data = requireNotNull(inputBuffer.data).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                val bytes = data.remaining()
                val count = bytes / (channels * 2)
                check(bytes % (channels * 2) == 0 && submittedFrames + count <= totalNativeFrames)
                repeat(count * channels) { sample ->
                    capturedPcm[submittedFrames * channels + sample] = data.short
                }
                submitted += Buffer(inputBuffer.timeUs, bytes,
                    if (inputBuffer.isEndOfStream) C.BUFFER_FLAG_END_OF_STREAM else 0,
                    count.toLong(), submittedFrames.toLong())
                submittedFrames += count
                delegate.queueInputBuffer(inputBuffer)
            }
        }
        val codec = SequenceAacCodec.wrap(capture)
        try {
            val input = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DISABLED)
            val packets = mutableListOf<Packet>()
            var outputFormat: Format? = null
            var frame = 0
            var inputEnded = false
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) {
                    "Public Codec drainage did not reach EOS: realFrames=${codec.realInputFrames}, " +
                        "framingZeroFrames=${codec.framingZeroFrames}, zeroFrames=${codec.zeroDrainFrames}, " +
                        "nativeFrames=${codec.nativeInputFrames}, requestedEosUs=${codec.requestedEosTimeUs}, " +
                        "nativeEosUs=${codec.nativeEosTimeUs}, outputPackets=${packets.size}."
                }
                if (!inputEnded && codec.maybeDequeueInputBuffer(input)) {
                    val data = requireNotNull(input.data).apply { order(ByteOrder.LITTLE_ENDIAN) }
                    val count = minOf(chunkFrames, frames - frame, data.remaining() / (channels * 2))
                    input.timeUs = timeUs(frame.toLong())
                    val firstCallerFrame = frame
                    if (frame == frames) {
                        input.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
                        data.limit(0)
                        inputEnded = true
                    } else {
                        check(count > 0)
                        repeat(count) { offset ->
                            repeat(channels) { channel -> data.putShort(signal(frame + offset, channel, frames)) }
                        }
                        data.flip()
                        input.setFlags(0)
                        frame += count
                    }
                    callerSubmitted += Buffer(input.timeUs, data.remaining(),
                        if (input.isEndOfStream) C.BUFFER_FLAG_END_OF_STREAM else 0,
                        (data.remaining() / (channels * 2)).toLong(), firstCallerFrame.toLong())
                    codec.queueInputBuffer(input)
                }
                val data = codec.getOutputBuffer()
                if (data != null) {
                    // DefaultCodec.getOutputFormat can dequeue and hold an access unit without
                    // mapping its ByteBuffer. Query format only while getOutputBuffer has already
                    // mapped a pending unit; otherwise the next dequeue cannot make progress.
                    codec.getOutputFormat()?.let { outputFormat = it }
                    val info = requireNotNull(codec.getOutputBufferInfo())
                    val bytes = ByteArray(data.remaining()).also { data.duplicate().get(it) }
                    packets += Packet(Buffer(info.presentationTimeUs, bytes.size, info.flags), bytes)
                    check(packets.size <= MAX_PACKETS && packets.sumOf { it.bytes.size } <= MAX_ENCODED_BYTES)
                    codec.releaseOutputBuffer(false)
                }
                if (codec.isEnded()) {
                    val format = requireNotNull(outputFormat)
                    assertEquals(measuredDrainFrames, format.encoderDelay)
                    assertEquals(frames.toLong(), codec.realInputFrames)
                    assertEquals(measuredDrainFrames, codec.zeroDrainFrames)
                    assertEquals(expectedFramingFrames, codec.framingZeroFrames)
                    assertEquals(totalNativeFrames.toLong(), codec.nativeInputFrames)
                    assertEquals(timeUs(frames.toLong()), requireNotNull(codec.requestedEosTimeUs))
                    assertEquals(timeUs(totalNativeFrames.toLong()), requireNotNull(codec.nativeEosTimeUs))
                    assertEquals(totalNativeFrames, submittedFrames)
                    assertEquals(frames.toLong(), callerSubmitted.sumOf { it.frames })
                    assertEquals(1, callerSubmitted.count { it.eos })
                    assertTrue("Native real/drain PCM must be queued as full sample-clock AAC blocks.",
                        submitted.filter { !it.eos }.all {
                            it.frames == 1024L && it.frameStart % 1024 == 0L && it.ptsUs == timeUs(it.frameStart)
                        })
                    val zeroBlocks = submitted.filter { it.frameStart >= frames && !it.eos }
                    assertEquals(measuredDrainFrames.toLong(), zeroBlocks.sumOf { it.frames })
                    assertTrue("After-end drainage crossed an AAC input-frame boundary: $zeroBlocks",
                        zeroBlocks.all { it.frames in 1..(1024 - it.frameStart % 1024) })
                    for (sampleFrame in 0 until submittedFrames) for (channel in 0 until channels) {
                        val expected = if (sampleFrame < frames) signal(sampleFrame, channel, frames) else 0.toShort()
                        assertEquals("Real PCM changed or drainage is not zero at $sampleFrame/$channel.",
                            expected.toInt(), capturedPcm[sampleFrame * channels + channel].toInt())
                    }
                    val endUs = requireNotNull(codec.nativeEosTimeUs)
                    // Codec exposes terminal state rather than the native EOS flag on its last
                    // access unit. A separate empty decoder EOS does not alter any access-unit PTS.
                    packets += Packet(Buffer(endUs, 0, C.BUFFER_FLAG_END_OF_STREAM), ByteArray(0))
                    val elementaryFormat = MediaFormat.createAudioFormat(MIME, RATE, channels).apply {
                        setByteBuffer("csd-0", ByteBuffer.wrap(format.initializationData.single()))
                    }
                    Log.i(TAG, "NATIVE_AAC_CODEC_EOS codec=$name realFrames=${codec.realInputFrames} " +
                        "framingZeroFrames=${codec.framingZeroFrames} zeroFrames=${codec.zeroDrainFrames} " +
                        "requestedEosUs=${codec.requestedEosTimeUs} " +
                        "nativeEosUs=$endUs bitExactQueuedPcm=true")
                    return Run(channels, frames, measuredDrainFrames, name, elementaryFormat,
                        submitted, packets, transport = "SequenceAacCodec", reportedPrimingFrames = format.encoderDelay,
                        framingFrames = expectedFramingFrames, callerInput = callerSubmitted)
                }
            }
        } finally {
            codec.release()
        }
    }

    private fun signal(frame: Int, channel: Int, frames: Int): Short = when (frame) {
        0 -> if (channel == 0) 18_000 else -14_000
        4096 -> if (channel == 0) 24_000 else -20_000
        8192 -> if (channel == 0) -20_000 else 24_000
        frames - 1 -> if (channel == 0) 16_000 else -12_000
        else -> 0
    }.toShort()

    private fun decode(run: Run): Decoded {
        val codec = MediaCodec.createDecoderByType(MIME)
        var started = false
        try {
            // The native output format is passed unchanged, including any reported gapless keys.
            codec.configure(run.format, null, null, 0)
            codec.start()
            started = true
            var packet = 0
            var inputEnded = false
            var outputFormat: MediaFormat? = null
            val blocks = mutableListOf<PcmBlock>()
            val buffers = mutableListOf<Buffer>()
            var frameCount = 0L
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Native AAC decoder did not reach EOS." }
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        while (packet < run.packets.size &&
                            run.packets[packet].buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        ) {
                            // Codec config is already present as csd-0; not a compressed access unit.
                            packet++
                        }
                        check(packet < run.packets.size) { "Encoder supplied no terminal packet." }
                        val current = run.packets[packet++]
                        val bytes = requireNotNull(codec.getInputBuffer(index)).apply { clear() }
                        check(bytes.remaining() >= current.bytes.size)
                        bytes.put(current.bytes)
                        codec.queueInputBuffer(index, 0, current.bytes.size, current.buffer.ptsUs,
                            current.buffer.flags)
                        inputEnded = current.buffer.eos
                    }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat = codec.outputFormat
                    assertEquals(RATE, outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    assertEquals(run.channels, outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    assertTrue(!outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                        outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_16BIT)
                } else if (index >= 0) {
                    try {
                        check(info.size % (run.channels * 2) == 0)
                        val frames = info.size / (run.channels * 2)
                        val buffer = Buffer(info.presentationTimeUs, info.size, info.flags, frames.toLong(), frameCount)
                        buffers += buffer
                        if (info.size > 0) {
                            val bytes = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            bytes.position(info.offset)
                            bytes.limit(info.offset + info.size)
                            blocks += PcmBlock(buffer, ShortArray(info.size / 2) { bytes.short })
                            frameCount += frames
                            check(frameCount <= MAX_DECODED_FRAMES)
                        }
                        if (buffer.eos) return Decoded(codec.name, requireNotNull(outputFormat), blocks, buffers, frameCount)
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                }
            }
        } finally {
            try {
                if (started) codec.stop()
            } finally {
                codec.release()
            }
        }
    }

    private fun measure(run: Run, decoded: Decoded): List<Peak> = buildList {
        for (inputFrame in listOf(0L, 4096L, 8192L, run.frames - 1L)) {
            for (channel in 0 until run.channels) {
                var peak: Peak? = null
                // Wide, disjoint diagnostic windows: bounds find the peak, not an A/V tolerance.
                for (block in decoded.blocks) {
                    repeat(block.buffer.frames.toInt()) { frame ->
                        val absolute = block.buffer.frameStart + frame
                        if (absolute in (inputFrame - 1024) until (inputFrame + 3072)) {
                            val value = block.pcm[frame * run.channels + channel].toInt()
                            if (peak == null || abs(value) > abs(requireNotNull(peak).amplitude)) {
                                peak = Peak(channel, inputFrame, absolute,
                                    block.buffer.ptsUs + timeUs(frame.toLong()), value)
                            }
                        }
                    }
                }
                add(requireNotNull(peak))
            }
        }
    }

    private fun ledger(buffers: List<Buffer>): JSONArray = JSONArray(buffers.map {
        JSONObject().put("ptsUs", it.ptsUs).put("bytes", it.bytes).put("flags", it.flags)
            .put("frames", it.frames).put("frameStart", it.frameStart)
    })

    private fun packetClockErrors(run: Run): List<Long> {
        val packets = run.packets.filter {
            it.buffer.bytes > 0 && it.buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
        }
        check(packets.isNotEmpty())
        val first = packets.first().buffer.ptsUs
        return packets.mapIndexed { index, packet ->
            packet.buffer.ptsUs - first - index * 1_024_000_000L / RATE
        }
    }

    private fun logLedger(runId: String, kind: String, buffers: List<Buffer>) {
        // Android log entries are bounded; separate ordered chunks preserve the complete ledger.
        buffers.chunked(16).forEachIndexed { chunk, entries ->
            Log.i(TAG, "NATIVE_AAC_BUFFER " + JSONObject().put("runId", runId).put("kind", kind)
                .put("chunk", chunk).put("entries", ledger(entries)))
        }
    }

    private fun integer(format: MediaFormat, key: String): Any =
        if (format.containsKey(key)) format.getInteger(key) else JSONObject.NULL

    private fun timeUs(frame: Long): Long = frame * 1_000_000L / RATE

    companion object {
        private const val MIME = "audio/mp4a-latm"
        private const val RATE = 48_000
        private const val TIMEOUT_MS = 30_000L
        private const val MAX_PACKETS = 64
        private const val MAX_ENCODED_BYTES = 128 * 1024
        private const val MAX_DECODED_FRAMES = 32_768L
        private const val TAG = "CortoRenderQualification"
    }
}
