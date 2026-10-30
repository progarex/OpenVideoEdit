package org.libreframe.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock

internal fun decodeSamples(
    extractor: MediaExtractor,
    format: MediaFormat,
    timeoutMs: Long = 30_000,
    inspect: (MediaCodec, Int, MediaCodec.BufferInfo) -> Unit = { _, _, _ -> },
): Int {
    val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
    var started = false
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        started = true
        var inputEnded = false
        var frames = 0
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            check(SystemClock.elapsedRealtime() < deadline) { "Decoder did not reach EOS." }
            if (!inputEnded) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(requireNotNull(codec.getInputBuffer(index)), 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val output = codec.dequeueOutputBuffer(info, 10_000)
            if (output >= 0) {
                val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                try {
                    if (info.size > 0) {
                        frames++
                        inspect(codec, output, info)
                    }
                } finally {
                    codec.releaseOutputBuffer(output, false)
                }
                if (ended) return frames
            }
        }
    } finally {
        if (started) codec.stop()
        codec.release()
    }
}
