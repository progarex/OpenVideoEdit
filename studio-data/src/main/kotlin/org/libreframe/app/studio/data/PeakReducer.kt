package org.libreframe.app.studio.data

import org.libreframe.app.studio.domain.port.Waveform
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** PCM sample layouts the reducer reads; [androidCode] matches MediaFormat.KEY_PCM_ENCODING (AudioFormat.ENCODING_PCM_*). */
internal enum class PcmEncoding(val androidCode: Int, val bytesPerSample: Int) {
    PCM_8(3, 1),
    PCM_16(2, 2),
    PCM_24(21, 3),
    PCM_32(22, 4),
    FLOAT(4, 4),
    ;

    companion object {
        /** A missing key means 16-bit PCM per the MediaCodec contract; null marks layouts that cannot be read. */
        fun fromAndroid(code: Int?): PcmEncoding? =
            if (code == null) PCM_16 else entries.firstOrNull { it.androidCode == code }
    }
}

/**
 * Streams little-endian interleaved PCM into absolute peak amplitudes (0..1 of full scale, not normalised per file).
 * Each peak covers 1/[peaksPerSecond] s of SOURCE time and holds the loudest sample of any channel inside it. Bucket
 * boundaries use exact integer arithmetic, so any sample rate maps without drift. Buffers may split frames anywhere.
 * With a known [durationUs] the output has ceil(duration x rate) entries and later audio is dropped; with 0 it grows
 * up to [maxPeaks].
 */
internal class PeakReducer(
    val peaksPerSecond: Int,
    durationUs: Long = 0L,
    private val maxPeaks: Int = MAX_PEAKS,
) {
    private val fixedSize = durationUs > 0L
    private var peaks: FloatArray
    private var highest = -1

    private var sampleRate = 0
    private var channels = 0
    private var encoding = PcmEncoding.PCM_16
    private var frameBytes = 0
    private var segmentOriginUs = 0L
    private var segmentFrames = 0L
    private val carry = ByteArray(MAX_CHANNELS * 4)
    private var carryLength = 0

    /** True once every further sample would fall beyond the last peak, so decoding can stop. */
    var isFull: Boolean = false
        private set

    init {
        require(peaksPerSecond > 0) { "peaksPerSecond must be positive" }
        peaks = if (fixedSize) {
            FloatArray(((durationUs * peaksPerSecond + 999_999L) / 1_000_000L).coerceIn(1L, maxPeaks.toLong()).toInt())
        } else {
            FloatArray(min(INITIAL_CAPACITY, maxPeaks))
        }
    }

    /** Source time of the next frame, in microseconds. */
    val positionUs: Long
        get() = if (sampleRate == 0) segmentOriginUs else segmentOriginUs + segmentFrames * 1_000_000L / sampleRate

    /**
     * Declares the layout of the following buffers. The first call places the stream at [originUs]; later layout
     * changes (for example an implicit-SBR rate switch) continue from the current position unless told otherwise.
     */
    fun setFormat(sampleRate: Int, channelCount: Int, encoding: PcmEncoding, originUs: Long = positionUs) {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channelCount in 1..MAX_CHANNELS) { "unsupported channel count $channelCount" }
        if (this.sampleRate == sampleRate && channels == channelCount && this.encoding == encoding) return
        this.sampleRate = sampleRate
        this.channels = channelCount
        this.encoding = encoding
        frameBytes = channelCount * encoding.bytesPerSample
        segmentOriginUs = originUs.coerceAtLeast(0L)
        segmentFrames = 0L
        carryLength = 0
    }

    /** Consumes PCM bytes in the declared layout; ignored until [setFormat] has been called. */
    fun push(data: ByteArray, offset: Int, length: Int) {
        if (sampleRate == 0 || length <= 0 || isFull) return
        require(offset >= 0 && offset + length <= data.size) { "range outside the buffer" }
        var position = offset
        var remaining = length
        if (carryLength > 0) {
            val take = min(frameBytes - carryLength, remaining)
            System.arraycopy(data, position, carry, carryLength, take)
            carryLength += take
            position += take
            remaining -= take
            if (carryLength < frameBytes) return
            consume(carry, 0, 1)
            carryLength = 0
        }
        val wholeFrames = remaining / frameBytes
        if (wholeFrames > 0) {
            consume(data, position, wholeFrames)
            position += wholeFrames * frameBytes
            remaining -= wholeFrames * frameBytes
        }
        if (remaining > 0 && !isFull) {
            System.arraycopy(data, position, carry, 0, remaining)
            carryLength = remaining
        }
    }

    fun finish(): Waveform {
        val size = if (fixedSize) peaks.size else highest + 1
        return Waveform(peaksPerSecond, peaks.copyOf(size))
    }

    private fun consume(buffer: ByteArray, offset: Int, frames: Int) {
        var cursor = offset
        var left = frames.toLong()
        while (left > 0L) {
            val bucket = bucketOf(segmentFrames)
            val limit = if (fixedSize) peaks.size else maxPeaks
            if (bucket >= limit) {
                isFull = true
                return
            }
            val run = min(left, max(firstFrameOf(bucket + 1) - segmentFrames, 1L))
            store(bucket.toInt(), peakOf(buffer, cursor, (run * channels).toInt()))
            segmentFrames += run
            cursor += (run * frameBytes).toInt()
            left -= run
        }
    }

    private fun bucketOf(frame: Long): Long =
        (segmentOriginUs * sampleRate + frame * 1_000_000L) * peaksPerSecond / (1_000_000L * sampleRate)

    /** Smallest frame index of the current segment whose bucket is at least [bucket]. */
    private fun firstFrameOf(bucket: Long): Long {
        val numerator = bucket * 1_000_000L * sampleRate - segmentOriginUs * sampleRate * peaksPerSecond
        val denominator = 1_000_000L * peaksPerSecond
        return Math.floorDiv(numerator + denominator - 1L, denominator)
    }

    private fun store(bucket: Int, peak: Float) {
        if (bucket >= peaks.size) peaks = peaks.copyOf(min(maxPeaks, max(bucket + 1, peaks.size * 2)))
        if (peak > peaks[bucket]) peaks[bucket] = peak
        if (bucket > highest) highest = bucket
    }

    private fun peakOf(buffer: ByteArray, offset: Int, samples: Int): Float {
        var p = offset
        return when (encoding) {
            PcmEncoding.PCM_8 -> {
                var m = 0
                repeat(samples) {
                    val v = abs((buffer[p].toInt() and 0xFF) - 128)
                    if (v > m) m = v
                    p += 1
                }
                min(m / 128f, 1f)
            }
            PcmEncoding.PCM_16 -> {
                var m = 0
                repeat(samples) {
                    val v = abs((buffer[p + 1].toInt() shl 8) or (buffer[p].toInt() and 0xFF))
                    if (v > m) m = v
                    p += 2
                }
                min(m / 32768f, 1f)
            }
            PcmEncoding.PCM_24 -> {
                var m = 0
                repeat(samples) {
                    val v = abs(
                        (buffer[p + 2].toInt() shl 16) or ((buffer[p + 1].toInt() and 0xFF) shl 8) or
                            (buffer[p].toInt() and 0xFF),
                    )
                    if (v > m) m = v
                    p += 3
                }
                min(m / 8388608f, 1f)
            }
            PcmEncoding.PCM_32 -> {
                var m = 0L
                repeat(samples) {
                    val v = abs(readInt32(buffer, p).toLong())
                    if (v > m) m = v
                    p += 4
                }
                min(m / 2147483648.0, 1.0).toFloat()
            }
            PcmEncoding.FLOAT -> {
                var m = 0f
                repeat(samples) {
                    val v = abs(Float.fromBits(readInt32(buffer, p)))
                    if (v > m) m = v
                    p += 4
                }
                min(m, 1f)
            }
        }
    }

    private fun readInt32(buffer: ByteArray, p: Int): Int =
        (buffer[p + 3].toInt() shl 24) or ((buffer[p + 2].toInt() and 0xFF) shl 16) or
            ((buffer[p + 1].toInt() and 0xFF) shl 8) or (buffer[p].toInt() and 0xFF)

    companion object {
        const val DEFAULT_PEAKS_PER_SECOND = 50
        const val MAX_PEAKS = 360_000
        const val MAX_CHANNELS = 32
        private const val INITIAL_CAPACITY = 4_096

        /** Resolution for a source of [durationUs]: the default, lowered (never below 1) so the whole waveform fits [MAX_PEAKS]. */
        fun peaksPerSecondFor(durationUs: Long): Int {
            if (durationUs <= 0L) return DEFAULT_PEAKS_PER_SECOND
            return (MAX_PEAKS * 1_000_000L / durationUs).coerceIn(1L, DEFAULT_PEAKS_PER_SECOND.toLong()).toInt()
        }
    }
}
