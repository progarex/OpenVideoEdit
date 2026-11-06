package org.libreframe.app.studio.data

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProbeResult
import java.io.FileNotFoundException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads the facts a project needs about a source with the platform retriever and extractor. Both are attached to the same
 * read-only descriptor, so any `content://` or `file://` URI works and nothing is copied. Never throws for bad media.
 */
internal class AndroidMediaProbe(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MediaProbe {
    private val appContext = context.applicationContext

    override suspend fun probe(uri: String): ProbeResult = withContext(dispatcher) {
        try {
            probeBlocking(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ProbeResult.Failed("Corto no longer has access to this file. Pick it again.")
        } catch (e: FileNotFoundException) {
            ProbeResult.Failed("The file is missing or was moved.")
        } catch (e: Exception) {
            ProbeResult.Failed("This file could not be read as video or audio.")
        }
    }

    override suspend fun isReadable(uri: String): Boolean = withContext(dispatcher) {
        try {
            val parsed = MediaUris.parse(uri)
            if (parsed == null) {
                false
            } else {
                MediaUris.open(appContext, parsed).use { afd ->
                    val size = if (afd.declaredLength >= 0L) afd.declaredLength else afd.parcelFileDescriptor.statSize
                    size != 0L
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private fun probeBlocking(raw: String): ProbeResult {
        val uri = MediaUris.parse(raw)
            ?: return ProbeResult.Failed("Only files stored on this device can be imported.")
        var afd: AssetFileDescriptor? = null
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            afd = MediaUris.open(appContext, uri)
            return readInfo(raw, uri, afd, retriever, extractor)
        } finally {
            extractor.release()
            retriever.release()
            afd?.close()
        }
    }

    private fun readInfo(
        raw: String,
        uri: Uri,
        afd: AssetFileDescriptor,
        retriever: MediaMetadataRetriever,
        extractor: MediaExtractor,
    ): ProbeResult {
        val length = MediaUris.lengthOf(afd)
        val retrieverReady = try {
            retriever.setDataSource(afd.fileDescriptor, afd.startOffset, length)
            true
        } catch (e: RuntimeException) {
            false
        }
        val extractorReady = try {
            extractor.setDataSource(afd.fileDescriptor, afd.startOffset, length)
            true
        } catch (e: Exception) {
            false
        }
        if (!retrieverReady && !extractorReady) {
            return ProbeResult.Failed("This file could not be read as video or audio.")
        }

        var hasVideo = false
        var hasAudio = false
        var codedWidth = 0
        var codedHeight = 0
        var trackRotation = 0
        var frameRate = 0f
        var trackDurationUs = 0L
        if (extractorReady) {
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                trackDurationUs = max(trackDurationUs, format.optionalLong(MediaFormat.KEY_DURATION) ?: 0L)
                if (mime.startsWith("video/") && !hasVideo) {
                    hasVideo = true
                    codedWidth = format.optionalInt(MediaFormat.KEY_WIDTH) ?: 0
                    codedHeight = format.optionalInt(MediaFormat.KEY_HEIGHT) ?: 0
                    trackRotation = format.optionalInt(MediaFormat.KEY_ROTATION) ?: 0
                    frameRate = format.optionalFloat(MediaFormat.KEY_FRAME_RATE) ?: 0f
                } else if (mime.startsWith("audio/")) {
                    hasAudio = true
                }
            }
        }

        var durationUs = 0L
        var rotation = trackRotation
        var mimeType: String? = null
        if (retrieverReady) {
            durationUs = (retriever.metadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1_000L
            if (!extractorReady) {
                hasVideo = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null
                hasAudio = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
            }
            if (hasVideo) {
                if (codedWidth <= 0 || codedHeight <= 0) {
                    codedWidth = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    codedHeight = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                }
                retriever.metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { rotation = it }
                if (frameRate <= 0f) frameRate = retrieverFrameRate(retriever, durationUs)
            }
            mimeType = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        }
        if (durationUs <= 0L) durationUs = trackDurationUs

        if (!hasVideo && !hasAudio) return ProbeResult.Failed("The file contains no video or audio.")
        if (durationUs <= 0L) return ProbeResult.Failed("The length of this file could not be determined.")
        if (hasVideo && (codedWidth <= 0 || codedHeight <= 0)) {
            return ProbeResult.Failed("The video size of this file could not be determined.")
        }

        return ProbeResult.Ok(
            MediaInfo(
                uri = raw,
                displayName = MediaUris.displayName(appContext, uri),
                durationUs = durationUs,
                width = if (hasVideo) codedWidth else 0,
                height = if (hasVideo) codedHeight else 0,
                rotationDegrees = if (hasVideo) normalizeRotation(rotation) else 0,
                frameRate = if (hasVideo) frameRate.coerceIn(0f, MAX_FRAME_RATE) else 0f,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                mimeType = mimeType ?: providerType(uri),
            ),
        )
    }

    private fun providerType(uri: Uri): String? = try {
        appContext.contentResolver.getType(uri)
    } catch (e: Exception) {
        null
    }

    private fun retrieverFrameRate(retriever: MediaMetadataRetriever, durationUs: Long): Float {
        val frameCount = retriever.metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0L
        if (frameCount > 0L && durationUs > 0L) return frameCount * 1_000_000f / durationUs
        return retriever.metadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
    }

    private fun MediaMetadataRetriever.metadata(key: Int): String? =
        try {
            extractMetadata(key)
        } catch (e: RuntimeException) {
            null
        }

    companion object {
        private const val MAX_FRAME_RATE = 960f

        /** Snaps any angle to 0, 90, 180 or 270. */
        fun normalizeRotation(degrees: Int): Int {
            val wrapped = ((degrees % 360) + 360) % 360
            return ((wrapped / 90f).roundToInt() * 90) % 360
        }
    }
}
