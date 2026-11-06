package org.libreframe.app

import java.io.Closeable

internal data class TextOverlayResourceSnapshot(
    val titleBitmaps: Int, val captionBitmaps: Int, val titleTextures: Int, val captionTextures: Int,
    val bitmapBytes: Long, val textureBytes: Long,
    val uncertainOwners: Int = 0,
)

/** Counts retained application-owned rasters/textures, not opaque driver allocations or F25 layout scratch. */
internal object TextOverlayResources {
    private val owned = linkedMapOf<String, Long>()
    private val uncertain = mutableSetOf<Any>()

    @Synchronized fun retainUncertain(owner: Any) { uncertain += owner }

    @Synchronized
    fun acquire(caption: Boolean, texture: Boolean, width: Int, height: Int, trace: SequenceRenderTrace?): Closeable {
        require(CanvasAspect.entries.any { it.width == width && it.height == height })
        val key = (if (caption) "caption" else "title") + if (texture) "Texture" else "Bitmap"
        val bytes = width.toLong() * height * 4
        val suffix = if (texture) "Texture" else "Bitmap"
        require(key !in owned && owned.values.all { it == bytes } &&
            owned.filterKeys { it.endsWith(suffix) }.values.sum() + bytes <= 2 * bytes) {
            "TEXT_OVERLAY_RESOURCE_CAP: At most one caption plus one existing title at the current canvas size may be retained."
        }
        owned[key] = bytes
        trace?.acquired(key)
        var closed = false
        return Closeable {
            synchronized(this) {
                if (!closed) {
                    check(owned.remove(key) == bytes)
                    trace?.released(key)
                    closed = true
                }
            }
        }
    }

    @Synchronized fun snapshot() = TextOverlayResourceSnapshot(
        if ("titleBitmap" in owned) 1 else 0, if ("captionBitmap" in owned) 1 else 0,
        if ("titleTexture" in owned) 1 else 0, if ("captionTexture" in owned) 1 else 0,
        owned.filterKeys { it.endsWith("Bitmap") }.values.sum(), owned.filterKeys { it.endsWith("Texture") }.values.sum(),
        uncertain.size,
    )
}
