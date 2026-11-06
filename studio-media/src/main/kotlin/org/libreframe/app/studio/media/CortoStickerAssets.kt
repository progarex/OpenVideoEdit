package org.libreframe.app.studio.media

/** Where the bundled Corto sticker PNGs live inside the app's assets (shared by the renderer and the picker UI). */
object CortoStickerAssets {
    const val DIRECTORY: String = "corto-stickers"

    fun path(stickerId: String): String = "$DIRECTORY/$stickerId.png"
}
