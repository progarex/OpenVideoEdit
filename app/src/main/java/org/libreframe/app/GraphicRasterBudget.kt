package org.libreframe.app

internal data class GraphicRasterResources(val bitmaps: Int, val pixels: Long, val textures: Int, val texturePixels: Long)

/** Counts explicit image ownership; there is no shared bitmap/texture cache or GC-based release. */
internal object GraphicRasterBudget {
    private var bitmaps = 0
    private var pixels = 0L
    private var textures = 0
    private var texturePixels = 0L
    @Synchronized fun acquireBitmap(count: Long) {
        require(count in 1..GraphicLimits.PIXELS && bitmaps < GraphicLimits.ASSETS &&
            pixels + count <= GraphicLimits.TOTAL_PIXELS) { "PNG_RASTER_CAP: Decoded graphics exceed the three-raster/3 Mi-pixel budget." }
        bitmaps++; pixels += count
    }
    @Synchronized fun releaseBitmap(count: Long) {
        check(bitmaps > 0 && count in 1..pixels)
        bitmaps--; pixels -= count
    }
    @Synchronized fun acquireTexture(count: Long) {
        require(textures < GraphicLimits.ASSETS && texturePixels + count <= GraphicLimits.TOTAL_PIXELS) {
            "PNG_TEXTURE_CAP: Graphic textures exceed the three-texture/3 Mi-pixel budget."
        }
        textures++; texturePixels += count
    }
    @Synchronized fun releaseTexture(count: Long) {
        check(textures > 0 && count in 1..texturePixels)
        textures--; texturePixels -= count
    }
    @Synchronized fun snapshot() = GraphicRasterResources(bitmaps, pixels, textures, texturePixels)
}
