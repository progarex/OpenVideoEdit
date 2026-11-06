package org.libreframe.app.studio.data

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import org.libreframe.app.studio.domain.port.Waveform
import java.io.IOException
import kotlin.math.min

internal sealed interface PeakDecodeResult {
    class Peaks(val waveform: Waveform) : PeakDecodeResult

    /** The source has no audio track. */
    data object NoAudio : PeakDecodeResult

    data class Failed(val reason: String) : PeakDecodeResult
}

/** Turns a source into peaks. Blocking; [checkCancelled] throws when the caller is no longer interested. */
internal fun interface PeakDecoder {
    fun decode(uri: String, durationUs: Long, checkCancelled: () -> Unit): PeakDecodeResult
}

/**
 * Decodes the first audio track with the platform codec (synchronous buffers) and reduces it to peaks on the fly, so no
 * PCM is ever kept. Mono, stereo and any PCM layout the codec reports are handled by [PeakReducer].
 */
internal class AudioPeakDecoder(context: Context) : PeakDecoder {
    private val appContext = context.applicationContext

    override fun decode(uri: String, durationUs: Long, checkCancelled: () -> Unit): PeakDecodeResult {
        val parsed = MediaUris.parse(uri) ?: return PeakDecodeResult.Failed("Only local files can be analysed.")
        val extractor = MediaExtractor()
        var afd: AssetFileDescriptor? = null
        var codec: MediaCodec? = null
        try {
            afd = MediaUris.open(appContext, parsed)
            extractor.setDataSource(afd.fileDescriptor, afd.startOffset, MediaUris.lengthOf(afd))
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: return PeakDecodeResult.NoAudio
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val totalUs = if (durationUs > 0L) durationUs else format.optionalLong(MediaFormat.KEY_DURATION) ?: 0L
            val reducer = PeakReducer(PeakReducer.peaksPerSecondFor(totalUs), totalUs)

            extractor.selectTrack(trackIndex)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val pcmBytes = pump(extractor, decoder, reducer, checkCancelled)
            if (pcmBytes == 0L) return PeakDecodeResult.Failed("The audio decoder produced no samples.")
            return PeakDecodeResult.Peaks(reducer.finish())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return PeakDecodeResult.Failed(e.message ?: "The audio could not be read.")
        } catch (e: RuntimeException) {
            return PeakDecodeResult.Failed(e.message ?: "The audio could not be decoded.")
        } finally {
            try {
                codec?.release()
            } catch (e: RuntimeException) {
                // The codec is unusable either way.
            }
            extractor.release()
            afd?.close()
        }
    }

    /** Runs the decoder to the end of the stream (or until the reducer is full); returns the PCM bytes consumed. */
    private fun pump(
        extractor: MediaExtractor,
        codec: MediaCodec,
        reducer: PeakReducer,
        checkCancelled: () -> Unit,
    ): Long {
        val info = MediaCodec.BufferInfo()
        val scratch = ByteArray(SCRATCH_BYTES)
        var inputDone = false
        var outputDone = false
        var formatPending = true
        var formatApplied = false
        var pcmBytes = 0L
        var lastProgressMs = SystemClock.elapsedRealtime()

        while (!outputDone && !reducer.isFull) {
            checkCancelled()
            var progressed = false

            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val input = codec.getInputBuffer(inputIndex) ?: throw IOException("The audio decoder gave no input buffer.")
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                        extractor.advance()
                    }
                    progressed = true
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
            when {
                outputIndex >= 0 -> {
                    progressed = true
                    val hasPcm = info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    if (hasPcm) {
                        if (formatPending) {
                            applyFormat(codec.outputFormat, reducer, info.presentationTimeUs, firstFormat = !formatApplied)
                            formatPending = false
                            formatApplied = true
                        }
                        val output = codec.getOutputBuffer(outputIndex)
                            ?: throw IOException("The audio decoder gave no output buffer.")
                        output.position(info.offset)
                        output.limit(info.offset + info.size)
                        var remaining = info.size
                        while (remaining > 0) {
                            val chunk = min(remaining, scratch.size)
                            output.get(scratch, 0, chunk)
                            reducer.push(scratch, 0, chunk)
                            remaining -= chunk
                        }
                        pcmBytes += info.size
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    progressed = true
                    formatPending = true
                }
            }

            val now = SystemClock.elapsedRealtime()
            if (progressed) {
                lastProgressMs = now
            } else if (now - lastProgressMs > STALL_TIMEOUT_MS) {
                throw IOException("The audio decoder stopped responding.")
            }
        }
        return pcmBytes
    }

    private fun applyFormat(format: MediaFormat, reducer: PeakReducer, firstPresentationUs: Long, firstFormat: Boolean) {
        val sampleRate = format.optionalInt(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.optionalInt(MediaFormat.KEY_CHANNEL_COUNT)
        if (sampleRate == null || sampleRate <= 0 || channels == null || channels !in 1..PeakReducer.MAX_CHANNELS) {
            throw IOException("The audio decoder reported an unusable format.")
        }
        val encodingCode = format.optionalInt(MediaFormat.KEY_PCM_ENCODING)
        val encoding = PcmEncoding.fromAndroid(encodingCode)
            ?: throw IOException("Unsupported PCM encoding $encodingCode.")
        if (firstFormat) {
            // The stream is placed at its real start so the peaks line up with source time.
            val origin = if (firstPresentationUs in 0L..MAX_START_OFFSET_US) firstPresentationUs else 0L
            reducer.setFormat(sampleRate, channels, encoding, origin)
        } else {
            // A later layout change continues from where the previous layout ended.
            reducer.setFormat(sampleRate, channels, encoding)
        }
    }

    private companion object {
        const val SCRATCH_BYTES = 32 * 1024
        const val DEQUEUE_TIMEOUT_US = 10_000L
        const val STALL_TIMEOUT_MS = 10_000L
        const val MAX_START_OFFSET_US = 5_000_000L
    }
}
