package org.libreframe.app

import android.content.Context
import android.opengl.GLES20
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

@OptIn(markerClass = [UnstableApi::class])
internal class GraphicGlEffect(private val plan: SequenceRenderPlan, private val sources: PreparedRenderSources) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr && plan.project.hasGraphics) { "Graphics require the approved SDR linear BT.709 graph." }
        val rasters = mutableListOf<GraphicRaster>()
        try {
            plan.project.sequence.graphicAssets.forEach { asset ->
                ParcelFileDescriptor.open(sources.files.getValue(asset.id), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    rasters += verifiedGraphicRaster(fd.fileDescriptor, asset, plan.graphicProofs.single { it.assetId == asset.id })
                }
            }
            return GraphicShader(plan, rasters)
        } catch (error: Throwable) {
            rasters.forEach { try { it.close() } catch (close: Throwable) { error.addSuppressed(close) } }
            throw error
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
private class GraphicShader(
    private val plan: SequenceRenderPlan, private val rasters: List<GraphicRaster>,
) : BaseGlShaderProgram(true, 1) {
    private val textures = linkedMapOf<String, Int>()
    private var program: GlProgram? = null
    private val layers = plan.project.sequence.graphicOverlays
    private val geometry = layers.map { layer ->
        val asset = plan.project.sequence.graphicAssets.single { it.id == layer.assetId }
        GraphicGeometry(asset.width, asset.height, plan.profile.width, plan.profile.height, layer)
    }

    init {
        try {
            program = GlProgram(VERTEX, FRAGMENT).also { it.setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4) }
            rasters.forEach { raster ->
                val count = raster.bitmap.width.toLong() * raster.bitmap.height
                GraphicRasterBudget.acquireTexture(count)
                var texture = -1
                try {
                    texture = GlUtil.generateTexture()
                    GlUtil.setTexture(texture, raster.bitmap)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                    GlUtil.checkGlError()
                    textures[raster.proof.assetId] = texture
                } catch (error: Throwable) {
                    try { if (texture != -1) GlUtil.deleteTexture(texture) } catch (close: Throwable) { error.addSuppressed(close) }
                    GraphicRasterBudget.releaseTexture(count)
                    throw error
                }
            }
        } catch (error: Throwable) {
            try { deleteTextures() } catch (close: Throwable) { error.addSuppressed(close) }
            try { program?.delete() } catch (close: Throwable) { error.addSuppressed(close) }
            throw error
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        require(inputWidth == plan.profile.width && inputHeight == plan.profile.height) { "Graphic canvas differs from its approval." }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val index = plan.schedule.selectedFrameIndex(presentationTimeUs)
            val timeUs = index?.let { plan.schedule.frame(it).projectTimeUs }
            val gl = requireNotNull(program)
            gl.use()
            gl.setSamplerTexIdUniform("uVideo", inputTexId, 0)
            repeat(GraphicLimits.ASSETS) { i ->
                val layer = layers.getOrNull(i)
                val box = geometry.getOrNull(i)
                gl.setSamplerTexIdUniform("uImage$i", layer?.let { textures.getValue(it.assetId) } ?: textures.values.first(), i + 1)
                gl.setFloatsUniform("uBox$i", if (box == null) floatArrayOf(.5f, .5f, 1f, 1f) else
                    floatArrayOf(box.centerX.toFloat(), box.centerY.toFloat(), box.width.toFloat(), box.height.toFloat()))
                gl.setFloatUniform("uRotation$i", (layer?.rotationDegrees ?: 0) / 90f)
                gl.setFloatUniform("uAlpha$i", if (layer != null && timeUs != null && graphicVisibleAt(layer, timeUs))
                    layer.opacity.toFloat() else 0f)
            }
            gl.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: Exception) { throw VideoFrameProcessingException(error, presentationTimeUs) }
    }

    private fun deleteTextures() {
        textures.entries.toList().forEach { (id, texture) ->
            GlUtil.deleteTexture(texture)
            val raster = rasters.single { it.proof.assetId == id }
            GraphicRasterBudget.releaseTexture(raster.bitmap.width.toLong() * raster.bitmap.height)
            textures.remove(id)
        }
    }

    override fun release() {
        try { super.release() } finally {
            try { try { program?.delete() } finally { deleteTextures() } }
            finally { rasters.forEach { it.close() } }
        }
    }

    companion object {
        private const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() { gl_Position = aPosition; vUv = aPosition.xy * 0.5 + 0.5; }
        """
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uVideo;
            uniform sampler2D uImage0; uniform sampler2D uImage1; uniform sampler2D uImage2;
            uniform vec4 uBox0; uniform vec4 uBox1; uniform vec4 uBox2;
            uniform float uRotation0; uniform float uRotation1; uniform float uRotation2;
            uniform float uAlpha0; uniform float uAlpha1; uniform float uAlpha2;
            varying vec2 vUv;
            ${EditingGlSnippets.PREMULTIPLIED_SRGB_INK}
            ${EditingGlSnippets.GRAPHIC_OVER}
            void main() {
                vec3 rgb = texture2D(uVideo, vUv).rgb;
                rgb = over(rgb, uImage0, uBox0, uRotation0, uAlpha0);
                rgb = over(rgb, uImage1, uBox1, uRotation1, uAlpha1);
                rgb = over(rgb, uImage2, uBox2, uRotation2, uAlpha2);
                gl_FragColor = vec4(rgb, 1.0);
            }
        """
    }
}
