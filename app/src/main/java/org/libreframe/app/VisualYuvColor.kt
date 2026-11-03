package org.libreframe.app

import kotlin.math.roundToInt

/** Packed Y/Cb/Cr code values, BT.709 matrix and MPEG limited range, no display-gamma conversion. */
internal fun visualRgbLimitedYuv(rgb: Int): Int {
    val r = (rgb shr 16 and 255) / 255.0
    val g = (rgb shr 8 and 255) / 255.0
    val b = (rgb and 255) / 255.0
    val luma = .2126 * r + .7152 * g + .0722 * b
    val y = (16 + 219 * luma).roundToInt().coerceIn(16, 235)
    val cb = (128 + 224 * (b - luma) / 1.8556).roundToInt().coerceIn(16, 240)
    val cr = (128 + 224 * (r - luma) / 1.5748).roundToInt().coerceIn(16, 240)
    return (y shl 16) or (cb shl 8) or cr
}
