package org.libreframe.app.studio.data

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Helpers shared by the probe, thumbnail and waveform paths. Only local `content://` and `file://` sources are opened. */
internal object MediaUris {
    /** Same sentinel the platform uses for [android.media.MediaMetadataRetriever.setDataSource] without a length. */
    private const val UNBOUNDED_LENGTH = 0x7ffffffffffffffL

    /** Returns null for anything that is not a local source (http(s) and other schemes are never opened). */
    fun parse(raw: String): Uri? {
        if (raw.isBlank()) return null
        if (raw.startsWith("/")) return Uri.fromFile(File(raw))
        val uri = Uri.parse(raw) ?: return null
        return when (uri.scheme?.lowercase()) {
            ContentResolver.SCHEME_CONTENT, ContentResolver.SCHEME_FILE -> uri
            else -> null
        }
    }

    /** Opens [uri] read-only; the caller must close the result. Throws SecurityException or FileNotFoundException. */
    fun open(context: Context, uri: Uri): AssetFileDescriptor =
        context.contentResolver.openAssetFileDescriptor(uri, "r")
            ?: throw FileNotFoundException("The provider returned no data for $uri")

    fun lengthOf(afd: AssetFileDescriptor): Long =
        if (afd.declaredLength < 0L) UNBOUNDED_LENGTH else afd.declaredLength

    /** Best human-readable name for the source; never throws and may be empty. */
    fun displayName(context: Context, uri: Uri): String {
        val fromProvider = if (uri.scheme == ContentResolver.SCHEME_CONTENT) queryDisplayName(context, uri) else null
        if (!fromProvider.isNullOrBlank()) return fromProvider
        val path = uri.path.orEmpty()
        return path.substringAfterLast('/')
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    /** Runs [block] with background thread priority and restores the previous priority afterwards. */
    inline fun <T> atBackgroundPriority(block: () -> T): T {
        val tid = Process.myTid()
        val previous = Process.getThreadPriority(tid)
        Process.setThreadPriority(tid, Process.THREAD_PRIORITY_BACKGROUND)
        try {
            return block()
        } finally {
            Process.setThreadPriority(tid, previous)
        }
    }
}

/** MediaFormat getters that tolerate absent keys and the int/long/float mismatches different extractors produce. */
internal fun MediaFormat.optionalLong(key: String): Long? {
    if (!containsKey(key)) return null
    return try {
        getLong(key)
    } catch (e: ClassCastException) {
        optionalInt(key)?.toLong()
    }
}

internal fun MediaFormat.optionalInt(key: String): Int? {
    if (!containsKey(key)) return null
    return try {
        getInteger(key)
    } catch (e: ClassCastException) {
        try {
            getFloat(key).toInt()
        } catch (e2: ClassCastException) {
            null
        }
    }
}

internal fun MediaFormat.optionalFloat(key: String): Float? {
    if (!containsKey(key)) return null
    return try {
        getFloat(key)
    } catch (e: ClassCastException) {
        try {
            getInteger(key).toFloat()
        } catch (e2: ClassCastException) {
            null
        }
    }
}
