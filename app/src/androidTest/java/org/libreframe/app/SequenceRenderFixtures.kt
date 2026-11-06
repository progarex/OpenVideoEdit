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
import java.security.MessageDigest
import java.util.Arrays
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

internal object SequenceRenderFixtures {
    const val WIDTH = 1280
    const val HEIGHT = 720
    const val DURATION_US = 4_000_000L
    const val FRAME_COUNT = 120

    fun source(
        context: Context,
        sourceId: Int,
        rotation: Int = 0,
        channels: Int = 0,
        labelledColor: Boolean = true,
    ): ProjectSource {
        require(sourceId in 1..2 && rotation in listOf(0, 90, 180, 270) && channels in 0..2)
        val name = buildString {
            append(if (sourceId == 1) "render-a" else "render-b")
            if (rotation != 0) append("-r$rotation")
            if (channels != 0) append(if (channels == 1) "-mono" else "-stereo")
            if (!labelledColor) append("-unlabelled")
            append(".mp4")
        }
        val root = File(context.cacheDir, "render-fixture-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val video = File(root, "video.mp4")
        val audio = File(root, "audio.mp4")
        val composed = File(root, "source.mp4")
        try {
            encodeVideo(video, sourceId, rotation, labelledColor)
            val published = if (channels == 0) video else {
                encodeAudio(audio, sourceId, channels)
                combine(video, audio, composed, rotation)
                composed
            }
            val uri = MediaFixtures.grant(name)
            val access = MediaAccess(context)
            val alreadyGranted = access.hasReadGrant(uri)
            try {
                access.acquireRead(uri, MediaFixtures.flags)
                publish(context, published, name)
                val metadata = access.probe(uri)
                check(metadata.durationUs == DURATION_US) { "Fixture video duration differs from its manifest." }
                verifySourceFrames(context, uri)
                SequenceRenderOracle.verifySource(context, uri, sourceId, rotation)
                if (channels != 0) verifyAudioGrid(context, uri)
                return ProjectSource(UUID.randomUUID().toString(), uri.toString(), name, metadata.durationUs)
            } catch (error: Throwable) {
                if (!alreadyGranted) {
                    try {
                        access.releaseRead(uri)
                    } catch (cleanup: Exception) {
                        error.addSuppressed(cleanup)
                    }
                }
                throw error
            }
        } finally {
            for (file in listOf(composed, audio, video)) check(!file.exists() || file.delete())
            check(root.delete())
        }
    }

    fun sequence(a: ProjectSource, b: ProjectSource): EditProject = EditProject(
        UUID.randomUUID().toString(), "Renderer A/B/A fixture",
        EditSequence(
            UUID.randomUUID().toString(), listOf(a, b),
            listOf(
                SequenceClip(UUID.randomUUID().toString(), a.id, 100_000, 700_000, 0),
                SequenceClip(UUID.randomUUID().toString(), b.id, 200_000, 900_000, 600_000),
                SequenceClip(UUID.randomUUID().toString(), a.id, 1_100_000, 1_500_000, 1_300_000),
            ),
        ),
    )

    fun hash(context: Context, uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val bytes = ByteArray(8192)
            while (true) {
                val size = input.read(bytes)
                if (size < 0) break
                digest.update(bytes, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun mutateOwnedFixture(context: Context, uri: Uri) {
        val file = File(context.cacheDir, "changed-render-fixture-${UUID.randomUUID()}.mp4")
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            java.io.DataOutputStream(java.io.FileOutputStream(file, true)).use {
                it.writeInt(12)
                it.writeBytes("free")
                it.writeInt(0x434F5254)
            }
            publish(context, file, requireNotNull(uri.lastPathSegment))
        } finally {
            check(!file.exists() || file.delete())
        }
    }

    private fun publish(context: Context, file: File, name: String) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val result = context.contentResolver.call(
                Uri.parse("content://org.libreframe.app.test.media"), "publishCorpus", name,
                Bundle().apply { putParcelable("source", descriptor) },
            )
            check(result?.getBoolean("published") == true) { "Render fixture publication failed." }
        }
    }

    internal fun encodeVideo(
        file: File, source: Int, rotation: Int, labelledColor: Boolean, durationUs: Long = DURATION_US,
    ) {
        require(durationUs in listOf(DURATION_US, 10_000_000L))
        val frameCount = (durationUs * 30 / 1_000_000).toInt()
        val width = if (rotation == 90 || rotation == 270) HEIGHT else WIDTH
        val height = if (rotation == 90 || rotation == 270) WIDTH else HEIGHT
        val codec = MediaCodec.createEncoderByType("video/avc")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var codecStarted = false
        var muxerStarted = false
        try {
            val format = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                if (labelledColor) {
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                }
            }
            if (rotation != 0) muxer.setOrientationHint(rotation)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            codecStarted = true
            val pixels = ByteArray(width * height * 3 / 2)
            val info = MediaCodec.BufferInfo()
            var frame = 0
            var inputEnded = false
            var track = -1
            val deadline = SystemClock.elapsedRealtime() + 60_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Render video fixture encoder timed out." }
                if (!inputEnded) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        if (frame == frameCount) {
                            codec.queueInputBuffer(input, 0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            if (frame % 30 == 0 && frame != 0) {
                                codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                            }
                            paint(pixels, width, height, rotation, source, frame)
                            requireNotNull(codec.getInputBuffer(input)).apply { clear(); put(pixels) }
                            codec.queueInputBuffer(input, 0, pixels.size, frame * 1_000_000L / 30, 0)
                            frame++
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(output)), info)
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (ended) break
                }
            }
            info.set(0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            muxer.writeSampleData(track, ByteBuffer.allocate(0), info)
            muxer.stop()
            muxerStarted = false
        } finally {
            if (muxerStarted) muxer.stop()
            muxer.release()
            if (codecStarted) codec.stop()
            codec.release()
        }
    }

    private fun paint(pixels: ByteArray, width: Int, height: Int, rotation: Int, source: Int, frame: Int) {
        Arrays.fill(pixels, 0, width * height, 110.toByte())
        Arrays.fill(pixels, width * height, pixels.size, 128.toByte())
        fun rectangle(nx0: Int, ny0: Int, nx1: Int, ny1: Int, luma: Int) {
            val r = when (rotation) {
                0 -> intArrayOf(nx0, ny0, nx1, ny1)
                90 -> intArrayOf(ny0, height - nx1, ny1, height - nx0)
                180 -> intArrayOf(width - nx1, height - ny1, width - nx0, height - ny0)
                270 -> intArrayOf(width - ny1, nx0, width - ny0, nx1)
                else -> error("Unsupported fixture orientation.")
            }
            for (y in r[1] until r[3]) Arrays.fill(pixels, y * width + r[0], y * width + r[2], luma.toByte())
        }
        rectangle(0, 0, 96, 64, 30)
        rectangle(WIDTH - 96, 0, WIDTH, 64, 80)
        rectangle(WIDTH - 96, HEIGHT - 64, WIDTH, HEIGHT, 170)
        rectangle(0, HEIGHT - 64, 96, HEIGHT, 230)
        for (bit in 0 until 10) {
            val value = if (bit < 8) frame shr bit and 1 else source shr (bit - 8) and 1
            rectangle(128 + bit * 100, 240, 228 + bit * 100, 384, if (value == 1) 200 else 40)
        }
        val flash = if (source == 1) frame in 9..11 || frame in 39..41 else frame in 12..14
        rectangle(512, 500, 768, 640, if (flash) 235 else 40)
    }

    internal fun encodeAudio(
        file: File, source: Int, channels: Int, durationUs: Long = DURATION_US, audioLeadFrames: Int = 0,
    ) {
        require(durationUs in listOf(DURATION_US, 10_000_000L))
        require(audioLeadFrames in 0..8192)
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var codecStarted = false
        var muxerStarted = false
        try {
            val format = MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            codecStarted = true
            // Whole AAC input blocks keep the encoder's final packet on the sample clock.
            val samples = (((durationUs * 48_000 + 999_999) / 1_000_000 + 1023) / 1024 * 1024).toInt()
            val pcm = ByteBuffer.allocate(1024 * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            val info = MediaCodec.BufferInfo()
            var sample = 0
            var inputEnded = false
            var track = -1
            val deadline = SystemClock.elapsedRealtime() + 30_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Render audio fixture encoder timed out." }
                if (!inputEnded) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        if (sample >= samples) {
                            codec.queueInputBuffer(
                                input, 0, 0, sample * 1_000_000L / 48_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            pcm.clear()
                            val count = minOf(1024, samples - sample)
                            repeat(count) { offset ->
                                val authoredFrame = sample + offset + audioLeadFrames
                                val timeUs = authoredFrame * 1_000_000L / 48_000
                                val pulse = if (source == 1) timeUs in 300_000L until 400_000L ||
                                    timeUs in 1_300_000L until 1_400_000L else timeUs in 400_000L until 500_000L
                                repeat(channels) { channel ->
                                    val hz = if (channel == 0) 440 + source * 110 else 880 + source * 110
                                    val value = if (pulse) (12_000 * sin(2 * PI * hz * authoredFrame / 48_000)).toInt() else 0
                                    pcm.putShort(value.toShort())
                                }
                            }
                            val size = count * channels * 2
                            requireNotNull(codec.getInputBuffer(input)).apply { clear(); put(pcm.array(), 0, size) }
                            codec.queueInputBuffer(input, 0, size, sample * 1_000_000L / 48_000, 0)
                            sample += count
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    android.util.Log.i("CortoRenderQualification",
                        "SOURCE_AAC_FORMAT codec=${codec.name}, format=${codec.outputFormat}")
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                        info.presentationTimeUs >= 0 && info.presentationTimeUs < durationUs
                    ) {
                        muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(output)), info)
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (ended) break
                }
            }
            muxer.stop()
            muxerStarted = false
        } finally {
            if (muxerStarted) muxer.stop()
            muxer.release()
            if (codecStarted) codec.stop()
            codec.release()
        }
    }

    internal fun combine(video: File, audio: File, destination: File, rotation: Int) {
        val extractors = listOf(MediaExtractor(), MediaExtractor())
        val muxer = MediaMuxer(destination.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            extractors[0].setDataSource(video.path)
            extractors[1].setDataSource(audio.path)
            if (rotation != 0) muxer.setOrientationHint(rotation)
            val tracks = extractors.map { muxer.addTrack(it.getTrackFormat(0)) }
            muxer.start()
            started = true
            val bytes = ByteBuffer.allocateDirect(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            extractors.forEachIndexed { index, extractor ->
                extractor.selectTrack(0)
                while (extractor.sampleTrackIndex >= 0) {
                    bytes.clear()
                    val size = extractor.readSampleData(bytes, 0)
                    check(size > 0)
                    info.set(0, size, extractor.sampleTime, sampleCopyCodecFlags(extractor.sampleFlags))
                    muxer.writeSampleData(tracks[index], bytes, info)
                    extractor.advance()
                }
                if (index == 0) {
                    info.set(0, 0, DURATION_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    muxer.writeSampleData(tracks[index], ByteBuffer.allocate(0), info)
                }
            }
            muxer.stop()
            started = false
        } finally {
            if (started) muxer.stop()
            muxer.release()
            extractors.forEach(MediaExtractor::release)
        }
    }

    private fun verifySourceFrames(context: Context, uri: Uri) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val video = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            extractor.selectTrack(video)
            var frames = 0
            while (extractor.sampleTrackIndex >= 0) {
                check(kotlin.math.abs(extractor.sampleTime - frames * 1_000_000L / 30) <= 1) {
                    "Fixture timestamps are not the declared CFR grid."
                }
                if (frames in listOf(3, 6, 21, 27, 33, 45)) {
                    check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) { "Fixture cut unexpectedly landed on an IDR." }
                }
                frames++
                extractor.advance()
            }
            check(frames == FRAME_COUNT)
        } finally {
            extractor.release()
        }
    }

    private fun verifyAudioGrid(context: Context, uri: Uri) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val audio = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            extractor.selectTrack(audio)
            extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val first = mutableListOf<Long>()
            var packets = 0
            var maximumErrorUs = 0L
            while (extractor.sampleTrackIndex >= 0) {
                if (first.size < 6) first += extractor.sampleTime
                maximumErrorUs = maxOf(
                    maximumErrorUs, kotlin.math.abs(extractor.sampleTime - packets * 1_024_000_000L / 48_000),
                )
                packets++
                extractor.advance()
            }
            android.util.Log.i(
                "CortoRenderQualification",
                "AUDIO_GRID first=$first packets=$packets maxErrorUs=$maximumErrorUs",
            )
            check(first.firstOrNull() == 0L && maximumErrorUs <= 1) {
                "Fixture AAC timeline is not the declared zero-origin sample grid: $first; max error $maximumErrorUs us."
            }
        } finally {
            extractor.release()
        }
    }
}
