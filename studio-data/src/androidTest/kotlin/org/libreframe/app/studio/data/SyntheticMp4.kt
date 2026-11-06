package org.libreframe.app.studio.data

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A small deterministic MP4 built with the platform encoders: 320x240 H.264 at 30 fps for two seconds, quarter-turned by an
 * orientation hint, plus mono AAC holding one second of silence followed by one second of a half-scale 440 Hz tone.
 *
 * Coded luma rises from the left edge to the right edge and with the frame number, so a decoded thumbnail reveals both its
 * time and whether it was turned upright.
 */
internal object SyntheticMp4 {
    const val WIDTH = 320
    const val HEIGHT = 240
    const val FRAME_RATE = 30
    const val DURATION_US = 2_000_000L
    const val ROTATION = 90
    const val SAMPLE_RATE = 44_100
    const val TONE_HZ = 440
    const val TONE_PEAK = 0.5
    const val SILENCE_US = 1_000_000L

    private const val AAC_BLOCK = 1_024
    private const val ENCODER_TIMEOUT_MS = 60_000L

    private class Sample(val ptsUs: Long, val flags: Int, val data: ByteArray)

    private class Encoded(val format: MediaFormat, val samples: List<Sample>)

    /** Coded luma at column [x] of frame [frame], kept inside the legal 16..235 video range. */
    fun lumaAt(x: Int, frame: Int): Int = (30 + x * 100 / (WIDTH - 1) + frame * 2).coerceAtMost(235)

    fun write(file: File) {
        val video = encodeVideo()
        val audio = encodeAudio()
        check(video.samples.count { it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 } >= 2) {
            "The video fixture needs a sync frame after the first one."
        }
        file.delete()
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            muxer.setOrientationHint(ROTATION)
            val videoTrack = muxer.addTrack(video.format)
            val audioTrack = muxer.addTrack(audio.format)
            muxer.start()
            started = true
            val info = MediaCodec.BufferInfo()
            val ordered = (video.samples.map { videoTrack to it } + audio.samples.map { audioTrack to it })
                .sortedBy { it.second.ptsUs }
            for ((track, sample) in ordered) {
                info.set(0, sample.data.size, sample.ptsUs, sample.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info)
            }
        } finally {
            if (started) muxer.stop()
            muxer.release()
        }
    }

    private fun encodeVideo(): Encoded {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val samples = ArrayList<Sample>()
        var format: MediaFormat? = null
        try {
            val request = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec.configure(request, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val frameCount = (DURATION_US * FRAME_RATE / 1_000_000L).toInt()
            val info = MediaCodec.BufferInfo()
            var frame = 0
            var inputEnded = false
            val deadline = SystemClock.elapsedRealtime() + ENCODER_TIMEOUT_MS
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "The video fixture encoder timed out." }
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000L)
                    if (index >= 0) {
                        if (frame == frameCount) {
                            codec.queueInputBuffer(index, 0, 0, DURATION_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            if (frame != 0 && frame % FRAME_RATE == 0) {
                                codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                            }
                            fillFrame(requireNotNull(codec.getInputImage(index)), frame)
                            codec.queueInputBuffer(index, 0, WIDTH * HEIGHT * 3 / 2, frame * 1_000_000L / FRAME_RATE, 0)
                            frame++
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000L)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.outputFormat
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        samples += Sample(info.presentationTimeUs, info.flags, bytesOf(requireNotNull(codec.getOutputBuffer(output)), info))
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (ended) break
                }
            }
        } finally {
            codec.release()
        }
        return Encoded(requireNotNull(format) { "The video encoder never reported its format." }, samples)
    }

    /** Writes through the plane strides, so any flexible YUV 4:2:0 layout the encoder picks is filled correctly. */
    private fun fillFrame(image: Image, frame: Int) {
        val planes = image.planes
        for (index in 0 until 3) {
            val plane = planes[index]
            val buffer = plane.buffer
            val width = if (index == 0) WIDTH else WIDTH / 2
            val height = if (index == 0) HEIGHT else HEIGHT / 2
            for (y in 0 until height) {
                val rowStart = y * plane.rowStride
                for (x in 0 until width) {
                    val value = if (index == 0) lumaAt(x, frame) else 128
                    buffer.put(rowStart + x * plane.pixelStride, value.toByte())
                }
            }
        }
    }

    private fun encodeAudio(): Encoded {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val samples = ArrayList<Sample>()
        var format: MediaFormat? = null
        try {
            val request = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            }
            codec.configure(request, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            // Whole AAC blocks keep the encoder's final packet on the sample clock.
            val total = ((DURATION_US * SAMPLE_RATE / 1_000_000L + AAC_BLOCK - 1) / AAC_BLOCK * AAC_BLOCK).toInt()
            val pcm = ByteBuffer.allocate(AAC_BLOCK * 2).order(ByteOrder.LITTLE_ENDIAN)
            val info = MediaCodec.BufferInfo()
            var next = 0
            var inputEnded = false
            val deadline = SystemClock.elapsedRealtime() + ENCODER_TIMEOUT_MS
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "The audio fixture encoder timed out." }
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000L)
                    if (index >= 0) {
                        if (next >= total) {
                            codec.queueInputBuffer(index, 0, 0, timeUs(next), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            pcm.clear()
                            repeat(AAC_BLOCK) { offset -> pcm.putShort(toneAt(next + offset).toShort()) }
                            requireNotNull(codec.getInputBuffer(index)).apply {
                                clear()
                                put(pcm.array(), 0, AAC_BLOCK * 2)
                            }
                            codec.queueInputBuffer(index, 0, AAC_BLOCK * 2, timeUs(next), 0)
                            next += AAC_BLOCK
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000L)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.outputFormat
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                        info.presentationTimeUs in 0 until DURATION_US
                    ) {
                        samples += Sample(info.presentationTimeUs, info.flags, bytesOf(requireNotNull(codec.getOutputBuffer(output)), info))
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (ended) break
                }
            }
        } finally {
            codec.release()
        }
        return Encoded(requireNotNull(format) { "The audio encoder never reported its format." }, samples)
    }

    private fun timeUs(sampleIndex: Int): Long = sampleIndex * 1_000_000L / SAMPLE_RATE

    private fun toneAt(sampleIndex: Int): Int {
        if (timeUs(sampleIndex) < SILENCE_US) return 0
        val seconds = sampleIndex.toDouble() / SAMPLE_RATE
        return (TONE_PEAK * Short.MAX_VALUE * sin(2.0 * PI * TONE_HZ * seconds)).roundToInt()
    }

    private fun bytesOf(buffer: ByteBuffer, info: MediaCodec.BufferInfo): ByteArray {
        val bytes = ByteArray(info.size)
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        buffer.get(bytes)
        return bytes
    }
}
