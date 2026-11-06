package org.libreframe.app

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Opt-in ink/visual graph; all methods execute on the compositor's already-current GL worker. */
internal class DissolveEditingGraph(
    private val plan: SequenceRenderPlan,
    graphicFiles: Map<String, File>,
    private val isCancelled: () -> Boolean,
    private val report: (DissolveEglSnapshot) -> Unit,
    private val videoOverlay: VideoOverlay? = null,
    private val layeredVideo: Boolean = false,
) : AutoCloseable {
    private class GraphicInk(val asset: GraphicAsset, val file: File) {
        var raster: GraphicRaster? = null
        var texture = 0
        var textureBudget = false
        var bitmapBytes = 0L
        val pixels: Long get() = asset.width.toLong() * asset.height
    }

    private class TextInk(val caption: Boolean) {
        var id: String? = null
        var raster: TitleRaster? = null
        var bitmapOwner: Closeable? = null
        var textureOwner: Closeable? = null
        var texture = 0
    }

    private val canvas = plan.project.sequence.canvas ?: CanvasVisual()
    private val files = graphicFiles.toMap()
    private val graphics = plan.project.sequence.graphicAssets.map {
        GraphicInk(it, checkNotNull(files[it.id]) { "DISSOLVE_GRAPH_PNG: No staged file for ${it.id}." })
    }
    private val layers = plan.project.sequence.graphicOverlays
    private val graphicGeometry = layers.map { layer ->
        val asset = plan.project.sequence.graphicAssets.single { it.id == layer.assetId }
        GraphicGeometry(asset.width, asset.height, 1280, 720, layer)
    }
    private val geometry = plan.project.sequence.clips.associate { clip ->
        clip.id to VisualGeometry(1280, 720, canvas, clip.visual)
    }
    private val title = TextInk(false)
    private val caption = TextInk(true)
    private val trace = SequenceRenderSession.currentTrace()
    private var program = 0
    private val shaders = ArrayList<Int>(2)
    private val uniforms = HashMap<String, Int>()
    private var positionAttribute = -1
    private var initialized = false
    private var finished = false
    private var closed = false
    private var uncertain = false
    private var metrics = DissolveEglSnapshot(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, false, false)
    private val vertices = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    init {
        require(plan.profile == SequenceRenderProfile.P720P30_V1 && canvas.aspect == CanvasAspect.LANDSCAPE &&
            (if (layeredVideo) videoOverlay != null && plan.sources.size in 1..2
                else plan.sources.size == (if (videoOverlay == null) 2 else 1)) &&
            plan.sources.all { it.width == 1280 && it.height == 720 && it.rotationDegrees == 0 } &&
            plan.project.sequence.clips.all { it.speed == ClipSpeed.NORMAL }) {
            "DISSOLVE_GRAPH_PROFILE: Only the existing upright two-source landscape 720p30 NORMAL graph is approved."
        }
        require(files.keys == plan.project.sequence.graphicAssets.map { it.id }.toSet()) {
            "DISSOLVE_GRAPH_PNG: The complete qualified asset set, including hidden/zero-alpha assets, is required."
        }
    }

    fun initialize() {
        check(!initialized && !closed)
        checkExportCancellation(isCancelled)
        val limit = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_IMAGE_UNITS, limit, 0)
        require(limit[0] >= (if (layeredVideo) 8 else 7)) { "DISSOLVE_GRAPH_GL_PROFILE: Insufficient fragment texture units." }
        GLES20.glGetIntegerv(GLES20.GL_MAX_FRAGMENT_UNIFORM_VECTORS, limit, 0)
        require(limit[0] >= (if (layeredVideo) 52 else 40)) { "DISSOLVE_GRAPH_GL_PROFILE: Insufficient fragment uniform vectors." }
        checkGl("query editing graph limits")
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER,
            if (layeredVideo) LAYERED_FRAGMENT else if (videoOverlay == null) FRAGMENT else PIP_FRAGMENT)
        program = GLES20.glCreateProgram()
        check(program != 0) { "DISSOLVE_GRAPH_GL: No shader program was allocated." }
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, limit, 0)
        checkGl("link editing graph")
        check(limit[0] == GLES20.GL_TRUE) { "DISSOLVE_GRAPH_GL: ${GLES20.glGetProgramInfoLog(program)}" }
        positionAttribute = GLES20.glGetAttribLocation(program, "aPosition")
        check(positionAttribute >= 0)
        listOf("uSourceA", "uSourceB", "uMatrixA", "uMatrixB", "uInverseA", "uInverseB",
            "uCropA", "uCropB", "uAdjustA", "uAdjustB", "uBackground",
            "uImage0", "uImage1", "uImage2", "uBox0", "uBox1", "uBox2",
            "uRotation0", "uRotation1", "uRotation2", "uAlpha0", "uAlpha1", "uAlpha2",
            "uCaption", "uTitle", "uTextVisible").forEach { name ->
            uniforms[name] = GLES20.glGetUniformLocation(program, name).also {
                check(it >= 0) { "DISSOLVE_GRAPH_GL: Required uniform $name is unavailable." }
            }
        }
        (if (layeredVideo) listOf("uWeights", "uPipBox", "uPipAlpha", "uSourceC", "uMatrixC",
            "uInverseC", "uCropC", "uAdjustC")
            else if (videoOverlay == null) listOf("uWeights") else listOf("uPipBox", "uPipAlpha")).forEach { name ->
            uniforms[name] = GLES20.glGetUniformLocation(program, name).also { check(it >= 0) }
        }
        checkGl("resolve editing graph uniforms")
        graphics.forEach { ink ->
            loadGraphic(ink)
            GraphicRasterBudget.acquireTexture(ink.pixels)
            ink.textureBudget = true
            refreshMetrics()
            upload(checkNotNull(ink.raster).bitmap) { ink.texture = it; refreshMetrics() }
        }
        plan.project.sequence.staticTitle?.let { loadText(title, it, checkNotNull(plan.titleProof)) }
        initialized = true
    }

    fun prepareFrame(frame: CrossDissolveFrame) {
        require(videoOverlay == null)
        check(initialized && !finished && !closed && !uncertain) { "DISSOLVE_GRAPH_CLOSED: Graph cannot render." }
        checkExportCancellation(isCancelled)
        require(frame.index in 0 until plan.schedule.frameCount)
        frame.inputs.forEach { input ->
            DissolveGlMath.clipForInput(plan.project.sequence.clips, input)
        }
        prepareInk(frame.index)
    }

    fun prepareVideoOverlayFrame(frame: VideoOverlayFrame) {
        check(initialized && !finished && !closed && !uncertain)
        checkExportCancellation(isCancelled)
        require(videoOverlay != null && frame.index in 0 until plan.schedule.frameCount &&
            frame.base.clipId == plan.project.sequence.clips.single().id &&
            (frame.overlay == null || frame.overlay.clipId == videoOverlay.id))
        prepareInk(frame.index)
    }

    fun prepareLayeredVideoFrame(frame: LayeredVideoFrame) {
        check(initialized && !finished && !closed && !uncertain)
        checkExportCancellation(isCancelled)
        require(layeredVideo && videoOverlay != null && frame.index in 0 until plan.schedule.frameCount &&
            (frame.overlay == null || frame.overlay.clipId == videoOverlay.id))
        frame.base.inputs.forEach { DissolveGlMath.clipForInput(plan.project.sequence.clips, it) }
        prepareInk(frame.index)
    }

    private fun prepareInk(index: Int) {
        val track = plan.captionTrack
        val cue = track?.activeAt(renderFrameTimeUs(index))
        if (cue?.id != caption.id) {
            closeText(caption)
            if (cue != null) {
                val expected = checkNotNull(plan.captionProof).cues.single { it.cueId == cue.id }.titleProof
                loadText(caption, cue.asTitle(checkNotNull(track).style), expected)
                caption.id = cue.id
            }
        }
    }

    fun draw(
        frame: CrossDissolveFrame,
        textureA: Int, transformA: FloatArray,
        textureB: Int, transformB: FloatArray,
        weightA: Float, weightB: Float,
    ) {
        check(initialized && !finished && !closed && !uncertain)
        checkExportCancellation(isCancelled)
        GLES20.glUseProgram(program)
        bindSource(0, textureA, "A", transformA, frame.inputs[0])
        bindSource(1, textureB, "B", transformB, frame.inputs.getOrElse(1) { frame.inputs[0] })
        val background = VisualColor.background(canvas.rgb)
        GLES20.glUniform3fv(uniform("uBackground"), 1, background, 0)
        GLES20.glUniform2f(uniform("uWeights"), weightA, weightB)
        drawInk(frame.index)
    }

    fun drawVideoOverlay(
        frame: VideoOverlayFrame, textureA: Int, transformA: FloatArray,
        textureB: Int, transformB: FloatArray,
    ) {
        val node = requireNotNull(videoOverlay)
        check(initialized && !finished && !closed && !uncertain)
        checkExportCancellation(isCancelled)
        GLES20.glUseProgram(program)
        val clip = plan.project.sequence.clips.single()
        require(clip.id == frame.base.clipId && clip.sourceId == frame.base.sourceId)
        bindSourceGeometry(0, textureA, "A", transformA, geometry.getValue(clip.id).inverseMatrix(),
            geometry.getValue(clip.id).let { floatArrayOf(it.cropLeft.toFloat(), it.cropTop.toFloat(),
                it.cropRight.toFloat(), it.cropBottom.toFloat()) },
            floatArrayOf(clip.visual.exposureEv.toFloat(), clip.visual.contrast.toFloat(), clip.visual.saturation.toFloat()))
        val scale = node.sizeFraction
        bindSourceGeometry(1, textureB, "B", transformB, VideoOverlayGeometry(node).inverseMatrix(),
            floatArrayOf(0f, 0f, 1280f, 720f), floatArrayOf(0f, 1f, 1f))
        GLES20.glUniform3fv(uniform("uBackground"), 1, VisualColor.background(canvas.rgb), 0)
        GLES20.glUniform4f(uniform("uPipBox"), node.centerX.toFloat(), node.centerY.toFloat(),
            scale.toFloat(), scale.toFloat())
        GLES20.glUniform1f(uniform("uPipAlpha"),
            if (frame.overlay != null && node.visible) node.opacity.toFloat() else 0f)
        drawInk(frame.index)
    }

    fun drawLayeredVideo(
        frame: LayeredVideoFrame, textureA: Int, transformA: FloatArray,
        textureB: Int, transformB: FloatArray, textureC: Int, transformC: FloatArray,
    ) {
        check(layeredVideo && initialized && !finished && !closed && !uncertain)
        checkExportCancellation(isCancelled)
        val node = requireNotNull(videoOverlay)
        GLES20.glUseProgram(program)
        bindSource(0, textureA, "A", transformA, frame.base.inputs[0])
        bindSource(1, textureB, "B", transformB, frame.base.inputs.getOrElse(1) { frame.base.inputs[0] })
        bindSourceGeometry(2, textureC, "C", transformC, VideoOverlayGeometry(node).inverseMatrix(),
            floatArrayOf(0f, 0f, 1280f, 720f), floatArrayOf(0f, 1f, 1f))
        GLES20.glUniform3fv(uniform("uBackground"), 1, VisualColor.background(canvas.rgb), 0)
        GLES20.glUniform2f(uniform("uWeights"), frame.base.inputs[0].weight.toFloat(),
            frame.base.inputs.getOrNull(1)?.weight?.toFloat() ?: 0f)
        GLES20.glUniform4f(uniform("uPipBox"), node.centerX.toFloat(), node.centerY.toFloat(),
            node.sizeFraction.toFloat(), node.sizeFraction.toFloat())
        GLES20.glUniform1f(uniform("uPipAlpha"),
            if (frame.overlay != null && node.visible) node.opacity.toFloat() else 0f)
        drawInk(frame.index)
    }

    private fun drawInk(index: Int) {
        val legacyTimeUs = if (layeredVideo) renderFrameTimeUs(index) else plan.schedule.frame(index).projectTimeUs
        repeat(GraphicLimits.ASSETS) { i ->
            val layer = layers.getOrNull(i)
            val box = graphicGeometry.getOrNull(i)
            val texture = layer?.let { node -> graphics.single { it.asset.id == node.assetId }.texture } ?: 0
            check(layer == null || texture != 0) { "DISSOLVE_GRAPH_PNG: A qualified layer has no owned texture." }
            bindRgba((if (layeredVideo) 3 else 2) + i, uniform("uImage$i"), texture)
            GLES20.glUniform4f(uniform("uBox$i"),
                box?.centerX?.toFloat() ?: .5f, box?.centerY?.toFloat() ?: .5f,
                box?.width?.toFloat() ?: 1f, box?.height?.toFloat() ?: 1f)
            GLES20.glUniform1f(uniform("uRotation$i"), (layer?.rotationDegrees ?: 0) / 90f)
            GLES20.glUniform1f(uniform("uAlpha$i"),
                if (layer != null && graphicVisibleAt(layer, legacyTimeUs)) layer.opacity.toFloat() else 0f)
        }
        val captionVisible = caption.id != null
        val titleVisible = plan.project.sequence.staticTitle?.visibleAt(legacyTimeUs) == true
        check(!captionVisible || caption.texture != 0) { "DISSOLVE_GRAPH_CAPTION: Active cue texture is missing." }
        check(!titleVisible || title.texture != 0) { "DISSOLVE_GRAPH_TITLE: Existing title texture is missing." }
        // Zero bindings are never sampled: absent nodes/gaps have explicit zero visibility.
        bindRgba(if (layeredVideo) 6 else 5, uniform("uCaption"), caption.texture)
        bindRgba(if (layeredVideo) 7 else 6, uniform("uTitle"), title.texture)
        GLES20.glUniform2f(uniform("uTextVisible"), if (captionVisible) 1f else 0f, if (titleVisible) 1f else 0f)
        vertices.position(0)
        GLES20.glVertexAttribPointer(positionAttribute, 2, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glEnableVertexAttribArray(positionAttribute)
        checkGl("bind editing graph")
        // OES_EGL_image_external specifies validation of actual bound image-unit and hidden YUV-uniform costs.
        GLES20.glValidateProgram(program)
        checkGl("validate bound editing graph")
        val valid = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_VALIDATE_STATUS, valid, 0)
        checkGl("query editing graph validation status")
        check(valid[0] == GLES20.GL_TRUE) { "DISSOLVE_GRAPH_GL_PROFILE: ${GLES20.glGetProgramInfoLog(program)}" }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        checkGl("draw visual dissolve and ordered ink")
    }

    fun verifyProofsAndFinish() {
        check(initialized && !finished && !closed && !uncertain)
        finished = true
        closeInks()
        graphics.forEach { ink ->
            try { loadGraphic(ink) } finally { closeGraphic(ink) }
        }
        plan.project.sequence.staticTitle?.let {
            try { rasterText(title, it, checkNotNull(plan.titleProof)) } finally { closeText(title) }
        }
        plan.captionTrack?.let { track ->
            track.cues.forEach { cue ->
                val expected = checkNotNull(plan.captionProof).cues.single { it.cueId == cue.id }.titleProof
                try { rasterText(caption, cue.asTitle(track.style), expected) } finally { closeText(caption) }
            }
        }
    }

    private fun bindSource(unit: Int, texture: Int, suffix: String, transform: FloatArray, input: CrossDissolveInput) {
        val clip = DissolveGlMath.clipForInput(plan.project.sequence.clips, input)
        val box = geometry.getValue(clip.id)
        bindSourceGeometry(unit, texture, suffix, transform, box.inverseMatrix(),
            floatArrayOf(box.cropLeft.toFloat(), box.cropTop.toFloat(), box.cropRight.toFloat(), box.cropBottom.toFloat()),
            floatArrayOf(clip.visual.exposureEv.toFloat(), clip.visual.contrast.toFloat(), clip.visual.saturation.toFloat()))
    }

    private fun bindSourceGeometry(
        unit: Int, texture: Int, suffix: String, transform: FloatArray,
        inverse: FloatArray, crop: FloatArray, adjust: FloatArray,
    ) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        // Decode four nearest texels before bilinear geometry filtering, never interpolate encoded RGB.
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glUniform1i(uniform("uSource$suffix"), unit)
        GLES20.glUniformMatrix4fv(uniform("uMatrix$suffix"), 1, false, transform, 0)
        GLES20.glUniformMatrix3fv(uniform("uInverse$suffix"), 1, false, inverse, 0)
        GLES20.glUniform4fv(uniform("uCrop$suffix"), 1, crop, 0)
        GLES20.glUniform3fv(uniform("uAdjust$suffix"), 1, adjust, 0)
    }

    private fun bindRgba(unit: Int, sampler: Int, texture: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(sampler, unit)
    }

    private fun loadGraphic(ink: GraphicInk) {
        check(ink.raster == null)
        try {
            ParcelFileDescriptor.open(ink.file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                ink.raster = verifiedGraphicRaster(descriptor.fileDescriptor, ink.asset,
                    plan.graphicProofs.single { it.assetId == ink.asset.id }, isCancelled)
                ink.bitmapBytes = checkNotNull(ink.raster).bitmap.allocationByteCount.toLong()
            }
        } finally {
            refreshMetrics()
        }
    }

    private fun rasterText(ink: TextInk, text: StaticTitle, expected: TitleRenderProof) {
        check(ink.bitmapOwner == null && ink.raster == null)
        ink.bitmapOwner = TextOverlayResources.acquire(ink.caption, false, 1280, 720, trace)
        refreshMetrics()
        ink.raster = StaticTitleLayout.rasterize(text, canvas, isCancelled)
        refreshMetrics()
        require(checkNotNull(ink.raster).proof == expected) {
            "DISSOLVE_GRAPH_FONT_CHANGED: Native ${if (ink.caption) "caption" else "title"} layout/font/raster changed; no fallback."
        }
    }

    private fun loadText(ink: TextInk, text: StaticTitle, expected: TitleRenderProof) {
        rasterText(ink, text, expected)
        ink.textureOwner = TextOverlayResources.acquire(ink.caption, true, 1280, 720, trace)
        refreshMetrics()
        upload(checkNotNull(ink.raster).bitmap) { ink.texture = it; refreshMetrics() }
    }

    private fun upload(bitmap: Bitmap, retain: (Int) -> Unit) {
        require(bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.colorSpace?.isSrgb == true &&
            (!bitmap.hasAlpha() || bitmap.isPremultiplied)) {
            "DISSOLVE_GRAPH_INK_PROFILE: Only the qualified premultiplied 8-bit sRGB raster is accepted."
        }
        checkExportCancellation(isCancelled)
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        retain(names[0])
        checkGl("allocate ink texture")
        check(names[0] != 0) { "DISSOLVE_GRAPH_GL: Ink texture allocation failed." }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, names[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        checkGl("upload native premultiplied sRGB ink")
    }

    private fun closeGraphic(ink: GraphicInk) = releaseInk {
        if (ink.texture != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(ink.texture), 0)
            checkGl("delete graphic texture")
            ink.texture = 0
            refreshMetrics()
        }
        if (ink.textureBudget) {
            GraphicRasterBudget.releaseTexture(ink.pixels)
            ink.textureBudget = false
            refreshMetrics()
        }
        ink.raster?.close()
        ink.raster = null
    }

    private fun closeText(ink: TextInk) = releaseInk {
        if (ink.texture != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(ink.texture), 0)
            checkGl("delete text texture")
            ink.texture = 0
            refreshMetrics()
        }
        ink.textureOwner?.close()
        ink.textureOwner = null
        ink.raster?.close()
        ink.raster = null
        ink.bitmapOwner?.close()
        ink.bitmapOwner = null
        ink.id = null
    }

    private inline fun releaseInk(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            uncertain = true
            throw error
        } finally {
            refreshMetrics()
        }
    }

    private fun closeInks() {
        var failure: Throwable? = null
        fun release(block: () -> Unit) {
            try { block() } catch (error: Throwable) {
                uncertain = true
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            } finally { refreshMetrics() }
        }
        release { closeText(caption) }
        release { closeText(title) }
        graphics.forEach { release { closeGraphic(it) } }
        failure?.let { throw it }
    }

    override fun close() {
        if (closed) return
        check(!uncertain) { "DISSOLVE_GRAPH_CLOSE_UNCERTAIN: Native ink references remain retained." }
        var failure: Throwable? = null
        try { closeInks() } catch (error: Throwable) { failure = error }
        fun release(block: () -> Unit) {
            try { block() } catch (error: Throwable) {
                uncertain = true
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            } finally { refreshMetrics() }
        }
        if (program != 0) release {
            GLES20.glDeleteProgram(program)
            checkGl("delete editing program")
            program = 0
        }
        shaders.toList().forEach { shader ->
            release {
                GLES20.glDeleteShader(shader)
                checkGl("delete editing shader")
                shaders.remove(shader)
            }
        }
        failure?.let { throw it }
        closed = true
    }

    private fun refreshMetrics() {
        val graphicBitmaps = graphics.count { it.raster != null }
        val graphicTextures = graphics.count { it.texture != 0 || it.textureBudget }
        val bitmapBytes = graphics.filter { it.raster != null }.sumOf { maxOf(it.bitmapBytes, it.pixels * 4) }
        val textureBytes = graphics.filter { it.texture != 0 || it.textureBudget }.sumOf { it.pixels * 4 }
        val titleBitmaps = if (title.bitmapOwner != null || title.raster != null) 1 else 0
        val captionBitmaps = if (caption.bitmapOwner != null || caption.raster != null) 1 else 0
        val textTextures = listOf(title, caption).count { it.texture != 0 || it.textureOwner != null }
        val textBitmapBytes = (titleBitmaps + captionBitmaps) * 1280L * 720 * 4
        val textTextureBytes = textTextures * 1280L * 720 * 4
        val overlays = graphicTextures + textTextures
        metrics = metrics.copy(
            currentOverlayTextures = overlays, peakOverlayTextures = maxOf(metrics.peakOverlayTextures, overlays),
            currentGraphicBitmaps = graphicBitmaps, peakGraphicBitmaps = maxOf(metrics.peakGraphicBitmaps, graphicBitmaps),
            currentGraphicTextures = graphicTextures, peakGraphicTextures = maxOf(metrics.peakGraphicTextures, graphicTextures),
            currentGraphicBitmapBytes = bitmapBytes, peakGraphicBitmapBytes = maxOf(metrics.peakGraphicBitmapBytes, bitmapBytes),
            currentGraphicTextureBytes = textureBytes, peakGraphicTextureBytes = maxOf(metrics.peakGraphicTextureBytes, textureBytes),
            currentTitleBitmaps = titleBitmaps, peakTitleBitmaps = maxOf(metrics.peakTitleBitmaps, titleBitmaps),
            currentCaptionBitmaps = captionBitmaps, peakCaptionBitmaps = maxOf(metrics.peakCaptionBitmaps, captionBitmaps),
            currentTextTextures = textTextures, peakTextTextures = maxOf(metrics.peakTextTextures, textTextures),
            currentTextBitmapBytes = textBitmapBytes, peakTextBitmapBytes = maxOf(metrics.peakTextBitmapBytes, textBitmapBytes),
            currentTextTextureBytes = textTextureBytes, peakTextTextureBytes = maxOf(metrics.peakTextTextureBytes, textTextureBytes),
            nativeCleanupUncertain = uncertain,
        )
        report(metrics)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "DISSOLVE_GRAPH_GL: Shader allocation failed." }
        shaders += shader
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        checkGl("compile editing shader")
        check(status[0] == GLES20.GL_TRUE) { "DISSOLVE_GRAPH_GL: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private fun uniform(name: String): Int = uniforms.getValue(name)

    private fun checkGl(action: String) {
        val error = GLES20.glGetError()
        check(error == GLES20.GL_NO_ERROR) { "DISSOLVE_GRAPH_GL: Failed to $action; GL error 0x${error.toString(16)}." }
    }

    private companion object {
        const val VERTEX = """
            attribute vec2 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = aPosition * 0.5 + 0.5;
            }
        """

        val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES uSourceA; uniform samplerExternalOES uSourceB;
            uniform mat4 uMatrixA; uniform mat4 uMatrixB;
            uniform mat3 uInverseA; uniform mat3 uInverseB;
            uniform vec4 uCropA; uniform vec4 uCropB;
            uniform vec3 uAdjustA; uniform vec3 uAdjustB;
            uniform vec3 uBackground;
            uniform vec2 uWeights;
            uniform sampler2D uImage0; uniform sampler2D uImage1; uniform sampler2D uImage2;
            uniform vec4 uBox0; uniform vec4 uBox1; uniform vec4 uBox2;
            uniform float uRotation0; uniform float uRotation1; uniform float uRotation2;
            uniform float uAlpha0; uniform float uAlpha1; uniform float uAlpha2;
            uniform sampler2D uCaption; uniform sampler2D uTitle;
            uniform vec2 uTextVisible;
            varying vec2 vUv;
            ${EditingGlSnippets.VISUAL_ADJUST}
            ${EditingGlSnippets.PREMULTIPLIED_SRGB_INK}
            ${EditingGlSnippets.GRAPHIC_OVER}
            float inverse709(float e) {
                if (e < 0.0812) return e / 4.5;
                return pow((e + 0.099) / 1.099, 1.0 / 0.45);
            }
            ${EditingGlSnippets.dissolveSource("A")}
            ${EditingGlSnippets.dissolveSource("B")}
            vec3 textOver(vec3 background, sampler2D image, float visible) {
                if (visible <= 0.0) return background;
                vec4 ink = texture2D(image, vec2(vUv.x, 1.0-vUv.y));
                float alpha = ink.a * visible;
                return background * (1.0-alpha) + linearInk(ink) * alpha;
            }
            float forward709(float l) {
                if (l < 0.018) return 4.5 * l;
                return 1.099 * pow(l, 0.45) - 0.099;
            }
            void main() {
                vec3 a = visualA();
                vec3 b = visualB();
                vec3 rgb = a * uWeights.x + b * uWeights.y;
                rgb = over(rgb, uImage0, uBox0, uRotation0, uAlpha0);
                rgb = over(rgb, uImage1, uBox1, uRotation1, uAlpha1);
                rgb = over(rgb, uImage2, uBox2, uRotation2, uAlpha2);
                rgb = textOver(rgb, uCaption, uTextVisible.x);
                rgb = textOver(rgb, uTitle, uTextVisible.y);
                vec3 e = vec3(forward709(rgb.r), forward709(rgb.g), forward709(rgb.b));
                gl_FragColor = vec4(clamp(e, 0.0, 1.0), 1.0);
            }
        """

        val PIP_FRAGMENT = FRAGMENT
            .replace("uniform vec2 uWeights;", "uniform vec4 uPipBox; uniform float uPipAlpha;")
            .replace("vec3 rgb = a * uWeights.x + b * uWeights.y;", """
                vec2 p = (vec2(vUv.x, 1.0-vUv.y) - uPipBox.xy) / uPipBox.zw + 0.5;
                float alpha = (p.x < 0.0 || p.y < 0.0 || p.x >= 1.0 || p.y >= 1.0) ? 0.0 : uPipAlpha;
                vec3 rgb = a * (1.0-alpha) + b * alpha;
            """)

        val LAYERED_FRAGMENT = FRAGMENT
            .replace("uniform vec2 uWeights;", """
                uniform vec2 uWeights;
                uniform samplerExternalOES uSourceC; uniform mat4 uMatrixC; uniform mat3 uInverseC;
                uniform vec4 uCropC; uniform vec3 uAdjustC;
                uniform vec4 uPipBox; uniform float uPipAlpha;
            """)
            .replace("vec3 textOver(", "${EditingGlSnippets.layeredVideoOverlaySource()}\nvec3 textOver(")
            .replace("vec3 rgb = a * uWeights.x + b * uWeights.y;", """
                vec3 rgb = a * uWeights.x + b * uWeights.y;
                vec2 p = (vec2(vUv.x, 1.0-vUv.y) - uPipBox.xy) / uPipBox.zw + 0.5;
                float alpha = (p.x < 0.0 || p.y < 0.0 || p.x >= 1.0 || p.y >= 1.0) ? 0.0 : uPipAlpha;
                vec3 pip = visualC();
                rgb = rgb * (1.0-alpha) + pip * alpha;
            """)
    }
}
