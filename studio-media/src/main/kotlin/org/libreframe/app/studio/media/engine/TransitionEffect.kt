package org.libreframe.app.studio.media.engine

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

/** Runs after clip geometry/grade, before the video compositor and the composition's graphics/titles. */
@OptIn(UnstableApi::class)
internal class TransitionEffect(
    private val clipId: String,
    private val windows: List<TransitionWindow>,
    private val top: Boolean,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (useHdr) throw VideoFrameProcessingException("Transitions require SDR video.")
        return Program()
    }

    private inner class Program : BaseGlShaderProgram(false, 1) {
        private var aspect = 1f
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            aspect = inputWidth.toFloat() / inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            // Verified in Media3 1.12.0-rc01: VideoEncoderGraphInput/SequenceRenderersFactory add item/lane offsets;
            // ExternalTextureManager timestamps frames before the effect chain, not at the compositor afterwards.
            val window = windows.firstOrNull {
                presentationTimeUs >= it.startUs && presentationTimeUs < it.endUs &&
                    (it.transition.leftClipId == clipId || it.transition.rightClipId == clipId)
            }
            val incoming = window?.transition?.rightClipId == clipId
            val type = window?.transition?.type
            program.use()
            program.setSamplerTexIdUniform("uTexture", inputTexId, 0)
            program.setFloatUniform("uProgress", window?.progress(presentationTimeUs) ?: 0f)
            program.setFloatUniform("uIncoming", if (incoming) 1f else 0f)
            program.setFloatUniform("uTop", if (top) 1f else 0f)
            program.setFloatUniform("uType", type?.let { (it.ordinal + 1).toFloat() } ?: 0f)
            program.setFloatUniform("uAspect", aspect)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        override fun release() {
            super.release()
            program.delete()
        }
    }

    private companion object {
        val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
              gl_Position = aPosition;
              vUv = aPosition.xy * 0.5 + 0.5;
            }
        """.trimIndent()
        val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uTexture;
            uniform float uType;
            uniform float uProgress;
            uniform float uIncoming;
            uniform float uTop;
            uniform float uAspect;
            vec3 picture(vec2 uv) {
              if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return vec3(0.0);
              vec4 texel = texture2D(uTexture, uv);
              return texel.rgb * texel.a;
            }
            void main() {
              vec2 uv = vUv;
              float alpha = 1.0;
              float p = clamp(uProgress, 0.0, 1.0);
              float revealed = -1.0;
              float colorScale = 1.0;
              float colorOffset = 0.0;
              float blur = 0.0;
              if (uType > 0.0 && (p <= 0.0 || p >= 1.0)) {
                float incomingVisible = step(1.0, p);
                alpha = uTop > 0.5 ? (uIncoming > 0.5 ? incomingVisible : 1.0 - incomingVisible) : 1.0;
              } else if (uType > 0.0) {
                alpha = uTop > 0.5 ? (uIncoming > 0.5 ? p : 1.0 - p) : 1.0;
                if (uType == 2.0) {
                  revealed = step(1.0 - p, uv.x);
                } else if (uType == 3.0) {
                  float offsetX = uIncoming > 0.5 ? 1.0 - p : -p;
                  uv.x -= offsetX;
                  alpha = step(0.0, uv.x) * step(uv.x, 1.0);
                } else if (uType == 4.0 || uType == 5.0) {
                  revealed = step(0.5, p);
                  colorScale = abs(2.0 * p - 1.0);
                  colorOffset = uType == 5.0 ? 1.0 - colorScale : 0.0;
                } else if (uType == 6.0) {
                  float scale = uIncoming > 0.5 ? 1.6 - 0.6 * p : 1.0 + 0.6 * p;
                  uv = 0.5 + (uv - 0.5) / scale;
                } else if (uType == 7.0) {
                  float angle = (uIncoming > 0.5 ? -(1.0 - p) : p) * 1.57079632679;
                  vec2 d = (uv - 0.5) * vec2(uAspect, 1.0) / (1.0 + 0.3 * sin(3.14159265359 * p));
                  uv = vec2(cos(angle) * d.x + sin(angle) * d.y,
                            -sin(angle) * d.x + cos(angle) * d.y) / vec2(uAspect, 1.0) + 0.5;
                } else if (uType == 8.0) {
                  blur = 0.045 * sin(3.14159265359 * p);
                } else if (uType == 9.0) {
                  revealed = step(length((uv - 0.5) * vec2(uAspect, 1.0)), p * length(vec2(uAspect, 1.0)) * 0.5);
                } else if (uType == 10.0) {
                  vec2 cell = floor(clamp(vec2(uv.x, 1.0 - uv.y), 0.0, 0.999999) * vec2(16.0, 12.0));
                  float threshold = (mod(cell.x * 37.0 + cell.y * 17.0 + cell.x * cell.y * 13.0, 101.0) + 0.5) / 101.0;
                  revealed = step(threshold, p);
                  float cells = 64.0 - 52.0 * sin(3.14159265359 * p);
                  vec2 screen = vec2(uv.x, 1.0 - uv.y);
                  screen = (floor(screen * cells) + 0.5) / cells;
                  uv = vec2(screen.x, 1.0 - screen.y);
                } else if (uType == 11.0) {
                  revealed = step(1.0 - p, (uv.x + uv.y) * 0.5);
                } else if (uType == 12.0) {
                  revealed = 1.0 - step(p, fract((1.0 - uv.y) * 8.0));
                }
                if (revealed >= 0.0 && uTop > 0.5) alpha = uIncoming > 0.5 ? revealed : 1.0 - revealed;
              }
              vec3 rgb = picture(uv);
              if (blur > 0.0) {
                vec2 d = vec2(blur / uAspect, blur);
                rgb = rgb * 0.25;
                rgb += (picture(uv + vec2(d.x, 0.0)) + picture(uv - vec2(d.x, 0.0)) +
                        picture(uv + vec2(0.0, d.y)) + picture(uv - vec2(0.0, d.y))) * 0.125;
                rgb += (picture(uv + d) + picture(uv - d) +
                        picture(uv + vec2(d.x, -d.y)) + picture(uv + vec2(-d.x, d.y))) * 0.0625;
              }
              // Each transformed main picture is first flattened on black. The transition then mixes those pictures,
              // not two partially transparent fades (which would incorrectly darken the middle of a dissolve).
              gl_FragColor = vec4(rgb * colorScale + colorOffset, alpha);
            }
        """.trimIndent()
    }
}
