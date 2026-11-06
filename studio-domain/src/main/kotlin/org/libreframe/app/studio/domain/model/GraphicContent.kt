package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** How the graphic was added; drives wording and the default size only (both render the same way). */
enum class GraphicKind(val label: String) {
    STICKER("Sticker"),
    PICTURE("Picture"),
}

/**
 * A still image placed on the canvas like a title: a bundled Corto sticker ([stickerId]) or an image the user imported
 * ([uri]). Exactly one of the two is set. Like media, the graphic is contain-fitted inside the canvas at
 * `transform.scale == 1`, so [widthPx] x [heightPx] (the size AFTER any EXIF orientation) only fixes the aspect ratio.
 * Graphic clips have no media: their source range is a virtual 0..duration, exactly like text clips.
 */
@Serializable
data class GraphicContent(
    val kind: GraphicKind = GraphicKind.STICKER,
    /** Bundled sticker id from [CortoStickers]; null for an imported image. */
    val stickerId: String? = null,
    /** content:// URI of an imported image (read grant kept when the provider allows it); null for a bundled sticker. */
    val uri: String? = null,
    val widthPx: Int = CortoStickers.SIZE_PX,
    val heightPx: Int = CortoStickers.SIZE_PX,
    /** Size in bytes of the imported file when it was added (0 = unknown or bundled); a cheap change fingerprint. */
    val sourceBytes: Long = 0L,
    val animationIn: TextAnimation = TextAnimation.NONE,
    val animationOut: TextAnimation = TextAnimation.NONE,
    val animationDurationUs: Long = 400_000L,
) {
    val isBuiltIn: Boolean get() = stickerId != null

    /** Width / height; 1 when the stored size is unusable. */
    val aspect: Float get() = if (widthPx > 0 && heightPx > 0) widthPx.toFloat() / heightPx else 1f

    /** True when exactly one source is set and the size is positive. */
    val isValid: Boolean
        get() = (stickerId != null) != (uri != null) &&
            (stickerId == null || CortoStickers.byId(stickerId) != null) &&
            (uri == null || uri.isNotBlank()) &&
            widthPx > 0 && heightPx > 0 &&
            animationDurationUs >= 0L
}

/** One bundled Corto sticker (a 512 x 512 transparent PNG shipped with the app). */
data class CortoSticker(val id: String, val label: String)

/**
 * The bundled Corto sticker library. Ids are persisted in drafts, so they must never be renamed; the renderer maps an
 * id to its asset file. The artwork is the project owner's Corto brand kit (see docs/privacy-and-licenses.md).
 */
object CortoStickers {
    const val SIZE_PX: Int = 512

    val all: List<CortoSticker> = listOf(
        CortoSticker("hello", "Hello"),
        CortoSticker("love", "Love"),
        CortoSticker("party", "Party"),
        CortoSticker("idea", "Idea"),
        CortoSticker("music", "Music"),
        CortoSticker("cut", "Cut"),
        CortoSticker("done", "Done"),
        CortoSticker("share", "Share"),
        CortoSticker("captions", "Captions"),
        CortoSticker("oops", "Oops"),
        CortoSticker("sleep", "Sleep"),
        CortoSticker("loading", "Loading"),
        CortoSticker("empty", "Empty"),
        CortoSticker("base", "Corto"),
    )

    fun byId(id: String): CortoSticker? = all.firstOrNull { it.id == id }

    /** Content for a bundled sticker, or null for an unknown id. */
    fun content(id: String): GraphicContent? =
        byId(id)?.let { GraphicContent(kind = GraphicKind.STICKER, stickerId = it.id, widthPx = SIZE_PX, heightPx = SIZE_PX) }
}
