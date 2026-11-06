package org.libreframe.app.studio.data

/**
 * Access-ordered map bounded by the summed byte size of its values (never by entry count).
 * A value larger than the whole budget is rejected instead of evicting everything else.
 * Not thread-safe: owners synchronise. [onRemoved] runs for every eviction, replacement and removal and must not
 * touch this cache.
 */
internal class ByteBoundedLru<K : Any, V : Any>(
    maxBytes: Long,
    private val sizeOf: (V) -> Long,
    private val onRemoved: (K, V) -> Unit = { _, _ -> },
) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)

    var maxBytes: Long = maxBytes
        private set

    var sizeBytes: Long = 0L
        private set

    val count: Int get() = map.size

    operator fun get(key: K): V? = map[key]

    fun containsKey(key: K): Boolean = map.containsKey(key)

    /** Stores [value]; returns false (and keeps nothing for [key]) when it alone exceeds the budget. */
    fun put(key: K, value: V): Boolean {
        remove(key)
        val size = sizeOf(value)
        if (size > maxBytes) return false
        map[key] = value
        sizeBytes += size
        trimTo(maxBytes)
        return true
    }

    fun remove(key: K): V? {
        val value = map.remove(key) ?: return null
        sizeBytes -= sizeOf(value)
        onRemoved(key, value)
        return value
    }

    /** Evicts least-recently-used entries until at most [limitBytes] remain. */
    fun trimTo(limitBytes: Long) {
        val iterator = map.entries.iterator()
        while (sizeBytes > limitBytes && iterator.hasNext()) {
            val entry = iterator.next()
            iterator.remove()
            sizeBytes -= sizeOf(entry.value)
            onRemoved(entry.key, entry.value)
        }
    }

    fun clear() {
        val removed = map.entries.map { it.key to it.value }
        map.clear()
        sizeBytes = 0L
        removed.forEach { (key, value) -> onRemoved(key, value) }
    }
}
