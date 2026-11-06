package org.libreframe.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException

/** Existing render transfer guard, shared by Media3 and approved native transition stages. */
internal class SequenceRenderOutputTransfer(private val context: Context) {
    fun transfer(
        plan: SequenceRenderPlan, destination: Uri, prepared: PreparedRenderSources, stage: File,
        isCancelled: () -> Boolean, trace: SequenceRenderTrace?, diagnostics: SequenceExportDiagnostics,
        expectedStageSha256: String? = null, produceStage: () -> Int,
    ): SequenceRenderReceipt {
        require(plan.allRenderSources.none { sameDocument(Uri.parse(it.uri), destination) }) {
            "Destination aliases an original source."
        }
        var ownsDestination = false
        try {
            diagnostics.stage("DESTINATION_ADMISSION")
            return context.contentResolver.openFileDescriptor(destination, "rw")
                .useSequenceResource(trace, "destinationDescriptor") { output ->
                    requireNotNull(output) { "Cannot open a fresh seekable destination." }
                    val outputStat = Os.fstat(output.fileDescriptor)
                    prepared.originalDescriptors.forEach { original ->
                        val stat = Os.fstat(original.fileDescriptor)
                        require(stat.st_dev != outputStat.st_dev || stat.st_ino != outputStat.st_ino) {
                            "Destination aliases an original source; no bytes were written."
                        }
                    }
                    prepared.files.values.forEach { copy ->
                        val stat = Os.stat(copy.path)
                        require(stat.st_dev != outputStat.st_dev || stat.st_ino != outputStat.st_ino)
                    }
                    if (stage.exists()) {
                        val stat = Os.stat(stage.path)
                        require(stat.st_dev != outputStat.st_dev || stat.st_ino != outputStat.st_ino)
                    }
                    require(outputStat.st_size == 0L) { "Destination must be fresh and empty." }
                    require(Os.lseek(output.fileDescriptor, 0, OsConstants.SEEK_SET) == 0L)
                    ownsDestination = true
                    checkExportCancellation(isCancelled)
                    val frames = produceStage()
                    require(frames == plan.schedule.frameCount)
                    val bytes = stage.length()
                    require(bytes in 1..SequenceRenderLimits.OUTPUT_BYTES)
                    FileInputStream(stage).useSequenceResource(trace, "workspaceFile") { input ->
                        expectedStageSha256?.let {
                            require(renderFileDigest(input.fd, bytes, isCancelled) == it) {
                                "Native stage changed after immutable render verification."
                            }
                        }
                        diagnostics.stage("OUTPUT_COPY")
                        val buffer = ByteArray(64 * 1024)
                        var offset = 0L
                        while (true) {
                            checkExportCancellation(isCancelled)
                            val count = input.read(buffer)
                            if (count < 0) break
                            var written = 0
                            while (written < count) {
                                trace?.checkpoint(SequenceRenderPhase.OUTPUT_COPY)
                                checkExportCancellation(isCancelled)
                                val amount = Os.pwrite(output.fileDescriptor, buffer, written, count - written, offset + written)
                                if (amount <= 0) throw IOException("Destination stopped accepting output bytes.")
                                written += amount
                                trace?.wroteDestination(amount)
                            }
                            offset += count
                        }
                        require(offset == bytes)
                    }
                    diagnostics.stage("DESTINATION_SYNC")
                    output.fileDescriptor.sync()
                    diagnostics.stage("DESTINATION_READBACK")
                    val verifiedHash = ParcelFileDescriptor.open(stage, ParcelFileDescriptor.MODE_READ_ONLY)
                        .useSequenceResource(trace, "workspaceFile") { source ->
                            val hash = renderFileDigest(source.fileDescriptor, bytes, isCancelled)
                            require((expectedStageSha256 == null || hash == expectedStageSha256) &&
                                hash == renderFileDigest(output.fileDescriptor, bytes, isCancelled)) {
                                "Destination readback differs from the verified stage."
                            }
                            hash
                        }
                    checkExportCancellation(isCancelled)
                    diagnostics.stage("VERIFIED_OUTPUT")
                    SequenceRenderReceipt(bytes, frames, plan.schedule.durationUs, verifiedHash)
                }
        } catch (error: Throwable) {
            diagnostics.retain(error)
            if (ownsDestination) {
                try { deleteDestination(destination) } catch (cleanup: Throwable) {
                    throw IOException("${error.message}; partial output cleanup could not be verified at $destination: ${cleanup.message}",
                        error).also { it.addSuppressed(cleanup) }
                }
            }
            throw error
        }
    }

    private fun sameDocument(source: Uri, destination: Uri): Boolean {
        if (source.normalizeScheme() == destination.normalizeScheme()) return true
        if (source.scheme == "file" && destination.scheme == "file" &&
            File(requireNotNull(source.path)).canonicalFile == File(requireNotNull(destination.path)).canonicalFile) return true
        if (DocumentsContract.isDocumentUri(context, source) && DocumentsContract.isDocumentUri(context, destination) &&
            source.authority == destination.authority &&
            DocumentsContract.getDocumentId(source) == DocumentsContract.getDocumentId(destination)) return true
        val a = context.contentResolver.canonicalize(source)
        val b = context.contentResolver.canonicalize(destination)
        return a != null && a == b
    }

    private fun deleteDestination(destination: Uri) {
        if (destination.scheme == "file") {
            val file = File(requireNotNull(destination.path))
            if (!file.delete() || file.exists()) throw IOException("Cannot verify deletion: $destination")
            return
        }
        val document = DocumentsContract.isDocumentUri(context, destination)
        if (document) {
            if (!DocumentsContract.deleteDocument(context.contentResolver, destination)) throw IOException("Deletion refused: $destination")
        } else if (context.contentResolver.delete(destination, null, null) <= 0) throw IOException("Deletion refused: $destination")
        try {
            val media = destination.authority == MediaStore.AUTHORITY
            val column = if (document) DocumentsContract.Document.COLUMN_DOCUMENT_ID else "_id"
            val query = if (media) destination.buildUpon()
                .encodedPath(requireNotNull(destination.encodedPath).substringBeforeLast('/')).build() else destination
            val cursor = context.contentResolver.query(query, arrayOf(column), if (media) "_id=?" else null,
                if (media) arrayOf(ContentUris.parseId(destination).toString()) else null, null)
                ?: throw IOException("Provider refused deletion verification: $destination")
            cursor.use { if (it.moveToFirst()) throw IOException("Partial output still exists: $destination") }
        } catch (_: FileNotFoundException) {
            // Explicit not-found is evidence; generic IO/permission failures are not.
        }
    }
}
