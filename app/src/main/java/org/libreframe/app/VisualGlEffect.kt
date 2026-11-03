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
internal class VisualGlEffect(
    private val width: Int, private val height: Int, private val canvas: CanvasVisual, private val visual: ClipVisual,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr) { "Visual editing supports explicit 8-bit SDR sources only." }
        return try { VisualShader(width, height, canvas, visual) } catch (error: Exception) {
            throw VideoFrameProcessingException.from(error)
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
private class VisualShader(
    private val width: Int, private val height: Int, private val canvas: CanvasVisual, private val visual: ClipVisual,
) : BaseGlShaderProgram(true, 1) {
    private val program = GlProgram(VERTEX, FRAGMENT).also {
        it.setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (inputWidth != width || inputHeight != height) {
            throw VideoFrameProcessingException(
                "Oriented decoder geometry differs from the visual source proof: $inputWidth×$inputHeight, expected $width×$height.",
            )
        }
        val geometry = VisualGeometry(width, height, canvas, visual)
        program.setFloatsUniform("uInverse", geometry.inverseMatrix())
        program.setFloatsUniform("uSourceSize", floatArrayOf(width.toFloat(), height.toFloat()))
        program.setFloatsUniform("uCanvasSize", floatArrayOf(canvas.aspect.width.toFloat(), canvas.aspect.height.toFloat()))
        program.setFloatsUniform("uCrop", floatArrayOf(
            geometry.cropLeft.toFloat(), geometry.cropTop.toFloat(), geometry.cropRight.toFloat(), geometry.cropBottom.toFloat(),
        ))
        program.setFloatsUniform("uBackground", VisualColor.background(canvas.rgb))
        program.setFloatsUniform("uAdjust", floatArrayOf(visual.exposureEv.toFloat(), visual.contrast.toFloat(), visual.saturation.toFloat()))
        return Size(canvas.aspect.width, canvas.aspect.height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexture", inputTexId, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        try { super.release() } finally {
            try { program.delete() } catch (error: GlUtil.GlException) { throw VideoFrameProcessingException(error) }
        }
    }

    companion object {
        private const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vCanvas;
            void main() {
                gl_Position = aPosition;
                vCanvas = vec2(aPosition.x * 0.5 + 0.5, 0.5 - aPosition.y * 0.5);
            }
        """
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexture;
            uniform mat3 uInverse;
            uniform vec2 uSourceSize;
            uniform vec2 uCanvasSize;
            uniform vec4 uCrop;
            uniform vec3 uBackground;
            uniform vec3 uAdjust;
            varying vec2 vCanvas;
            void main() {
                vec2 source = (uInverse * vec3(vCanvas * uCanvasSize, 1.0)).xy;
                vec3 rgb = uBackground;
                if (source.x >= uCrop.x && source.y >= uCrop.y && source.x < uCrop.z && source.y < uCrop.w) {
                    source = clamp(source, uCrop.xy + vec2(0.5), uCrop.zw - vec2(0.5));
                    vec2 uv = source / uSourceSize;
                    vec3 original = texture2D(uTexture, vec2(uv.x, 1.0 - uv.y)).rgb;
                    vec3 adjusted = vec3(0.18) + uAdjust.y * (original * exp2(uAdjust.x) - vec3(0.18));
                    float luma = dot(adjusted, vec3(0.2126, 0.7152, 0.0722));
                    rgb = clamp(vec3(luma) + uAdjust.z * (adjusted - vec3(luma)), 0.0, 1.0);
                }
                gl_FragColor = vec4(rgb, 1.0);
            }
        """
    }
}
