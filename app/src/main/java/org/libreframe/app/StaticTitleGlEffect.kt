package org.libreframe.app

import android.content.Context
import android.opengl.GLES20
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
internal class StaticTitleGlEffect(private val plan: SequenceRenderPlan) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr) { "Static titles require the approved SDR linear BT.709 graph." }
        val raster = verifiedTitleRaster(plan)
        try { return StaticTitleShader(plan, requireNotNull(raster)) } catch (error: Throwable) {
            raster?.close()
            throw error
        }
    }
}

internal fun verifiedTitleRaster(
    plan: SequenceRenderPlan, isCancelled: () -> Boolean = { false },
): TitleRaster? {
    val title = plan.project.sequence.staticTitle ?: return null
    val raster = StaticTitleLayout.rasterize(title, requireNotNull(plan.project.sequence.canvas), isCancelled)
    if (raster.proof != plan.titleProof) {
        raster.close()
        throw IllegalArgumentException("Title font/layout/raster changed after review. Review the title and export again; no fallback was accepted.")
    }
    return raster
}

@OptIn(markerClass = [UnstableApi::class])
private class StaticTitleShader(
    private val plan: SequenceRenderPlan,
    private val raster: TitleRaster,
) : BaseGlShaderProgram(true, 1) {
    private var texture = -1
    private var program: GlProgram? = null

    init {
        try {
            program = GlProgram(VERTEX, FRAGMENT).also {
                it.setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            }
            texture = GlUtil.generateTexture()
            GlUtil.setTexture(texture, raster.bitmap)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GlUtil.checkGlError()
        } catch (error: Throwable) {
            try { if (texture != -1) GlUtil.deleteTexture(texture) } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            try { program?.delete() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            throw error
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        require(inputWidth == raster.proof.width && inputHeight == raster.proof.height) {
            "Title input geometry differs from the reviewed canvas."
        }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val index = plan.schedule.selectedFrameIndex(presentationTimeUs)
            val visible = index != null && requireNotNull(plan.project.sequence.staticTitle)
                .visibleAt(plan.schedule.frame(index).projectTimeUs)
            val gl = requireNotNull(program)
            gl.use()
            gl.setSamplerTexIdUniform("uVideo", inputTexId, 0)
            gl.setSamplerTexIdUniform("uTitle", texture, 1)
            gl.setFloatUniform("uVisible", if (visible) 1f else 0f)
            gl.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: Exception) { throw VideoFrameProcessingException(error, presentationTimeUs) }
    }

    override fun release() {
        try { super.release() } finally {
            try {
                try { program?.delete() } finally { if (texture != -1) GlUtil.deleteTexture(texture) }
            } finally { raster.close() }
        }
    }

    companion object {
        private const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = aPosition;
                vUv = aPosition.xy * 0.5 + 0.5;
            }
        """
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uVideo;
            uniform sampler2D uTitle;
            uniform float uVisible;
            varying vec2 vUv;
            void main() {
                vec3 video = texture2D(uVideo, vUv).rgb;
                vec4 ink = texture2D(uTitle, vec2(vUv.x, 1.0 - vUv.y));
                float alpha = ink.a * uVisible;
                vec3 srgb = ink.a > 0.0 ? clamp(ink.rgb / ink.a, 0.0, 1.0) : vec3(0.0);
                vec3 linear = mix(srgb / 12.92, pow((srgb + 0.055) / 1.055, vec3(2.4)),
                    step(vec3(0.04045), srgb));
                gl_FragColor = vec4(video * (1.0 - alpha) + linear * alpha, 1.0);
            }
        """
    }
}
