package org.libreframe.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

internal object MusicAudioFixtures {
    fun source(context: Context, channels: Int = 1): ProjectSource = sourcePattern(context, channels, false)

    fun acceptanceSource(context: Context): ProjectSource = sourcePattern(context, 2, true)

    fun secondAcceptanceSource(context: Context): ProjectSource = sourcePattern(context, 2, true, secondTrack = true)

    private fun sourcePattern(context: Context, channels: Int, acceptanceCarriers: Boolean,
                              secondTrack: Boolean = false): ProjectSource {
        require(channels in 1..2)
        val name = if (secondTrack) "render-f35-second-stereo.m4a"
            else if (acceptanceCarriers) "render-f35-music-stereo.m4a"
            else "render-music-${if (channels == 1) "mono" else "stereo"}.m4a"
        val file = File(context.cacheDir, "music-fixture-${UUID.randomUUID()}.m4a")
        val uri = MediaFixtures.grant(name)
        val access = MediaAccess(context)
        val granted = access.hasReadGrant(uri)
        try {
            encode(file, channels, acceptanceCarriers, secondTrack)
            access.acquireRead(uri, MediaFixtures.flags)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"), "publishCorpus", name,
                    Bundle().apply { putParcelable("source", it) })
                check(result?.getBoolean("published") == true)
            }
            val source = access.probeMusic(uri)
            return ProjectSource(UUID.randomUUID().toString(), source.uri, source.displayName, source.durationUs)
        } catch (error: Throwable) {
            if (!granted) try { access.releaseRead(uri) } catch (close: Throwable) { error.addSuppressed(close) }
            throw error
        } finally { check(!file.exists() || file.delete()) }
    }

    fun decode(context: Context, source: ProjectSource): ShortArray {
        require(source.durationUs in 1..SequenceRenderLimits.DURATION_US)
        val extractor = MediaExtractor()
        try {
            return requireNotNull(context.contentResolver.openFileDescriptor(Uri.parse(source.uri), "r")).use {
                extractor.setDataSource(it.fileDescriptor)
                val index = (0 until extractor.trackCount).single { track ->
                    extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                }
                val format = extractor.getTrackFormat(index)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                require(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000 && channels in 1..2)
                val capacityFrames = ((source.durationUs * 48_000 + 999_999) / 1_000_000 + 8192).toInt()
                val samples = ShortArray(capacityFrames * channels)
                var used = 0
                extractor.selectTrack(index)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                decodeSamples(extractor, format) { codec, slot, info ->
                    require(info.size % (channels * 2) == 0)
                    val buffer = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    buffer.position(info.offset); buffer.limit(info.offset + info.size)
                    val count = buffer.remaining() / 2
                    require(count <= samples.size - used) { "Independent decoder exceeds the bounded fixture PCM/tail budget." }
                    repeat(count) { samples[used++] = buffer.short }
                }
                samples.copyOf(used)
            }
        } finally { extractor.release() }
    }

    private fun encode(file: File, channels: Int, acceptanceCarriers: Boolean, secondTrack: Boolean) {
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        var muxing = false
        try {
            codec.configure(MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start(); started = true
            var sample = 0
            val frames = ((2 * 48_000 + 1023) / 1024) * 1024
            var eos = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + 30_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Music fixture native AAC encoder timed out before app behavior." }
                if (!eos) {
                    val slot = codec.dequeueInputBuffer(10_000)
                    if (slot >= 0) {
                        if (sample >= frames) {
                            codec.queueInputBuffer(slot, 0, 0, sample * 1_000_000L / 48_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eos = true
                        } else {
                            val pcm = requireNotNull(codec.getInputBuffer(slot)).apply { clear(); order(ByteOrder.LITTLE_ENDIAN) }
                            val count = minOf(1024, frames - sample)
                            repeat(count) { offset ->
                                val n = sample + offset
                                val time = n * 1_000_000L / 48_000
                                repeat(channels) { channel ->
                                    val active = if (channel == 0) time in 200_000L until 350_000L || time in 900_000L until 1_050_000L
                                        else time in 450_000L until 600_000L || time in 1_200_000L until 1_350_000L
                                    val hz = if (secondTrack) { if (channel == 0) 1750 else 4200 }
                                        else if (acceptanceCarriers) { if (channel == 0) 2350 else 3125 }
                                        else if (channel == 0) 660 else 990
                                    pcm.putShort((if (active) (12_000 * sin(2 * PI * hz * n / 48_000)).toInt() else 0).toShort())
                                }
                            }
                            codec.queueInputBuffer(slot, 0, count * channels * 2, sample * 1_000_000L / 48_000, 0)
                            sample += count
                        }
                    }
                }
                val slot = codec.dequeueOutputBuffer(info, 10_000)
                if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                } else if (slot >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                            info.presentationTimeUs >= 0 && info.presentationTimeUs < 2_000_000) {
                            muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(slot)), info)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } finally { codec.releaseOutputBuffer(slot, false) }
                }
            }
            muxer.writeSampleData(track, ByteBuffer.allocate(0), MediaCodec.BufferInfo().apply {
                set(0, 0, 2_000_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            })
            muxer.stop(); muxing = false
        } finally {
            try { if (muxing) muxer.stop() } finally {
                try { muxer.release() } finally { try { if (started) codec.stop() } finally { codec.release() } }
            }
        }
    }
}
