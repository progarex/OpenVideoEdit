package org.libreframe.app.studio.data

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes ONE scaled frame per request with the platform retriever and keeps the results in a byte-bounded RGB_565
 * cache. Identical requests in flight share one decode, at most two decodes run at once, a handful of opened
 * retrievers is reused across requests, and memory-pressure callbacks shrink everything.
 *
 * There is deliberately no bitmap pool: the platform retriever always allocates its own result, and recycling an
 * evicted frame could blank one a screen is still drawing.
 */
internal class CachingThumbnailProvider(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    maxCacheBytes: Long = defaultCacheBytes(),
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
) : ThumbnailProvider {
    private data class FlightKey(val uri: String, val heightPx: Int, val bucket: Long, val exact: Boolean)

    private val appContext = context.applicationContext
    private val cacheLock = Any()
    private val frames = FrameCache<Bitmap>(maxCacheBytes) { it.allocationByteCount.toLong() }
    private val failures = HashMap<FlightKey, Long>()
    private val pool = RetrieverPool(MAX_OPEN_SOURCES)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val flights = Coalescer<FlightKey, Bitmap?>(scope)
    private val decodePermits = Semaphore(MAX_PARALLEL_DECODES)

    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        override fun onLowMemory() = trimForLevel(LEVEL_COMPLETE)

        override fun onTrimMemory(level: Int) = trimForLevel(level)
    }

    init {
        appContext.registerComponentCallbacks(memoryCallbacks)
    }

    override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? {
        val height = heightPx.coerceIn(MIN_HEIGHT_PX, MAX_HEIGHT_PX)
        val bucket = FrameCache.bucketOf(timeUs)
        return synchronized(cacheLock) { frames.nearest(uri, height, bucket, PEEK_TOLERANCE_BUCKETS) }
    }

    override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? {
        val height = heightPx.coerceIn(MIN_HEIGHT_PX, MAX_HEIGHT_PX)
        val bucket = FrameCache.bucketOf(timeUs)
        val key = FlightKey(uri, height, bucket, exact)
        val hit = synchronized(cacheLock) { frames.get(uri, height, bucket, needExact = exact) }
        if (hit != null) return hit
        if (recentlyFailed(key)) return null
        return flights.join(key) { decodeFlight(key, timeUs) }
    }

    /** Releases every cached frame, retriever and background coroutine. The provider must not be used afterwards. */
    fun close() {
        appContext.unregisterComponentCallbacks(memoryCallbacks)
        scope.cancel()
        pool.closeAll()
        synchronized(cacheLock) {
            frames.clear()
            failures.clear()
        }
    }

    internal fun trimForLevel(level: Int) {
        when {
            level >= LEVEL_BACKGROUND -> {
                clearFrames()
                pool.dropIdle()
            }
            level >= LEVEL_UI_HIDDEN -> {
                trimFrames(0.5)
                pool.dropIdle()
            }
            level >= LEVEL_RUNNING_CRITICAL -> clearFrames()
            level >= LEVEL_RUNNING_LOW -> trimFrames(0.25)
        }
    }

    private fun clearFrames() = synchronized(cacheLock) { frames.clear() }

    private fun trimFrames(keepFraction: Double) = synchronized(cacheLock) {
        frames.trimTo((frames.sizeBytes * keepFraction).toLong())
    }

    private suspend fun decodeFlight(key: FlightKey, timeUs: Long): Bitmap? {
        val entry = pool.acquire(key.uri)
        try {
            return entry.mutex.withLock {
                val cached = synchronized(cacheLock) { frames.get(key.uri, key.heightPx, key.bucket, key.exact) }
                cached ?: decodePermits.withPermit {
                    withContext(ioDispatcher) {
                        MediaUris.atBackgroundPriority { decodeAndStore(entry, key, timeUs) }
                    }
                }
            }
        } finally {
            pool.release(entry)
        }
    }

    /** Blocking. The frame is cached here, not by the caller, so a cancelled request still leaves its frame behind. */
    private fun decodeAndStore(entry: RetrieverPool.Entry, key: FlightKey, timeUs: Long): Bitmap? {
        val bitmap = try {
            decode(entry, timeUs, key.heightPx, key.exact)
        } catch (e: OutOfMemoryError) {
            trimFrames(0.5)
            null
        } catch (e: RuntimeException) {
            null
        }
        synchronized(cacheLock) {
            if (bitmap != null) {
                frames.put(key.uri, key.heightPx, key.bucket, bitmap, key.exact)
                failures.remove(key)
            } else {
                if (failures.size >= MAX_REMEMBERED_FAILURES) failures.clear()
                failures[key] = elapsedRealtimeMs() + FAILURE_MEMO_MS
            }
        }
        return bitmap
    }

    private fun recentlyFailed(key: FlightKey): Boolean = synchronized(cacheLock) {
        val until = failures[key] ?: return@synchronized false
        if (elapsedRealtimeMs() < until) {
            true
        } else {
            failures.remove(key)
            false
        }
    }

    private fun decode(entry: RetrieverPool.Entry, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? {
        val retriever = entry.retriever ?: openRetriever(entry) ?: return null
        val sourceWidth = entry.displayWidth
        val sourceHeight = entry.displayHeight
        var targetHeight = if (sourceHeight > 0) min(heightPx, sourceHeight) else heightPx
        var targetWidth = if (sourceWidth > 0 && sourceHeight > 0) {
            max(1, (targetHeight * sourceWidth.toFloat() / sourceHeight).roundToInt())
        } else {
            max(1, (targetHeight * 16f / 9f).roundToInt())
        }
        if (targetWidth > MAX_WIDTH_PX) {
            targetHeight = max(1, (targetHeight * MAX_WIDTH_PX.toFloat() / targetWidth).roundToInt())
            targetWidth = MAX_WIDTH_PX
        }
        val option = if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        val time = timeUs.coerceAtLeast(0L)
        val frame = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val params = MediaMetadataRetriever.BitmapParams()
                params.preferredConfig = Bitmap.Config.RGB_565
                retriever.getScaledFrameAtTime(time, option, targetWidth, targetHeight, params)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 ->
                retriever.getScaledFrameAtTime(time, option, targetWidth, targetHeight)
            else -> retriever.getFrameAtTime(time, option)?.let { fitInside(it, targetWidth, targetHeight) }
        } ?: return null
        return asRgb565(uprightFor(frame, entry))
    }

    /** Opens the source on the calling thread (which holds the entry's mutex); null when it cannot be read. */
    private fun openRetriever(entry: RetrieverPool.Entry): MediaMetadataRetriever? {
        val now = elapsedRealtimeMs()
        if (now < entry.openFailedUntilMs) return null
        val retriever = MediaMetadataRetriever()
        try {
            val uri = MediaUris.parse(entry.uri) ?: throw IllegalArgumentException("unsupported source")
            MediaUris.open(appContext, uri).use { afd ->
                retriever.setDataSource(afd.fileDescriptor, afd.startOffset, MediaUris.lengthOf(afd))
            }
            val codedWidth = retriever.numeric(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val codedHeight = retriever.numeric(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rotation = AndroidMediaProbe.normalizeRotation(
                retriever.numeric(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION),
            )
            val quarterTurn = rotation == 90 || rotation == 270
            entry.rotationDegrees = rotation
            entry.displayWidth = if (quarterTurn) codedHeight else codedWidth
            entry.displayHeight = if (quarterTurn) codedWidth else codedHeight
            entry.retriever = retriever
            return retriever
        } catch (e: Exception) {
            retriever.release()
            entry.openFailedUntilMs = now + FAILURE_MEMO_MS
            return null
        }
    }

    private fun MediaMetadataRetriever.numeric(key: Int): Int =
        try {
            extractMetadata(key)?.toIntOrNull() ?: 0
        } catch (e: RuntimeException) {
            0
        }

    /**
     * The platform is documented to return upright frames, but that was not verifiable for every device. When the frame's
     * orientation contradicts the probed display orientation of a quarter-turned source, apply the rotation here.
     */
    private fun uprightFor(frame: Bitmap, entry: RetrieverPool.Entry): Bitmap {
        val rotation = entry.rotationDegrees
        if (rotation != 90 && rotation != 270) return frame
        val expectedPortrait = entry.displayHeight > entry.displayWidth
        val expectedLandscape = entry.displayWidth > entry.displayHeight
        val needsTurn = (expectedPortrait && frame.width > frame.height) ||
            (expectedLandscape && frame.height > frame.width)
        if (!needsTurn) return frame
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val turned = Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
        if (turned !== frame) frame.recycle()
        return turned
    }

    private fun asRgb565(frame: Bitmap): Bitmap {
        if (frame.config == Bitmap.Config.RGB_565) return frame
        val converted = frame.copy(Bitmap.Config.RGB_565, false) ?: return frame
        if (converted !== frame) frame.recycle()
        return converted
    }

    /** API 26 path: the platform returns a full-size frame, so shrink it at once and release the original. */
    private fun fitInside(source: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        val scale = min(1f, min(maxWidth.toFloat() / source.width, maxHeight.toFloat() / source.height))
        if (scale >= 1f) return source
        val width = max(1, (source.width * scale).roundToInt())
        val height = max(1, (source.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(source, width, height, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    companion object {
        const val MIN_HEIGHT_PX = 16
        const val MAX_HEIGHT_PX = 1080
        const val MAX_WIDTH_PX = 2048
        const val MAX_OPEN_SOURCES = 3
        const val MAX_PARALLEL_DECODES = 2
        const val PEEK_TOLERANCE_BUCKETS = 200L
        private const val MAX_REMEMBERED_FAILURES = 64
        private const val FAILURE_MEMO_MS = 2_000L

        // Numeric ComponentCallbacks2.TRIM_MEMORY_* values; the named constants are deprecated on newer platforms.
        private const val LEVEL_RUNNING_LOW = 10
        private const val LEVEL_RUNNING_CRITICAL = 15
        private const val LEVEL_UI_HIDDEN = 20
        private const val LEVEL_BACKGROUND = 40
        private const val LEVEL_COMPLETE = 80

        fun defaultCacheBytes(): Long =
            (Runtime.getRuntime().maxMemory() / 8).coerceIn(8L * 1024 * 1024, 48L * 1024 * 1024)
    }
}
