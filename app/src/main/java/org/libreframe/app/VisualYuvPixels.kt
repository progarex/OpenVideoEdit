package org.libreframe.app

import java.nio.ByteBuffer

/** Snapshot native plane descriptors once; Image.getPlanes() returns arrays that must not be fetched per pixel. */
internal class VisualYuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int) {
    val origin = buffer.position()
    init { require(rowStride > 0 && pixelStride > 0) }
}

internal fun convertVisualYuvToRgba(
    planes: List<VisualYuvPlane>,
    cropLeft: Int, cropTop: Int, width: Int, height: Int, rotation: Int,
    rgba: ByteBuffer, isCancelled: () -> Boolean,
): Boolean {
    require(planes.size == 3 && cropLeft >= 0 && cropTop >= 0 && width > 0 && height > 0)
    require(rotation in setOf(0, 90, 180, 270))
    require(width.toLong() * height * 4 <= rgba.capacity())
    val yp = planes[0]
    val up = planes[1]
    val vp = planes[2]
    val sideways = rotation == 90 || rotation == 270
    val outputWidth = if (sideways) height else width
    val outputHeight = if (sideways) width else height
    rgba.clear()
    for (y in 0 until height) {
        if (isCancelled()) return false
        val sourceY = cropTop + y
        val yRow = yp.origin + sourceY * yp.rowStride
        val uRow = up.origin + sourceY / 2 * up.rowStride
        val vRow = vp.origin + sourceY / 2 * vp.rowStride
        for (x in 0 until width) {
            val sourceX = cropLeft + x
            val rgb = visualYuvRgb(
                yp.buffer.get(yRow + sourceX * yp.pixelStride).toInt() and 255,
                up.buffer.get(uRow + sourceX / 2 * up.pixelStride).toInt() and 255,
                vp.buffer.get(vRow + sourceX / 2 * vp.pixelStride).toInt() and 255,
            )
            val ox: Int
            val oy: Int
            when (rotation) {
                0 -> { ox = x; oy = y }
                90 -> { ox = height - 1 - y; oy = x }
                180 -> { ox = width - 1 - x; oy = height - 1 - y }
                else -> { ox = y; oy = width - 1 - x }
            }
            val offset = ((outputHeight - 1 - oy) * outputWidth + ox) * 4
            rgba.put(offset, (rgb shr 16 and 255).toByte())
            rgba.put(offset + 1, (rgb shr 8 and 255).toByte())
            rgba.put(offset + 2, (rgb and 255).toByte())
            rgba.put(offset + 3, 255.toByte())
        }
    }
    rgba.position(0)
    rgba.limit(outputWidth * outputHeight * 4)
    return true
}
