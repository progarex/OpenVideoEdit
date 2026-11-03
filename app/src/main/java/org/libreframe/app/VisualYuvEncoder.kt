package org.libreframe.app

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.transformer.Codec
import androidx.media3.transformer.ExportException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Explicit SDR RGB-to-YUV avoids codec Surface conversions that ignore their requested color matrix. */
@OptIn(markerClass = [UnstableApi::class])
internal class VisualYuvEncoder(
    private val format: Format, private val requested: MediaFormat, codecName: String,
    private val schedule: SequenceFrameSchedule,
    private val probe: VisualEncoderProbe? = null,
) : Codec {
    private val native = MediaCodec.createByCodecName(codecName)
    private val closing = AtomicBoolean()
    private val failure = AtomicReference<Throwable?>()
    private val thread = HandlerThread("CortoVisualYuvEncode")
    private lateinit var handler: Handler
    private lateinit var reader: ImageReader
    private val info = MediaCodec.BufferInfo()
    private var outputIndex = -1
    private var output: Format? = null
    private var outputEnded = false
    private var acceptedFrames = 0
    private var sourceEos = false
    private var nativeEos = false

    init {
        try {
            thread.start()
            handler = Handler(thread.looper)
            reader = ImageReader.newInstance(format.width, format.height, PixelFormat.RGBA_8888, 2)
            native.configure(requested, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            native.start()
            val input = native.inputFormat
            require(input.getInteger(MediaFormat.KEY_WIDTH) == format.width && input.getInteger(MediaFormat.KEY_HEIGHT) == format.height) {
                "Native encoder changed the exact visual input dimensions: $input"
            }
            reader.setOnImageAvailableListener({ images ->
                if (closing.get()) return@setOnImageAvailableListener
                try {
                    while (!closing.get()) {
                        val image = images.acquireNextImage() ?: break
                        image.use { enqueue(it) }
                    }
                    pumpEnd()
                } catch (error: Throwable) {
                    if (!closing.get()) failure.compareAndSet(null, error)
                }
            }, handler)
            Log.i("CortoEncoder", "Explicit BT709 YUV encoder input: codec=$codecName format=$requested")
        } catch (error: Throwable) {
            closing.set(true)
            if (::reader.isInitialized) closeVisualReaderOnOwner(reader, handler)
            thread.quitSafely()
            thread.join(30_000)
            try { native.release() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            if (thread.isAlive) SequenceRenderSession.poison()
            throw error
        }
    }

    override fun getConfigurationFormat(): Format = format
    override fun getName(): String = native.name
    override fun getInputSurface(): Surface = reader.surface
    override fun getMaxPendingFrameCount(): Int = 1
    override fun maybeDequeueInputBuffer(inputBuffer: DecoderInputBuffer): Boolean =
        throw UnsupportedOperationException("Visual RGB input is owned by the encoder reader.")
    override fun queueInputBuffer(inputBuffer: DecoderInputBuffer): Unit =
        throw UnsupportedOperationException("Visual RGB input is owned by the encoder reader.")

    private fun enqueue(image: Image) {
        val timestampNs = image.timestamp
        require(timestampNs >= 0 && timestampNs % 1000L == 0L) { "Visual encoder image has no native microsecond timestamp." }
        val timeUs = timestampNs / 1000L
        require(acceptedFrames < schedule.frameCount && abs(timeUs - schedule.frame(acceptedFrames).projectTimeUs) <= 1) {
            "Visual encoder input departed from approved native frame order/PTS; frame=$acceptedFrames nativeUs=$timeUs."
        }
        require(image.width == format.width && image.height == format.height &&
            image.planes.size == 1 && image.planes[0].pixelStride == 4) { "Visual RGB encoder input geometry/layout is unsupported." }
        val index = awaitInput()
        if (index < 0) return
        val yuv = checkNotNull(native.getInputImage(index)) { "Encoder did not expose explicit writable YUV420 planes." }
        try {
            require(yuv.planes.size == 3 && yuv.width == format.width && yuv.height == format.height) {
                "Encoder YUV input differs from the exact profile geometry."
            }
            val plane = image.planes[0]
            val rgba = plane.buffer
            val origin = rgba.position()
            fun rgb(x: Int, y: Int): Int {
                val offset = origin + y * plane.rowStride + x * 4
                return ((rgba.get(offset).toInt() and 255) shl 16) or
                    ((rgba.get(offset + 1).toInt() and 255) shl 8) or (rgba.get(offset + 2).toInt() and 255)
            }
            fun put(p: Int, x: Int, y: Int, value: Int) {
                val target = yuv.planes[p]
                target.buffer.put(target.buffer.position() + y * target.rowStride + x * target.pixelStride, value.toByte())
            }
            for (y in 0 until format.height step 2) for (x in 0 until format.width step 2) {
                var cb = 0
                var cr = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val pixel = rgb(x + dx, y + dy)
                    val sample = visualRgbLimitedYuv(pixel)
                    put(0, x + dx, y + dy, sample shr 16 and 255)
                    cb += sample shr 8 and 255
                    cr += sample and 255
                }
                put(1, x / 2, y / 2, (cb + 2) / 4)
                put(2, x / 2, y / 2, (cr + 2) / 4)
            }
            if (acceptedFrames == 0) {
                val patches = (0..7).joinToString { patch ->
                    val x = ((patch % 4) * 2 + 1) * format.width / 8
                    val y = ((patch / 4) * 2 + 1) * format.height / 4
                    val pixel = rgb(x, y)
                    val sample = visualRgbLimitedYuv(pixel)
                    "$x,$y:rgb=${pixel.toString(16)}:bt709Yuv=${sample shr 16 and 255},${sample shr 8 and 255},${sample and 255}"
                }
                Log.i("CortoVisualColor", "ENCODER_EXPLICIT_INPUT codec=${native.name} nativeUs=$timeUs patches=$patches")
            }
            probe?.record(acceptedFrames, timeUs, native.name) { x, y ->
                require(x < format.width && y < format.height) { "Encoder diagnostic point is outside the actual input image." }
                fun get(p: Int, sx: Int, sy: Int): Int {
                    val target = yuv.planes[p]
                    return target.buffer.get(target.buffer.position() + sy * target.rowStride + sx * target.pixelStride).toInt() and 255
                }
                VisualEncoderPixel(x, y, rgb(x, y), get(0, x, y), get(1, x / 2, y / 2), get(2, x / 2, y / 2))
            }
        } finally { yuv.close() }
        if (closing.get()) return
        native.queueInputBuffer(index, 0, format.width * format.height * 3 / 2, timeUs, 0)
        acceptedFrames++
    }

    private fun awaitInput(): Int {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (!closing.get()) {
            val index = native.dequeueInputBuffer(10_000)
            if (index >= 0) return index
            check(SystemClock.elapsedRealtime() < deadline) { "Visual native encoder did not release its bounded input image." }
        }
        return -1
    }

    override fun signalEndOfInputStream() {
        checkFailure()
        check(handler.post {
            sourceEos = true
            try { pumpEnd() } catch (error: Throwable) { if (!closing.get()) failure.compareAndSet(null, error) }
        }) { "Visual encoder reader refused EOS." }
    }

    private fun pumpEnd() {
        if (!sourceEos || nativeEos || closing.get() || acceptedFrames != schedule.frameCount) return
        val index = awaitInput()
        if (index < 0) return
        native.queueInputBuffer(index, 0, 0, schedule.durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        nativeEos = true
    }

    override fun getInputFormat(): Format = format
    override fun getOutputFormat(): Format? { drain(); return output }
    override fun getOutputBuffer(): ByteBuffer? {
        drain()
        if (outputIndex < 0) return null
        return checkNotNull(native.getOutputBuffer(outputIndex)).apply {
            position(info.offset); limit(info.offset + info.size)
        }
    }
    override fun getOutputBufferInfo(): MediaCodec.BufferInfo? {
        drain()
        return if (outputIndex < 0) null else info
    }

    private fun drain() {
        checkFailure()
        if (outputEnded || outputIndex >= 0) return
        while (true) {
            val index = native.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val actual = native.outputFormat
                require(actual.getInteger(MediaFormat.KEY_WIDTH) == format.width &&
                    actual.getInteger(MediaFormat.KEY_HEIGHT) == format.height)
                val parsed = MediaFormatUtil.createFormatFromMediaFormat(actual)
                require(parsed.sampleMimeType == format.sampleMimeType)
                for ((key, expected) in listOf(
                    MediaFormat.KEY_COLOR_STANDARD to 1, MediaFormat.KEY_COLOR_TRANSFER to 3, MediaFormat.KEY_COLOR_RANGE to 2,
                )) {
                    if (actual.containsKey(key)) require(actual.getInteger(key) in setOf(0, expected)) {
                        "Native explicit-YUV encoder emitted contradictory color metadata: $key=${actual.getInteger(key)}."
                    }
                }
                require(parsed.initializationData.isNotEmpty())
                renderValidateSps(ByteBuffer.wrap(parsed.initializationData.first()), output = true)
                // Input samples are explicitly BT709 YUV; absent encoder tags are not a guessed Surface conversion.
                output = parsed.buildUpon().setColorInfo(ColorInfo.SDR_BT709_LIMITED).setRotationDegrees(0).build()
                continue
            }
            if (index < 0) return
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 || info.size == 0) {
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                native.releaseOutputBuffer(index, false)
                if (eos) { outputEnded = true; return }
                continue
            }
            outputIndex = index
            return
        }
    }

    override fun releaseOutputBuffer(render: Boolean) {
        check(!render) { "An encoder output sample cannot be rendered." }
        check(outputIndex >= 0)
        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        native.releaseOutputBuffer(outputIndex, false)
        outputIndex = -1
        if (eos) outputEnded = true
    }
    override fun releaseOutputBuffer(renderTimeUs: Long): Unit =
        throw UnsupportedOperationException("Encoder output uses encoded native sample buffers.")
    override fun isEnded(): Boolean { checkFailure(); return outputEnded && outputIndex < 0 }

    private fun checkFailure() {
        failure.get()?.let { error ->
            throw ExportException.createForCodec(error,
                ExportException.ERROR_CODE_ENCODING_FAILED, ExportException.CodecInfo(format.toString(), true, false, native.name))
        }
    }

    override fun release() {
        if (!closing.compareAndSet(false, true)) return
        var error: Throwable? = null
        fun attempt(action: () -> Unit) {
            try { action() } catch (failure: Throwable) { if (error == null) error = failure else error?.addSuppressed(failure) }
        }
        attempt { closeVisualReaderOnOwner(reader, handler) }
        thread.quitSafely()
        attempt { thread.join(TimeUnit.SECONDS.toMillis(30)); check(!thread.isAlive) { "Visual encoder reader still owns native images." } }
        attempt { native.stop() }
        attempt { native.release() }
        Log.i("CortoEncoder", "Explicit YUV input released: frames=$acceptedFrames expected=${schedule.frameCount} " +
            "sourceEos=$sourceEos nativeEos=$nativeEos outputEnded=$outputEnded")
        error?.let { SequenceRenderSession.poison(); throw it }
    }
}
