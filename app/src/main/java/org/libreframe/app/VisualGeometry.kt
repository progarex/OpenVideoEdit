package org.libreframe.app

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal data class VisualPoint(val x: Double, val y: Double)

/** Pixel-edge coordinates, with samples at x+.5/y+.5; input has already been oriented once. */
internal class VisualGeometry(val sourceWidth: Int, val sourceHeight: Int, val canvas: CanvasVisual, val visual: ClipVisual) {
    val cropLeft = visual.crop.left * sourceWidth
    val cropTop = visual.crop.top * sourceHeight
    val cropRight = visual.crop.right * sourceWidth
    val cropBottom = visual.crop.bottom * sourceHeight
    private val cropWidth = cropRight - cropLeft
    private val cropHeight = cropBottom - cropTop
    private val centerX = (cropLeft + cropRight) / 2
    private val centerY = (cropTop + cropBottom) / 2
    private val outputCenterX = canvas.aspect.width * (0.5 + visual.positionX)
    private val outputCenterY = canvas.aspect.height * (0.5 + visual.positionY)
    private val factor: Double

    init {
        require(sourceWidth > 0 && sourceHeight > 0)
        require(cropWidth + 1e-9 >= 1 && cropHeight + 1e-9 >= 1) { "Crop must retain at least one oriented source pixel in each dimension." }
        val rotated = visual.rotationDegrees == 90 || visual.rotationDegrees == 270
        val width = if (rotated) cropHeight else cropWidth
        val height = if (rotated) cropWidth else cropHeight
        val sx = canvas.aspect.width / width
        val sy = canvas.aspect.height / height
        factor = (if (visual.fitMode == VisualFitMode.FIT) min(sx, sy) else max(sx, sy)) * visual.scale
    }

    fun sourceToCanvas(x: Double, y: Double): VisualPoint {
        val u = (x - centerX) * if (visual.mirrorX) -1 else 1
        val v = (y - centerY) * if (visual.mirrorY) -1 else 1
        val rotated = when (visual.rotationDegrees) {
            0 -> VisualPoint(u, v)
            90 -> VisualPoint(-v, u)
            180 -> VisualPoint(-u, -v)
            else -> VisualPoint(v, -u)
        }
        return VisualPoint(outputCenterX + rotated.x * factor, outputCenterY + rotated.y * factor)
    }

    fun canvasToSource(x: Double, y: Double): VisualPoint {
        val u = (x - outputCenterX) / factor
        val v = (y - outputCenterY) / factor
        val rotated = when (visual.rotationDegrees) {
            0 -> VisualPoint(u, v)
            90 -> VisualPoint(v, -u)
            180 -> VisualPoint(-u, -v)
            else -> VisualPoint(-v, u)
        }
        return VisualPoint(
            centerX + rotated.x * if (visual.mirrorX) -1 else 1,
            centerY + rotated.y * if (visual.mirrorY) -1 else 1,
        )
    }

    fun inverseMatrix(): FloatArray {
        val origin = canvasToSource(0.0, 0.0)
        val x = canvasToSource(1.0, 0.0)
        val y = canvasToSource(0.0, 1.0)
        return floatArrayOf(
            (x.x - origin.x).toFloat(), (x.y - origin.y).toFloat(), 0f,
            (y.x - origin.x).toFloat(), (y.y - origin.y).toFloat(), 0f,
            origin.x.toFloat(), origin.y.toFloat(), 1f,
        )
    }
}

internal object VisualColor {
    // Pinned Media3 SDR_VIDEO uses SMPTE170M/BT.709's .45 transfer, not display gamma 2.2.
    fun toLinear(value: Double): Double = if (value < 0.0812) value / 4.5 else ((value + 0.099) / 1.099).pow(1.0 / 0.45)
    fun toElectrical(value: Double): Double = if (value < 0.018) value * 4.5 else 1.099 * value.pow(0.45) - 0.099
    fun background(rgb: Int): FloatArray = floatArrayOf(
        toLinear((rgb shr 16 and 255) / 255.0).toFloat(),
        toLinear((rgb shr 8 and 255) / 255.0).toFloat(),
        toLinear((rgb and 255) / 255.0).toFloat(),
    )
    fun adjust(rgb: DoubleArray, visual: ClipVisual): DoubleArray {
        require(rgb.size == 3 && rgb.all { it.isFinite() })
        val contrast = rgb.map { 0.18 + visual.contrast * (it * 2.0.pow(visual.exposureEv) - 0.18) }
        val luma = contrast[0] * 0.2126 + contrast[1] * 0.7152 + contrast[2] * 0.0722
        return contrast.map { (luma + visual.saturation * (it - luma)).coerceIn(0.0, 1.0) }.toDoubleArray()
    }
}
