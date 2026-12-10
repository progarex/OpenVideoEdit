package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** Original, bounded SDR operators. Names are persisted, not enum ordinals. */
@Serializable
enum class VideoEffectType(val label: String, val description: String) {
    NONE("None", "Keep the selected clip unchanged."),
    GRID_2X2("Repeated 2 × 2", "Four repeated copies of the selected clip, not four independent videos."),
    TRIPTYCH("Repeated triptych", "Three side-by-side repeated copies of the selected clip, not independent cameras."),
    BLUR("Soft blur", "A fixed nine-sample soft blur across the selected clip."),
    BLUR_FOCUS("Centre focus", "Blur outside a fixed central ellipse; no subject detection or tracking."),
    TILT_SHIFT("Tilt band", "Blur above and below a fixed horizontal focus band."),
    GLOW("Highlight glow", "Spread bright pixels into a soft, additive halo."),
    PIXELATE("Mosaic pixels", "Resample the selected clip into a coarse square-pixel mosaic."),
    RGB_SPLIT("Channel offset", "Separate red and blue horizontally around the green channel."),
    GLITCH("Signal fracture", "Deterministic project-timed horizontal band displacement and channel separation."),
    FILM_GRAIN("Silver grain", "Original procedural monochrome grain, seeded by clip identity and project time."),
    VHS("Tape signal", "Project-timed line wobble, colour bleed, scan lines and a tracking band."),
    SEPIA("Sepia ink", "Map luminance to an original warm brown-and-cream palette."),
    DUOTONE("Ink and coral", "Map luminance between deep indigo and pale coral."),
    KALEIDOSCOPE("Sixfold prism", "Fold source coordinates into six mirrored radial wedges."),
    MIRROR("Centre reflection", "Reflect the left half of the selected clip across its centre."),
}

@Serializable
data class VideoEffectSelection(
    val type: VideoEffectType = VideoEffectType.NONE,
    val intensity: Float = 1f,
    val version: Int = 1,
) {
    val isActive: Boolean get() = type != VideoEffectType.NONE && intensity > 0f

    /** Validate bypassed selections too: an unknown saved operator must not silently become supported. */
    fun validationError(): String? = when {
        !intensity.isFinite() -> "Video effect strength must be a finite number. Enter a value from 0 to 1."
        intensity !in 0f..1f -> "Video effect strength must be from 0 to 1. Correct the strength before applying or exporting."
        version != 1 -> "Video effect version $version is unsupported. Use version 1 or reopen with a compatible Corto version."
        else -> null
    }
}
