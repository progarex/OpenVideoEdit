package org.libreframe.app.studio.media

import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.media.effects.TITLE_REF_HEIGHT
import org.libreframe.app.studio.media.effects.TextLayoutEngine
import org.libreframe.app.studio.media.effects.layoutKey

data class TextBounds(val widthPx: Float, val heightPx: Float)

/**
 * Measures a title exactly as the renderer lays it out, so the preview's drag/scale/rotate handles hug the real glyphs.
 * Implementation (android.text.StaticLayout, same code path as the overlay rasteriser) is owned by E-Effects.
 * Needs the Android text stack, so it cannot run in plain JVM unit tests. Safe to call from any thread.
 */
object TextLayoutMetrics {
    private const val CACHE_ENTRIES = 16

    // Only the fields that change the box size take part in the key, so recolouring or re-animating a title is a hit.
    private data class Key(val layoutContent: TextContent, val canvasWidthPx: Int, val canvasHeightPx: Int)

    private val cache = object : LinkedHashMap<Key, TextBounds>(CACHE_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, TextBounds>?): Boolean = size > CACHE_ENTRIES
    }

    /** Size of the title box in canvas pixels at scale 1.0 for a canvas of [canvasWidthPx] x [canvasHeightPx]. */
    fun measure(content: TextContent, canvasWidthPx: Int, canvasHeightPx: Int): TextBounds {
        if (canvasWidthPx <= 0 || canvasHeightPx <= 0) return TextBounds(0f, 0f)
        val key = Key(content.layoutKey(), canvasWidthPx, canvasHeightPx)
        synchronized(cache) { cache[key] }?.let { return it }

        val layout = TextLayoutEngine.layout(content, canvasWidthPx, canvasHeightPx)
        val referenceToCanvas = canvasHeightPx / TITLE_REF_HEIGHT
        val bounds = TextBounds(layout.boxWidth * referenceToCanvas, layout.boxHeight * referenceToCanvas)
        synchronized(cache) { cache[key] = bounds }
        return bounds
    }
}
