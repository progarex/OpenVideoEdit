package org.libreframe.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import android.system.Os
import java.io.FileDescriptor
import java.nio.ByteBuffer

internal interface SequenceMediaSourceProof {
    val sourceId: String
    val uri: String
    val durationUs: Long
    val byteCount: Long
    val sha256: String
    val formatFingerprint: String
}

internal data class SequenceMusicSourceSnapshot(
    override val sourceId: String,
    override val uri: String,
    override val durationUs: Long,
    override val byteCount: Long,
    override val sha256: String,
    override val formatFingerprint: String,
    val channels: Int,
    val sampleRate: Int,
) : SequenceMediaSourceProof {
    init {
        requireStableId(sourceId)
        require(uri.isNotBlank() && durationUs in 1..SequenceRenderLimits.DURATION_US &&
            byteCount in 1..SequenceRenderLimits.SOURCE_BYTES && channels in 1..2 && sampleRate == 48_000)
        requireRenderHash(sha256); requireRenderHash(formatFingerprint)
    }
}

internal object SequenceMusicSourceProbe {
    fun inspect(
        fd: FileDescriptor, source: ProjectSource, bytes: Long, sha256: String, isCancelled: () -> Boolean,
    ): SequenceMusicSourceSnapshot {
        val header = ByteArray(12)
        require(Os.pread(fd, header, 0, header.size, 0) == header.size &&
            String(header, 4, 4, Charsets.US_ASCII) == "ftyp") { "Music must be a progressive ISO M4A file, not WAV/MP3/ADTS." }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(fd)
            require(extractor.trackCount == 1) { "Music needs exactly one AAC-LC audio track and no video." }
            val format = extractor.getTrackFormat(0)
            validateQualifiedAacFormat(format, setOf(48_000))
            require(format.keys.none { it.startsWith("crypto") }) { "Encrypted music is not supported." }
            require(format.containsKey(MediaFormat.KEY_DURATION) &&
                format.getLong(MediaFormat.KEY_DURATION) == source.durationUs) { "Music duration changed." }
            for (key in listOf(MediaFormat.KEY_ENCODER_DELAY, MediaFormat.KEY_ENCODER_PADDING)) {
                require(!format.containsKey(key) || format.getInteger(key) == 0) {
                    "Music gapless delay/padding is outside the qualified zero-origin M4A input profile."
                }
            }
            val clock = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd)).use {
                SequenceAacPresentationClock.inspect(it.channel)
            }
            require(clock.mediaTimeTicks == 0L && clock.mediaRateInteger == 1 && clock.mediaRateFraction == 0 &&
                kotlin.math.abs(clock.presentationDurationUs - source.durationUs) <= 21_334) {
                "Music edit-list/priming clock is not the qualified zero-origin profile; no offset was guessed."
            }
            selectRenderTrackFromStart(extractor, 0)
            val buffer = ByteBuffer.allocateDirect(256 * 1024)
            var count = 0
            var previous = -1L
            while (extractor.sampleTrackIndex >= 0) {
                checkExportCancellation(isCancelled)
                require(extractor.sampleTrackIndex == 0 && count < 470)
                require(extractor.sampleFlags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0)
                val expected = count * 1_024_000_000L / 48_000
                require(kotlin.math.abs(extractor.sampleTime - expected) <= 2 && extractor.sampleTime > previous) {
                    "Music AAC packet clock is discontinuous or does not start at zero."
                }
                require(extractor.sampleSize in 1..buffer.capacity().toLong()) { "Music AAC packet exceeds the bounded input buffer." }
                buffer.clear()
                require(extractor.readSampleData(buffer, 0) == extractor.sampleSize.toInt())
                previous = extractor.sampleTime
                count++
                if (!extractor.advance()) break
            }
            require(count > 0 && previous < source.durationUs + 21_334 && previous + 21_334 >= source.durationUs) {
                "Music AAC does not cover its declared duration."
            }
            val csd = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
            val config = ByteArray(csd.remaining()).also(csd::get)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val fingerprint = titleFieldHash(listOf("music-aac-lc48-zero-v1", source.durationUs, channels,
                renderHash(config), count, clock.mediaTimeTicks, clock.explicitEdit, clock.presentationDurationUs))
            return SequenceMusicSourceSnapshot(source.id, source.uri, source.durationUs, bytes, sha256, fingerprint, channels, 48_000)
        } finally { extractor.release() }
    }
}
