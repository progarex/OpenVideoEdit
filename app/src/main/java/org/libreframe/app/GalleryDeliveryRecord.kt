package org.libreframe.app

internal enum class GalleryDeliveryState {
    QUEUED, RUNNING, CANCELLING, SAVED, FAILED, CANCELLED, INTERRUPTED, CLEANUP_REQUIRED, UNAVAILABLE;

    val active: Boolean get() = this == QUEUED || this == RUNNING || this == CANCELLING
}

internal enum class GalleryDeliveryPhase { PREPARED, ROW_OWNED, COPYING, VERIFIED, CLEANED }

internal data class GallerySavedIdentity(
    val uri: String,
    val displayName: String,
    val byteCount: Long,
    val sha256: String,
) {
    init {
        requireGalleryRowUri(uri)
        require(displayName.isNotBlank() && displayName.length <= 240 && '/' !in displayName && '\\' !in displayName)
        require(byteCount > 0)
        requireRenderHash(sha256)
    }
}

internal data class GalleryDeliveryRecord(
    val operationId: String,
    val jobId: String,
    val receipt: CompletedOutputReceipt,
    val state: GalleryDeliveryState,
    val pendingDisplayName: String,
    val displayName: String,
    val rowUri: String? = null,
    val phase: GalleryDeliveryPhase = GalleryDeliveryPhase.PREPARED,
    val savedIdentity: GallerySavedIdentity? = null,
    val message: String,
) {
    init {
        requireStableId(operationId)
        require(jobId == receipt.jobId)
        require(pendingDisplayName == galleryPendingName(operationId)) { "Invalid gallery ownership token." }
        require(displayName == galleryDisplayName(displayName)) { "Invalid gallery filename." }
        rowUri?.let(::requireGalleryRowUri)
        require(rowUri != receipt.uri) { "A gallery copy cannot replace the completed original." }
        require((phase == GalleryDeliveryPhase.PREPARED) == (rowUri == null))
        require(savedIdentity == null || (phase == GalleryDeliveryPhase.VERIFIED &&
            savedIdentity.uri == rowUri && savedIdentity.byteCount == receipt.byteCount &&
            savedIdentity.sha256 == receipt.sha256))
        require(state != GalleryDeliveryState.SAVED || savedIdentity != null)
        require(message.isNotBlank() && message.length <= 4096)
    }
}

internal fun galleryPendingName(operationId: String): String {
    requireStableId(operationId)
    return "corto-pending-$operationId.mp4"
}

internal fun galleryDisplayName(value: String): String {
    val base = value.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N} ._()\\-]"), "_").trim(' ', '.')
        .removeSuffix(".mp4").removeSuffix(".MP4").trim(' ', '.').take(120)
    return "${base.ifBlank { "Corto" }}.mp4"
}

internal fun requireGalleryRowUri(value: String) {
    require(Regex("content://media/external(?:_primary)?/video/media/[1-9][0-9]*").matches(value)) {
        "Gallery delivery must identify one exact external MediaStore video row."
    }
}

internal fun canReuseGalleryCopy(record: GalleryDeliveryRecord, receipt: CompletedOutputReceipt): Boolean =
    record.receipt == receipt && record.state == GalleryDeliveryState.SAVED && record.savedIdentity != null

internal fun requireGalleryTransition(previous: GalleryDeliveryState, next: GalleryDeliveryState) {
    val allowed = when (previous) {
        GalleryDeliveryState.SAVED -> next == GalleryDeliveryState.SAVED || next == GalleryDeliveryState.UNAVAILABLE
        GalleryDeliveryState.UNAVAILABLE -> next == GalleryDeliveryState.UNAVAILABLE
        GalleryDeliveryState.QUEUED -> next != GalleryDeliveryState.UNAVAILABLE
        GalleryDeliveryState.RUNNING ->
            next != GalleryDeliveryState.QUEUED && next != GalleryDeliveryState.UNAVAILABLE
        GalleryDeliveryState.CANCELLING ->
            next != GalleryDeliveryState.QUEUED && next != GalleryDeliveryState.RUNNING &&
                next != GalleryDeliveryState.UNAVAILABLE
        else -> next == previous || next in setOf(GalleryDeliveryState.CANCELLED, GalleryDeliveryState.INTERRUPTED,
            GalleryDeliveryState.CLEANUP_REQUIRED, GalleryDeliveryState.SAVED)
    }
    require(allowed) { "Invalid gallery delivery transition: $previous -> $next" }
}
