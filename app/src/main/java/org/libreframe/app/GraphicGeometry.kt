package org.libreframe.app

import kotlin.math.min
import kotlin.math.pow

/** Canvas coordinates are normalized, top-left origin; quarter turns are clockwise. */
internal class GraphicGeometry(assetWidth: Int, assetHeight: Int, canvasWidth: Int, canvasHeight: Int, overlay: GraphicOverlay) {
    val centerX = overlay.centerX
    val centerY = overlay.centerY
    val rotationDegrees = overlay.rotationDegrees
    val width: Double
    val height: Double
    init {
        require(assetWidth > 0 && assetHeight > 0 && canvasWidth > 0 && canvasHeight > 0)
        val sideways = rotationDegrees in setOf(90, 270)
        val rotatedWidth = if (sideways) assetHeight else assetWidth
        val rotatedHeight = if (sideways) assetWidth else assetHeight
        val scale = min(overlay.sizeFraction * canvasWidth / rotatedWidth, overlay.sizeFraction * canvasHeight / rotatedHeight)
        width = rotatedWidth * scale / canvasWidth
        height = rotatedHeight * scale / canvasHeight
    }

    fun sourceUv(canvasX: Double, canvasY: Double): Pair<Double, Double>? {
        val x = (canvasX - centerX) / width + .5
        val y = (canvasY - centerY) / height + .5
        if (x < 0 || y < 0 || x >= 1 || y >= 1) return null
        return when (rotationDegrees) {
            0 -> x to y
            90 -> y to 1 - x
            180 -> 1 - x to 1 - y
            270 -> 1 - y to x
            else -> error("Unsupported graphic rotation.")
        }
    }
}

internal fun graphicVisibleAt(overlay: GraphicOverlay, projectTimeUs: Long): Boolean =
    overlay.visible && projectTimeUs >= overlay.startUs && projectTimeUs < overlay.endUs

internal fun graphicSrgbToLinear(code: Double): Double =
    if (code <= .04045) code / 12.92 else ((code + .055) / 1.055).pow(2.4)

internal fun graphicNormalAlpha(backgroundLinear: Double, straightSrgb: Double, pixelAlpha: Double, opacity: Double): Double {
    require(listOf(backgroundLinear, straightSrgb, pixelAlpha, opacity).all { it.isFinite() && it in 0.0..1.0 })
    val alpha = pixelAlpha * opacity
    return backgroundLinear * (1 - alpha) + graphicSrgbToLinear(straightSrgb) * alpha
}
