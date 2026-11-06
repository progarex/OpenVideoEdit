package org.libreframe.app.studio.media.effects

import android.graphics.Bitmap

/**
 * Media3's overlay shader blends with STRAIGHT alpha (`overlay.rgb * a + video.rgb * (1 - a)`), but Canvas draws into
 * premultiplied bitmaps. Uploading those as they are would square the alpha at every soft edge and darken it, so title
 * rasters are converted once, here.
 */
internal object StraightAlpha {
    private val NEIGHBOURS = intArrayOf(-1, -1, 0, -1, 1, -1, -1, 0, 1, 0, -1, 1, 0, 1, 1, 1)

    /**
     * Gives every fully transparent pixel (alpha stays 0) the colour of its most opaque 8-neighbour, so bilinear sampling
     * at the glyph edge never mixes in black. Safe in place: filled pixels keep alpha 0 and are never read as sources.
     */
    fun dilate(argb: IntArray, width: Int, height: Int) {
        require(argb.size >= width * height) { "pixel array smaller than $width x $height" }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if ((argb[index] ushr 24) != 0) continue
                var bestAlpha = 0
                var bestRgb = 0
                var n = 0
                while (n < NEIGHBOURS.size) {
                    val nx = x + NEIGHBOURS[n]
                    val ny = y + NEIGHBOURS[n + 1]
                    n += 2
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                    val neighbour = argb[ny * width + nx]
                    val alpha = neighbour ushr 24
                    if (alpha > bestAlpha) {
                        bestAlpha = alpha
                        bestRgb = neighbour and 0x00FFFFFF
                    }
                }
                if (bestAlpha != 0) argb[index] = bestRgb
            }
        }
    }

    /** Returns a non-premultiplied copy of [source] with dilated transparent texels. [source] is recycled. */
    fun fromPremultiplied(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        source.recycle()
        dilate(pixels, width, height)
        val straight = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        straight.isPremultiplied = false
        straight.setPixels(pixels, 0, width, 0, 0, width, height)
        return straight
    }
}
