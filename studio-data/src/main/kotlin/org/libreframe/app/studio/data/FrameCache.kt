package org.libreframe.app.studio.data

import java.util.TreeSet
import kotlin.math.abs

internal data class FrameKey(val uri: String, val heightPx: Int, val bucket: Long)

/** [exact] is true when the frame is the precise frame of its bucket rather than the nearest sync frame. */
internal class CachedFrame<B : Any>(val frame: B, val exact: Boolean)

/**
 * Byte-bounded cache of decoded preview frames keyed by (source, height, 5 ms time bucket) with a per-(source, height)
 * time index for nearest-frame lookups. Evicted frames are never recycled because a caller may still be drawing them.
 * Not thread-safe: owners synchronise.
 */
internal class FrameCache<B : Any>(maxBytes: Long, sizeOf: (B) -> Long) {
    private val index = HashMap<Pair<String, Int>, TreeSet<Long>>()
    private val lru = ByteBoundedLru<FrameKey, CachedFrame<B>>(
        maxBytes = maxBytes,
        sizeOf = { sizeOf(it.frame) },
        onRemoved = { key, _ -> unindex(key) },
    )

    val sizeBytes: Long get() = lru.sizeBytes
    val count: Int get() = lru.count

    /** Frame stored for exactly this bucket. [needExact] rejects nearest-sync frames. */
    fun get(uri: String, heightPx: Int, bucket: Long, needExact: Boolean): B? {
        val hit = lru[FrameKey(uri, heightPx, bucket)] ?: return null
        return if (needExact && !hit.exact) null else hit.frame
    }

    /** Stores a frame; an exact frame is never replaced by a non-exact one. Returns false when it was not stored. */
    fun put(uri: String, heightPx: Int, bucket: Long, frame: B, exact: Boolean): Boolean {
        val key = FrameKey(uri, heightPx, bucket)
        val existing = lru[key]
        if (existing != null && existing.exact && !exact) return false
        if (!lru.put(key, CachedFrame(frame, exact))) return false
        index.getOrPut(uri to heightPx) { TreeSet() }.add(bucket)
        return true
    }

    /** Frame whose bucket is closest to [bucket] (ties go to the earlier one) within [toleranceBuckets], or null. */
    fun nearest(uri: String, heightPx: Int, bucket: Long, toleranceBuckets: Long): B? {
        val times = index[uri to heightPx] ?: return null
        val before = times.floor(bucket)
        val after = times.ceiling(bucket)
        val best = when {
            before == null -> after
            after == null -> before
            bucket - before <= after - bucket -> before
            else -> after
        } ?: return null
        if (abs(best - bucket) > toleranceBuckets) return null
        return lru[FrameKey(uri, heightPx, best)]?.frame
    }

    fun trimTo(limitBytes: Long) = lru.trimTo(limitBytes)

    fun clear() = lru.clear()

    private fun unindex(key: FrameKey) {
        val pair = key.uri to key.heightPx
        val times = index[pair] ?: return
        times.remove(key.bucket)
        if (times.isEmpty()) index.remove(pair)
    }

    companion object {
        const val BUCKET_US = 5_000L

        fun bucketOf(timeUs: Long): Long = Math.floorDiv(timeUs.coerceAtLeast(0L) + BUCKET_US / 2, BUCKET_US)
    }
}
