package org.libreframe.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import java.io.IOException

internal data class GalleryMediaRow(
    val uri: String, val displayName: String, val owner: String?, val relativePath: String,
    val isPending: Boolean, val mimeType: String, val byteCount: Long,
)

/** The narrow seam keeps failure fixtures on real, token-owned MediaStore rows. */
internal interface GalleryMediaBackend {
    fun findPending(record: GalleryDeliveryRecord): GalleryMediaRow?
    fun query(uri: String): GalleryMediaRow?
    fun insert(record: GalleryDeliveryRecord): String
    fun copy(record: GalleryDeliveryRecord, isCancelled: () -> Boolean)
    fun verify(record: GalleryDeliveryRecord, pending: Boolean, isCancelled: () -> Boolean): GallerySavedIdentity
    fun publish(record: GalleryDeliveryRecord)
    fun deletePending(record: GalleryDeliveryRecord)
}

internal class AndroidGalleryMediaStore(private val context: Context) : GalleryMediaBackend {
    private val resolver = context.contentResolver
    private val readback = AndroidCompletedOutputReadback(context)
    private val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.OWNER_PACKAGE_NAME, MediaStore.Video.Media.RELATIVE_PATH,
        MediaStore.Video.Media.IS_PENDING, MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.SIZE)

    override fun findPending(record: GalleryDeliveryRecord): GalleryMediaRow? {
        val selection = "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.IS_PENDING}=? " +
            "AND ${MediaStore.Video.Media.RELATIVE_PATH}=? AND ${MediaStore.Video.Media.DISPLAY_NAME}=?"
        val rows = queryRows(collection, selection,
            arrayOf(context.packageName, "1", RELATIVE_PATH, record.pendingDisplayName))
        require(rows.size <= 1) { "Ambiguous pending ownership token. No rows were changed." }
        return rows.singleOrNull()
    }

    override fun query(uri: String): GalleryMediaRow? {
        requireGalleryRowUri(uri)
        return queryRows(Uri.parse(uri), null, null).also { require(it.size <= 1) }.singleOrNull()
    }

    @Suppress("DEPRECATION")
    private fun queryRows(uri: Uri, selection: String?, arguments: Array<String>?): List<GalleryMediaRow> {
        val result = mutableListOf<GalleryMediaRow>()
        val cursor = resolver.query(MediaStore.setIncludePending(uri), columns, selection, arguments, null)
            ?: throw IOException("Gallery provider returned no ownership query result.")
        cursor.use {
            while (it.moveToNext()) {
                check(result.size < 2) { "Gallery ownership query is ambiguous." }
                val exact = if (uri.pathSegments.lastOrNull()?.toLongOrNull() != null) uri
                    else ContentUris.withAppendedId(collection, it.getLong(0))
                result.add(GalleryMediaRow(exact.toString(), it.getString(1), it.getString(2),
                    it.getString(3) ?: "", it.getInt(4) == 1, it.getString(5) ?: "", it.getLong(6)))
            }
        }
        return result
    }

    override fun insert(record: GalleryDeliveryRecord): String {
        require(record.phase == GalleryDeliveryPhase.PREPARED && record.rowUri == null)
        require(findPending(record) == null) { "This pending token already owns a row. Recover it first." }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, record.pendingDisplayName)
            put(MediaStore.Video.Media.MIME_TYPE, CompletedOutputReceipt.MP4_MIME)
            put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        return (resolver.insert(collection, values) ?: throw IOException("Gallery insert was refused."))
            .toString().also(::requireGalleryRowUri)
    }

    private fun owned(record: GalleryDeliveryRecord, pending: Boolean): GalleryMediaRow {
        val row = query(requireNotNull(record.rowUri)) ?: throw IOException("Gallery row is unavailable: ${record.rowUri}")
        require(row.uri == record.rowUri && row.owner == context.packageName &&
            row.relativePath == RELATIVE_PATH && row.isPending == pending &&
            row.mimeType == CompletedOutputReceipt.MP4_MIME &&
            (if (pending) row.displayName == record.pendingDisplayName else publishedNameMatches(record, row.displayName))) {
            "Gallery row ownership/status changed. Retained exact row: ${record.rowUri}"
        }
        return row
    }

    private fun publishedNameMatches(record: GalleryDeliveryRecord, name: String): Boolean =
        name == record.displayName || Regex(Regex.escape(record.displayName.removeSuffix(".mp4")) +
            " \\([1-9][0-9]*\\)\\.mp4").matches(name)

    override fun copy(record: GalleryDeliveryRecord, isCancelled: () -> Boolean) {
        owned(record, true)
        copyCompletedOutputToGallery(context, record.receipt, requireNotNull(record.rowUri), isCancelled)
    }

    override fun verify(
        record: GalleryDeliveryRecord, pending: Boolean, isCancelled: () -> Boolean,
    ): GallerySavedIdentity {
        val before = owned(record, pending)
        record.savedIdentity?.let { require(before.displayName == it.displayName) { "Saved gallery filename changed." } }
        val bytes = readback.read(before.uri, record.receipt.byteCount, true, isCancelled)
        require(bytes.byteCount == record.receipt.byteCount && bytes.sha256 == record.receipt.sha256) {
            "Gallery descriptor bytes do not match the exact completed output."
        }
        var after = owned(record, pending)
        val metadataDeadline = SystemClock.elapsedRealtime() + 2_000
        while (!pending && after.byteCount == 0L && SystemClock.elapsedRealtime() < metadataDeadline) {
            checkExportCancellation(isCancelled)
            Thread.sleep(25)
            after = owned(record, false)
        }
        // Pending _SIZE can remain zero until publication even after fsync/close. The regular-file
        // descriptor stat, complete bounded read and SHA above are mandatory, never the catalog size alone.
        require(after.byteCount == bytes.byteCount || pending && after.byteCount == 0L) {
            "Gallery catalog size ${after.byteCount} does not match verified descriptor/receipt size " +
                "${bytes.byteCount}; pending=$pending. Retained exact row: ${record.rowUri}"
        }
        require(before.copy(byteCount = after.byteCount) == after) {
            "Gallery row ownership, name, MIME or publication state changed during verification."
        }
        return GallerySavedIdentity(before.uri, before.displayName, bytes.byteCount, bytes.sha256)
    }

    override fun publish(record: GalleryDeliveryRecord) {
        require(record.phase == GalleryDeliveryPhase.VERIFIED)
        owned(record, true)
        val changed = resolver.update(Uri.parse(requireNotNull(record.rowUri)), ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, record.displayName)
            put(MediaStore.Video.Media.IS_PENDING, 0)
        }, "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.IS_PENDING}=? " +
            "AND ${MediaStore.Video.Media.RELATIVE_PATH}=? AND ${MediaStore.Video.Media.DISPLAY_NAME}=?",
            arrayOf(context.packageName, "1", RELATIVE_PATH, record.pendingDisplayName))
        check(changed == 1) { "Gallery publication was refused or uncertain. Check ${record.rowUri}" }
    }

    override fun deletePending(record: GalleryDeliveryRecord) {
        val uri = requireNotNull(record.rowUri)
        if (query(uri) == null) return
        owned(record, true)
        val deleted = resolver.delete(Uri.parse(uri),
            "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.IS_PENDING}=? " +
                "AND ${MediaStore.Video.Media.RELATIVE_PATH}=? AND ${MediaStore.Video.Media.DISPLAY_NAME}=?",
            arrayOf(context.packageName, "1", RELATIVE_PATH, record.pendingDisplayName))
        check(deleted == 1 && query(uri) == null) {
            "Pending gallery cleanup refused or unconfirmed. Retained row: $uri"
        }
    }

    companion object { const val RELATIVE_PATH = "Movies/Corto/" }
}
