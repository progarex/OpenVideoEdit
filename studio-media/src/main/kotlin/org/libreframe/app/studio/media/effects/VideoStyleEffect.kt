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
import org.libreframe.app.studio.domain.model.Clip

/** One texture, one draw, at most ten taps per fragment. No assets, extra decoders or intermediate bitmaps. */
internal object VideoStyleShader {
    val FRAGMENT = """
        precision highp float;
        varying vec2 vTexSamplingCoord;
        uniform sampler2D uTexSampler;
        uniform vec2 uSize;
        uniform int uMode;
        uniform float uIntensity;
        uniform float uPhase;
        uniform float uSeed;
        const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

        vec4 tex(vec2 p) { return texture2D(uTexSampler, clamp(p, 0.0, 1.0)); }
        float noise(vec2 p) {
          float n = mod(p.x * 17.0 + p.y * 37.0 + uPhase * 13.0 + uSeed * 7.0, 251.0);
          return mod(n * 73.0 + 19.0, 251.0) / 250.0;
        }
        vec4 weighted(vec2 p, float weight, bool brights) {
          vec4 c = tex(p);
          float mask = brights ? smoothstep(0.58, 1.0, dot(c.rgb, LUMA)) : 1.0;
          return c * weight * mask;
        }
        vec4 kernel(vec2 p, bool brights) {
          vec2 d = vec2(min(uSize.x, uSize.y) * 0.045) / uSize;
          return weighted(p, 0.20, brights)
            + weighted(p + vec2(d.x, 0.0), 0.12, brights)
            + weighted(p - vec2(d.x, 0.0), 0.12, brights)
            + weighted(p + vec2(0.0, d.y), 0.12, brights)
            + weighted(p - vec2(0.0, d.y), 0.12, brights)
            + weighted(p + d, 0.08, brights)
            + weighted(p - d, 0.08, brights)
            + weighted(p + vec2(d.x, -d.y), 0.08, brights)
            + weighted(p + vec2(-d.x, d.y), 0.08, brights);
        }
        void main() {
          vec2 p = vTexSamplingCoord;
          vec4 original = tex(p);
          if (uMode == 0 || uIntensity == 0.0) {
            gl_FragColor = original;
            return;
          }
          float aspect = uSize.x / uSize.y;
          vec4 styled = original;
          if (uMode == 1) {
            styled = tex(fract(p * 2.0));
          } else if (uMode == 2) {
            styled = tex(vec2(fract(p.x * 3.0), p.y));
          } else if (uMode >= 3 && uMode <= 5) {
            float mask = 1.0;
            if (uMode == 4) mask = smoothstep(0.75, 1.4, length((p - 0.5) / vec2(0.32, 0.28)));
            if (uMode == 5) mask = smoothstep(0.12, 0.35, abs(p.y - 0.5));
            styled = mix(original, kernel(p, false), mask);
          } else if (uMode == 6) {
            styled.rgb += kernel(p, true).rgb * 0.85;
          } else if (uMode == 7) {
            vec2 cell = vec2(1.0, aspect) / 24.0;
            styled = tex((floor(p / cell) + 0.5) * cell);
          } else if (uMode == 8) {
            styled.r = tex(p + vec2(0.025, 0.0)).r;
            styled.b = tex(p - vec2(0.025, 0.0)).b;
          } else if (uMode == 9) {
            float n = noise(vec2(0.0, floor(p.y * 14.0)));
            float shift = n >= 0.35 ? (n - 0.5) * 0.22 : 0.0;
            styled = tex(p + vec2(shift, 0.0));
            styled.r = tex(p + vec2(shift + 0.012, 0.0)).r;
            styled.b = tex(p + vec2(shift - 0.012, 0.0)).b;
          } else if (uMode == 10) {
            styled.rgb += (noise(floor(p * vec2(320.0, 320.0 / aspect))) - 0.5) * 0.28;
          } else if (uMode == 11) {
            float band = 1.0 - smoothstep(0.015, 0.05, abs(p.y - uPhase / 250.0));
            float wobble = (noise(vec2(0.0, floor(p.y * 120.0))) - 0.5) * 0.018 + band * 0.055;
            styled = tex(p + vec2(wobble, 0.0));
            styled.r = tex(p + vec2(wobble + 0.012, 0.0)).r;
            styled.b = tex(p + vec2(wobble - 0.012, 0.0)).b;
            float grey = dot(styled.rgb, LUMA);
            float scan = 0.84 + 0.16 * mod(floor(p.y * 180.0), 2.0);
            styled.rgb = (vec3(grey) + (styled.rgb - grey) * 0.65) * scan + band * 0.10;
          } else if (uMode == 12 || uMode == 13) {
            float grey = dot(original.rgb, LUMA);
            vec3 dark = uMode == 12 ? vec3(0.10, 0.045, 0.015) : vec3(0.045, 0.08, 0.22);
            vec3 light = uMode == 12 ? vec3(1.0, 0.88, 0.65) : vec3(1.0, 0.72, 0.58);
            styled.rgb = mix(dark, light, grey);
          } else if (uMode == 14) {
            vec2 centred = (p - 0.5) * vec2(aspect, 1.0);
            float radius = length(centred);
            float wedge = 1.0471975512;
            float angle = abs(mod(atan(centred.y, centred.x), wedge) - wedge * 0.5);
            styled = tex(vec2(0.5) + vec2(cos(angle) / aspect, sin(angle)) * radius);
          } else if (uMode == 15) {
            styled = tex(vec2(p.x <= 0.5 ? p.x : 1.0 - p.x, p.y));
          }
          styled.rgb = clamp(styled.rgb, 0.0, 1.0);
          gl_FragColor = mix(original, styled, uIntensity);
        }
    """.trimIndent()
}

@OptIn(markerClass = [UnstableApi::class])
internal class VideoStyleEffect(private val clip: Clip, private val live: LiveParams) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (useHdr) throw VideoFrameProcessingException("Video styles support SDR only. Choose an SDR source.")
        (live.params?.effects ?: clip.effects).videoEffect.validationError()?.let {
            throw VideoFrameProcessingException(it)
        }
        return VideoStyleShaderProgram(clip, live)
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class VideoStyleShaderProgram(private val clip: Clip, private val live: LiveParams) :
    BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ false, /* texturePoolCapacity= */ 1) {
    private val program = try {
        GlProgram(ColorGradeShader.VERTEX, VideoStyleShader.FRAGMENT)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private val size = FloatArray(2)

    init {
        program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (inputWidth <= 0 || inputHeight <= 0) throw VideoFrameProcessingException("Video style input size must be positive.")
        size[0] = inputWidth.toFloat()
        size[1] = inputHeight.toFloat()
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val selection = (live.params?.effects ?: clip.effects).videoEffect
        selection.validationError()?.let { throw VideoFrameProcessingException(it) }
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uSize", size)
            program.setIntUniform("uMode", selection.type.ordinal)
            program.setFloatUniform("uIntensity", selection.intensity)
            program.setFloatUniform("uPhase", VideoStyleMath.phase(presentationTimeUs))
            program.setFloatUniform("uSeed", VideoStyleMath.seed(clip.id, selection.version))
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}
