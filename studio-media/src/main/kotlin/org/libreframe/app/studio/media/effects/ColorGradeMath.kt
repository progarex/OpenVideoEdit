package org.libreframe.app.studio.media.effects

import kotlin.math.sqrt
import org.libreframe.app.studio.domain.model.ColorAdjustments

/**
 * Shader-ready form of [ColorAdjustments]. Neutral adjustments map to [IDENTITY], which both the GLSL program and the
 * CPU reference [ColorGradeMath.gradePixel] treat as an exact pass-through.
 */
internal data class GradeUniforms(
    val brightness: Float,
    val contrast: Float,
    val shadows: Float,
    val highlights: Float,
    val temperature: Float,
    val tint: Float,
    val saturation: Float,
    val sharpness: Float,
    val vignette: Float,
) {
    companion object {
        const val BRIGHTNESS_RANGE = 0.5f
        const val CONTRAST_RANGE = 1f
        const val TONE_RANGE = 0.3f
        const val TEMPERATURE_RANGE = 0.1f
        const val TINT_RANGE = 0.1f
        const val SATURATION_RANGE = 1f
        const val SHARPNESS_RANGE = 1.5f

        val IDENTITY = GradeUniforms(0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f)

        fun from(adjustments: ColorAdjustments): GradeUniforms {
            val a = adjustments.coerced()
            return GradeUniforms(
                brightness = a.brightness.orZero() * BRIGHTNESS_RANGE,
                contrast = 1f + a.contrast.orZero() * CONTRAST_RANGE,
                shadows = a.shadows.orZero() * TONE_RANGE,
                highlights = a.highlights.orZero() * TONE_RANGE,
                temperature = a.temperature.orZero() * TEMPERATURE_RANGE,
                tint = a.tint.orZero() * TINT_RANGE,
                saturation = 1f + a.saturation.orZero() * SATURATION_RANGE,
                sharpness = a.sharpness.orZero() * SHARPNESS_RANGE,
                vignette = a.vignette.orZero(),
            )
        }

        // coerceIn passes NaN through; a stray NaN must never reach the GPU.
        private fun Float.orZero(): Float = if (isNaN()) 0f else this
    }
}

/**
 * The colour-grade maths in one place. [gradePixel] is the CPU twin of the fragment shader built by [ColorGradeShader]; both
 * apply, in this order, on gamma-encoded SDR RGB (Media3's default SDR working space, no linearisation):
 * unsharp mask, brightness (add), contrast (about 0.5), shadows/highlights (quadratic luma-weighted lift, monotone),
 * temperature (red up, blue down), tint (green/magenta, luma neutral), saturation (about Rec.709 luma), vignette, clamp.
 */
internal object ColorGradeMath {
    const val LUMA_R = 0.2126f
    const val LUMA_G = 0.7152f
    const val LUMA_B = 0.0722f

    /** Green weight of the tint axis; (1, -TINT_GREEN, 1) has exactly zero Rec.709 luma. */
    const val TINT_GREEN = (LUMA_R + LUMA_B) / LUMA_G

    const val VIGNETTE_INNER = 0.35f
    const val VIGNETTE_OUTER = 1f

    /** Scales the distance from the centre so that the frame corner has radius 1 (elliptical in non-square frames). */
    const val CORNER_RADIUS_SCALE = 1.41421356f

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun luma(r: Float, g: Float, b: Float): Float = LUMA_R * r + LUMA_G * g + LUMA_B * b

    /** Multiplier applied to the colour at texture coordinate ([u], [v]); 1 at the centre, `1 - vignette` at the corners. */
    fun vignetteFactor(u: Float, v: Float, vignette: Float): Float {
        if (vignette <= 0f) return 1f
        val dx = u - 0.5f
        val dy = v - 0.5f
        val radius = sqrt(dx * dx + dy * dy) * CORNER_RADIUS_SCALE
        return 1f - vignette * smoothstep(VIGNETTE_INNER, VIGNETTE_OUTER, radius)
    }

    /**
     * Grades the colour in `rgb[0..2]` in place. [blurRgb] is the mean of the four edge-clamped neighbours and is only
     * read when sharpness is above zero. ([u], [v]) is the texture coordinate of the pixel centre.
     */
    fun gradePixel(rgb: FloatArray, blurRgb: FloatArray?, u: Float, v: Float, g: GradeUniforms) {
        var r = rgb[0]
        var gr = rgb[1]
        var b = rgb[2]

        if (g.sharpness > 0f && blurRgb != null) {
            r += g.sharpness * (r - blurRgb[0])
            gr += g.sharpness * (gr - blurRgb[1])
            b += g.sharpness * (b - blurRgb[2])
        }

        r += g.brightness
        gr += g.brightness
        b += g.brightness

        r = (r - 0.5f) * g.contrast + 0.5f
        gr = (gr - 0.5f) * g.contrast + 0.5f
        b = (b - 0.5f) * g.contrast + 0.5f

        val l = luma(r, gr, b).coerceIn(0f, 1f)
        val toneLift = g.shadows * (1f - l) * (1f - l) + g.highlights * l * l
        r += toneLift
        gr += toneLift
        b += toneLift

        r += g.temperature
        b -= g.temperature

        r += g.tint
        gr -= g.tint * TINT_GREEN
        b += g.tint

        val grey = luma(r, gr, b)
        r = grey + (r - grey) * g.saturation
        gr = grey + (gr - grey) * g.saturation
        b = grey + (b - grey) * g.saturation

        if (g.vignette > 0f) {
            val factor = vignetteFactor(u, v, g.vignette)
            r *= factor
            gr *= factor
            b *= factor
        }

        rgb[0] = r.coerceIn(0f, 1f)
        rgb[1] = gr.coerceIn(0f, 1f)
        rgb[2] = b.coerceIn(0f, 1f)
    }
}
