package org.libreframe.app

import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import java.io.IOException

internal data class SourceMedia(
    val uri: String,
    val displayName: String,
    val durationUs: Long,
    val sizeBytes: Long?,
) {
    init {
        require(uri.isNotBlank() && displayName.isNotBlank() && durationUs > 0) { "Invalid source metadata." }
        require(sizeBytes == null || sizeBytes >= 0) { "Invalid source size." }
    }
}

internal class MediaAccess(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun hasReadGrant(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun acquireRead(uri: Uri, flags: Int) {
        require(uri.scheme == "content") { "Select a document-provider media file." }
        if (hasReadGrant(uri)) return
        require(flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
            flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
            "The provider did not offer persistent read access. Select a locally readable document from another provider."
        }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        check(hasReadGrant(uri)) { "The provider did not retain read access. No draft was changed." }
    }

    fun probe(uri: Uri): SourceMedia = probeSource(uri, music = false)

    fun probeMusic(uri: Uri): SourceMedia = probeSource(uri, music = true)

    private fun probeSource(uri: Uri, music: Boolean): SourceMedia {
        if (!hasReadGrant(uri)) {
            throw SecurityException("Saved read access is missing or revoked. Relink the source to grant access again.")
        }
        try {
            val metadata = resolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null,
            )?.use { cursor ->
                check(cursor.moveToFirst()) { "The provider returned no source metadata." }
                val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                require(!name.isNullOrBlank()) { "The provider returned an empty source name." }
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                val size = if (sizeColumn < 0 || cursor.isNull(sizeColumn)) null else cursor.getLong(sizeColumn)
                name to size
            } ?: throw IOException("The provider returned no source metadata.")
            val extractor = MediaExtractor()
            val durationUs = try {
                resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                    if (music) {
                        val header = ByteArray(12)
                        require(Os.pread(descriptor.fileDescriptor, header, 0, header.size, 0) == header.size &&
                            String(header, 4, 4, Charsets.US_ASCII) == "ftyp" &&
                            String(header, 8, 4, Charsets.US_ASCII) in setOf("M4A ", "isom", "iso2", "mp41", "mp42", "avc1")
                        ) { "Select a seekable ISO M4A file containing qualified AAC-LC audio." }
                    }
                    extractor.setDataSource(descriptor.fileDescriptor)
                    val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    val selected = if (music) {
                        require(formats.size == 1) { "Music requires exactly one audio track and no video or extra tracks." }
                        val audio = formats.single()
                        require(audio.containsKey(MediaFormat.KEY_SAMPLE_RATE) &&
                            audio.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000
                        ) { "This music profile requires 48 kHz AAC-LC; no resampling is performed." }
                        validateQualifiedAacFormat(audio, setOf(48_000))
                        formats
                    } else {
                        formats.filter { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }.also {
                            require(it.isNotEmpty()) { "The selected document has no readable video track." }
                        }
                    }
                    selected.maxOf { format ->
                        require(format.containsKey(MediaFormat.KEY_DURATION)) {
                            if (music) "The music duration could not be read." else "The video duration could not be read."
                        }
                        format.getLong(MediaFormat.KEY_DURATION)
                    }
                } ?: throw IOException("The provider could not open the selected media for reading.")
            } finally {
                extractor.release()
            }
            return SourceMedia(uri.toString(), metadata.first, durationUs, metadata.second)
        } catch (error: SecurityException) {
            throw SecurityException("Read access was refused by ${uri.authority}. Relink the source. ${error.message}", error)
        } catch (error: Exception) {
            val label = if (music) "Music" else "Source"
            throw IOException("$label unavailable or unreadable at ${uri.authority}: ${error.message}", error)
        }
    }

    fun preflight(project: EditProject): SourceMedia {
        project.requireSingleClipWorkflow()
        val source = probe(Uri.parse(project.sourceUri))
        require(source.displayName == project.sourceDisplayName && source.durationUs == project.sourceDurationUs) {
            "The source name or duration changed. Relink and confirm the replacement before preview or export."
        }
        return source
    }

    fun releaseRead(uri: Uri): Boolean {
        if (!hasReadGrant(uri)) return false
        resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        check(!hasReadGrant(uri)) { "The provider did not release saved read access for $uri." }
        return true
    }
}
