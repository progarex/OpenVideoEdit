package org.libreframe.app.studio.media.effects

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType

/**
 * CPU oracle for the version-1 shader, in gamma-encoded SDR RGBA. Sampling is edge-clamped and bilinear.
 * Footprints are normalized, so preview and export use the same geometry rather than different pixel-sized recipes.
 * A strength blend includes alpha for spatial operators; colour-only operators preserve the sampled alpha.
 */
internal object VideoStyleMath {
    const val MAX_TEXTURE_TAPS = 10 // original + nine-sample kernel; all other branches use fewer.
    const val TICK_US = 83_333L

    fun seed(clipId: String, version: Int): Float {
        var value = Math.floorMod(version, 251)
        for (c in clipId) value = (value * 31 + c.code) % 251
        return value.toFloat()
    }

    /**
     * Media3 1.12 user GL effects receive composition time, not source PTS or clip-local PTS.
     * Trim and speed are applied upstream by SpeedChangingMediaSource; adding the clip start here would double it.
     * Supported frame pipeline: HardwareBufferToGlTextureConverter copies Frame.getContentTimeUs into the GL frame;
     * GlShaderProgramAdapter forwards it unchanged. Legacy paths: SequenceRenderersFactory maps to composition time,
     * and VideoEncoderGraphInput adds the preceding items' durations to the already trimmed/retimed stream.
     */
    fun phase(projectTimeUs: Long): Float = Math.floorMod(Math.floorDiv(projectTimeUs, TICK_US), 251L).toFloat()

    fun noise(x: Float, y: Float, phase: Float, seed: Float): Float {
        val n = mod(x * 17f + y * 37f + phase * 13f + seed * 7f, 251f)
        return mod(n * 73f + 19f, 251f) / 250f
    }

    fun mod(x: Float, divisor: Float): Float = x - floor(x / divisor) * divisor

    fun blend(original: FloatArray, styled: FloatArray, intensity: Float): FloatArray {
        require(intensity.isFinite() && intensity in 0f..1f) { "Video effect strength must be a finite number from 0 to 1." }
        if (intensity == 0f) return original.copyOf()
        return FloatArray(4) { c -> original[c] + (styled[c] - original[c]) * intensity }
    }

    fun pixel(
        selection: VideoEffectSelection,
        clipId: String,
        projectTimeUs: Long,
        width: Int,
        height: Int,
        u: Float,
        v: Float,
        sample: (Float, Float) -> FloatArray,
    ): FloatArray {
        require(selection.validationError() == null) { selection.validationError().orEmpty() }
        require(width > 0 && height > 0) { "Video effect input dimensions must be positive." }
        fun tex(x: Float, y: Float) = sample(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        val original = tex(u, v)
        if (!selection.isActive) return original
        val aspect = width.toFloat() / height
        val phase = phase(projectTimeUs)
        val seed = seed(clipId, selection.version)
        val styled = original.copyOf()
        val radius = min(width, height) * 0.045f
        val dx = radius / width
        val dy = radius / height
        fun kernel(brights: Boolean = false): FloatArray {
            val sum = FloatArray(4)
            val offsets = arrayOf(
                floatArrayOf(0f, 0f, 0.20f),
                floatArrayOf(dx, 0f, 0.12f), floatArrayOf(-dx, 0f, 0.12f),
                floatArrayOf(0f, dy, 0.12f), floatArrayOf(0f, -dy, 0.12f),
                floatArrayOf(dx, dy, 0.08f), floatArrayOf(-dx, dy, 0.08f),
                floatArrayOf(dx, -dy, 0.08f), floatArrayOf(-dx, -dy, 0.08f),
            )
            for ((ox, oy, weight) in offsets) {
                val t = tex(u + ox, v + oy)
                val bright = if (brights) ColorGradeMath.smoothstep(0.58f, 1f, ColorGradeMath.luma(t[0], t[1], t[2])) else 1f
                for (c in 0..3) sum[c] += t[c] * weight * bright
            }
            return sum
        }
        when (selection.type) {
            VideoEffectType.NONE -> Unit
            VideoEffectType.GRID_2X2 -> tex(mod(u * 2f, 1f), mod(v * 2f, 1f)).copyInto(styled)
            VideoEffectType.TRIPTYCH -> tex(mod(u * 3f, 1f), v).copyInto(styled)
            VideoEffectType.MIRROR -> tex(if (u <= 0.5f) u else 1f - u, v).copyInto(styled)
            VideoEffectType.KALEIDOSCOPE -> {
                val x = (u - 0.5f) * aspect
                val y = v - 0.5f
                val radiusPolar = sqrt(x * x + y * y)
                val wedge = (PI / 3).toFloat()
                val angle = abs(mod(atan2(y, x), wedge) - wedge * 0.5f)
                tex(0.5f + cos(angle) * radiusPolar / aspect, 0.5f + sin(angle) * radiusPolar).copyInto(styled)
            }
            VideoEffectType.PIXELATE -> {
                val cellX = 1f / 24f
                val cellY = aspect / 24f
                tex((floor(u / cellX) + 0.5f) * cellX, (floor(v / cellY) + 0.5f) * cellY).copyInto(styled)
            }
            VideoEffectType.BLUR, VideoEffectType.BLUR_FOCUS, VideoEffectType.TILT_SHIFT -> {
                val mask = when (selection.type) {
                    VideoEffectType.BLUR_FOCUS -> {
                        val x = (u - 0.5f) / 0.32f
                        val y = (v - 0.5f) / 0.28f
                        ColorGradeMath.smoothstep(0.75f, 1.4f, sqrt(x * x + y * y))
                    }
                    VideoEffectType.TILT_SHIFT -> ColorGradeMath.smoothstep(0.12f, 0.35f, abs(v - 0.5f))
                    else -> 1f
                }
                blend(original, kernel(), mask).copyInto(styled)
            }
            VideoEffectType.GLOW -> {
                val glow = kernel(brights = true)
                for (c in 0..2) styled[c] += glow[c] * 0.85f
            }
            VideoEffectType.RGB_SPLIT -> {
                styled[0] = tex(u + 0.025f, v)[0]
                styled[2] = tex(u - 0.025f, v)[2]
            }
            VideoEffectType.GLITCH -> {
                val n = noise(0f, floor(v * 14f), phase, seed)
                val shift = if (n >= 0.35f) (n - 0.5f) * 0.22f else 0f
                tex(u + shift, v).copyInto(styled)
                styled[0] = tex(u + shift + 0.012f, v)[0]
                styled[2] = tex(u + shift - 0.012f, v)[2]
            }
            VideoEffectType.FILM_GRAIN -> {
                val grain = (noise(floor(u * 320f), floor(v * 320f / aspect), phase, seed) - 0.5f) * 0.28f
                for (c in 0..2) styled[c] += grain
            }
            VideoEffectType.VHS -> {
                val tracking = phase / 250f
                val band = 1f - ColorGradeMath.smoothstep(0.015f, 0.05f, abs(v - tracking))
                val wobble = (noise(0f, floor(v * 120f), phase, seed) - 0.5f) * 0.018f + band * 0.055f
                tex(u + wobble, v).copyInto(styled)
                styled[0] = tex(u + wobble + 0.012f, v)[0]
                styled[2] = tex(u + wobble - 0.012f, v)[2]
                val grey = ColorGradeMath.luma(styled[0], styled[1], styled[2])
                val scan = 0.84f + 0.16f * mod(floor(v * 180f), 2f)
                for (c in 0..2) styled[c] = (grey + (styled[c] - grey) * 0.65f) * scan + band * 0.10f
            }
            VideoEffectType.SEPIA, VideoEffectType.DUOTONE -> {
                val luma = ColorGradeMath.luma(original[0], original[1], original[2])
                val dark = if (selection.type == VideoEffectType.SEPIA) floatArrayOf(0.10f, 0.045f, 0.015f) else floatArrayOf(0.045f, 0.08f, 0.22f)
                val light = if (selection.type == VideoEffectType.SEPIA) floatArrayOf(1f, 0.88f, 0.65f) else floatArrayOf(1f, 0.72f, 0.58f)
                for (c in 0..2) styled[c] = dark[c] + (light[c] - dark[c]) * luma
            }
        }
        for (c in 0..2) styled[c] = styled[c].coerceIn(0f, 1f)
        return blend(original, styled, selection.intensity)
    }
}
