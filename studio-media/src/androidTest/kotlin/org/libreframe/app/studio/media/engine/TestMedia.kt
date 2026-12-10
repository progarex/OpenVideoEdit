package org.libreframe.app.studio.media.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Shared fixtures and decoders for the engine instrumented tests (MediaCodec/MediaMuxer, independent of Media3). */
internal const val TEST_TAG = "StudioSmoke"

// BT.709 limited-range YUV for pure red / pure blue / black.
internal val RED_YUV = intArrayOf(63, 102, 240)
internal val BLUE_YUV = intArrayOf(32, 240, 118)
internal val BLACK_YUV = intArrayOf(16, 128, 128)

internal fun <T> onMain(block: () -> T): T {
    val ref = AtomicReference<Any?>()
    val failure = AtomicReference<Throwable?>()
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        try {
            ref.set(block())
        } catch (t: Throwable) {
            failure.set(t)
        }
    }
    failure.get()?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return ref.get() as T
}

internal fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (SystemClock.elapsedRealtime() < deadline) {
        if (condition()) return true
        Thread.sleep(25)
    }
    return condition()
}

internal fun waitUntil(timeoutMs: Long, what: String, condition: () -> Boolean) {
    if (!waitFor(timeoutMs, condition)) throw AssertionError("Timed out waiting for $what")
}

/** Read access to decoded pixels in the canvas coordinate system the tests reason in. */
internal interface PixelSource {
    val width: Int
    val height: Int
    fun argb(x: Int, y: Int): Int
}

internal class BitmapPixels(private val bitmap: Bitmap) : PixelSource {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
    override fun argb(x: Int, y: Int): Int = bitmap.getPixel(x, y)
}

internal class Frame(
    private val data: ByteArray,
    private val rowStride: Int,
    private val pixelStride: Int,
    override val width: Int,
    override val height: Int,
) : PixelSource {
    override fun argb(x: Int, y: Int): Int {
        val i = y * rowStride + x * pixelStride
        return Color.rgb(data[i].toInt() and 0xFF, data[i + 1].toInt() and 0xFF, data[i + 2].toInt() and 0xFF)
    }
}

/** An RGBA_8888 [ImageReader] whose surface can receive a player's output; keeps the latest decoded frame. */
internal class FrameGrabber(private val width: Int, private val height: Int) {
    private val thread = HandlerThread("studio-smoke-frames").apply { start() }
    val reader: ImageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
    /** The supported frame pipeline writes through SurfaceHolder, including format/size change acknowledgements. */
    val holder: SurfaceHolder = ReaderSurfaceHolder(reader.surface, width, height)
    @Volatile var latest: Frame? = null
    val count = AtomicInteger()

    init {
        reader.setOnImageAvailableListener(
            { r ->
                try {
                    val image: Image? = r.acquireLatestImage()
                    if (image != null) {
                        try {
                            val plane = image.planes[0]
                            val bytes = ByteArray(plane.buffer.remaining())
                            plane.buffer.get(bytes)
                            latest = Frame(bytes, plane.rowStride, plane.pixelStride, width, height)
                            count.incrementAndGet()
                        } finally {
                            image.close()
                        }
                    }
                } catch (e: UnsupportedOperationException) {
                    Log.e(TEST_TAG, "frame grabber: ${e.message}")
                }
            },
            Handler(thread.looper),
        )
    }

    private class ReaderSurfaceHolder(private val output: Surface, width: Int, height: Int) : SurfaceHolder {
        private val callbacks = LinkedHashSet<SurfaceHolder.Callback>()
        private val handler = Handler(Looper.getMainLooper())
        private var frame = Rect(0, 0, width, height)
        private var format = PixelFormat.RGBA_8888

        override fun addCallback(callback: SurfaceHolder.Callback) { callbacks += callback }
        override fun removeCallback(callback: SurfaceHolder.Callback) { callbacks -= callback }
        override fun getSurface(): Surface = output
        override fun getSurfaceFrame(): Rect = Rect(frame)
        override fun isCreating(): Boolean = false
        override fun setFixedSize(width: Int, height: Int) {
            frame = Rect(0, 0, width, height)
            changed()
        }
        override fun setFormat(format: Int) {
            this.format = format
            changed()
        }
        private fun changed() {
            val size = Rect(frame)
            val pixelFormat = format
            handler.post { callbacks.toList().forEach { it.surfaceChanged(this, pixelFormat, size.width(), size.height()) } }
        }
        override fun setSizeFromLayout() = Unit
        override fun setKeepScreenOn(screenOn: Boolean) = Unit
        @Deprecated("The test surface does not select a legacy surface type")
        override fun setType(type: Int) = Unit
        override fun lockCanvas(): Canvas = throw UnsupportedOperationException("Video-only test surface")
        override fun lockCanvas(dirty: Rect?): Canvas = lockCanvas()
        override fun unlockCanvasAndPost(canvas: Canvas) = throw UnsupportedOperationException("Video-only test surface")
    }

    fun release() {
        reader.close()
        thread.quitSafely()
    }
}

internal class Pcm(val samples: FloatArray, val sampleRate: Int)

private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

private class Encoded(val format: MediaFormat, val samples: List<Sample>)

/** A solid-colour H.264 + AAC (sine tone) MP4. */
internal fun createClip(
    file: File,
    width: Int,
    height: Int,
    yuv: IntArray,
    durationMs: Int,
    fps: Int,
    toneHz: Double,
    amplitude: Double = 0.3,
    frameColor: ((Int) -> IntArray)? = null,
    framePainter: ((Image, Int) -> Unit)? = null,
) {
    val video = encodeSolidVideo(width, height, yuv, durationMs * fps / 1000, fps, frameColor, framePainter)
    val audio = encodeTone(44_100, durationMs, toneHz, amplitude)
    val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        val videoTrack = muxer.addTrack(video.format)
        val audioTrack = muxer.addTrack(audio.format)
        muxer.start()
        val all = video.samples.map { videoTrack to it } + audio.samples.map { audioTrack to it }
        for ((track, sample) in all.sortedBy { it.second.ptsUs }) {
            val info = MediaCodec.BufferInfo()
            info.set(0, sample.data.size, sample.ptsUs, sample.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
            muxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info)
        }
        muxer.stop()
    } finally {
        muxer.release()
    }
}

private fun encodeSolidVideo(
    width: Int, height: Int, yuv: IntArray, frames: Int, fps: Int, frameColor: ((Int) -> IntArray)? = null,
    framePainter: ((Image, Int) -> Unit)? = null,
): Encoded {
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    codec.start()
    val samples = ArrayList<Sample>()
    var outFormat: MediaFormat? = null
    val info = MediaCodec.BufferInfo()
    var fed = 0
    var inputDone = false
    var outputDone = false
    val deadline = SystemClock.elapsedRealtime() + 60_000
    while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
        if (!inputDone) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                if (fed >= frames) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    val image = codec.getInputImage(index)!!
                    fillSolid(image, frameColor?.invoke(fed) ?: yuv)
                    framePainter?.invoke(image, fed)
                    codec.queueInputBuffer(index, 0, width * height * 3 / 2, fed * 1_000_000L / fps, 0)
                    fed++
                }
            }
        }
        val out = codec.dequeueOutputBuffer(info, 10_000)
        when {
            out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
            out >= 0 -> {
                if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val buffer = codec.getOutputBuffer(out)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    buffer.get(data)
                    samples += Sample(data, info.presentationTimeUs, info.flags)
                }
                codec.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
    }
    codec.stop()
    codec.release()
    check(outputDone && outFormat != null) { "video fixture encode did not finish" }
    return Encoded(outFormat, samples)
}

private fun fillSolid(image: Image, yuv: IntArray) {
    for (p in 0..2) {
        val plane = image.planes[p]
        val w = if (p == 0) image.width else image.width / 2
        val h = if (p == 0) image.height else image.height / 2
        val value = yuv[p].toByte()
        for (row in 0 until h) {
            for (col in 0 until w) {
                plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value)
            }
        }
    }
}

private fun encodeTone(sampleRate: Int, durationMs: Int, hz: Double, amplitude: Double): Encoded {
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    codec.start()
    val totalSamples = sampleRate.toLong() * durationMs / 1000
    val chunk = 1024
    var written = 0L
    val samples = ArrayList<Sample>()
    var outFormat: MediaFormat? = null
    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var outputDone = false
    val deadline = SystemClock.elapsedRealtime() + 60_000
    while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
        if (!inputDone) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                if (written >= totalSamples) {
                    codec.queueInputBuffer(index, 0, 0, written * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    val count = minOf(chunk.toLong(), totalSamples - written).toInt()
                    val buffer = codec.getInputBuffer(index)!!
                    buffer.clear()
                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until count) {
                        val v = amplitude * sin(2.0 * PI * hz * (written + i) / sampleRate)
                        buffer.putShort((v * 32767).toInt().toShort())
                    }
                    codec.queueInputBuffer(index, 0, count * 2, written * 1_000_000L / sampleRate, 0)
                    written += count
                }
            }
        }
        val out = codec.dequeueOutputBuffer(info, 10_000)
        when {
            out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
            out >= 0 -> {
                if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val buffer = codec.getOutputBuffer(out)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    buffer.get(data)
                    samples += Sample(data, info.presentationTimeUs, info.flags)
                }
                codec.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
    }
    codec.stop()
    codec.release()
    check(outputDone && outFormat != null) { "audio fixture encode did not finish" }
    return Encoded(outFormat, samples)
}

internal fun countVideoSamples(file: File): Int {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        for (i in 0 until extractor.trackCount) {
            if (!extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) continue
            extractor.selectTrack(i)
            var count = 0
            while (extractor.sampleTime >= 0) {
                count++
                extractor.advance()
            }
            return count
        }
        return 0
    } finally {
        extractor.release()
    }
}

/** Decodes the first audio track to mono float PCM. */
internal fun decodeAudio(file: File): Pcm {
    val extractor = MediaExtractor()
    extractor.setDataSource(file.absolutePath)
    var trackIndex = -1
    for (i in 0 until extractor.trackCount) {
        if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
            trackIndex = i
            break
        }
    }
    check(trackIndex >= 0) { "no audio track in ${file.name}" }
    extractor.selectTrack(trackIndex)
    val format = extractor.getTrackFormat(trackIndex)
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    codec.configure(format, null, null, 0)
    codec.start()
    val info = MediaCodec.BufferInfo()
    val pcm = ByteArrayOutputStream()
    var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    var inputDone = false
    var outputDone = false
    val deadline = SystemClock.elapsedRealtime() + 60_000
    while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
        if (!inputDone) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        val out = codec.dequeueOutputBuffer(info, 10_000)
        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val f = codec.outputFormat
            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else if (out >= 0) {
            val buffer = codec.getOutputBuffer(out)!!
            buffer.position(info.offset)
            buffer.limit(info.offset + info.size)
            val chunk = ByteArray(info.size)
            buffer.get(chunk)
            pcm.write(chunk)
            codec.releaseOutputBuffer(out, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
        }
    }
    codec.stop()
    codec.release()
    extractor.release()
    val shorts = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val frames = shorts.remaining() / channels
    val mono = FloatArray(frames) { f ->
        var acc = 0f
        for (c in 0 until channels) acc += shorts.get(f * channels + c) / 32768f
        acc / channels
    }
    return Pcm(mono, rate)
}

/** Goertzel amplitude of [hz] (peak units, so a 0.3-amplitude sine reads about 0.3) over [fromSec, toSec). */
internal fun amplitudeAt(pcm: Pcm, fromSec: Double, toSec: Double, hz: Double): Double {
    val start = (fromSec * pcm.sampleRate).toInt().coerceAtLeast(0)
    val end = (toSec * pcm.sampleRate).toInt().coerceAtMost(pcm.samples.size)
    val n = end - start
    if (n <= 0) return 0.0
    val coeff = 2.0 * cos(2.0 * PI * hz / pcm.sampleRate)
    var s1 = 0.0
    var s2 = 0.0
    for (i in start until end) {
        val s0 = pcm.samples[i] + coeff * s1 - s2
        s2 = s1
        s1 = s0
    }
    val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
    return sqrt(power.coerceAtLeast(0.0)) * 2.0 / n
}
