package org.libreframe.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

/** Container media and presentation clocks are distinct; neither changes a native codec PTS. */
internal data class SequenceAacPresentationClock(
    val movieTimescale: Long,
    val movieDurationTicks: Long,
    val presentationTicks: Long,
    val trackHeaderTicks: Long,
    val audioTimescale: Long,
    val mediaDurationTicks: Long,
    val mediaTimeTicks: Long,
    val explicitEdit: Boolean,
    val editVersion: Int?,
    val mediaRateInteger: Int,
    val mediaRateFraction: Int,
) {
    enum class NativeDomain { RAW_MEDIA, PRESENTATION }

    val rawDurationUs: Long get() = mediaDurationTicks * 1_000_000 / audioTimescale
    val presentationDurationUs: Long get() = presentationTicks * 1_000_000 / movieTimescale

    fun requireExpectedDuration(expectedUs: Long) {
        require(expectedUs in 1..SequenceRenderLimits.DURATION_US)
        require(presentationTicks * 1_000_000 == expectedUs * movieTimescale &&
            trackHeaderTicks == presentationTicks && movieDurationTicks == presentationTicks) {
            "AAC movie/track/edit presentation duration differs from the approved clock."
        }
        require(mediaRateInteger == 1 && mediaRateFraction == 0 &&
            (mediaDurationTicks - mediaTimeTicks) * 1_000_000 == expectedUs * audioTimescale) {
            "AAC raw media duration is not exactly the approved presentation plus its parsed edit."
        }
    }

    fun nativeDomain(nativeDurationUs: Long): NativeDomain {
        val raw = rawDurationUs
        val presentation = presentationDurationUs
        if (raw == presentation) {
            require(mediaTimeTicks == 0L && nativeDurationUs == presentation) {
                "AAC native clock is ambiguous beyond an identical zero edit."
            }
            return NativeDomain.PRESENTATION
        }
        return when (nativeDurationUs) {
            raw -> NativeDomain.RAW_MEDIA
            presentation -> NativeDomain.PRESENTATION
            else -> throw IllegalArgumentException(
                "AAC native duration identifies neither verified container clock: " +
                    "native=$nativeDurationUs, raw=$raw, presentation=$presentation.",
            )
        }
    }

    fun projectTimeUs(nativePtsUs: Long, domain: NativeDomain): Long {
        require(nativePtsUs in -64_000..(SequenceRenderLimits.DURATION_US + 128_000))
        return if (domain == NativeDomain.PRESENTATION) nativePtsUs else Math.floorDiv(
            nativePtsUs * audioTimescale - mediaTimeTicks * 1_000_000, audioTimescale,
        )
    }

    /**
     * Prove what the native decoder consumed before interpreting its presentation clock.
     * This does not remove any PCM. AAC-LC access units in the qualified profile have 1024 frames.
     */
    fun requireNativeConsumption(
        domain: NativeDomain,
        encoderDelayFrames: Int,
        encoderPaddingFrames: Int,
        encodedPackets: Int,
        decodedFrames: Long,
        firstEncodedPtsUs: Long,
        firstDecodedPtsUs: Long,
    ) {
        require(encoderDelayFrames in 0..3072 && encoderPaddingFrames in 0..3072 && encodedPackets in 1..472)
        require(decodedFrames == encodedPackets * 1024L - encoderDelayFrames - encoderPaddingFrames) {
            "AAC decoder PCM count does not prove the declared priming/padding consumption: " +
                "packets=$encodedPackets, frames=$decodedFrames, " +
                "delay=$encoderDelayFrames, padding=$encoderPaddingFrames."
        }
        if (domain == NativeDomain.RAW_MEDIA) {
            require(encoderDelayFrames.toLong() == mediaTimeTicks && encoderPaddingFrames == 0) {
                "AAC raw-clock decoder has not consumed exactly the parsed priming edit."
            }
        }
        val expectedFirst = firstEncodedPtsUs + encoderDelayFrames * 1_000_000L / audioTimescale
        require(abs(firstDecodedPtsUs - expectedFirst) <= 1) {
            "AAC decoder first PTS does not match its independently counted PCM consumption."
        }
    }

    companion object {
        fun inspect(file: File): SequenceAacPresentationClock =
            RandomAccessFile(file, "r").use { inspect(it.channel) }

        /** Positional reads leave the caller's channel position and ownership unchanged. */
        fun inspect(channel: FileChannel): SequenceAacPresentationClock {
            val length = channel.size()
            require(length in 8..SequenceRenderLimits.OUTPUT_BYTES)
            var boxesRead = 0
            fun read(position: Long, bytes: Int): ByteBuffer {
                require(position >= 0 && position <= length - bytes && bytes in 1..8)
                val buffer = ByteBuffer.allocate(bytes)
                while (buffer.hasRemaining()) {
                    val count = channel.read(buffer, position + buffer.position())
                    require(count > 0) { "AAC MP4 metadata could not be read completely." }
                }
                return buffer.apply { flip() }
            }
            fun children(start: Long, end: Long): List<Box> {
                val result = mutableListOf<Box>()
                var offset = start
                while (offset < end) {
                    require(++boxesRead <= 256 && end - offset >= 8) { "AAC MP4 metadata exceeds its bounded profile." }
                    var size = read(offset, 4).int.toLong() and 0xffff_ffffL
                    val type = String(ByteArray(4).also { read(offset + 4, 4).get(it) }, Charsets.US_ASCII)
                    val header = if (size == 1L) {
                        require(end - offset >= 16)
                        size = read(offset + 8, 8).long
                        16L
                    } else 8L
                    if (size == 0L) size = end - offset
                    require(size >= header && size <= end - offset) { "Invalid AAC MP4 box extent." }
                    result += Box(type, offset + header, offset + size)
                    offset += size
                }
                return result
            }
            fun version(box: Box): Int {
                require(box.end - box.payload >= 4)
                return (read(box.payload, 1).get().toInt() and 255).also { require(it in 0..1) }
            }
            fun uint32(box: Box, offset: Long): Long {
                require(offset >= 0 && box.payload + offset + 4 <= box.end)
                return read(box.payload + offset, 4).int.toLong() and 0xffff_ffffL
            }
            fun int64(box: Box, offset: Long): Long {
                require(offset >= 0 && box.payload + offset + 8 <= box.end)
                return read(box.payload + offset, 8).long
            }
            val moov = children(0, length).single { it.type == "moov" }
            val movie = children(moov.payload, moov.end)
            val mvhd = movie.single { it.type == "mvhd" }
            val movieTimescale = uint32(mvhd, if (version(mvhd) == 1) 20 else 12)
            val movieDuration = if (version(mvhd) == 1) int64(mvhd, 24) else uint32(mvhd, 16)
            require(movieTimescale in 1..1_000_000 && movieDuration in 1..10 * movieTimescale)
            val tracks = movie.filter { it.type == "trak" }
            require(tracks.size in 1..2)
            val audio = tracks.map { track ->
                val trackChildren = children(track.payload, track.end)
                val mdia = trackChildren.single { it.type == "mdia" }
                val mediaChildren = children(mdia.payload, mdia.end)
                val hdlr = mediaChildren.single { it.type == "hdlr" }
                require(hdlr.end - hdlr.payload >= 12)
                Triple(String(ByteArray(4).also { read(hdlr.payload + 8, 4).get(it) }, Charsets.US_ASCII),
                    trackChildren, mediaChildren)
            }.single { it.first == "soun" }
            val tkhd = audio.second.single { it.type == "tkhd" }
            val trackDuration = if (version(tkhd) == 1) int64(tkhd, 28) else uint32(tkhd, 20)
            val mdhd = audio.third.single { it.type == "mdhd" }
            val audioTimescale = uint32(mdhd, if (version(mdhd) == 1) 20 else 12)
            val mediaDuration = if (version(mdhd) == 1) int64(mdhd, 24) else uint32(mdhd, 16)
            require(audioTimescale == 48_000L && mediaDuration in 1..(10 * audioTimescale + 3072))
            val editBoxes = audio.second.filter { it.type == "edts" }
            require(editBoxes.size <= 1)
            var editVersion: Int? = null
            var presentation = trackDuration
            var mediaTime = 0L
            var rate = 0x0001_0000L
            if (editBoxes.isNotEmpty()) {
                val edts = editBoxes.single()
                val elst = children(edts.payload, edts.end).single { it.type == "elst" }
                require(uint32(elst, 4) == 1L) { "AAC supports only one explicit unit-rate priming edit." }
                editVersion = version(elst)
                presentation = if (editVersion == 1) int64(elst, 8) else uint32(elst, 8)
                mediaTime = if (editVersion == 1) int64(elst, 16) else {
                    uint32(elst, 12).also { require(it < 0x8000_0000L) }
                }
                rate = uint32(elst, if (editVersion == 1) 24 else 16)
            }
            require(presentation in 1..10 * movieTimescale && trackDuration == presentation &&
                mediaTime in 0..3072 && mediaDuration >= mediaTime && rate == 0x0001_0000L) {
                "AAC edit duration/media time/rate departed from the bounded presentation profile."
            }
            return SequenceAacPresentationClock(movieTimescale, movieDuration, presentation, trackDuration,
                audioTimescale, mediaDuration, mediaTime, editBoxes.isNotEmpty(), editVersion,
                (rate ushr 16).toInt(), (rate and 0xffff).toInt())
        }

        private data class Box(val type: String, val payload: Long, val end: Long)
    }
}
