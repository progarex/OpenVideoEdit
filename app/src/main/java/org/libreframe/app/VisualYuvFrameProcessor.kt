package org.libreframe.app

import android.content.Context
import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.OnInputFrameProcessedListener
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultVideoFrameProcessor
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/** Raw YUV bypasses decoder-Surface RGB conversions that can ignore the approved BT.709 matrix. */
@OptIn(markerClass = [UnstableApi::class])
internal class VisualYuvFrameProcessorFactory(private val plan: SequenceRenderPlan) : VideoFrameProcessor.Factory {
    override fun create(
        context: Context, debugViewProvider: DebugViewProvider, outputColorInfo: ColorInfo,
        renderFramesAutomatically: Boolean, listenerExecutor: Executor, listener: VideoFrameProcessor.Listener,
    ): VideoFrameProcessor {
        val gl = Executors.newSingleThreadScheduledExecutor { runnable -> Thread(runnable, "CortoVisualYuvGl") }
        var adapter: VisualYuvFrameProcessor? = null
        var native: VideoFrameProcessor? = null
        val observed = VisualFrameProcessorListener(listener,
            { _, _, _ -> checkNotNull(adapter).registered() },
            { timeUs -> checkNotNull(adapter).recordOutput(timeUs) })
        try {
            val delegate = DefaultVideoFrameProcessor.Factory.Builder()
                .setSdrWorkingColorSpace(DefaultVideoFrameProcessor.WORKING_COLOR_SPACE_LINEAR)
                .setExecutorService(gl).build()
                .create(context, debugViewProvider, outputColorInfo, renderFramesAutomatically, listenerExecutor, observed)
            native = delegate
            adapter = VisualYuvFrameProcessor(plan, delegate, gl, listenerExecutor, listener)
            return adapter
        } catch (error: Throwable) {
            try { native?.release() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            gl.shutdown()
            if (!gl.awaitTermination(30, TimeUnit.SECONDS)) {
                SequenceRenderSession.poison()
                error.addSuppressed(IllegalStateException("Failed YUV factory still owns its GL thread."))
            }
            throw error
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
private class VisualYuvFrameProcessor(
    plan: SequenceRenderPlan,
    private val delegate: VideoFrameProcessor,
    private val gl: ScheduledExecutorService,
    private val listenerExecutor: Executor,
    private val listener: VideoFrameProcessor.Listener,
) : VideoFrameProcessor by delegate {
    private data class Stream(
        val format: Format, val effects: List<Effect>, val generation: Long, val geometry: VisualSourceGeometry,
        val offsetToAddUs: Long,
    )
    private val sources = plan.sources
    private val lock = Any()
    private val streams = ArrayDeque<Stream>()
    private val closing = AtomicBoolean()
    private val admitted = AtomicBoolean()
    private val ready = AtomicBoolean()
    private val outputCount = AtomicInteger()
    private val trace = SequencePreviewDiagnosticTrace()
    private val textures = mutableSetOf<Int>()
    private val thread = HandlerThread("CortoVisualYuvRead").apply { start() }
    private val handler = Handler(thread.looper)
    private val rgba = ByteBuffer.allocateDirect(plan.sources.maxOf { it.width * it.height * 4 })
    private var generation = 0L
    private var active: Stream? = null
    private var deferred: Stream? = null
    private var queued = false
    private var endRequested = false
    private var endForwarded = false
    private var surfaceReady: Runnable? = null
    private var inputProcessed: OnInputFrameProcessedListener? = null
    private var refusal: String? = null
    private var reader: ImageReader

    init {
        val first = plan.sources.single { it.sourceId == plan.project.sequence.clips.first().sourceId }
        try { reader = createReader(first.width, first.height) } catch (error: Throwable) {
            thread.quitSafely()
            thread.join(30_000)
            if (thread.isAlive) SequenceRenderSession.poison()
            throw error
        }
        delegate.setOnInputFrameProcessedListener { texture, sync ->
            trace.record("texture.processed id=$texture sync=$sync")
            synchronized(lock) {
                if (textures.remove(texture)) GlUtil.deleteTexture(texture)
                queued = false
                admitted.set(false)
            }
            inputProcessed?.onInputFrameProcessed(texture, sync)
            forwardEndIfReady()
        }
    }

    private fun createReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2).also { images ->
            images.setOnImageAvailableListener({ available ->
                if (available !== synchronized(lock) { reader }) return@setOnImageAvailableListener
                while (!closing.get()) {
                    val image = try { available.acquireNextImage() } catch (error: IllegalStateException) {
                        if (closing.get()) return@setOnImageAvailableListener else throw error
                    } ?: break
                    image.use {
                        var timeUs = Long.MIN_VALUE
                        try {
                            val nativeNs = it.timestamp
                            timeUs = nativeNs / 1000L
                            process(it, nativeNs)
                        } catch (error: Exception) { fail(error, timeUs) }
                    }
                }
            }, handler)
        }

    override fun getInputSurface(): Surface = synchronized(lock) {
        trace.record("surface.get ${reader.width}x${reader.height} ready=${ready.get()}")
        reader.surface
    }

    override fun setOnInputSurfaceReadyListener(listener: Runnable) {
        synchronized(lock) { surfaceReady = listener }
        trace.record("surface.listener.set ready=${ready.get()}")
        armSurfaceReady()
    }

    private fun armSurfaceReady() {
        val callback = synchronized(lock) { surfaceReady } ?: return
        // Native Media3 runs this callback inline when registration opens. Dispatching it to the
        // listener executor can deadlock the asset loader that is waiting for this Surface.
        armVisualInputSurface(delegate, { synchronized(lock) { active != null && deferred == null } && !closing.get() }) {
                ready.set(true)
                trace.record("surface.ready.inline")
                callback.run()
        }
    }

    override fun setOnInputFrameProcessedListener(listener: OnInputFrameProcessedListener) {
        inputProcessed = listener
    }

    override fun registerInputStream(inputType: Int, format: Format, effects: List<Effect>, offsetToAddUs: Long) {
        trace.record("stream.request type=$inputType ${format.width}x${format.height} offset=$offsetToAddUs")
        if (inputType != VideoFrameProcessor.INPUT_TYPE_SURFACE) {
            val error = IllegalArgumentException("Visual YUV input requires explicit one-frame Surface admission; actual input type=$inputType.")
            Log.e("CortoVisualYuv", error.message, error)
            throw error
        }
        require(sequenceIsSdrColor(format.colorInfo) && format.pixelWidthHeightRatio == 1f) {
            "Visual YUV decoding requires the approved BT.709 limited-range SDR and square-pixel format."
        }
        require(format.width > 0 && format.height > 0 &&
            maxOf(format.width, format.height) <= 1920 && minOf(format.width, format.height) <= 1080 &&
            format.rotationDegrees in setOf(0, 90, 180, 270))
        val geometry = visualSourceGeometry(sources, format)
        val stream = Stream(format, effects.toList(), synchronized(lock) { generation }, geometry, offsetToAddUs)
        val waitForAdmittedFrame = synchronized(lock) {
            ready.set(false)
            if (admitted.get() && !queued) {
                check(deferred == null) { "More than one source registration is waiting for the admitted frame." }
                deferred = stream
                true
            } else false
        }
        if (waitForAdmittedFrame) {
            trace.record("stream.defer until admitted texture queued offset=$offsetToAddUs")
            return
        }
        submitStream(stream)
    }

    private fun submitStream(stream: Stream) {
        val geometry = stream.geometry
        val format = stream.format
        val previousReader = synchronized(lock) { reader }
        if (previousReader.width != geometry.width || previousReader.height != geometry.height) {
            require(!admitted.get()) { "Source geometry changed while an admitted frame still owns the reader." }
            closeVisualReaderOnOwner(previousReader, handler)
            val replacement = createReader(geometry.width, geometry.height)
            synchronized(lock) { reader = replacement }
        }
        synchronized(lock) {
            ready.set(false)
            endRequested = false
            endForwarded = false
            streams.addLast(stream)
            active = stream
        }
        trace.record("stream.submit coded=${geometry.width}x${geometry.height} rotation=${geometry.rotationDegrees} " +
            "decoder=${format.width}x${format.height}/${format.rotationDegrees} label=${format.label} offset=${stream.offsetToAddUs}")
        delegate.registerInputStream(VideoFrameProcessor.INPUT_TYPE_TEXTURE_ID,
            format.buildUpon().setWidth(geometry.orientedWidth)
                .setHeight(geometry.orientedHeight).setRotationDegrees(0).build(),
            stream.effects, stream.offsetToAddUs)
        synchronized(lock) { if (deferred === stream) deferred = null }
        armSurfaceReady()
    }

    fun registered() {
        val stream = synchronized(lock) {
            checkNotNull(streams.pollFirst()) { "Unexpected native texture stream registration." }.also { active = it }
        }
        ready.set(synchronized(lock) { deferred == null })
        trace.record("stream.registered")
        listener.onInputStreamRegistered(VideoFrameProcessor.INPUT_TYPE_SURFACE, stream.format, stream.effects)
    }

    override fun registerInputFrame(): Boolean {
        val pending = delegate.getPendingInputFrameCount()
        if (!ready.get() || closing.get() || pending >= 1) {
            val state = "admission.refused ready=${ready.get()} closing=${closing.get()} nativePending=$pending"
            synchronized(lock) { if (refusal != state) { trace.record(state); refusal = state } }
            return false
        }
        val accepted = admitted.compareAndSet(false, true)
        if (accepted) {
            synchronized(lock) { refusal = null }
            trace.record("admission.accepted")
        }
        return accepted
    }

    override fun getPendingInputFrameCount(): Int = max(if (admitted.get()) 1 else 0, delegate.getPendingInputFrameCount())

    private fun process(image: Image, nativeNs: Long) {
        val stream = synchronized(lock) { active } ?: throw IllegalStateException("YUV frame arrived before source registration.")
        if (stream.generation != synchronized(lock) { generation } || closing.get()) return
        require(admitted.get()) { "An unregistered native YUV frame arrived; no frame may be synthesized or substituted." }
        require(nativeNs >= 0 && nativeNs % 1000L == 0L) { "Decoder image has no integer-microsecond native timestamp." }
        val timeUs = nativeNs / 1000L
        val projectTimeUs = visualTextureTimeUs(timeUs, stream.offsetToAddUs)
        trace.record("image.native timeUs=$timeUs ${image.width}x${image.height}")
        require(timeUs in 0 until SequenceRenderLimits.DURATION_US) { "YUV decoder timestamp is not in the bounded native source clock." }
        val crop = image.cropRect
        val nativePlanes = image.planes
        require(crop.width() == stream.geometry.width && crop.height() == stream.geometry.height &&
            image.format == ImageFormat.YUV_420_888 && nativePlanes.size == 3) { "Native YUV image geometry differs from the approved source." }
        val width = stream.geometry.orientedWidth
        val height = stream.geometry.orientedHeight
        require(width * height * 4 <= rgba.capacity())
        val started = SystemClock.elapsedRealtime()
        val planes = nativePlanes.map { VisualYuvPlane(it.buffer, it.rowStride, it.pixelStride) }
        if (!convertVisualYuvToRgba(planes, crop.left, crop.top, crop.width(), crop.height(),
                stream.geometry.rotationDegrees, rgba) {
                closing.get() || stream.generation != synchronized(lock) { generation }
            }) return
        trace.record("image.converted nativeUs=$timeUs elapsedMs=${SystemClock.elapsedRealtime() - started} " +
            "planes=${planes.map { "${it.rowStride}/${it.pixelStride}" }}")
        gl.execute {
            if (closing.get() || stream.generation != synchronized(lock) { generation }) return@execute
            try {
                trace.record("texture.upload.begin nativeUs=$timeUs ${width}x$height")
                val texture = GlUtil.createTexture(width, height, false)
                synchronized(lock) { textures += texture }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
                GlUtil.checkGlError()
                check(delegate.queueInputTexture(texture, projectTimeUs)) { "Native texture input refused the sole admitted YUV frame." }
                trace.record("texture.queued id=$texture nativeUs=$timeUs offset=${stream.offsetToAddUs} projectUs=$projectTimeUs")
                synchronized(lock) { queued = true }
                forwardEndIfReady()
                val next = synchronized(lock) { deferred }
                if (next != null) submitStream(next)
            } catch (error: Exception) { fail(error, timeUs) }
        }
    }

    override fun signalEndOfInput() {
        trace.record("eos.request admitted=${admitted.get()}")
        synchronized(lock) { endRequested = true }
        forwardEndIfReady()
    }

    private fun forwardEndIfReady() {
        val forward = synchronized(lock) {
            if (endRequested && !endForwarded && (!admitted.get() || queued)) {
                endForwarded = true
                true
            } else false
        }
        if (forward && !closing.get()) {
            trace.record("eos.forward")
            delegate.signalEndOfInput()
        }
    }

    override fun flush() {
        trace.record("flush.begin")
        synchronized(lock) { generation++; queued = false; endRequested = false; endForwarded = false; deferred = null }
        val drained = java.util.concurrent.CountDownLatch(1)
        handler.post {
            while (true) {
                val image = reader.acquireNextImage() ?: break
                image.close()
            }
            drained.countDown()
        }
        check(drained.await(30, TimeUnit.SECONDS)) { "Native YUV reader did not acknowledge flush." }
        delegate.flush()
        synchronized(lock) { active = active?.copy(generation = generation) }
        admitted.set(false)
        trace.record("flush.end")
    }

    fun recordOutput(timeUs: Long) {
        outputCount.incrementAndGet()
        trace.record("output.native timeUs=$timeUs")
    }

    override fun release() {
        if (!closing.compareAndSet(false, true)) return
        val state = synchronized(lock) {
            "Native release outputs=${outputCount.get()} admitted=${admitted.get()} queued=$queued " +
                "endRequested=$endRequested endForwarded=$endForwarded ready=${ready.get()} pendingStreams=${streams.size}"
        }
        Log.i("CortoVisualYuv", state + ":\n" + trace.snapshot().joinToString("\n"))
        var failure: Throwable? = null
        fun attempt(action: () -> Unit) {
            try { action() } catch (error: Throwable) {
                if (failure == null) failure = error else failure?.addSuppressed(error)
            }
        }
        attempt { closeVisualReaderOnOwner(reader, handler) }
        thread.quitSafely()
        attempt {
            thread.join(30_000)
            check(!thread.isAlive) { "YUV reader thread still owns native frames." }
        }
        attempt {
            gl.submit {
                synchronized(lock) { textures.forEach(GlUtil::deleteTexture); textures.clear() }
            }.get(30, TimeUnit.SECONDS)
            delegate.release()
        }
        gl.shutdown()
        attempt { check(gl.awaitTermination(30, TimeUnit.SECONDS)) { "Visual YUV GL thread still owns resources." } }
        failure?.let { SequenceRenderSession.poison(); throw it }
    }

    private fun fail(error: Exception, timeUs: Long) {
        trace.record("FAIL ${error.javaClass.simpleName}: ${error.message}")
        if (!closing.get()) listenerExecutor.execute { listener.onError(VideoFrameProcessingException.from(error, timeUs)) }
    }
}

internal fun visualYuvRgb(y: Int, cb: Int, cr: Int): Int {
    val luma = (y - 16) / 219.0
    val u = (cb - 128) / 224.0
    val v = (cr - 128) / 224.0
    fun channel(value: Double) = (value.coerceIn(0.0, 1.0) * 255).roundToInt()
    return (channel(luma + 1.5748 * v) shl 16) or
        (channel(luma - 0.187324 * u - 0.468124 * v) shl 8) or channel(luma + 1.8556 * u)
}

@OptIn(markerClass = [UnstableApi::class])
internal fun armVisualInputSurface(
    delegate: VideoFrameProcessor, hasActiveStream: () -> Boolean, onReady: () -> Unit,
) {
    delegate.setOnInputSurfaceReadyListener { if (hasActiveStream()) onReady() }
}

/** Texture input expects the complete composition clock; native Image timestamps remain untouched. */
internal fun visualTextureTimeUs(nativeItemTimeUs: Long, offsetToAddUs: Long): Long =
    Math.addExact(nativeItemTimeUs, offsetToAddUs)

/** Close only after earlier callbacks have relinquished their Images on this same owner thread. */
internal fun closeVisualReaderOnOwner(reader: ImageReader, handler: Handler) {
    if (Looper.myLooper() == handler.looper) {
        reader.close()
        return
    }
    val done = java.util.concurrent.CountDownLatch(1)
    val failure = AtomicReference<Throwable?>()
    check(handler.post {
        try { reader.close() } catch (error: Throwable) { failure.set(error) } finally { done.countDown() }
    }) { "YUV owner thread refused reader close." }
    check(done.await(30, TimeUnit.SECONDS)) { "YUV owner did not acknowledge reader close." }
    failure.get()?.let { throw it }
}
