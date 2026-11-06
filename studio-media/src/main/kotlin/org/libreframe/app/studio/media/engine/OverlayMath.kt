package org.libreframe.app.studio.media.engine

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Transform

/*
 * The ONE place that converts the domain's placement convention (offsets in canvas fractions, y DOWN, rotation
 * CLOCKWISE) to Media3's (NDC, y UP, rotation COUNTER-CLOCKWISE). Pure arithmetic; unit-tested on the JVM.
 */

private fun finiteOr(value: Float, fallback: Float): Float = if (value.isNaN() || value.isInfinite()) fallback else value

/**
 * Where a layer sits on the canvas. [anchorX]/[anchorY] are NDC offsets of the layer centre from the canvas centre (y up),
 * [scale] multiplies the contain-fitted layer, [rotationDegreesCcw] is Media3's counter-clockwise convention.
 */
internal data class Placement(
    val anchorX: Float,
    val anchorY: Float,
    val scale: Float,
    val rotationDegreesCcw: Float,
    val alpha: Float,
) {
    val isIdentity: Boolean get() = this == IDENTITY

    /**
     * Column-major 4x4 for Media3's GlMatrixTransformation. The transform is scale + rotation about the canvas centre,
     * done in PIXEL space (so a rotated 16:9 frame is not sheared), followed by the translation.
     */
    fun matrix(canvasWidth: Int, canvasHeight: Int): FloatArray {
        val aspect = canvasHeight.toFloat() / canvasWidth.toFloat()
        val radians = Math.toRadians(rotationDegreesCcw.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        val m = FloatArray(16)
        m[0] = scale * c
        m[1] = scale * s / aspect
        m[4] = -scale * s * aspect
        m[5] = scale * c
        m[10] = 1f
        m[12] = anchorX
        m[13] = anchorY
        m[15] = 1f
        return m
    }

    companion object {
        val IDENTITY = Placement(anchorX = 0f, anchorY = 0f, scale = 1f, rotationDegreesCcw = 0f, alpha = 1f)

        fun from(transform: Transform): Placement = Placement(
            anchorX = 2f * finiteOr(transform.x, 0f),
            anchorY = 0f - 2f * finiteOr(transform.y, 0f),
            scale = finiteOr(transform.scale, 1f).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE),
            rotationDegreesCcw = 0f - finiteOr(transform.rotationDegrees, 0f),
            alpha = finiteOr(transform.opacity, 1f).coerceIn(0f, 1f),
        )
    }
}

/** RGB matrix (column-major) that scales colour by [alpha]; with a black canvas behind a layer this is its opacity. */
internal fun opacityMatrix(alpha: Float): FloatArray {
    val a = finiteOr(alpha, 1f).coerceIn(0f, 1f)
    val m = FloatArray(16)
    m[0] = a
    m[5] = a
    m[10] = a
    m[15] = 1f
    return m
}

/** Media3 `Crop` arguments: NDC, y up, right > left and top > bottom. */
internal data class CropNdc(val left: Float, val right: Float, val bottom: Float, val top: Float)

private const val MIN_CROP_FRACTION = 0.01f

/** The sanitised crop as fractions of the (upright) source frame, never smaller than 1 % per axis. */
internal fun sanitizedCrop(crop: CropRect): CropRect {
    val left = finiteOr(crop.left, 0f).coerceIn(0f, 1f - MIN_CROP_FRACTION)
    val top = finiteOr(crop.top, 0f).coerceIn(0f, 1f - MIN_CROP_FRACTION)
    val right = finiteOr(crop.right, 1f).coerceIn(minOf(left + MIN_CROP_FRACTION, 1f), 1f)
    val bottom = finiteOr(crop.bottom, 1f).coerceIn(minOf(top + MIN_CROP_FRACTION, 1f), 1f)
    return CropRect(left, top, right, bottom)
}

/** Null when the crop keeps the whole frame. */
internal fun cropToNdc(crop: CropRect): CropNdc? {
    if (crop.isFull) return null
    val c = sanitizedCrop(crop)
    return CropNdc(left = 2f * c.left - 1f, right = 2f * c.right - 1f, bottom = 1f - 2f * c.bottom, top = 1f - 2f * c.top)
}

/**
 * Size to downscale a layer to (even numbers, aspect kept, never an upscale) BEFORE its colour pass, so grading runs at
 * about canvas resolution instead of source resolution. Null when the source is unknown or already small enough.
 */
internal fun preScaleSize(displayWidth: Int, displayHeight: Int, crop: CropRect, canvas: Canvas): Pair<Int, Int>? {
    if (displayWidth <= 0 || displayHeight <= 0) return null
    val c = sanitizedCrop(crop)
    val width = displayWidth * (c.right - c.left)
    val height = displayHeight * (c.bottom - c.top)
    val k = min(canvas.width / width, canvas.height / height)
    if (k >= 1f) return null
    val even = { v: Float -> (v.roundToInt() - v.roundToInt() % 2).coerceAtLeast(2) }
    return even(width * k) to even(height * k)
}
