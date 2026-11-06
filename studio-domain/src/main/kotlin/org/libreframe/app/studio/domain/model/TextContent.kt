package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** System font families available on every Android device; mapped to a Typeface by the renderers. */
enum class TextFont(val label: String, val family: String) {
    SANS("Sans", "sans-serif"),
    SERIF("Serif", "serif"),
    MONO("Mono", "monospace"),
    CONDENSED("Condensed", "sans-serif-condensed"),
    CASUAL("Casual", "casual"),
    CURSIVE("Cursive", "cursive"),
}

enum class TextAlignment { START, CENTER, END }

enum class TextAnimation(val label: String) {
    NONE("None"),
    FADE("Fade"),
    SLIDE("Slide"),
    POP("Pop"),
}

/**
 * Everything needed to render a title. Sizes are fractions of the canvas HEIGHT so the same title looks identical
 * in the preview and at any export resolution.
 */
@Serializable
data class TextContent(
    val text: String = "Your text",
    val font: TextFont = TextFont.SANS,
    val sizeFraction: Float = 0.07f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val bold: Boolean = false,
    val italic: Boolean = false,
    val alignment: TextAlignment = TextAlignment.CENTER,
    /** 0 disables the outline. Fraction of canvas height. */
    val strokeWidthFraction: Float = 0f,
    val strokeColorArgb: Int = 0xFF000000.toInt(),
    val shadow: Boolean = false,
    val shadowColorArgb: Int = 0x99000000.toInt(),
    /** Alpha 0 means no background box. */
    val backgroundColorArgb: Int = 0x00000000,
    val animationIn: TextAnimation = TextAnimation.NONE,
    val animationOut: TextAnimation = TextAnimation.NONE,
    val animationDurationUs: Long = 400_000L,
)
