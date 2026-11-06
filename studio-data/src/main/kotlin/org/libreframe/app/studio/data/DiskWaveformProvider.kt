package org.libreframe.app.studio.data

import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.domain.port.WaveformProvider
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Waveforms with a small memory cache in front of a bounded disk cache. Generation is the only expensive step: one decode
 * runs at a time at background priority, identical requests share it, and cancelling the last interested caller stops it.
 * Sources without audio, and recent failures, are remembered briefly so a screen asking repeatedly costs nothing.
 */
internal class DiskWaveformProvider(
    cacheDir: File,
    private val decoder: PeakDecoder,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    memoryBudgetBytes: Long = DEFAULT_MEMORY_BYTES,
    private val disk: WaveformDiskCache = WaveformDiskCache(cacheDir),
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
) : WaveformProvider {
    private data class Key(val uri: String, val durationUs: Long)

    private val lock = Any()
    private val memory = ByteBoundedLru<String, CachedWaveform>(memoryBudgetBytes, { it.waveform.peaks.size * 4L + 64L })
    private val withoutAudio = HashSet<String>()
    private val diskMisses = HashSet<String>()
    private val failedUntil = HashMap<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val flights = Coalescer<Key, Waveform?>(scope)
    private val decodeMutex = Mutex()
    private val swept = AtomicBoolean(false)

    override fun cached(uri: String): Waveform? {
        synchronized(lock) {
            memory[uri]?.let { return it.waveform }
            if (uri in diskMisses) return null
        }
        // Never wait for a writer: the caller may be the main thread, and load() will find the file anyway.
        val lookup = disk.tryReadLatest(uri)
        if (lookup.busy) return null
        val found = lookup.value
        synchronized(lock) {
            if (found != null) {
                memory.put(uri, found)
            } else {
                if (diskMisses.size >= MAX_REMEMBERED_URIS) diskMisses.clear()
                diskMisses.add(uri)
            }
        }
        return found?.waveform
    }

    override suspend fun load(uri: String, durationUs: Long): Waveform? {
        synchronized(lock) {
            memory[uri]?.let { if (it.durationUs == durationUs) return it.waveform }
            if (uri in withoutAudio) return null
            val retryAt = failedUntil[uri]
            if (retryAt != null) {
                if (elapsedRealtimeMs() < retryAt) return null
                failedUntil.remove(uri)
            }
        }
        return flights.join(Key(uri, durationUs)) { generate(uri, durationUs) }
    }

    /** Stops background work. The provider must not be used afterwards. */
    fun close() {
        scope.cancel()
    }

    private suspend fun generate(uri: String, durationUs: Long): Waveform? {
        if (swept.compareAndSet(false, true)) withContext(ioDispatcher) { disk.sweepStaleTemporaries() }

        val onDisk = withContext(ioDispatcher) { disk.read(uri, durationUs) }
        if (onDisk != null) {
            remember(uri, durationUs, onDisk)
            return onDisk
        }

        return decodeMutex.withLock {
            val result = withContext(ioDispatcher) {
                MediaUris.atBackgroundPriority {
                    decoder.decode(uri, durationUs) { ensureActive() }
                }
            }
            when (result) {
                is PeakDecodeResult.Peaks -> store(uri, durationUs, result.waveform)
                PeakDecodeResult.NoAudio -> {
                    synchronized(lock) {
                        if (withoutAudio.size >= MAX_REMEMBERED_URIS) withoutAudio.clear()
                        withoutAudio.add(uri)
                    }
                    null
                }
                is PeakDecodeResult.Failed -> {
                    synchronized(lock) {
                        if (failedUntil.size >= MAX_REMEMBERED_URIS) failedUntil.clear()
                        failedUntil[uri] = elapsedRealtimeMs() + FAILURE_MEMO_MS
                    }
                    null
                }
            }
        }
    }

    private suspend fun store(uri: String, durationUs: Long, waveform: Waveform): Waveform? {
        if (waveform.peaks.isEmpty()) {
            synchronized(lock) { withoutAudio.add(uri) }
            return null
        }
        // A finished decode is worth keeping even when the last caller has just gone away.
        withContext(NonCancellable + ioDispatcher) { disk.write(uri, durationUs, waveform) }
        remember(uri, durationUs, waveform)
        return waveform
    }

    private fun remember(uri: String, durationUs: Long, waveform: Waveform) {
        synchronized(lock) {
            memory.put(uri, CachedWaveform(durationUs, waveform))
            diskMisses.remove(uri)
            failedUntil.remove(uri)
        }
    }

    companion object {
        const val DEFAULT_MEMORY_BYTES = 8L * 1024 * 1024
        private const val MAX_REMEMBERED_URIS = 256
        private const val FAILURE_MEMO_MS = 15_000L
    }
}
