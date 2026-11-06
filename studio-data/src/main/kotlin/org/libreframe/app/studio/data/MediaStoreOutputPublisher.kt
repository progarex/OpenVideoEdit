package org.libreframe.app.studio.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URI

/**
 * Saves a finished export into the shared gallery (`Movies/Corto`). The new row stays pending while bytes are written and is
 * published only once the stored size matches the source, so the gallery never shows a half-written video. A row created by
 * this call is deleted on any failure or cancellation; an existing item is never overwritten or removed. After a verified
 * save the source is deleted when (and only when) it lives in the app's cache, which is what "moves" means for an export.
 */
internal class MediaStoreOutputPublisher(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : OutputPublisher {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver get() = appContext.contentResolver

    override suspend fun publish(filePath: String, displayName: String): PublishResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return PublishResult.Failed("Saving to the gallery requires Android 10 or newer.")
        }
        return withContext(ioDispatcher) { publishFile(filePath, displayName) }
    }

    private suspend fun publishFile(filePath: String, displayName: String): PublishResult {
        val source = sourceFile(filePath) ?: return PublishResult.Failed("The exported video could not be found.")
        val length = source.length()
        if (length <= 0L) return PublishResult.Failed("The exported video is empty.")

        val requestedName = OutputNaming.unique(OutputNaming.resolve(displayName, clockMs()), existingNames())
        val row: Uri? = try {
            resolver.insert(collection(), newItem(requestedName))
        } catch (e: SecurityException) {
            return PublishResult.Failed(NOT_ALLOWED)
        } catch (e: RuntimeException) {
            return PublishResult.Failed(GENERIC_FAILURE)
        }
        if (row == null) return PublishResult.Failed("The gallery refused to create the video.")

        var published = false
        try {
            copyTo(row, source, length)
            verifyStored(row, length)
            commit(row)
            published = true
            val savedName = storedName(row) ?: requestedName
            deleteIfAppCache(source)
            return PublishResult.Saved(row.toString(), savedName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            return PublishResult.Failed(NOT_ALLOWED)
        } catch (e: IOException) {
            return PublishResult.Failed(describe(e))
        } catch (e: RuntimeException) {
            return PublishResult.Failed(GENERIC_FAILURE)
        } finally {
            if (!published) withContext(NonCancellable) { deletePending(row) }
        }
    }

    private suspend fun copyTo(row: Uri, source: File, expected: Long) {
        val descriptor = resolver.openFileDescriptor(row, "wt")
            ?: throw IOException("The gallery did not open the new video for writing.")
        var copied = 0L
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            FileInputStream(source).use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copied += read
                }
            }
            output.flush()
            try {
                output.fd.sync()
            } catch (e: IOException) {
                // Not every provider-backed descriptor can be synced; the size checks still apply.
            }
            if (copied != expected) throw VerificationException()
            val stored = descriptor.statSize
            if (stored >= 0L && stored != expected) throw VerificationException()
        }
    }

    /** Reopens the finished item on a fresh descriptor, so what is checked is what the gallery will serve. */
    private fun verifyStored(row: Uri, expected: Long) {
        val descriptor = resolver.openFileDescriptor(row, "r") ?: throw VerificationException()
        descriptor.use {
            val stored = it.statSize
            if (stored >= 0L && stored != expected) throw VerificationException()
        }
    }

    private fun commit(row: Uri) {
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        val changed = try {
            resolver.update(row, values, null, null)
        } catch (e: RuntimeException) {
            // The failure can surface after the provider already published the row; only a verified publish counts.
            if (isPublished(row)) 1 else throw e
        }
        if (changed != 1) throw IOException("The gallery did not publish the video.")
    }

    private fun isPublished(row: Uri): Boolean = try {
        resolver.query(row, arrayOf(MediaStore.Video.Media.IS_PENDING), null, null, null)?.use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) == 0
        } ?: false
    } catch (e: RuntimeException) {
        false
    }

    /** Deletes the row only while it is still our pending item, so a published video can never be removed here. */
    private fun deletePending(row: Uri) {
        try {
            resolver.delete(
                row,
                "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.IS_PENDING}=?",
                arrayOf(appContext.packageName, "1"),
            )
        } catch (e: Exception) {
            // Nothing more can be done; the platform expires abandoned pending rows on its own.
        }
    }

    /** The provider renames on a clash, so the name actually stored is read back. */
    private fun storedName(row: Uri): String? = try {
        resolver.query(row, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (e: RuntimeException) {
        null
    }

    /** Names this app already published in the folder; best effort, because the provider also refuses to overwrite. */
    private fun existingNames(): List<String> = try {
        val names = ArrayList<String>()
        resolver.query(
            collection(),
            arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.RELATIVE_PATH}=?",
            arrayOf(appContext.packageName, RELATIVE_PATH),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let { names.add(it) }
        }
        names
    } catch (e: RuntimeException) {
        emptyList()
    }

    private fun collection(): Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun newItem(name: String) = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE)
        put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_PATH)
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }

    private fun sourceFile(filePath: String): File? {
        val file = try {
            if (filePath.startsWith("file:", ignoreCase = true)) File(URI(filePath)) else File(filePath)
        } catch (e: Exception) {
            return null
        }
        return file.takeIf { it.isFile }
    }

    private fun deleteIfAppCache(source: File) {
        try {
            val path = source.canonicalFile
            val roots = buildList<File> {
                add(appContext.cacheDir)
                appContext.externalCacheDirs?.forEach { if (it != null) add(it) }
            }
            if (roots.any { path.startsWith(it.canonicalFile) }) source.delete()
        } catch (e: Exception) {
            // The saved copy is what matters; a leftover cache file does no harm.
        }
    }

    private fun describe(e: IOException): String {
        if (e is VerificationException) return "The saved copy did not match the export, so it was discarded."
        val text = e.message.orEmpty()
        return if (text.contains("ENOSPC", ignoreCase = true) || text.contains("No space left", ignoreCase = true)) {
            "There is not enough free storage to save the video."
        } else {
            GENERIC_FAILURE
        }
    }

    private class VerificationException : IOException("The stored video does not match the export.")

    private companion object {
        const val MIME_TYPE = "video/mp4"
        const val RELATIVE_PATH = "Movies/Corto/"
        const val COPY_BUFFER_BYTES = 256 * 1024
        const val NOT_ALLOWED = "Corto is not allowed to save to the gallery."
        const val GENERIC_FAILURE = "The video could not be saved to the gallery."
    }
}
