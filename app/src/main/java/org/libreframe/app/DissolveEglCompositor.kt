package org.libreframe.app

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal data class DissolveEglSnapshot(
    val currentInputs: Int,
    val peakInputs: Int,
    val currentTextures: Int,
    val peakTextures: Int,
    val currentSurfaces: Int,
    val peakSurfaces: Int,
    val currentSurfaceTextures: Int,
    val peakSurfaceTextures: Int,
    val currentContexts: Int,
    val peakContexts: Int,
    val callbackThreadAlive: Boolean,
    val closed: Boolean,
    val nativeCleanupUncertain: Boolean,
    val currentOverlayTextures: Int = 0,
    val peakOverlayTextures: Int = 0,
    val currentGraphicBitmaps: Int = 0,
    val peakGraphicBitmaps: Int = 0,
    val currentGraphicTextures: Int = 0,
    val peakGraphicTextures: Int = 0,
    val currentGraphicBitmapBytes: Long = 0,
    val peakGraphicBitmapBytes: Long = 0,
    val currentGraphicTextureBytes: Long = 0,
    val peakGraphicTextureBytes: Long = 0,
    val currentTitleBitmaps: Int = 0,
    val peakTitleBitmaps: Int = 0,
    val currentCaptionBitmaps: Int = 0,
    val peakCaptionBitmaps: Int = 0,
    val currentTextTextures: Int = 0,
    val peakTextTextures: Int = 0,
    val currentTextBitmapBytes: Long = 0,
    val peakTextBitmapBytes: Long = 0,
    val currentTextTextureBytes: Long = 0,
    val peakTextTextureBytes: Long = 0,
)

/** Unexposed 720p silent-video spike; codec ownership stays with the calling worker. */
internal class DissolveEglCompositor(
    private val width: Int,
    private val height: Int,
    private val isCancelled: () -> Boolean = { false },
    private val layeredVideo: Boolean = false,
) : AutoCloseable {
    private class Input(val sourceId: String) {
        var texture = 0
        var surfaceTexture: SurfaceTexture? = null
        var surface: Surface? = null
        val signal = Object()
        var available = 0L
        var consumed = 0L
        var actualTimestampNs: Long? = null
        val matrix = FloatArray(16)
    }

    private val worker = Thread.currentThread()
    private val inputs = LinkedHashMap<String, Input>(2)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderWindow: EGLSurface = EGL14.EGL_NO_SURFACE
    private var initializedDisplay = false
    private var linearSurfaceAttributes = intArrayOf(EGL14.EGL_NONE)
    @Volatile private var callbackThread: HandlerThread? = null
    @Volatile private var callbackHandler: Handler? = null
    private var program = 0
    private val shaders = ArrayList<Int>(2)
    private var positionAttribute = -1
    private var uvAttribute = -1
    private var samplerA = -1
    private var samplerB = -1
    private var matrixA = -1
    private var matrixB = -1
    private var weights = -1
    private var framebufferSrgbControl = false
    private var editingGraph: DissolveEditingGraph? = null
    private var rendered = false
    private var closing = false
    @Volatile private var state = DissolveEglSnapshot(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, false, false,
    )
    private val vertices = ByteBuffer.allocateDirect(16 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f,
            ))
            position(0)
        }

        fun configureEditingGraph(
            baseline: SequenceRenderPlan, graphicFiles: Map<String, File>, videoOverlay: VideoOverlay? = null,
        ) {
            checkUsable()
            check(!rendered && editingGraph == null) { "DISSOLVE_GRAPH_CONFIG: Configure the graph exactly once before rendering." }
            makeCurrent(pbuffer)
            val graph = DissolveEditingGraph(baseline, graphicFiles, isCancelled, ::updateEditingResources,
                videoOverlay, layeredVideo)
            editingGraph = graph
            graph.initialize()
        }

        /** Finalizes graph drawing, then checks every native ink proof with sequential bounded owners. */
        fun verifyEditingGraphProofs() {
            checkUsable()
            makeCurrent(pbuffer)
            editingGraph?.verifyProofsAndFinish()
        }

    init {
        require(width == 1280 && height == 720) {
            "DISSOLVE_EGL_PROFILE: Only the fixed landscape 1280x720 spike is approved."
        }
        try {
            checkCancelled()
            initializeEgl()
            initializeProgram()
            startCallbackThread()
            refreshSnapshot()
        } catch (error: Throwable) {
            try {
                close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
                // A failed constructor has no caller-visible handle to retain.
                SequenceRenderSession.poison(cleanup)
                SequenceRenderSession.retainPoisonedResources(listOf(this))
            }
            throw error
        }
    }

    fun createInput(sourceId: String): Surface {
        checkUsable()
        require(sourceId.isNotBlank() && sourceId !in inputs) {
            "DISSOLVE_INPUT_ID: Each decoder must have its explicit, distinct source ID."
        }
        check(inputs.size < (if (layeredVideo) 3 else 2)) { "DISSOLVE_INPUT_BOUND: Profile decoder input bound exceeded." }
        makeCurrent(pbuffer)
        val input = Input(sourceId)
        inputs[sourceId] = input
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        input.texture = names[0]
        refreshSnapshot()
        checkGl("allocate external texture")
        check(input.texture != 0) { "DISSOLVE_GL: No external texture was allocated." }
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        checkGl("configure external texture")
        input.surfaceTexture = SurfaceTexture(input.texture)
        refreshSnapshot()
        checkNotNull(input.surfaceTexture).apply {
            setDefaultBufferSize(width, height)
            setOnFrameAvailableListener({
                synchronized(input.signal) {
                    input.available++
                    input.signal.notifyAll()
                }
            }, checkNotNull(callbackHandler))
        }
        input.surface = Surface(checkNotNull(input.surfaceTexture))
        refreshSnapshot()
        return checkNotNull(input.surface)
    }

    /** Call only after releasing this decoder's requested target output with render=true. */
    fun latchInput(sourceId: String, expectedSourceTimeUs: Long): Long {
        checkUsable()
        val input = checkNotNull(inputs[sourceId]) { "DISSOLVE_INPUT_ID: Unknown source $sourceId." }
        val expectedNs = DissolveGlMath.sourceTimeNs(expectedSourceTimeUs)
        val deadline = SystemClock.elapsedRealtimeNanos() + WAIT_NS
        makeCurrent(pbuffer)
        while (true) {
            checkCancelled()
            synchronized(input.signal) {
                while (input.available == input.consumed) {
                    checkCancelled()
                    val remaining = deadline - SystemClock.elapsedRealtimeNanos()
                    check(remaining > 0) {
                        "DISSOLVE_FRAME_TIMEOUT: No actual SurfaceTexture frame for $sourceId/$expectedSourceTimeUs within 5000ms."
                    }
                    val waitNs = minOf(remaining, CANCEL_POLL_NS)
                    try {
                        input.signal.wait(waitNs / 1_000_000L, (waitNs % 1_000_000L).toInt())
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw CancellationException("DISSOLVE_CANCELLED: Frame wait interrupted.").apply {
                            initCause(interrupted)
                        }
                    }
                }
                input.consumed = input.available
            }
            check(SystemClock.elapsedRealtimeNanos() <= deadline) {
                "DISSOLVE_FRAME_TIMEOUT: SurfaceTexture frame arrived after the existing 5000ms limit."
            }
            val surfaceTexture = checkNotNull(input.surfaceTexture)
            surfaceTexture.updateTexImage()
            checkGl("latch $sourceId")
            val actualNs = surfaceTexture.timestamp
            check(actualNs >= 0) { "DISSOLVE_SOURCE_PTS: Negative SurfaceTexture timestamp." }
            if (DissolveGlMath.matchesSourceTime(actualNs, expectedNs)) {
                surfaceTexture.getTransformMatrix(input.matrix)
                input.actualTimestampNs = actualNs
                checkCancelled()
                return actualNs / 1_000L
            }
            // A delayed callback can describe the previous latch, never a substitute target.
            check(actualNs < expectedNs) {
                "DISSOLVE_SOURCE_PTS: $sourceId expected ${expectedNs}ns but latched ${actualNs}ns."
            }
            check(SystemClock.elapsedRealtimeNanos() < deadline) {
                "DISSOLVE_FRAME_TIMEOUT: Only stale frames arrived for $sourceId/$expectedSourceTimeUs."
            }
        }
    }

    fun attachEncoderSurface(surface: Surface) {
        checkUsable()
        check(encoderWindow == EGL14.EGL_NO_SURFACE) { "DISSOLVE_ENCODER_SURFACE: Already attached." }
        require(surface.isValid) { "DISSOLVE_ENCODER_SURFACE: Caller supplied an invalid Surface." }
        encoderWindow = EGL14.eglCreateWindowSurface(display, config, surface, linearSurfaceAttributes, 0)
        checkEgl(encoderWindow != EGL14.EGL_NO_SURFACE, "create encoder window")
        val actualWidth = IntArray(1)
        val actualHeight = IntArray(1)
        checkEgl(EGL14.eglQuerySurface(display, encoderWindow, EGL14.EGL_WIDTH, actualWidth, 0), "query encoder width")
        checkEgl(EGL14.eglQuerySurface(display, encoderWindow, EGL14.EGL_HEIGHT, actualHeight, 0), "query encoder height")
        check(actualWidth[0] == width && actualHeight[0] == height) {
            "DISSOLVE_ENCODER_SURFACE: Encoder geometry differs from the fixed canvas."
        }
    }

    /** Destroys the EGL wrapper only. The encoder Surface always belongs to the codec owner. */
    fun detachEncoderSurface() {
        checkWorker()
        if (encoderWindow == EGL14.EGL_NO_SURFACE) return
        try {
            makeCurrent(pbuffer)
            checkEgl(EGL14.eglDestroySurface(display, encoderWindow), "destroy encoder window")
            encoderWindow = EGL14.EGL_NO_SURFACE
        } catch (error: Throwable) {
            markUncertain()
            throw error
        }
    }

    fun render(frame: CrossDissolveFrame, capturePixels: Boolean): IntArray? {
        checkUsable()
        val presentationNs = DissolveGlMath.presentationTimeNs(frame.index, frame.projectTimeUs)
        require(frame.inputs.size in 1..2 && frame.inputs.map { it.sourceId }.distinct().size == frame.inputs.size) {
            "DISSOLVE_FRAME_INPUTS: One or two distinct explicit sources are required; no transparent fallback."
        }
        require(frame.inputs.all { it.weight.isFinite() && it.weight in 0.0..1.0 } &&
            kotlin.math.abs(frame.inputs.sumOf { it.weight } - 1.0) <= 1e-9) {
            "DISSOLVE_FRAME_WEIGHTS: Opaque normal weights must be finite, nonnegative, and sum to one."
        }
        val selected = frame.inputs.map { requested ->
            val input = checkNotNull(inputs[requested.sourceId]) {
                "DISSOLVE_INPUT_ID: No decoder input for ${requested.sourceId}."
            }
            val actualNs = checkNotNull(input.actualTimestampNs) {
                "DISSOLVE_SOURCE_PTS: ${requested.sourceId} has no actual latched frame."
            }
            check(DissolveGlMath.matchesSourceTime(actualNs, DissolveGlMath.sourceTimeNs(requested.sourceTimeUs))) {
                "DISSOLVE_SOURCE_PTS: ${requested.sourceId} texture does not contain the mapped source frame."
            }
            input
        }
        val a = selected[0]
        val b = selected.getOrElse(1) { a }
        val weightA = frame.inputs[0].weight.toFloat()
        val weightB = frame.inputs.getOrNull(1)?.weight?.toFloat() ?: 0f
        editingGraph?.prepareFrame(frame)
        return present(presentationNs, capturePixels) { draw(a, b, weightA, weightB, frame) }
    }

    fun renderVideoOverlay(frame: VideoOverlayFrame, capturePixels: Boolean): IntArray? {
        checkUsable()
        val graph = requireNotNull(editingGraph) { "VIDEO_OVERLAY_GRAPH_REQUIRED" }
        val selected = frame.inputs.associate { requested ->
            val input = checkNotNull(inputs[requested.role.name]) { "VIDEO_OVERLAY_ROLE: Missing independent decoder role." }
            require(DissolveGlMath.matchesSourceTime(checkNotNull(input.actualTimestampNs),
                DissolveGlMath.sourceTimeNs(requested.sourceTimeUs))) {
                "VIDEO_OVERLAY_SOURCE_PTS: Actual role texture differs from the original source PTS."
            }

            requested.role to input
        }
        val a = selected.getValue(VideoOverlayRole.BASE)
        // An inactive interval has zero alpha. Bind the valid base texture, never an unlatched OES image.
        val b = selected[VideoOverlayRole.OVERLAY] ?: a
        graph.prepareVideoOverlayFrame(frame)
        return present(DissolveGlMath.presentationTimeNs(frame.index, frame.projectTimeUs), capturePixels) {
            prepareDraw()
            graph.drawVideoOverlay(frame, a.texture, a.matrix, b.texture, b.matrix)
        }
    }

    fun renderLayeredVideo(frame: LayeredVideoFrame, capturePixels: Boolean): IntArray? {
        checkUsable()
        require(layeredVideo)
        val graph = requireNotNull(editingGraph) { "LAYERED_VIDEO_GRAPH_REQUIRED" }
        require(frame.inputs.size in 1..3 && frame.inputs.map { it.roleId }.distinct().size == frame.inputs.size &&
            frame.base.inputs.size in 1..2 &&
            frame.base.inputs.all { it.weight.isFinite() && it.weight in 0.0..1.0 } &&
            kotlin.math.abs(frame.base.inputs.sumOf { it.weight } - 1.0) <= 1e-9)
        val selected = frame.inputs.associate { requested ->
            val input = checkNotNull(inputs[requested.roleId]) { "LAYERED_VIDEO_ROLE: Missing independent decoder role." }
            require(DissolveGlMath.matchesSourceTime(checkNotNull(input.actualTimestampNs),
                DissolveGlMath.sourceTimeNs(requested.sourceTimeUs))) {
                "LAYERED_VIDEO_SOURCE_PTS: Actual role texture differs from the original indexed source PTS."
            }
            requested.roleId to input
        }
        val a = selected.getValue(layeredBaseRole(frame.base.inputs[0].sourceId))
        val b = frame.base.inputs.getOrNull(1)?.let { selected.getValue(layeredBaseRole(it.sourceId)) } ?: a
        val c = selected[frame.overlayRoleId] ?: a
        graph.prepareLayeredVideoFrame(frame)
        return present(DissolveGlMath.presentationTimeNs(frame.index, frame.projectTimeUs), capturePixels) {
            prepareDraw()
            graph.drawLayeredVideo(frame, a.texture, a.matrix, b.texture, b.matrix, c.texture, c.matrix)
        }
    }

    private fun present(presentationNs: Long, capturePixels: Boolean, drawFrame: () -> Unit): IntArray? {
        rendered = true
        var pixels: IntArray? = null
        if (capturePixels || encoderWindow == EGL14.EGL_NO_SURFACE) {
            makeCurrent(pbuffer)
            drawFrame()
            if (capturePixels) {
                checkCancelled()
                val rgba = ByteBuffer.allocateDirect(width * height * 4)
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
                checkGl("read actual pbuffer pixels")
                pixels = DissolveGlMath.topLeftArgb(rgba, width, height)
            }
        }
        if (encoderWindow != EGL14.EGL_NO_SURFACE) {
            checkCancelled()
            makeCurrent(encoderWindow)
            drawFrame()
            checkEgl(EGLExt.eglPresentationTimeANDROID(display, encoderWindow, presentationNs), "set canonical project presentation time")
            checkEgl(EGL14.eglSwapBuffers(display, encoderWindow), "submit encoded frame")
            checkCancelled()
        }
        return pixels
    }

    fun snapshot(): DissolveEglSnapshot =
        state.copy(callbackThreadAlive = callbackThread?.isAlive == true)

    override fun close() {
        checkWorker()
        if (state.closed) return
        check(!closing && !state.nativeCleanupUncertain) {
            "DISSOLVE_CLOSE_UNCERTAIN: Native ownership remains retained after an unacknowledged close."
        }
        closing = true
        var failure: Throwable? = null
        fun release(block: () -> Unit) {
            try {
                block()
                refreshSnapshot()
            } catch (error: Throwable) {
                markUncertain()
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        release { detachEncoderSurface() }
        var glReady = false
        if (context != EGL14.EGL_NO_CONTEXT && pbuffer != EGL14.EGL_NO_SURFACE) {
            release {
                makeCurrent(pbuffer)
                glReady = true
            }
        }
        inputs.values.forEach { input ->
            release {
                input.surfaceTexture?.setOnFrameAvailableListener(null)
            }
            release {
                input.surface?.release()
                input.surface = null
            }
            release {
                input.surfaceTexture?.release()
                input.surfaceTexture = null
            }
            if (input.texture != 0 && glReady) release {
                GLES20.glDeleteTextures(1, intArrayOf(input.texture), 0)
                checkGl("delete input texture")
                input.texture = 0
            }
        }
        if (glReady) {
            release { editingGraph?.close() }
            if (program != 0) release {
                GLES20.glDeleteProgram(program)
                checkGl("delete program")
                program = 0
            }
            shaders.toList().forEach { shader ->
                release {
                    GLES20.glDeleteShader(shader)
                    checkGl("delete shader")
                    shaders.remove(shader)
                }
            }
        }
        release { stopCallbackThread() }
        if (initializedDisplay) {
            release {
                checkEgl(EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT), "unbind context")
            }
            if (pbuffer != EGL14.EGL_NO_SURFACE) release {
                checkEgl(EGL14.eglDestroySurface(display, pbuffer), "destroy pbuffer")
                pbuffer = EGL14.EGL_NO_SURFACE
            }
            if (context != EGL14.EGL_NO_CONTEXT) release {
                checkEgl(EGL14.eglDestroyContext(display, context), "destroy context")
                context = EGL14.EGL_NO_CONTEXT
            }
            release { checkEgl(EGL14.eglReleaseThread(), "release EGL worker thread") }
            release {
                checkEgl(EGL14.eglTerminate(display), "terminate display")
                initializedDisplay = false
                display = EGL14.EGL_NO_DISPLAY
            }
        }
        refreshSnapshot()
        if (failure == null) release {
            check(state.currentInputs == 0 && state.currentContexts == 0 && callbackThread?.isAlive != true &&
                state.currentOverlayTextures == 0 && state.currentGraphicBitmaps == 0 &&
                state.currentTitleBitmaps == 0 && state.currentCaptionBitmaps == 0 &&
                state.currentTextBitmapBytes == 0L && state.currentTextTextureBytes == 0L &&
                encoderWindow == EGL14.EGL_NO_SURFACE && program == 0 && shaders.isEmpty()) {
                "DISSOLVE_CLOSE_UNCERTAIN: Native references remain."
            }
            state = state.copy(closed = true)
            inputs.clear()
        }
        closing = false
        failure?.let { throw it }
    }

    private fun initializeEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        checkEgl(display != EGL14.EGL_NO_DISPLAY, "get display")
        val versions = IntArray(2)
        checkEgl(EGL14.eglInitialize(display, versions, 0, versions, 1), "initialize display")
        initializedDisplay = true
        val extensions = checkNotNull(EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)).split(' ').toSet()
        check("EGL_ANDROID_recordable" in extensions && "EGL_ANDROID_presentation_time" in extensions) {
            "DISSOLVE_EGL_EXTENSIONS: Recordable surfaces and explicit presentation timestamps are required."
        }
        if ("EGL_KHR_gl_colorspace" in extensions) {
            linearSurfaceAttributes = intArrayOf(EGL_GL_COLORSPACE_KHR, EGL_GL_COLORSPACE_LINEAR_KHR, EGL14.EGL_NONE)
        }
        checkEgl(EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API), "bind OpenGL ES")
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        checkEgl(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0, EGL14.EGL_STENCIL_SIZE, 0,
            EGL14.EGL_SAMPLE_BUFFERS, 0,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
            EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        ), 0, configs, 0, 1, count, 0), "choose recordable RGBA8 ES2 config")
        check(count[0] > 0) { "DISSOLVE_EGL_CONFIG: No recordable RGBA8 pbuffer/window config." }
        config = checkNotNull(configs[0])
        listOf(EGL14.EGL_RED_SIZE, EGL14.EGL_GREEN_SIZE, EGL14.EGL_BLUE_SIZE, EGL14.EGL_ALPHA_SIZE).forEach {
            val size = IntArray(1)
            checkEgl(EGL14.eglGetConfigAttrib(display, config, it, size, 0), "verify RGBA8 config")
            check(size[0] == 8) { "DISSOLVE_EGL_CONFIG: Exactly eight bits per RGBA channel are required." }
        }
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        refreshSnapshot()
        checkEgl(context != EGL14.EGL_NO_CONTEXT, "create single ES2 context")
        val pbufferAttributes = intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height) +
            linearSurfaceAttributes
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, pbufferAttributes, 0)
        checkEgl(pbuffer != EGL14.EGL_NO_SURFACE, "create linear RGBA8 pbuffer")
        makeCurrent(pbuffer)
        val glExtensions = checkNotNull(GLES20.glGetString(GLES20.GL_EXTENSIONS)).split(' ').toSet()
        check("GL_OES_EGL_image_external" in glExtensions) {
            "DISSOLVE_GL_EXTENSIONS: External decoder textures are required."
        }
        framebufferSrgbControl = "GL_EXT_sRGB_write_control" in glExtensions
        val range = IntArray(2)
        val precision = IntArray(1)
        GLES20.glGetShaderPrecisionFormat(GLES20.GL_FRAGMENT_SHADER, GLES20.GL_HIGH_FLOAT, range, 0, precision, 0)
        checkGl("query fragment precision")
        check(precision[0] > 0) { "DISSOLVE_GL_PRECISION: Fragment highp is required for BT.709 transfer math." }
    }

    private fun initializeProgram() {
        fun shader(type: Int, source: String): Int {
            val name = GLES20.glCreateShader(type)
            check(name != 0) { "DISSOLVE_GL_SHADER: Shader allocation failed." }
            shaders += name
            GLES20.glShaderSource(name, source)
            GLES20.glCompileShader(name)
            val status = IntArray(1)
            GLES20.glGetShaderiv(name, GLES20.GL_COMPILE_STATUS, status, 0)
            checkGl("compile shader")
            check(status[0] == GLES20.GL_TRUE) { "DISSOLVE_GL_SHADER: ${GLES20.glGetShaderInfoLog(name)}" }
            return name
        }
        val vertex = shader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        program = GLES20.glCreateProgram()
        check(program != 0) { "DISSOLVE_GL_PROGRAM: Program allocation failed." }
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        checkGl("link program")
        check(status[0] == GLES20.GL_TRUE) { "DISSOLVE_GL_PROGRAM: ${GLES20.glGetProgramInfoLog(program)}" }
        positionAttribute = GLES20.glGetAttribLocation(program, "aPosition")
        uvAttribute = GLES20.glGetAttribLocation(program, "aUv")
        samplerA = GLES20.glGetUniformLocation(program, "uSourceA")
        samplerB = GLES20.glGetUniformLocation(program, "uSourceB")
        matrixA = GLES20.glGetUniformLocation(program, "uMatrixA")
        matrixB = GLES20.glGetUniformLocation(program, "uMatrixB")
        weights = GLES20.glGetUniformLocation(program, "uWeights")
        check(listOf(positionAttribute, uvAttribute, samplerA, samplerB, matrixA, matrixB, weights).all { it >= 0 }) {
            "DISSOLVE_GL_PROGRAM: A required shader attribute/uniform is missing."
        }
        checkGl("resolve shader uniforms")
    }

    private fun draw(a: Input, b: Input, weightA: Float, weightB: Float, frame: CrossDissolveFrame) {
        prepareDraw()
        editingGraph?.let {
            it.draw(frame, a.texture, a.matrix, b.texture, b.matrix, weightA, weightB)
            return
        }
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, a.texture)
        GLES20.glUniform1i(samplerA, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, b.texture)
        GLES20.glUniform1i(samplerB, 1)
        GLES20.glUniformMatrix4fv(matrixA, 1, false, a.matrix, 0)
        GLES20.glUniformMatrix4fv(matrixB, 1, false, b.matrix, 0)
        GLES20.glUniform2f(weights, weightA, weightB)
        vertices.position(0)
        GLES20.glVertexAttribPointer(positionAttribute, 2, GLES20.GL_FLOAT, false, 4 * Float.SIZE_BYTES, vertices)
        vertices.position(2)
        GLES20.glVertexAttribPointer(uvAttribute, 2, GLES20.GL_FLOAT, false, 4 * Float.SIZE_BYTES, vertices)
        GLES20.glEnableVertexAttribArray(positionAttribute)
        GLES20.glEnableVertexAttribArray(uvAttribute)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        checkGl("draw linear-light opaque dissolve")
    }

    private fun prepareDraw() {
        checkCancelled()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_DITHER)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        if (framebufferSrgbControl) GLES20.glDisable(GL_FRAMEBUFFER_SRGB_EXT)
        GLES20.glColorMask(true, true, true, true)
    }

    private fun makeCurrent(surface: EGLSurface) {
        checkEgl(EGL14.eglMakeCurrent(display, surface, surface, context), "make compositor target current")
    }

    private fun startCallbackThread() {
        val ready = CountDownLatch(1)
        val thread = object : HandlerThread("CortoDissolveFrames") {
            override fun onLooperPrepared() {
                callbackHandler = Handler(checkNotNull(android.os.Looper.myLooper()))
                ready.countDown()
            }
        }
        callbackThread = thread
        thread.start()
        val deadline = SystemClock.elapsedRealtimeNanos() + WAIT_NS
        while (true) {
            checkCancelled()
            val remaining = deadline - SystemClock.elapsedRealtimeNanos()
            check(remaining > 0) { "DISSOLVE_CALLBACK_START: Callback thread did not start within 5000ms." }
            try {
                if (ready.await(minOf(remaining, CANCEL_POLL_NS), TimeUnit.NANOSECONDS)) break
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancellationException("DISSOLVE_CANCELLED: Callback startup interrupted.").apply {
                    initCause(interrupted)
                }
            }
        }
    }

    private fun stopCallbackThread() {
        val thread = callbackThread ?: return
        thread.quitSafely()
        val deadline = System.nanoTime() + WAIT_NS
        var interrupted = Thread.interrupted()
        try {
            while (thread.isAlive) {
                val remaining = deadline - System.nanoTime()
                check(remaining > 0) { "DISSOLVE_CALLBACK_CLOSE: Callback thread did not acknowledge stop within 5000ms." }
                try {
                    thread.join(remaining / 1_000_000L, (remaining % 1_000_000L).toInt())
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            callbackHandler = null
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun refreshSnapshot() {
        val inputCount = inputs.values.count { it.texture != 0 || it.surfaceTexture != null || it.surface != null }
        val textureCount = inputs.values.count { it.texture != 0 }
        val surfaceCount = inputs.values.count { it.surface != null }
        val surfaceTextureCount = inputs.values.count { it.surfaceTexture != null }
        val contextCount = if (context == EGL14.EGL_NO_CONTEXT) 0 else 1
        state = state.copy(
            currentInputs = inputCount, peakInputs = maxOf(state.peakInputs, inputCount),
            currentTextures = textureCount, peakTextures = maxOf(state.peakTextures, textureCount),
            currentSurfaces = surfaceCount, peakSurfaces = maxOf(state.peakSurfaces, surfaceCount),
            currentSurfaceTextures = surfaceTextureCount,
            peakSurfaceTextures = maxOf(state.peakSurfaceTextures, surfaceTextureCount),
            currentContexts = contextCount, peakContexts = maxOf(state.peakContexts, contextCount),
            callbackThreadAlive = callbackThread?.isAlive == true,
        )
    }

    private fun updateEditingResources(overlay: DissolveEglSnapshot) {
        val original = state
        state = overlay.copy(
            currentInputs = original.currentInputs, peakInputs = original.peakInputs,
            currentTextures = original.currentTextures, peakTextures = original.peakTextures,
            currentSurfaces = original.currentSurfaces, peakSurfaces = original.peakSurfaces,
            currentSurfaceTextures = original.currentSurfaceTextures, peakSurfaceTextures = original.peakSurfaceTextures,
            currentContexts = original.currentContexts, peakContexts = original.peakContexts,
            callbackThreadAlive = original.callbackThreadAlive, closed = original.closed,
            nativeCleanupUncertain = original.nativeCleanupUncertain || overlay.nativeCleanupUncertain,
        )
    }

    private fun markUncertain() {
        state = state.copy(nativeCleanupUncertain = true)
    }

    private fun checkUsable() {
        checkWorker()
        check(!closing && !state.closed && !state.nativeCleanupUncertain) { "DISSOLVE_EGL_CLOSED: No admitted GL owner." }
        checkCancelled()
    }

    private fun checkWorker() {
        check(Thread.currentThread() === worker) { "DISSOLVE_GL_THREAD: All GL work and close must use the construction worker." }
    }

    private fun checkCancelled() {
        if (isCancelled() || Thread.currentThread().isInterrupted) {
            throw CancellationException("DISSOLVE_CANCELLED: Compositor operation cancelled.")
        }
    }

    private fun checkEgl(success: Boolean, action: String) {
        check(success) { "DISSOLVE_EGL: Failed to $action; EGL error 0x${EGL14.eglGetError().toString(16)}." }
    }

    private fun checkGl(action: String) {
        val error = GLES20.glGetError()
        check(error == GLES20.GL_NO_ERROR) { "DISSOLVE_GL: Failed to $action; GL error 0x${error.toString(16)}." }
    }

    private companion object {
        const val WAIT_NS = 5_000_000_000L
        const val CANCEL_POLL_NS = 100_000_000L
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val EGL_GL_COLORSPACE_KHR = 0x309D
        const val EGL_GL_COLORSPACE_LINEAR_KHR = 0x308A
        const val GL_FRAMEBUFFER_SRGB_EXT = 0x8DB9

        const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            uniform mat4 uMatrixA;
            uniform mat4 uMatrixB;
            varying vec2 vUvA;
            varying vec2 vUvB;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUvA = (uMatrixA * vec4(aUv, 0.0, 1.0)).xy;
                vUvB = (uMatrixB * vec4(aUv, 0.0, 1.0)).xy;
            }
        """

        // SurfaceTexture supplies transfer-encoded BT.709 RGB, not linear RGB or sRGB.
        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES uSourceA;
            uniform samplerExternalOES uSourceB;
            uniform vec2 uWeights;
            varying vec2 vUvA;
            varying vec2 vUvB;
            float inverse709(float e) {
                if (e < 0.081) return e / 4.5;
                return pow((e + 0.099) / 1.099, 1.0 / 0.45);
            }
            vec3 linear709(vec3 e) {
                return vec3(inverse709(e.r), inverse709(e.g), inverse709(e.b));
            }
            float forward709(float l) {
                if (l < 0.018) return 4.5 * l;
                return 1.099 * pow(l, 0.45) - 0.099;
            }
            void main() {
                vec3 a = linear709(texture2D(uSourceA, vUvA).rgb);
                vec3 b = linear709(texture2D(uSourceB, vUvB).rgb);
                vec3 l = a * uWeights.x + b * uWeights.y;
                vec3 e = vec3(forward709(l.r), forward709(l.g), forward709(l.b));
                gl_FragColor = vec4(clamp(e, 0.0, 1.0), 1.0);
            }
        """
    }
}

internal object DissolveGlMath {
    fun clipForInput(clips: List<SequenceClip>, input: CrossDissolveInput): SequenceClip =
        requireNotNull(clips.singleOrNull { it.id == input.clipId && it.sourceId == input.sourceId }) {
            "DISSOLVE_GRAPH_CLIP: Frame input must retain its exact clip/source identity."
        }

    fun sourceTimeNs(sourceTimeUs: Long): Long {
        require(sourceTimeUs >= 0) { "DISSOLVE_SOURCE_PTS: Source timestamps must be nonnegative." }
        return Math.multiplyExact(sourceTimeUs, 1_000L)
    }

    fun matchesSourceTime(actualNs: Long, expectedNs: Long): Boolean =
        actualNs >= 0 && expectedNs >= 0 &&
            if (actualNs >= expectedNs) actualNs - expectedNs <= 1_000L else expectedNs - actualNs <= 1_000L

    fun presentationTimeNs(index: Int, projectTimeUs: Long): Long {
        require(index in 0..300 && projectTimeUs == (index * 1_000_000L + 15L) / 30L) {
            "DISSOLVE_PROJECT_PTS: Output must remain on the canonical 30fps project clock."
        }
        return (index * 1_000_000_000L + 15L) / 30L
    }

    fun topLeftArgb(rgba: ByteBuffer, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0)
        val pixels = Math.multiplyExact(width, height)
        require(rgba.limit() == Math.multiplyExact(pixels, 4))
        return IntArray(pixels) { index ->
            val offset = ((height - 1 - index / width) * width + index % width) * 4
            val red = rgba.get(offset).toInt() and 255
            val green = rgba.get(offset + 1).toInt() and 255
            val blue = rgba.get(offset + 2).toInt() and 255
            val alpha = rgba.get(offset + 3).toInt() and 255
            (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
}
