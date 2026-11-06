package org.libreframe.app.studio.data

import android.graphics.Bitmap

/**
 * Bounded, background frame provider for timeline thumbnails and the trim/scrub frame preview.
 * Implementations decode on a background dispatcher, keep an LRU cache bounded in BYTES, reuse bitmaps through a pool
 * and must be safe for 4K / long sources (never decode more than the single requested frame).
 * Returned bitmaps are owned by the provider: callers draw them but must not recycle or mutate them.
 */
interface ThumbnailProvider {
    /** Non-blocking cache lookup (safe in composition/draw). Returns the nearest cached frame for the key or null. */
    fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap?

    /**
     * Returns a frame scaled to [heightPx] tall (aspect preserved). [exact] = true decodes the precise frame at
     * [timeUs] (trim and scrub preview); false may use the nearest sync frame (timeline strip thumbnails).
     * Cancelling the caller cancels the decode. Returns null when the source cannot be decoded.
     */
    suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean = false): Bitmap?
}
