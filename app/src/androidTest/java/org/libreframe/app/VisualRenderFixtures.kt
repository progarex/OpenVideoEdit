package org.libreframe.app

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Log
import org.junit.Assert.*
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Original generated BT.709 patches; no downloaded footage or copyrighted assets. */
internal object VisualRenderFixtures {
    const val WIDTH = 320
    const val HEIGHT = 180
    val colors = intArrayOf(0x000000, 0x101010, 0x404040, 0x808080, 0xc04040, 0x40c040, 0x4040c0, 0xc0c0c0)

    fun write(file: File, rotation: Int = 0) {
        val codec = MediaCodec.createEncoderByType("video/avc")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        var muxing = false
        try {
            val format = MediaFormat.createVideoFormat("video/avc", WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, 1)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, 3)
                setInteger(MediaFormat.KEY_COLOR_RANGE, 2)
            }
            muxer.setOrientationHint(rotation)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            started = true
            var inputFrame = 0
            var inputEnded = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + 60_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Visual fixture encoder timed out." }
                if (!inputEnded) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        if (inputFrame == 30) {
                            codec.queueInputBuffer(input, 0, 0, 1_000_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val image = requireNotNull(codec.getInputImage(input)) { "Visual fixture requires writable YUV input planes." }
                            try { paint(image) } finally { image.close() }
                            codec.queueInputBuffer(input, 0, WIDTH * HEIGHT * 3 / 2, renderFrameTimeUs(inputFrame++), 0)
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxing = true
                } else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)
                        muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(output)), info)
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                    if (eos) break
                }
            }
            info.set(0, 0, 1_000_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            muxer.writeSampleData(track, ByteBuffer.allocate(0), info)
            muxer.stop()
            muxing = false
        } finally {
            try { if (muxing) muxer.stop() } finally { muxer.release() }
            try { if (started) codec.stop() } finally { codec.release() }
        }
    }

    private fun paint(image: Image) {
        fun write(plane: Image.Plane, x: Int, y: Int, value: Int) {
            plane.buffer.put(plane.buffer.position() + y * plane.rowStride + x * plane.pixelStride, value.coerceIn(0, 255).toByte())
        }
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
            val rgb = colors[(y / 90) * 4 + x / 80]
            val r = (rgb shr 16 and 255) / 255.0
            val g = (rgb shr 8 and 255) / 255.0
            val b = (rgb and 255) / 255.0
            val luma = .2126 * r + .7152 * g + .0722 * b
            write(image.planes[0], x, y, (16 + 219 * luma).roundToInt())
            if (x % 2 == 0 && y % 2 == 0) {
                write(image.planes[1], x / 2, y / 2, (128 + 224 * (b - luma) / 1.8556).roundToInt())
                write(image.planes[2], x / 2, y / 2, (128 + 224 * (r - luma) / 1.5748).roundToInt())
            }
        }
    }

    fun decode(file: File, width: Int, height: Int, expectedFrames: Int): List<Bitmap> {
        val extractor = MediaExtractor()
        val images = mutableListOf<Bitmap>()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString("mime") == "video/avc" }
            val format = extractor.getTrackFormat(track)
            assertEquals(width, format.getInteger("width")); assertEquals(height, format.getInteger("height"))
            assertEquals(1, format.getInteger("color-standard")); assertEquals(3, format.getInteger("color-transfer"))
            assertEquals(2, format.getInteger("color-range"))
            extractor.selectTrack(track)
            val count = decodeSamples(extractor, format) { codec, index, info ->
                assertTrue(abs(info.presentationTimeUs - renderFrameTimeUs(images.size)) <= 1)
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val crop = image.cropRect
                    assertEquals(width, crop.width()); assertEquals(height, crop.height())
                    fun sample(plane: Int, x: Int, y: Int): Int {
                        val p = image.planes[plane]
                        return p.buffer.get(p.buffer.position() + y * p.rowStride + x * p.pixelStride).toInt() and 255
                    }
                    if (images.isEmpty()) {
                        val patches = (0..7).joinToString { patch ->
                            val x = crop.left + ((patch % 4) * 2 + 1) * width / 8
                            val y = crop.top + ((patch / 4) * 2 + 1) * height / 4
                            "$x,$y:${sample(0, x, y)},${sample(1, x / 2, y / 2)},${sample(2, x / 2, y / 2)}"
                        }
                        Log.i("CortoVisualColor", "ORACLE_RAW_YUV codec=${codec.name} size=${width}x$height " +
                            "file=${file.name} declaredFormat=$format nativeUs=${info.presentationTimeUs} patches=$patches")
                    }
                    val pixels = IntArray(width * height)
                    for (y in 0 until height) for (x in 0 until width) {
                        val sx = crop.left + x; val sy = crop.top + y
                        val yy = (sample(0, sx, sy) - 16) / 219.0
                        val cb = (sample(1, sx / 2, sy / 2) - 128) / 224.0
                        val cr = (sample(2, sx / 2, sy / 2) - 128) / 224.0
                        fun channel(v: Double) = (v.coerceIn(0.0, 1.0) * 255).roundToInt()
                        val r = channel(yy + 1.5748 * cr)
                        val b = channel(yy + 1.8556 * cb)
                        val g = channel(yy - .187324 * cb - .468124 * cr)
                        pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    images += Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
                } finally { image.close() }
            }
            assertEquals(expectedFrames, count)
            return images
        } catch (error: Throwable) {
            images.forEach(Bitmap::recycle)
            throw error
        } finally { extractor.release() }
    }

    fun reference(rgb: Int, visual: ClipVisual): Int {
        fun linear(v: Int): Double {
            val e = v / 255.0
            return if (e < .0812) e / 4.5 else ((e + .099) / 1.099).pow(1 / .45)
        }
        val values = intArrayOf(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255)
            .map { .18 + visual.contrast * (linear(it) * 2.0.pow(visual.exposureEv) - .18) }
        val luminance = values[0] * .2126 + values[1] * .7152 + values[2] * .0722
        val channels = values.map {
            val optical = (luminance + visual.saturation * (it - luminance)).coerceIn(0.0, 1.0)
            val electrical = if (optical < .018) optical * 4.5 else 1.099 * optical.pow(.45) - .099
            (electrical * 255).roundToInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (channels[0] shl 16) or (channels[1] shl 8) or channels[2]
    }

    fun assertRgb(expected: Int, actual: Int, context: String) {
        for (shift in listOf(16, 8, 0)) assertTrue(
            "$context: channel $shift expected=${expected shr shift and 255} actual=${actual shr shift and 255}",
            abs((expected shr shift and 255) - (actual shr shift and 255)) <= 8,
        )
    }
}
