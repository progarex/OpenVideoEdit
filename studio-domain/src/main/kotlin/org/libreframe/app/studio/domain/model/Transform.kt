package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** Visible part of the source frame, as fractions of its width/height (0..1). */
@Serializable
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    companion object {
        val FULL = CropRect()
    }
}

/**
 * Placement of a clip on the project canvas.
 *
 * Coordinates are canvas-normalised so the same values work at any preview or export resolution:
 *  - [x], [y]: offset of the clip centre from the canvas centre, as a fraction of canvas width/height.
 *    Positive x is right, positive y is DOWN (screen convention).
 *  - [scale]: 1.0 means the clip is contain-fitted inside the canvas (media) or has its natural size (text).
 *  - [rotationDegrees]: clockwise, as seen on screen.
 *  - [opacity]: 0..1.
 */
@Serializable
data class Transform(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val crop: CropRect = CropRect.FULL,
) {
    companion object {
        val IDENTITY = Transform()
        const val MIN_SCALE = 0.05f
        const val MAX_SCALE = 8f
    }
}

enum class BlendMode(val label: String) {
    NORMAL("Normal"),

    /** Not renderable with the Media3 1.11 compositor; kept in the model so drafts stay forward-compatible. */
    SCREEN("Screen"),
    MULTIPLY("Multiply"),
}
