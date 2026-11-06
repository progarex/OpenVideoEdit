package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import java.io.FileNotFoundException
import java.io.IOException

internal class SidecarWriter(private val context: Context) {
    fun write(
        approval: SubtitleApproval,
        destination: Uri,
        isCancelled: () -> Boolean,
        additionalProtectedUris: Set<String> = emptySet(),
    ) {
        require(approval.confirmed) { "Confirm the subtitle sidecar approval first." }
        require(destination.scheme == "content") { "Select a new document-provider destination." }
        val protectedUris = approval.project.renderSourceUris + additionalProtectedUris
        val identities = exportDocumentIdentities(context, destination)
        require(protectedUris.none { source ->
            exportDocumentIdentities(context, Uri.parse(source), metadataOnlySource = true).any { it in identities }
        }) { "An original source, imported subtitle or its alias cannot be an export destination." }
        checkExportCancellation(isCancelled)
        var owned = false
        var failure: Throwable? = null
        try {
            // Never truncate before proving ownership and fresh seekable read/write access.
            requireNotNull(context.contentResolver.openFileDescriptor(destination, "rw")) {
                "Cannot open a fresh seekable read/write subtitle destination."
            }.use { output ->
                val fd = output.fileDescriptor
                val stat = Os.fstat(fd)
                require(stat.st_size == 0L) { "Choose a fresh, empty destination; existing output will not be overwritten." }
                require(Os.lseek(fd, 0, OsConstants.SEEK_SET) == 0L) { "Subtitle destination must be seekable." }
                protectedUris.forEach { source ->
                    // Grants may be absent: metadata export needs no media decoder or readable sources.
                    val descriptor = try {
                        context.contentResolver.openFileDescriptor(Uri.parse(source), "r")
                    } catch (_: SecurityException) {
                        null
                    } catch (_: FileNotFoundException) {
                        null
                    }
                    descriptor?.use {
                        val sourceStat = Os.fstat(it.fileDescriptor)
                        require(sourceStat.st_dev != stat.st_dev || sourceStat.st_ino != stat.st_ino) {
                            "Destination aliases protected original content; it will not be overwritten."
                        }
                    }
                }
                owned = true
                SidecarPayload.writeAndVerify(approval.text.toByteArray(Charsets.UTF_8), approval.sha256,
                    object : SidecarByteChannel {
                        override fun size(): Long = Os.fstat(fd).st_size
                        override fun seekStart() { check(Os.lseek(fd, 0, OsConstants.SEEK_SET) == 0L) }
                        override fun write(bytes: ByteArray, offset: Int, count: Int): Int = Os.write(fd, bytes, offset, count)
                        override fun sync() = Os.fsync(fd)
                        override fun read(bytes: ByteArray): Int = Os.read(fd, bytes, 0, bytes.size)
                    }, isCancelled)
            }
            checkExportCancellation(isCancelled)
        } catch (error: Throwable) {
            failure = error
        }
        failure?.let { error ->
            if (owned) {
                try {
                    TrimExporter(context).deleteAndVerify(destination)
                } catch (cleanup: Throwable) {
                    throw IOException("Subtitle output cleanup could not be verified; output may remain at $destination.", error)
                        .also { it.addSuppressed(cleanup) }
                }
            }
            throw error
        }
    }
}
