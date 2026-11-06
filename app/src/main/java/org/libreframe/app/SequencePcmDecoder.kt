package org.libreframe.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.FileDescriptor
import java.nio.ByteOrder

internal interface SequencePcmDecoderObserver {
    fun extractorAcquired(extractor: MediaExtractor)
    fun extractorReleased(extractor: MediaExtractor)
    fun decoderAcquired(decoder: MediaCodec)
    fun decoderReleased(decoder: MediaCodec)
    fun decoderClosing(decoder: MediaCodec) {}
    fun extractorClosing(extractor: MediaExtractor) {}
}

internal object SequencePcmDecoder {
    fun decode(
        fd: FileDescriptor, durationUs: Long, channels: Int, isCancelled: () -> Boolean,
    ): DecodedSequencePcm = decode(fd, durationUs, channels, SequenceRenderSession.currentTrace(), isCancelled)

    fun decode(
        fd: FileDescriptor, durationUs: Long, channels: Int, trace: SequenceRenderTrace?,
        isCancelled: () -> Boolean,
        observer: SequencePcmDecoderObserver? = null,
    ): DecodedSequencePcm {
        require(durationUs in 1..SequenceRenderLimits.DURATION_US && channels in 1..2)
        val extractor = MediaExtractor()
        observer?.extractorAcquired(extractor)
        trace?.acquired("pcmExtractor")
        var codec: MediaCodec? = null
        var started = false
        var storageBytes = 0L
        var result: DecodedSequencePcm? = null
        try {
            extractor.setDataSource(fd)
            val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" }
            val format = extractor.getTrackFormat(track)
            validateQualifiedAacFormat(format, setOf(48_000))
            require(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels)
            selectRenderTrackFromStart(extractor, track)
            val decoder = MediaCodec.createDecoderByType("audio/mp4a-latm")
            codec = decoder
            observer?.decoderAcquired(decoder)
            trace?.acquired("pcmDecoder")
            decoder.configure(format, null, null, 0)
            decoder.start(); started = true
            val storage = ShortArray(SequenceAudioClock.SOURCE_PCM_FRAMES * channels)
            storageBytes = storage.size * 2L
            trace?.pcmAcquired(storageBytes)
            trace?.checkpoint(SequenceRenderPhase.PCM_DECODE)
            checkExportCancellation(isCancelled)
            var frames = 0
            var packets = 0
            var inputEnded = false
            var outputFormat: MediaFormat? = null
            var firstPts: Long? = null
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
            while (true) {
                checkExportCancellation(isCancelled)
                check(SystemClock.elapsedRealtime() < deadline) { "Bounded music/source PCM decode timed out." }
                if (!inputEnded) {
                    val slot = decoder.dequeueInputBuffer(10_000)
                    if (slot >= 0) {
                        if (extractor.sampleTrackIndex < 0) {
                            decoder.queueInputBuffer(slot, 0, 0, packets * 1_024_000_000L / 48_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            require(packets < 472 && extractor.sampleTrackIndex == track)
                            require(extractor.sampleFlags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0)
                            val bytes = requireNotNull(decoder.getInputBuffer(slot)).apply { clear() }
                            require(extractor.sampleSize in 1..bytes.remaining().toLong() && extractor.sampleSize <= 256 * 1024)
                            val size = extractor.readSampleData(bytes, 0)
                            require(size == extractor.sampleSize.toInt())
                            decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                            packets++
                            extractor.advance()
                        }
                    }
                }
                val slot = decoder.dequeueOutputBuffer(info, 10_000)
                if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val actual = decoder.outputFormat
                    require(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000 &&
                        actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels &&
                        (!actual.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                            actual.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_16BIT)) {
                        "PCM decoder changed rate, channels or encoding; resampling is not enabled."
                    }
                    outputFormat = actual
                } else if (slot >= 0) {
                    try {
                        require(info.size >= 0 && info.size % (channels * 2) == 0)
                        if (info.size > 0) {
                            require(outputFormat != null)
                            if (firstPts == null) {
                                firstPts = info.presentationTimeUs
                                require(kotlin.math.abs(info.presentationTimeUs) <= 1) {
                                    "PCM decoder did not expose the qualified zero-origin source clock; no priming offset was guessed."
                                }
                            }
                            require(kotlin.math.abs(info.presentationTimeUs - frames * 1_000_000L / 48_000) <= 2) {
                                "PCM decoder output PTS/count departed from the common sample clock."
                            }
                            val count = info.size / (channels * 2)
                            require(frames + count <= SequenceAudioClock.SOURCE_PCM_FRAMES) { "Decoded PCM exceeds the bounded source/tail budget." }
                            val bytes = requireNotNull(decoder.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            bytes.position(info.offset); bytes.limit(info.offset + info.size)
                            var remaining = count
                            while (remaining > 0) {
                                checkExportCancellation(isCancelled)
                                val block = minOf(remaining, SequenceAudioClock.BLOCK_FRAMES)
                                repeat(block * channels) { index -> storage[frames * channels + index] = bytes.short }
                                frames += block; remaining -= block
                                trace?.processedBlock(block)
                                trace?.checkpoint(SequenceRenderPhase.PCM_DECODE)
                                checkExportCancellation(isCancelled)
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } finally { decoder.releaseOutputBuffer(slot, false) }
                }
            }
            require(packets > 0 && firstPts != null &&
                frames >= SequenceAudioClock.frameAtOrAfter(durationUs)) {
                "PCM source ended before its declared timeline; missing samples were not replaced by silence."
            }
            val samples = storage.copyOf(frames * channels)
            trace?.pcmAcquired(samples.size * 2L)
            result = DecodedSequencePcm(channels, samples,
                "${decoder.name}:48000:$channels:pcm16:first=$firstPts:frames=$frames:packets=$packets", trace)
            return requireNotNull(result)
        } finally {
            var failure: Throwable? = null
            try {
                codec?.let { observer?.decoderClosing(it) }
                if (started) codec?.stop()
            } catch (error: Throwable) { failure = error }
            try {
                codec?.release()
                if (codec != null) trace?.released("pcmDecoder")
                codec?.let { observer?.decoderReleased(it) }
            } catch (error: Throwable) {
                SequenceRenderSession.poison()
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
            try {
                observer?.extractorClosing(extractor)
                extractor.release()
                observer?.extractorReleased(extractor)
                trace?.released("pcmExtractor")
            } catch (error: Throwable) {
                SequenceRenderSession.poison()
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
            trace?.pcmReleased(storageBytes)
            failure?.let {
                result?.close()
                throw it
            }
        }
    }
}
