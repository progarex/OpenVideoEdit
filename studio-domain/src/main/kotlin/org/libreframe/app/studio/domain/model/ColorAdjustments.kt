package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/**
 * The nine per-clip adjustments. Ranges: brightness, contrast, saturation, temperature, tint, highlights and
 * shadows are in -1..1 (0 = neutral); sharpness and vignette are 0..1.
 * The renderer owns the exact math; the domain only stores and blends the numbers.
 */
@Serializable
data class ColorAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val sharpness: Float = 0f,
    val vignette: Float = 0f,
) {
    val isIdentity: Boolean get() = this == NONE

    operator fun plus(other: ColorAdjustments) = ColorAdjustments(
        brightness + other.brightness,
        contrast + other.contrast,
        saturation + other.saturation,
        temperature + other.temperature,
        tint + other.tint,
        highlights + other.highlights,
        shadows + other.shadows,
        sharpness + other.sharpness,
        vignette + other.vignette,
    ).coerced()

    fun scaled(factor: Float) = ColorAdjustments(
        brightness * factor,
        contrast * factor,
        saturation * factor,
        temperature * factor,
        tint * factor,
        highlights * factor,
        shadows * factor,
        sharpness * factor,
        vignette * factor,
    ).coerced()

    fun coerced() = ColorAdjustments(
        brightness.coerceIn(-1f, 1f),
        contrast.coerceIn(-1f, 1f),
        saturation.coerceIn(-1f, 1f),
        temperature.coerceIn(-1f, 1f),
        tint.coerceIn(-1f, 1f),
        highlights.coerceIn(-1f, 1f),
        shadows.coerceIn(-1f, 1f),
        sharpness.coerceIn(0f, 1f),
        vignette.coerceIn(0f, 1f),
    )

    companion object {
        val NONE = ColorAdjustments()
    }
}

/** An original, deterministic look expressed as adjustments. Blended by intensity, never a hidden LUT. */
@Serializable
data class FilterPreset(val id: String, val name: String, val adjustments: ColorAdjustments)

object FilterPresets {
    val NONE = FilterPreset("none", "Original", ColorAdjustments.NONE)

    val ALL: List<FilterPreset> = listOf(
        NONE,
        FilterPreset("vivid", "Vivid", ColorAdjustments(contrast = 0.12f, saturation = 0.35f, shadows = -0.05f, sharpness = 0.15f)),
        FilterPreset("sunrise", "Sunrise", ColorAdjustments(brightness = 0.04f, saturation = 0.15f, temperature = 0.35f, tint = 0.08f, highlights = -0.1f)),
        FilterPreset("chill", "Chill", ColorAdjustments(brightness = 0.02f, contrast = 0.05f, saturation = -0.05f, temperature = -0.35f, tint = -0.05f)),
        FilterPreset("noir", "Noir", ColorAdjustments(contrast = 0.3f, saturation = -1f, shadows = -0.15f, vignette = 0.3f)),
        FilterPreset("retro", "Retro", ColorAdjustments(contrast = -0.1f, saturation = -0.25f, temperature = 0.2f, tint = 0.1f, highlights = -0.1f, vignette = 0.25f)),
        FilterPreset("matte", "Matte", ColorAdjustments(contrast = -0.2f, saturation = -0.1f, highlights = -0.1f, shadows = 0.25f)),
        FilterPreset("cine", "Cine", ColorAdjustments(contrast = 0.2f, saturation = -0.1f, temperature = -0.1f, tint = -0.05f, highlights = -0.05f, shadows = -0.1f, vignette = 0.2f)),
        FilterPreset("pop", "Pop", ColorAdjustments(brightness = 0.05f, contrast = 0.2f, saturation = 0.5f, sharpness = 0.2f)),
        FilterPreset("dusk", "Dusk", ColorAdjustments(brightness = -0.08f, contrast = 0.1f, saturation = 0.1f, temperature = 0.25f, tint = 0.2f, vignette = 0.25f)),
        FilterPreset("peach", "Peach haze", ColorAdjustments(brightness = 0.05f, contrast = -0.08f, saturation = -0.12f, temperature = 0.22f, tint = 0.12f, highlights = -0.08f, shadows = 0.12f)),
        FilterPreset("copper", "Copper light", ColorAdjustments(brightness = -0.02f, contrast = 0.18f, saturation = -0.08f, temperature = 0.42f, tint = 0.04f, highlights = -0.12f, shadows = -0.08f)),
        FilterPreset("silver", "Silver paper", ColorAdjustments(brightness = 0.03f, contrast = 0.14f, saturation = -1f, temperature = -0.08f, highlights = -0.15f, shadows = 0.10f, sharpness = 0.08f)),
        FilterPreset("teal_amber", "Teal amber", ColorAdjustments(contrast = 0.16f, saturation = 0.14f, temperature = -0.18f, tint = -0.22f, highlights = 0.12f, shadows = -0.14f)),
        FilterPreset("pastel", "Pastel wash", ColorAdjustments(brightness = 0.08f, contrast = -0.24f, saturation = -0.28f, temperature = 0.06f, tint = 0.06f, highlights = -0.18f, shadows = 0.22f)),
        FilterPreset("deep_blue", "Blue hour", ColorAdjustments(brightness = -0.06f, contrast = 0.22f, saturation = 0.10f, temperature = -0.48f, tint = 0.08f, highlights = -0.06f, shadows = -0.18f, vignette = 0.18f)),
    )

    fun byId(id: String?): FilterPreset? = ALL.firstOrNull { it.id == id }
}

@Serializable
data class FilterSelection(
    val presetId: String? = null,
    /** 0..1 blend of the preset on top of the manual adjustments. */
    val intensity: Float = 1f,
)

@Serializable
data class ClipEffects(
    val adjustments: ColorAdjustments = ColorAdjustments.NONE,
    val filter: FilterSelection = FilterSelection(),
    val videoEffect: VideoEffectSelection = VideoEffectSelection(),
) {
    /** Single parameter set the renderer applies: manual adjustments plus the preset scaled by intensity. */
    fun resolved(): ColorAdjustments {
        val preset = FilterPresets.byId(filter.presetId) ?: return adjustments
        return adjustments + preset.adjustments.scaled(filter.intensity.coerceIn(0f, 1f))
    }

    val isIdentity: Boolean get() = resolved().isIdentity && !videoEffect.isActive
}
