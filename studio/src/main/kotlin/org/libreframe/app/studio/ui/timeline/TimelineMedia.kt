package org.libreframe.app.studio.ui.timeline

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.domain.port.WaveformProvider

/**
 * Frames and waveforms behind the timeline strips. Drawing only ever peeks (never decodes or holds a bitmap); the
 * requests for the visible window run in the background and bump [revision] so the canvases redraw when one lands.
 */
@Stable
internal class TimelineMedia(
    private val thumbnails: ThumbnailProvider,
    private val waveforms: WaveformProvider,
) {
    private var version by mutableIntStateOf(0)

    /** Read this in a draw lambda to be redrawn when a frame or waveform finishes loading. */
    val revision: Int get() = version

    private val loaded = HashSet<TileKey>()
    private val failed = HashSet<TileKey>()
    private val pending = HashSet<String>()
    private val withoutAudio = HashSet<String>()
    private val waveformCache = object : LinkedHashMap<String, Waveform>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Waveform>): Boolean = size > MAX_WAVEFORMS
    }

    fun thumbnail(uri: String, timeUs: Long, heightPx: Int): Bitmap? = thumbnails.peek(uri, timeUs, heightPx)

    fun waveform(uri: String): Waveform? = waveformCache[uri]

    /**
     * Loads the missing frames of [wanted], nearest first, a few at a time. Cancelling (a newer window) stops the
     * decodes; frames already loaded stay in the provider's own cache. Failed frames are not retried until they
     * leave the wanted set.
     */
    suspend fun loadTiles(wanted: List<TileKey>) {
        val wantedSet = wanted.toHashSet()
        loaded.retainAll(wantedSet)
        failed.retainAll(wantedSet)
        coroutineScope {
            val gate = Semaphore(MAX_PARALLEL_LOADS)
            for (key in wanted) {
                if (key in loaded || key in failed) continue
                launch {
                    gate.withPermit {
                        val bitmap = try {
                            thumbnails.load(key.uri, key.timeUs, key.heightPx, exact = false)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            null
                        }
                        if (bitmap != null) {
                            loaded.add(key)
                            version++
                        } else {
                            failed.add(key)
                        }
                    }
                }
            }
        }
    }

    /** One load per source, independent of the window; [scope] must outlive window changes. */
    fun requestWaveforms(scope: CoroutineScope, sources: List<AudioSource>) {
        for (source in sources) {
            val uri = source.uri
            if (uri in waveformCache || uri in withoutAudio || !pending.add(uri)) continue
            scope.launch {
                try {
                    val found = withContext(Dispatchers.IO) { runCatching { waveforms.cached(uri) }.getOrNull() }
                        ?: try {
                            waveforms.load(uri, source.durationUs)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            null
                        }
                    if (found != null) waveformCache[uri] = found else withoutAudio.add(uri)
                    version++
                } finally {
                    pending.remove(uri)
                }
            }
        }
    }

    private companion object {
        const val MAX_PARALLEL_LOADS = 3
        const val MAX_WAVEFORMS = 8
    }
}
