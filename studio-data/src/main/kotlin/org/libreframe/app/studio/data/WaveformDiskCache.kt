package org.libreframe.app.studio.data

import org.libreframe.app.studio.domain.port.Waveform
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.CRC32
import kotlin.concurrent.withLock

internal class CachedWaveform(val durationUs: Long, val waveform: Waveform)

/** Outcome of a non-blocking lookup: [busy] means another thread holds the cache, so nothing is known yet. */
internal class DiskLookup(val value: CachedWaveform?, val busy: Boolean)

/**
 * Rebuildable on-disk waveform store: one checksummed file per (source, duration), bounded in bytes with
 * least-recently-used eviction. Because every entry can be regenerated from its source, corrupt, truncated or foreign
 * files are deleted on sight. It only ever touches files it created inside [dir]. Writes are best-effort and
 * atomic; operations are serialised by one lock.
 */
internal class WaveformDiskCache(
    private val dir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = ReentrantLock()

    fun read(uri: String, durationUs: Long): Waveform? = lock.withLock {
        val file = fileFor(uri, durationUs)
        val cached = decode(file) ?: return@withLock null
        if (cached.durationUs != durationUs) {
            file.delete()
            return@withLock null
        }
        file.setLastModified(clock())
        cached.waveform
    }

    /** Most recently used entry for [uri] whatever its duration; used when the caller does not know the duration. */
    fun readLatest(uri: String): CachedWaveform? = lock.withLock { latestLocked(uri) }

    /** Like [readLatest] but gives up instead of waiting for a write in progress (safe for the main thread). */
    fun tryReadLatest(uri: String): DiskLookup {
        if (!lock.tryLock()) return DiskLookup(null, busy = true)
        try {
            return DiskLookup(latestLocked(uri), busy = false)
        } finally {
            lock.unlock()
        }
    }

    fun write(uri: String, durationUs: Long, waveform: Waveform) = lock.withLock {
        val bytes = encode(durationUs, waveform)
        if (bytes.size > maxBytes) return@withLock
        val target = fileFor(uri, durationUs)
        val tmp = File(dir, target.name + TEMP_SUFFIX)
        try {
            dir.mkdirs()
            AtomicFiles.writeDurably(tmp, bytes)
            AtomicFiles.replace(tmp, target)
        } catch (_: IOException) {
            tmp.delete()
            return@withLock
        }
        target.setLastModified(clock())
        evictBeyondBudget(keep = target)
    }

    /** Removes interrupted writes older than ten minutes. */
    fun sweepStaleTemporaries() = lock.withLock {
        val now = clock()
        dir.listFiles { _, name -> name.endsWith(TEMP_SUFFIX) }?.forEach { file ->
            if (now - file.lastModified() > STALE_TEMP_MS) file.delete()
        }
    }

    fun clear() = lock.withLock {
        dir.listFiles { _, name -> name.endsWith(EXTENSION) || name.endsWith(TEMP_SUFFIX) }?.forEach { it.delete() }
    }

    fun totalBytes(): Long = lock.withLock {
        dir.listFiles { _, name -> name.endsWith(EXTENSION) }?.sumOf { it.length() } ?: 0L
    }

    private fun latestLocked(uri: String): CachedWaveform? {
        val prefix = hashOf(uri) + "-"
        val candidates = dir.listFiles { _, name -> name.startsWith(prefix) && name.endsWith(EXTENSION) } ?: return null
        for (file in candidates.sortedByDescending { it.lastModified() }) {
            val cached = decode(file) ?: continue
            file.setLastModified(clock())
            return cached
        }
        return null
    }

    private fun evictBeyondBudget(keep: File) {
        val files = dir.listFiles { _, name -> name.endsWith(EXTENSION) } ?: return
        var total = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            if (file == keep) continue
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    private fun fileFor(uri: String, durationUs: Long) = File(dir, "${hashOf(uri)}-$durationUs$EXTENSION")

    private fun hashOf(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    private fun encode(durationUs: Long, waveform: Waveform): ByteArray {
        val count = waveform.peaks.size
        val buffer = ByteBuffer.allocate(HEADER_BYTES + count * 4 + 4)
        buffer.putInt(MAGIC).putShort(VERSION).putInt(waveform.peaksPerSecond).putLong(durationUs).putInt(count)
        for (peak in waveform.peaks) buffer.putFloat(peak)
        val crc = CRC32().apply { update(buffer.array(), 0, buffer.position()) }
        buffer.putInt(crc.value.toInt())
        return buffer.array()
    }

    /** Returns the entry, or null after deleting [file] when it is unreadable, foreign, truncated or fails its checksum. */
    private fun decode(file: File): CachedWaveform? {
        if (!file.isFile) return null
        val length = file.length()
        if (length < HEADER_BYTES + 4 || length > MAX_FILE_BYTES) {
            file.delete()
            return null
        }
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        val buffer = ByteBuffer.wrap(bytes)
        val magic = buffer.getInt()
        val version = buffer.getShort()
        val peaksPerSecond = buffer.getInt()
        val durationUs = buffer.getLong()
        val count = buffer.getInt()
        val structurallyValid = magic == MAGIC && version == VERSION && peaksPerSecond in 1..MAX_PEAKS_PER_SECOND &&
            durationUs >= 0L && count in 0..PeakReducer.MAX_PEAKS && bytes.size == HEADER_BYTES + count * 4 + 4
        if (!structurallyValid) {
            file.delete()
            return null
        }
        val crc = CRC32().apply { update(bytes, 0, bytes.size - 4) }
        if (crc.value.toInt() != ByteBuffer.wrap(bytes, bytes.size - 4, 4).getInt()) {
            file.delete()
            return null
        }
        val peaks = FloatArray(count)
        buffer.asFloatBuffer().get(peaks)
        return CachedWaveform(durationUs, Waveform(peaksPerSecond, peaks))
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 20L * 1024 * 1024
        const val EXTENSION = ".wvf"
        private const val TEMP_SUFFIX = ".tmp"
        private const val STALE_TEMP_MS = 10 * 60_000L
        private const val MAGIC = 0x57564631
        private const val VERSION: Short = 1
        private const val HEADER_BYTES = 4 + 2 + 4 + 8 + 4
        private const val MAX_PEAKS_PER_SECOND = 1_000
        private const val MAX_FILE_BYTES = HEADER_BYTES.toLong() + PeakReducer.MAX_PEAKS * 4L + 4L
    }
}
