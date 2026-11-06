package org.libreframe.app.studio.media.effects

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
import java.util.Locale
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects

/** GLSL for [ColorGradeEffect]. The maths mirrors [ColorGradeMath.gradePixel] line by line. */
internal object ColorGradeShader {
    val VERTEX = """
        attribute vec4 aFramePosition;
        varying vec2 vTexSamplingCoord;
        void main() {
          gl_Position = aFramePosition;
          vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;
        }
    """.trimIndent()

    /** Every uniform the program sets per frame; each must be declared and used or the driver may drop it. */
    val UNIFORM_NAMES = listOf(
        "uTexSampler",
        "uTexelSize",
        "uBrightness",
        "uContrast",
        "uShadows",
        "uHighlights",
        "uTemperature",
        "uTint",
        "uSaturation",
        "uSharpness",
        "uVignette",
    )

    private fun lit(value: Float): String = String.format(Locale.ROOT, "%.8f", value)

    fun fragmentSource(): String = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        varying vec2 vTexSamplingCoord;
        uniform sampler2D uTexSampler;
        uniform vec2 uTexelSize;
        uniform float uBrightness;
        uniform float uContrast;
        uniform float uShadows;
        uniform float uHighlights;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uSaturation;
        uniform float uSharpness;
        uniform float uVignette;

        const vec3 kLuma = vec3(${lit(ColorGradeMath.LUMA_R)}, ${lit(ColorGradeMath.LUMA_G)}, ${lit(ColorGradeMath.LUMA_B)});
        const vec3 kTintAxis = vec3(1.0, -${lit(ColorGradeMath.TINT_GREEN)}, 1.0);

        void main() {
          vec4 texel = texture2D(uTexSampler, vTexSamplingCoord);
          vec3 c = texel.rgb;
          if (uSharpness > 0.0) {
            vec3 blur = 0.25 * (
                texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, 0.0)).rgb
                + texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexelSize.x, 0.0)).rgb
                + texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelSize.y)).rgb
                + texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelSize.y)).rgb);
            c += uSharpness * (c - blur);
          }
          c += uBrightness;
          c = (c - 0.5) * uContrast + 0.5;
          float l = clamp(dot(c, kLuma), 0.0, 1.0);
          c += uShadows * (1.0 - l) * (1.0 - l) + uHighlights * l * l;
          c.r += uTemperature;
          c.b -= uTemperature;
          c += uTint * kTintAxis;
          float grey = dot(c, kLuma);
          c = vec3(grey) + (c - vec3(grey)) * uSaturation;
          if (uVignette > 0.0) {
            float radius = length(vTexSamplingCoord - 0.5) * ${lit(ColorGradeMath.CORNER_RADIUS_SCALE)};
            c *= 1.0 - uVignette * smoothstep(${lit(ColorGradeMath.VIGNETTE_INNER)}, ${lit(ColorGradeMath.VIGNETTE_OUTER)}, radius);
          }
          gl_FragColor = vec4(clamp(c, 0.0, 1.0), texel.a);
        }
    """.trimIndent()
}

/**
 * The per-clip colour grade: one full-frame draw pass (plus four extra texture taps while sharpness is above zero).
 * Adjustments are re-read from [LiveParams] on every frame, so a slider drag needs no re-prepare. SDR only; HDR input is
 * rejected rather than silently graded in the wrong space. [isNoOp] stays false because a live edit can leave identity
 * at any time.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class ColorGradeEffect(
    private val clip: Clip,
    private val live: LiveParams,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (useHdr) {
            throw VideoFrameProcessingException("Colour grade supports SDR frames only; HDR input is not graded.")
        }
        return ColorGradeShaderProgram(clip, live)
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class ColorGradeShaderProgram(
    private val clip: Clip,
    private val live: LiveParams,
) : BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ false, /* texturePoolCapacity= */ 1) {

    private val glProgram: GlProgram = try {
        GlProgram(ColorGradeShader.VERTEX, ColorGradeShader.fragmentSource())
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }

    private val texelSize = FloatArray(2)
    private var sourceEffects: ClipEffects? = null
    private var uniforms = GradeUniforms.IDENTITY

    init {
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texelSize[0] = 1f / inputWidth.coerceAtLeast(1)
        texelSize[1] = 1f / inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val g = currentUniforms()
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
            glProgram.setFloatsUniform("uTexelSize", texelSize)
            glProgram.setFloatUniform("uBrightness", g.brightness)
            glProgram.setFloatUniform("uContrast", g.contrast)
            glProgram.setFloatUniform("uShadows", g.shadows)
            glProgram.setFloatUniform("uHighlights", g.highlights)
            glProgram.setFloatUniform("uTemperature", g.temperature)
            glProgram.setFloatUniform("uTint", g.tint)
            glProgram.setFloatUniform("uSaturation", g.saturation)
            glProgram.setFloatUniform("uSharpness", g.sharpness)
            glProgram.setFloatUniform("uVignette", g.vignette)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first= */ 0, /* count= */ 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    // The effects object is replaced (never mutated) on edits, so identity comparison is enough to skip re-deriving.
    private fun currentUniforms(): GradeUniforms {
        val source = live.params?.effects ?: clip.effects
        if (source !== sourceEffects) {
            sourceEffects = source
            uniforms = GradeUniforms.from(source.resolved())
        }
        return uniforms
    }
}
