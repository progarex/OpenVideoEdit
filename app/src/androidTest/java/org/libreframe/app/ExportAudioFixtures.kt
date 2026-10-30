package org.libreframe.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Test-owned AAC-LC audio, combined with platform-encoded video fixtures. */
internal object ExportAudioFixtures {
    fun write(context: Context, video: Uri, destination: File, channels: Int) {
        write(context, video, destination, channels, 92, false)
    }

    fun writeReference(context: Context, video: Uri, destination: File) {
        write(context, video, destination, 1, ReferenceSignal.TOTAL_SECONDS * 48_000 / 1024, true)
    }

    private fun write(context: Context, video: Uri, destination: File, channels: Int, packets: Int, reference: Boolean) {
        val audio = File(context.filesDir, "export-aac-${UUID.randomUUID()}.mp4")
        try {
            encodeAudio(audio, channels, packets, reference)
            val muxer = MediaMuxer(destination.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoExtractor = MediaExtractor()
            val audioExtractor = MediaExtractor()
            try {
                videoExtractor.setDataSource(context, video, null)
                audioExtractor.setDataSource(audio.path)
                val videoFormat = videoExtractor.getTrackFormat(0)
                if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                    muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
                }
                val sources = listOf(videoExtractor, audioExtractor)
                val tracks = sources.map { muxer.addTrack(it.getTrackFormat(0)) }
                muxer.start()
                val bytes = ByteBuffer.allocateDirect(1024 * 1024)
                val info = MediaCodec.BufferInfo()
                sources.forEachIndexed { index, extractor ->
                    extractor.selectTrack(0)
                    while (extractor.sampleTrackIndex >= 0) {
                        bytes.clear()
                        val size = extractor.readSampleData(bytes, 0)
                        check(size >= 0)
                        info.set(0, size, extractor.sampleTime, sampleCopyCodecFlags(extractor.sampleFlags))
                        muxer.writeSampleData(tracks[index], bytes, info)
                        if (!extractor.advance()) break
                    }
                }
                muxer.stop()
            } finally {
                muxer.release()
                videoExtractor.release()
                audioExtractor.release()
            }
        } finally {
            check(!audio.exists() || audio.delete())
        }
    }

    private fun encodeAudio(file: File, channels: Int, packets: Int, reference: Boolean) {
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            val format = MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, channels)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 64_000 * channels)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            started = true
            var inputEnded = false
            var packet = 0
            var track = -1
            var originUs: Long? = null
            val silence = ByteArray(1024 * channels * 2)
            val pcm = ByteBuffer.wrap(silence).order(ByteOrder.LITTLE_ENDIAN)
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + if (reference) 300_000 else 30_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "AAC fixture encoder timed out." }
                if (!inputEnded) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        val timeUs = packet * 1_024_000_000L / 48_000
                        if (packet == packets) {
                            codec.queueInputBuffer(input, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            if (reference) {
                                pcm.clear()
                                repeat(1024) { index ->
                                    val value = ReferenceSignal.audioSample(packet * 1024L + index)
                                    repeat(channels) { pcm.putShort(value) }
                                }
                            }
                            requireNotNull(codec.getInputBuffer(input)).apply { clear(); put(silence) }
                            codec.queueInputBuffer(input, 0, silence.size, timeUs, 0)
                            packet++
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        check(track >= 0)
                        if (originUs == null) originUs = info.presentationTimeUs
                        info.presentationTimeUs -= originUs!!
                        // AAC encoder padding must not extend the ten-minute reference.
                        if (!reference || info.presentationTimeUs < ReferenceSignal.TOTAL_SECONDS * 1_000_000L) {
                            muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(output)), info)
                        }
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (ended) break
                }
            }
            muxer.stop()
        } finally {
            muxer.release()
            if (started) codec.stop()
            codec.release()
        }
    }
}
