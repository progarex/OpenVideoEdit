package org.libreframe.app.studio.domain.port

sealed interface GraphicProbeResult {
    /** [widthPx] x [heightPx] is the displayed size, after EXIF orientation. */
    data class Ok(val widthPx: Int, val heightPx: Int, val sizeBytes: Long, val displayName: String) : GraphicProbeResult

    /** [reason] is plain language for the user; blank means "unreadable". */
    data class Failed(val reason: String) : GraphicProbeResult
}

/**
 * Inspects an image the user picked (sticker file or picture) WITHOUT decoding its pixels: header bounds, orientation
 * and byte size, refusing files over the limits in StudioLimits. Must never throw for unreadable files.
 */
fun interface GraphicProbe {
    suspend fun probe(uri: String): GraphicProbeResult
}
