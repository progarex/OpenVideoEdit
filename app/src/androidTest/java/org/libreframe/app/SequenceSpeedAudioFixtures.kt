package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs

internal data class AlignedSpeedSource(val source: ProjectSource, val pcm: ShortArray, val facts: JSONObject)

/** Source authoring compensation is measured before retiming; rendered output never enters this fixture. */
internal object SequenceSpeedAudioFixtures {
    private data class DecodedSource(val pcm: ShortArray, val frames: Int, val markers: List<Int>, val facts: JSONObject)

    fun alignedSource(context: Context): AlignedSpeedSource {
        val root = File(context.cacheDir, "speed-source-author-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val video = File(root, "picture.mp4")
        val audio = File(root, "sound.m4a")
        val baseline = File(root, "baseline.mp4")
        val finalSource = File(root, "aligned.mp4")
        val ledger = JSONObject().put("fixture", "original-speed-aligned-stereo-v1")
            .put("policy", "Only source-encoder priming is measured. No rendered output, app retime or PCM preparation is consulted.")
            .put("videoMarkerUs", JSONArray(listOf(300_000, 1_300_000)))
            .put("requiredFinalSourceAvUs", 1000)
        val receipt = File(context.filesDir, "sequence-speed-aligned-source.json")
        try {
            SequenceRenderFixtures.encodeVideo(video, 1, 0, true)
            SequenceRenderFixtures.encodeAudio(audio, 1, 2)
            SequenceRenderFixtures.combine(video, audio, baseline, 0)
            val initial = decodeSource(baseline)
            ledger.put("baselineSourceSha256", hash(baseline)).put("baseline", initial.facts)
            val measuredLead = initial.markers.first() - 14_400
            require(measuredLead in 0..8192) { "Source-only AAC authoring lead exceeds the bounded fixture range: $measuredLead samples." }
            ledger.put("authoredLeadFrames", measuredLead)
                .put("authoredLeadUs", measuredLead * 1_000_000L / 48_000)
            receipt.writeText(ledger.toString())
            check(audio.delete())
            SequenceRenderFixtures.encodeAudio(audio, 1, 2, audioLeadFrames = measuredLead)
            SequenceRenderFixtures.combine(video, audio, finalSource, 0)
            val aligned = decodeSource(finalSource)
            val finalHash = hash(finalSource)
            ledger.put("finalSourceSha256", finalHash).put("final", aligned.facts)
                .put("video", inspectVideoMarkers(finalSource))
            receipt.writeText(ledger.toString())
            val expected = listOf(14_400, 14_400, 62_400, 62_400)
            val errors = aligned.markers.zip(expected).map { (actual, nominal) ->
                (actual - nominal) * 1_000_000L / 48_000
            }
            ledger.put("finalAvOffsetsUs", JSONArray(errors))
            receipt.writeText(ledger.toString())
            Log.i("CortoSpeedSource", "SOURCE_QUALIFICATION authoredLeadFrames=$measuredLead " +
                "baselineMarkerFrames=${initial.markers} finalMarkerFrames=${aligned.markers} " +
                "finalAvOffsetsUs=$errors finalSha256=$finalHash")
            errors.forEach { assertTrue("Aligned source exceeds 1 ms before any retime: $it us.", abs(it) <= 1000) }
            for (channel in 0..1) {
                val hz = if (channel == 0) 550.0 else 990.0
                val observed = (-4..4).map { hz + it * 5 }.maxBy { frequencyAmplitude(aligned.pcm, channel, it) }
                assertTrue("Aligned source carrier changed before retime: $observed/$hz Hz.", abs(observed - hz) <= 10)
            }
            val name = "render-speed-aligned-stereo.mp4"
            val uri = MediaFixtures.grant(name)
            val access = MediaAccess(context)
            val previous = access.hasReadGrant(uri)
            try {
                access.acquireRead(uri, MediaFixtures.flags)
                ParcelFileDescriptor.open(finalSource, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                        "publishCorpus", name, Bundle().apply { putParcelable("source", descriptor) })
                    check(result?.getBoolean("published") == true)
                }
                val metadata = access.probe(uri)
                assertEquals(4_000_000L, metadata.durationUs)
                assertEquals(finalHash, SequenceRenderFixtures.hash(context, uri))
                ledger.put("publishedSourceUri", uri.toString()).put("sourceQualifiedBeforeRetime", true)
                receipt.writeText(ledger.toString())
                return AlignedSpeedSource(ProjectSource(UUID.randomUUID().toString(), uri.toString(), name, metadata.durationUs),
                    aligned.pcm, ledger)
            } catch (error: Throwable) {
                if (!previous) access.releaseRead(uri)
                throw error
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    private fun inspectVideoMarkers(file: File): JSONObject {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val format = extractor.getTrackFormat(track)
            assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
            extractor.selectTrack(track)
            val starts = mutableListOf<Long>()
            var ordinal = 0
            var flashing = false
            decodeSamples(extractor, format) { codec, slot, info ->
                requireNotNull(codec.getOutputImage(slot)).use { image ->
                    val plane = image.planes[0]
                    val base = plane.buffer.position()
                    val crop = image.cropRect
                    fun luma(x: Int, y: Int): Int = plane.buffer.get(base +
                        (crop.top + y) * plane.rowStride + (crop.left + x) * plane.pixelStride).toInt() and 255
                    var bits = 0
                    for (bit in 0 until 10) if (luma(178 + bit * 100, 312) > 120) bits = bits or (1 shl bit)
                    assertEquals(1, bits ushr 8)
                    assertEquals(ordinal, bits and 255)
                    assertTrue(abs(info.presentationTimeUs - ordinal * 1_000_000L / 30) <= 1)
                    val flash = luma(640, 570) > 180
                    if (flash && !flashing) starts += info.presentationTimeUs
                    flashing = flash
                    ordinal++
                }
            }
            assertEquals(120, ordinal)
            assertEquals(listOf(300_000L, 1_300_000L), starts)
            return JSONObject().put("decodedFrames", ordinal).put("sourceIdentity", 1)
                .put("actualFlashOnsetsUs", JSONArray(starts))
                .put("actualFrameGrid", "native source ordinal * 1000000 / 30, <=1us")
        } finally { extractor.release() }
    }

    private fun decodeSource(file: File): DecodedSource {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            val format = extractor.getTrackFormat(track)
            assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            extractor.selectTrack(track)
            val firstPacket = extractor.sampleTime
            var packets = 0
            var negativePackets = 0
            val packetPts = JSONArray()
            val counter = MediaExtractor()
            try {
                counter.setDataSource(file.path); counter.selectTrack(track)
                assertEquals(firstPacket, counter.sampleTime)
                while (counter.sampleTrackIndex >= 0) {
                    if (counter.sampleTime < 0) negativePackets++
                    packetPts.put(counter.sampleTime)
                    check(++packets <= 472)
                    if (!counter.advance()) break
                }
            } finally { counter.release() }
            val storage = ShortArray((192_000 + 8192) * 2)
            var frames = 0
            var firstDecoded = Long.MIN_VALUE
            val buffers = JSONArray()
            decodeSamples(extractor, format) { codec, slot, info ->
                if (info.size > 0) {
                    assertEquals(0, info.size % 4)
                    if (firstDecoded == Long.MIN_VALUE) firstDecoded = info.presentationTimeUs
                    assertTrue("Source PCM must expose its real zero-origin clock.", abs(firstDecoded) <= 1)
                    assertTrue(abs(info.presentationTimeUs - frames * 1_000_000L / 48_000) <= 2)
                    val count = info.size / 4
                    check(frames + count <= storage.size / 2)
                    val bytes = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    bytes.position(info.offset); bytes.limit(info.offset + info.size)
                    repeat(count * 2) { storage[frames * 2 + it] = bytes.short }
                    buffers.put(JSONObject().put("ptsUs", info.presentationTimeUs).put("frames", count).put("decoder", codec.name))
                    frames += count
                }
            }
            assertTrue(frames >= 192_000)
            val pcm = storage.copyOf(frames * 2)
            val markers = mutableListOf<Int>()
            for (nominal in listOf(14_400, 62_400)) for (channel in 0..1) {
                val onset = ((nominal - 4800)..(nominal + 4800)).firstOrNull {
                    abs(pcm[it * 2 + channel].toInt()) >= 1500
                } ?: throw AssertionError("Independent source marker $nominal/$channel is missing.")
                markers += onset
            }
            val clock = SequenceAacPresentationClock.inspect(file)
            val facts = JSONObject().put("sampleRate", 48_000).put("channels", 2)
                .put("firstPacketPtsUs", firstPacket).put("negativePrerollPackets", negativePackets)
                .put("packets", packets).put("packetPtsUs", packetPts)
                .put("firstDecodedPtsUs", firstDecoded).put("decodedFrames", frames)
                .put("markerSampleFrames", JSONArray(markers)).put("nativeBuffers", buffers)
                .put("nativeDurationUs", format.getLong(MediaFormat.KEY_DURATION))
                .put("nativeEncoderDelayFrames", if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY))
                    format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0)
                .put("nativeEncoderPaddingFrames", if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING))
                    format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0)
                .put("container", JSONObject().put("movieTimescale", clock.movieTimescale)
                    .put("movieDurationTicks", clock.movieDurationTicks).put("audioTimescale", clock.audioTimescale)
                    .put("audioMediaDurationTicks", clock.mediaDurationTicks).put("trackDurationTicks", clock.trackHeaderTicks)
                    .put("editPresent", clock.explicitEdit).put("editMediaTimeTicks", clock.mediaTimeTicks)
                    .put("editPresentationTicks", clock.presentationTicks).put("rateInteger", clock.mediaRateInteger)
                    .put("rateFraction", clock.mediaRateFraction))
            return DecodedSource(pcm, frames, markers, facts)
        } finally { extractor.release() }
    }

    private fun frequencyAmplitude(pcm: ShortArray, channel: Int, hz: Double): Double {
        var sine = 0.0; var cosine = 0.0
        val count = 1920
        for (i in 0 until count) {
            val phase = 2 * StrictMath.PI * hz * i / 48_000
            val weight = .5 - .5 * StrictMath.cos(2 * StrictMath.PI * i / (count - 1))
            val sample = pcm[(15_360 + i) * 2 + channel] * weight
            sine += sample * StrictMath.sin(phase); cosine += sample * StrictMath.cos(phase)
        }
        return StrictMath.hypot(sine, cosine)
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
