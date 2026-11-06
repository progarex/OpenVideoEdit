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
        dilateRows(argb, width, height, 0, height)
    }

    /**
     * [dilate] restricted to rows [fromRow, toRow) of an array holding [height] rows; rows outside that range are only
     * read as neighbours. Running it band by band over a bitmap (each band read with one extra row above and below) gives
     * exactly the whole-image result, because filled pixels keep alpha 0 and so are never used as sources.
     */
    fun dilateRows(argb: IntArray, width: Int, height: Int, fromRow: Int, toRow: Int) {
        require(argb.size >= width * height) { "pixel array smaller than $width x $height" }
        for (y in fromRow.coerceAtLeast(0) until toRow.coerceAtMost(height)) {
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

    /**
     * Dilates a mutable, already non-premultiplied bitmap in place, [BAND_ROWS] rows at a time, so a large picture needs
     * only a small scratch buffer instead of a second full-size copy.
     */
    fun dilateInPlace(bitmap: Bitmap) {
        check(bitmap.isMutable && !bitmap.isPremultiplied) { "needs a mutable straight-alpha bitmap" }
        val width = bitmap.width
        val height = bitmap.height
        val buffer = IntArray(width * (BAND_ROWS + 2))
        var bandStart = 0
        while (bandStart < height) {
            val bandEnd = minOf(height, bandStart + BAND_ROWS)
            val top = maxOf(0, bandStart - 1)
            val rows = minOf(height, bandEnd + 1) - top
            bitmap.getPixels(buffer, 0, width, 0, top, width, rows)
            dilateRows(buffer, width, rows, bandStart - top, bandEnd - top)
            bitmap.setPixels(buffer, (bandStart - top) * width, width, 0, bandStart, width, bandEnd - bandStart)
            bandStart = bandEnd
        }
    }

    const val BAND_ROWS = 64
}
