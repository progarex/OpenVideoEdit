package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.math.abs

/**
 * Deliberately narrower than the proposed M1 envelope: progressive AVC Baseline,
 * constant cadence, no reordered pictures, one optional AAC-LC track. No decoder or encoder.
 */
internal class ExportPlanner(private val context: Context) {
    fun plan(project: EditProject, isCancelled: () -> Boolean = { false }): ExportPlan {
        project.requireSingleClipWorkflow()
        require(!project.requiresRenderedExport) { "Visual edits, titles or audio edits require rendered export; sample copy would omit accepted changes." }
        checkExportCancellation(isCancelled)
        return context.contentResolver.openFileDescriptor(Uri.parse(project.sourceUri), "r").use { descriptor ->
            requireNotNull(descriptor) { "The source could not be opened." }
            inspect(descriptor, project, isCancelled)
        }
    }

    internal fun inspect(
        descriptor: ParcelFileDescriptor,
        project: EditProject,
        isCancelled: () -> Boolean,
    ): ExportPlan {
        project.requireSingleClipWorkflow()
        require(!project.requiresRenderedExport) { "Visual edits, titles or audio edits require rendered export; sample copy would omit accepted changes." }
        checkExportCancellation(isCancelled)
        val header = ByteArray(12)
        require(Os.pread(descriptor.fileDescriptor, header, 0, header.size, 0) == header.size &&
            String(header, 4, 4, Charsets.US_ASCII) == "ftyp" &&
            String(header, 8, 4, Charsets.US_ASCII) in setOf("isom", "iso2", "mp41", "mp42", "avc1", "M4V ")
        ) { "Only ISO MP4 sources are supported; no conversion will be performed." }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(header)
        val extractor = MediaExtractor()
        var failure: Throwable? = null
        try {
            extractor.setDataSource(descriptor.fileDescriptor)
            require(extractor.trackCount in 1..2) { "Only one video and optional one AAC audio track are supported." }
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val videoIndex = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME) == "video/avc" }
            require(videoIndex >= 0 && formats.count { it.getString(MediaFormat.KEY_MIME) == "video/avc" } == 1) {
                "Exactly one H.264 video track is required."
            }
            formats.forEachIndexed { index, format ->
                validateFormat(format, index == videoIndex)
                fingerprintFormat(digest, index, format)
            }
            val sampleDigests = formats.map { MessageDigest.getInstance("SHA-256") }
            val formatFingerprints = formats.mapIndexed { index, format -> formatFingerprint(index, format) }
            val bounds = SyncSampleBounds(project.trimStartUs, project.trimEndUs)
            var videoEndUs = 0L
            var audioFirstUs: Long? = null
            var audioLastUs: Long? = null
            var audioPacketUs = 0L
            var audioStartCandidate: Long? = null
            var audioEndCandidate: Long? = null
            var buffer = ByteBuffer.allocateDirect(1024 * 1024)
            // Video first establishes the bounds without retaining a sample table.
            val order = listOf(videoIndex) + formats.indices.filter { it != videoIndex }
            var effective: Pair<Long, Long>? = null
            order.forEach { index ->
                checkExportCancellation(isCancelled)
                val format = formats[index]
                extractor.selectTrack(index)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var previousUs: Long? = null
                var cadenceUs: Long? = null
                var count = 0L
                val packetUs = if (index == videoIndex) 0L else
                    1_024_000_000L / format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    require(extractor.sampleTrackIndex == index) { "Unexpected extractor track ordering." }
                    val timeUs = extractor.sampleTime
                    val flags = extractor.sampleFlags
                    sampleCopyCodecFlags(flags)
                    val sampleSize = extractor.sampleSize
                    require(timeUs >= 0 && sampleSize in 1..MAX_SAMPLE_BYTES.toLong()) {
                        "Unsupported sample timestamp or sample larger than 32 MiB."
                    }
                    if (sampleSize > buffer.capacity()) {
                        buffer = ByteBuffer.allocateDirect(maxOf(sampleSize.toInt(), buffer.capacity() * 2).coerceAtMost(MAX_SAMPLE_BYTES))
                    }
                    previousUs?.let { previous ->
                        val delta = timeUs - previous
                        require(delta > 0) { "Reordered/duplicate timestamps (including B-frames) are not supported." }
                        if (index == videoIndex) {
                            require(delta >= 33_332) { "Video above 30 fps is not supported." }
                            if (cadenceUs == null) cadenceUs = delta
                            require(abs(delta - cadenceUs!!) <= 2) { "Variable-frame-rate video is not supported." }
                        } else {
                            require(abs(delta - packetUs) <= 2) { "Unsupported AAC packet timing or gaps." }
                        }
                    }
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    require(size == sampleSize.toInt()) { "The source changed or a complete sample could not be read." }
                    buffer.position(0)
                    buffer.limit(size)
                    if (index == videoIndex) {
                        val sync = flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        require(avcContainsIdr(buffer) == sync) { "Only IDR sync boundaries are supported." }
                        if (count == 0L) require(sync && timeUs == 0L) {
                            "Video must start at timestamp zero with an IDR picture."
                        }
                        if (sync) bounds.acceptSync(timeUs)
                    } else {
                        val range = requireNotNull(effective)
                        if (audioFirstUs == null) audioFirstUs = timeUs
                        audioLastUs = timeUs
                        audioPacketUs = packetUs
                        if (timeUs >= range.first && timeUs < range.second) {
                            if (audioStartCandidate == null) audioStartCandidate = timeUs
                            audioEndCandidate = timeUs + packetUs
                        }
                    }
                    fingerprintSample(sampleDigests[index], index, timeUs, flags, buffer, size)
                    previousUs = timeUs
                    count++
                    if (!extractor.advance()) break
                }
                require(count > 0) { "The source contains an empty track." }
                if (index == videoIndex) {
                    val declaredEnd = format.getLong(MediaFormat.KEY_DURATION)
                    val last = requireNotNull(previousUs)
                    val frameUs = cadenceUs ?: (declaredEnd - last)
                    require(frameUs >= 33_332 && frameUs <= 1_000_000 &&
                        abs(declaredEnd - last - frameUs) <= 2
                    ) { "Video EOS duration is not a validated constant-cadence frame boundary." }
                    videoEndUs = declaredEnd
                    require(project.sourceDurationUs == videoEndUs) { "Source duration changed; relink and review the trim." }
                    effective = bounds.finish(videoEndUs)
                }
                extractor.unselectTrack(index)
            }
            val range = requireNotNull(effective)
            if (audioFirstUs != null) {
                require(audioFirstUs!! <= audioPacketUs &&
                    abs(audioLastUs!! + audioPacketUs - videoEndUs) <= audioPacketUs + 2 &&
                    audioStartCandidate != null &&
                    audioStartCandidate!! - range.first <= audioPacketUs + 2 &&
                    audioEndCandidate!! >= range.second - audioPacketUs - 2
                ) {
                    "Audio does not cover the effective video range within one AAC packet " +
                        "(audio=$audioFirstUs..${audioLastUs!! + audioPacketUs}, " +
                        "video=0..$videoEndUs, selected=$audioStartCandidate..$audioEndCandidate, packet=$audioPacketUs us)."
                }
            }
            val trackFingerprints = sampleDigests.map { it.finish() }
            trackFingerprints.forEach(digest::text)
            return ExportPlan(
                project.trimStartUs, project.trimEndUs, range.first, range.second,
                digest.finish(),
                project.sourceUri,
                maxOf(range.second, audioEndCandidate ?: range.second) - range.first,
                trackFingerprints, formatFingerprints,
            )
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                extractor.release()
            } catch (error: Throwable) {
                if (failure != null) failure.addSuppressed(error) else throw error
            }
        }
    }

    /**
     * A single extractor supplies native interleaved order. Per-track digests detect
     * modifications during copy without buffering tracks or relying on modification dates.
     */
    internal fun copySamples(
        descriptor: ParcelFileDescriptor,
        plan: ExportPlan,
        isCancelled: () -> Boolean,
        onTrack: (Int, MediaFormat) -> Unit,
        onSample: (Int, Long, Int, ByteBuffer, Int) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var failure: Throwable? = null
        try {
            extractor.setDataSource(descriptor.fileDescriptor)
            require(extractor.trackCount == plan.trackFingerprints.size) { "Source tracks changed after validation." }
            val digests = (0 until extractor.trackCount).map { MessageDigest.getInstance("SHA-256") }
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                require(formatFingerprint(index, format) == plan.formatFingerprints[index]) {
                    "Source media configuration changed after validation."
                }
                onTrack(index, format)
                extractor.selectTrack(index)
            }
            // Do not seek with all tracks selected: audio can change the seek origin.
            var buffer = ByteBuffer.allocateDirect(1024 * 1024)
            val previousTimes = LongArray(extractor.trackCount) { -1 }
            while (extractor.sampleTrackIndex >= 0) {
                checkExportCancellation(isCancelled)
                val index = extractor.sampleTrackIndex
                val timeUs = extractor.sampleTime
                val flags = extractor.sampleFlags
                sampleCopyCodecFlags(flags)
                val sampleSize = extractor.sampleSize
                require(timeUs >= 0 && timeUs > previousTimes[index] && sampleSize in 1..MAX_SAMPLE_BYTES.toLong()) {
                    "Source sample timing/size changed after validation."
                }
                if (sampleSize > buffer.capacity()) {
                    buffer = ByteBuffer.allocateDirect(maxOf(sampleSize.toInt(), buffer.capacity() * 2).coerceAtMost(MAX_SAMPLE_BYTES))
                }
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                require(size == sampleSize.toInt()) { "A complete source sample could not be read." }
                buffer.position(0)
                buffer.limit(size)
                fingerprintSample(digests[index], index, timeUs, flags, buffer, size)
                onSample(index, timeUs, flags, buffer, size)
                previousTimes[index] = timeUs
                if (!extractor.advance()) break
            }
            require(digests.map { it.finish() } == plan.trackFingerprints) {
                "The source changed while samples were being copied; output is not valid."
            }
            checkExportCancellation(isCancelled)
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            try {
                extractor.release()
            } catch (error: Throwable) {
                if (failure != null) failure.addSuppressed(error) else throw error
            }
        }
    }

    private fun formatFingerprint(index: Int, format: MediaFormat): String =
        MessageDigest.getInstance("SHA-256").also { fingerprintFormat(it, index, format) }.finish()

    private fun fingerprintSample(digest: MessageDigest, index: Int, timeUs: Long, flags: Int, buffer: ByteBuffer, size: Int) {
        digest.text("$index:$timeUs:$flags:$size;")
        digest.update(buffer.duplicate())
    }

    private fun validateFormat(format: MediaFormat, video: Boolean) {
        require(format.keys.none { it.startsWith("crypto") || it.contains("hdr", ignoreCase = true) }) {
            "Encrypted or HDR tracks are not supported."
        }
        if (video) {
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            require(width > 0 && height > 0 && minOf(width, height) <= 1080 && maxOf(width, height) <= 1920) {
                "Video above 1080p is not supported."
            }
            if (format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                require(format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) in setOf(0, 3)) {
                    "Only SDR video is supported."
                }
            }
            if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                require(format.getInteger(MediaFormat.KEY_COLOR_STANDARD) in setOf(0, 1, 2, 4)) {
                    "BT.2020/HDR color is not supported."
                }
            }
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            require(rotation in setOf(0, 90, 180, 270)) { "Unsupported video rotation." }
            validateBaselineSps(requireNotNull(format.getByteBuffer("csd-0")))
        } else {
            validateQualifiedAacFormat(format)
        }
    }

    private fun fingerprintFormat(digest: MessageDigest, index: Int, format: MediaFormat) {
        digest.text("track:$index;")
        format.keys.sorted().forEach { key ->
            digest.text("$key:${format.getValueTypeForKey(key)}:")
            when (format.getValueTypeForKey(key)) {
                MediaFormat.TYPE_INTEGER -> digest.text(format.getInteger(key).toString())
                MediaFormat.TYPE_LONG -> digest.text(format.getLong(key).toString())
                MediaFormat.TYPE_FLOAT -> digest.text(format.getFloat(key).toString())
                MediaFormat.TYPE_STRING -> digest.text(format.getString(key).orEmpty())
                MediaFormat.TYPE_BYTE_BUFFER -> digest.update(requireNotNull(format.getByteBuffer(key)).duplicate())
                else -> error("Unsupported track metadata: $key")
            }
            digest.text(";")
        }
    }

    companion object {
        const val MAX_SAMPLE_BYTES = 32 * 1024 * 1024
    }
}

internal fun validateQualifiedAacFormat(
    format: MediaFormat,
    allowedRates: Set<Int> = setOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000),
) {
    require(format.keys.none { it.startsWith("crypto") || it.contains("hdr", ignoreCase = true) }) {
        "Encrypted or HDR tracks are not supported."
    }
    require(format.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm") {
        "Unsupported extra track; only AAC-LC audio is accepted."
    }
    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    require(channels in 1..2 && rate in allowedRates) {
        "Only mono/stereo AAC-LC at the qualified sample rates is supported."
    }
    val bits = Bits(requireNotNull(format.getByteBuffer("csd-0")).bytes())
    require(bits.read(5) == 2) { "Only AAC-LC is supported (not HE-AAC)." }
    val rateIndex = bits.read(4)
    val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    require(rateIndex in rates.indices && rates[rateIndex] == rate && bits.read(4) == channels &&
        bits.read(1) == 0 && bits.read(1) == 0 && bits.read(1) == 0
    ) { "Unsupported AAC configuration." }
    while (bits.remaining > 0) require(bits.read(1) == 0) { "AAC extensions are not supported." }
}

internal fun checkExportCancellation(isCancelled: () -> Boolean) {
    if (isCancelled()) throw CancellationException("Export cancelled.")
}

private fun MessageDigest.text(value: String) = update(value.toByteArray(Charsets.UTF_8))
private fun MessageDigest.finish(): String = digest().joinToString("") { "%02x".format(it) }
private fun ByteBuffer.bytes(): ByteArray = ByteArray(remaining()).also { duplicate().get(it) }

private class Bits(private val data: ByteArray) {
    private var position = 0
    val remaining: Int get() = data.size * 8 - position
    fun read(count: Int): Int {
        require(count in 0..31 && remaining >= count) { "Truncated codec configuration." }
        var value = 0
        repeat(count) {
            value = (value shl 1) or ((data[position / 8].toInt() ushr (7 - position % 8)) and 1)
            position++
        }
        return value
    }
    fun ue(): Int {
        var zeros = 0
        while (read(1) == 0) require(++zeros < 24) { "Unsupported codec configuration." }
        return (1 shl zeros) - 1 + read(zeros)
    }
}

private fun validateBaselineSps(buffer: ByteBuffer) {
    require(buffer.remaining() in 5..65_536) { "Unsupported AVC configuration size." }
    val bytes = buffer.bytes()
    val offset = when {
        bytes.size > 4 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() && bytes[2] == 0.toByte() && bytes[3] == 1.toByte() -> 4
        bytes.size > 3 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() && bytes[2] == 1.toByte() -> 3
        else -> error("Unsupported AVC codec configuration.")
    }
    require(bytes[offset].toInt() and 31 == 7) { "Missing AVC sequence parameter set." }
    require((offset + 1 until bytes.size - 2).none {
        bytes[it] == 0.toByte() && bytes[it + 1] == 0.toByte() && bytes[it + 2] == 1.toByte()
    }) { "Multiple AVC sequence parameter sets are not supported." }
    val rbsp = ArrayList<Byte>()
    var zeros = 0
    for (i in offset + 1 until bytes.size) {
        val byte = bytes[i]
        if (zeros >= 2 && byte == 3.toByte()) {
            zeros = 0
            continue
        }
        rbsp.add(byte)
        zeros = if (byte == 0.toByte()) zeros + 1 else 0
    }
    val bits = Bits(rbsp.toByteArray())
    require(bits.read(8) == 66) { "Only AVC Baseline is supported; Main/High and B-frame/open-GOP sources need a renderer." }
    bits.read(8)
    bits.read(8)
    bits.ue()
    bits.ue()
    when (bits.ue()) {
        0 -> bits.ue()
        1 -> {
            bits.read(1)
            bits.ue()
            bits.ue()
            val count = bits.ue()
            require(count <= 255) { "Unsupported AVC picture ordering." }
            repeat(count) { bits.ue() }
        }
        2 -> Unit
        else -> error("Unsupported AVC picture ordering.")
    }
    bits.ue()
    bits.read(1)
    bits.ue()
    bits.ue()
    require(bits.read(1) == 1) { "Interlaced AVC is not supported." }
    bits.read(1)
    if (bits.read(1) == 1) repeat(4) { bits.ue() }
    if (bits.read(1) == 1) {
        if (bits.read(1) == 1 && bits.read(8) == 255) {
            bits.read(16)
            bits.read(16)
        }
        if (bits.read(1) == 1) bits.read(1)
        if (bits.read(1) == 1) {
            bits.read(3)
            bits.read(1)
            if (bits.read(1) == 1) {
                require(bits.read(8) in setOf(1, 2, 4, 5, 6, 7) &&
                    bits.read(8) in setOf(1, 2, 4, 5, 6, 7, 13) &&
                    bits.read(8) in setOf(1, 2, 4, 5, 6, 7)
                ) { "Only SDR AVC color descriptions are supported." }
            }
        }
    }
}

/** Extractor implementations expose either Annex B or four-byte length-prefixed AVC. */
private fun avcContainsIdr(buffer: ByteBuffer): Boolean {
    var offset = 0
    var idr = false
    while (offset < buffer.limit()) {
        require(buffer.limit() - offset >= 4) { "Truncated AVC access unit." }
        val prefix = buffer.getInt(offset)
        val nalStart: Int
        val nalEnd: Int
        if (prefix == 1 || prefix ushr 8 == 1) {
            nalStart = offset + if (prefix == 1) 4 else 3
            var next = nalStart + 1
            while (next + 3 < buffer.limit() &&
                buffer.getInt(next) != 1 && buffer.getInt(next) ushr 8 != 1
            ) next++
            nalEnd = if (next + 3 < buffer.limit()) next else buffer.limit()
        } else {
            require(prefix > 0 && prefix <= buffer.limit() - offset - 4) { "Unsupported AVC NAL framing." }
            nalStart = offset + 4
            nalEnd = nalStart + prefix
        }
        require(nalStart < nalEnd) { "Empty AVC NAL unit." }
        val type = buffer.get(nalStart).toInt() and 31
        require(type !in setOf(2, 3, 4, 7, 8, 13, 14, 15, 19, 20, 21)) {
            "Unsupported AVC extension, partitioned picture, or in-band codec configuration change."
        }
        if (type == 5) idr = true
        offset = nalEnd
    }
    return idr
}
