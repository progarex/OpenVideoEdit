package org.libreframe.app.studio.data

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.sync.Mutex

/**
 * Keeps a few opened [MediaMetadataRetriever]s because reopening a source dominates the cost of one thumbnail.
 * Entries are reference counted and only idle entries are evicted, so a decode in progress never loses its retriever.
 * Entries are created for every requested source but the retriever itself is opened lazily by the decoding thread.
 */
internal class RetrieverPool(private val maxEntries: Int) {
    class Entry(val uri: String) {
        /** Serialises use of [retriever]; platform retrievers are not safe for concurrent calls. */
        val mutex = Mutex()

        // Guarded by the pool lock.
        internal var users = 0
        internal var detached = false

        // Owned by whoever holds [mutex]; read by the pool only once [users] is zero.
        var retriever: MediaMetadataRetriever? = null
        var displayWidth = 0
        var displayHeight = 0
        var rotationDegrees = 0
        var openFailedUntilMs = 0L

        fun closeRetriever() {
            val open = retriever ?: return
            retriever = null
            try {
                open.release()
            } catch (e: RuntimeException) {
                // Nothing useful to do: the native object is gone either way.
            }
        }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>(8, 0.75f, true)

    val size: Int get() = synchronized(lock) { entries.size }

    fun acquire(uri: String): Entry {
        val dropped = ArrayList<Entry>()
        val entry = synchronized(lock) {
            val found = entries.getOrPut(uri) { Entry(uri) }
            found.users++
            trimLocked(dropped)
            found
        }
        dropped.forEach { it.closeRetriever() }
        return entry
    }

    fun release(entry: Entry) {
        val dropped = ArrayList<Entry>()
        synchronized(lock) {
            entry.users--
            if (entry.detached && entry.users == 0) dropped.add(entry)
            trimLocked(dropped)
        }
        dropped.forEach { it.closeRetriever() }
    }

    /** Closes the retrievers of every entry nobody is using (memory pressure, UI hidden). */
    fun dropIdle() {
        val dropped = ArrayList<Entry>()
        synchronized(lock) {
            val iterator = entries.values.iterator()
            while (iterator.hasNext()) {
                val candidate = iterator.next()
                if (candidate.users == 0) {
                    iterator.remove()
                    candidate.detached = true
                    dropped.add(candidate)
                }
            }
        }
        dropped.forEach { it.closeRetriever() }
    }

    /** Forgets every entry; busy ones close their retriever when their last user releases them. */
    fun closeAll() {
        val dropped = ArrayList<Entry>()
        synchronized(lock) {
            for (candidate in entries.values) {
                candidate.detached = true
                if (candidate.users == 0) dropped.add(candidate)
            }
            entries.clear()
        }
        dropped.forEach { it.closeRetriever() }
    }

    private fun trimLocked(dropped: MutableList<Entry>) {
        if (entries.size <= maxEntries) return
        val iterator = entries.values.iterator()
        while (entries.size > maxEntries && iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate.users == 0) {
                iterator.remove()
                candidate.detached = true
                dropped.add(candidate)
            }
        }
    }
}
