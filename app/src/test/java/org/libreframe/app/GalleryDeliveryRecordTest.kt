package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GalleryDeliveryRecordTest {
    private val job = UUID.randomUUID().toString()
    private val operation = UUID.randomUUID().toString()
    private val receipt = CompletedOutputReceipt(job, "content://provider/document/completed",
        "video/mp4", 157_123, "a".repeat(64))
    private val queued = GalleryDeliveryRecord(operation, job, receipt, GalleryDeliveryState.QUEUED,
        galleryPendingName(operation), "Completed.mp4", message = "Queued.")
    private val row = "content://media/external_primary/video/media/123"

    @Test
    fun queuedOperationHasExactSourceBindingAndPersistentUniqueTokenBeforeInsert() {
        assertEquals(receipt, queued.receipt)
        assertNull(queued.rowUri)
        assertEquals(GalleryDeliveryPhase.PREPARED, queued.phase)
        assertTrue(queued.pendingDisplayName.contains(operation))
        assertNotEquals(queued.pendingDisplayName, galleryPendingName(UUID.randomUUID().toString()))
        rejected { queued.copy(jobId = UUID.randomUUID().toString()) }
        rejected { queued.copy(pendingDisplayName = "another.mp4") }
    }

    @Test
    fun onlyActiveStatesReserveServiceExecution() {
        assertEquals(setOf(GalleryDeliveryState.QUEUED, GalleryDeliveryState.RUNNING,
            GalleryDeliveryState.CANCELLING), GalleryDeliveryState.entries.filter { it.active }.toSet())
    }

    @Test
    fun ownedRowMustBeExactMediaStoreVideoUriNeverSourceOrCollectionOrOtherAppProvider() {
        for (invalid in listOf(receipt.uri, "content://media/external_primary/video/media",
            "content://media/external_primary/images/media/123", "$row?redirect=1", "$row/456",
            "file:///source.mp4", "content://media/internal/video/media/123")) {
            rejected { queued.copy(rowUri = invalid, phase = GalleryDeliveryPhase.ROW_OWNED) }
        }
        assertEquals(row, queued.copy(rowUri = row, phase = GalleryDeliveryPhase.ROW_OWNED).rowUri)
    }

    @Test
    fun phaseAndOwnedUriCannotContradictEachOther() {
        rejected { queued.copy(phase = GalleryDeliveryPhase.COPYING) }
        rejected { queued.copy(rowUri = row) }
        rejected { queued.copy(state = GalleryDeliveryState.SAVED) }
    }

    @Test
    fun savedIdentityRequiresFullSameReceiptHashSizeAndExactOwnedUri() {
        val verified = queued.copy(rowUri = row, phase = GalleryDeliveryPhase.VERIFIED)
        val saved = GallerySavedIdentity(row, "Completed.mp4", receipt.byteCount, receipt.sha256)
        assertEquals(saved, verified.copy(state = GalleryDeliveryState.SAVED, savedIdentity = saved).savedIdentity)
        rejected { verified.copy(savedIdentity = saved.copy(byteCount = saved.byteCount - 1)) }
        rejected { verified.copy(savedIdentity = saved.copy(sha256 = "b".repeat(64))) }
        rejected { verified.copy(savedIdentity = saved.copy(uri = row.replace("123", "124"))) }
        rejected { verified.copy(phase = GalleryDeliveryPhase.COPYING, savedIdentity = saved) }
    }

    @Test
    fun reuseRequiresSavedStateAndExactJobReceiptNotJustSameFilenameOrUri() {
        val saved = queued.copy(rowUri = row, phase = GalleryDeliveryPhase.VERIFIED,
            state = GalleryDeliveryState.SAVED,
            savedIdentity = GallerySavedIdentity(row, "Completed (1).mp4", receipt.byteCount, receipt.sha256))
        assertTrue(canReuseGalleryCopy(saved, receipt))
        assertFalse(canReuseGalleryCopy(saved, receipt.copy(jobId = UUID.randomUUID().toString())))
        assertFalse(canReuseGalleryCopy(saved, receipt.copy(sha256 = "b".repeat(64))))
        assertFalse(canReuseGalleryCopy(saved.copy(state = GalleryDeliveryState.UNAVAILABLE), receipt))
        assertFalse(canReuseGalleryCopy(queued, receipt))
    }

    @Test
    fun filenamesAreBoundedSanitizedAndNeverChangeOutputFormat() {
        assertEquals("Corto.mp4", galleryDisplayName(""))
        assertEquals("Completed.mp4", galleryDisplayName("folder\\Completed.MP4"))
        assertEquals("video.exe.mp4", galleryDisplayName("folder/video.exe"))
        for (name in listOf("../..", "a:*?\"<>|.mp4", "n".repeat(2048), "Vídeo 日本語.mp4")) {
            val safe = galleryDisplayName(name)
            assertTrue(safe.length <= 124)
            assertTrue(safe.endsWith(".mp4"))
            assertFalse(safe.contains('/'))
            assertFalse(safe.contains('\\'))
            assertEquals(safe, galleryDisplayName(safe))
        }
    }

    @Test
    fun savedAndUnavailableStatesCannotReenterCopyOrSilentlyReplaceSavedRow() {
        requireGalleryTransition(GalleryDeliveryState.QUEUED, GalleryDeliveryState.RUNNING)
        requireGalleryTransition(GalleryDeliveryState.RUNNING, GalleryDeliveryState.CANCELLING)
        requireGalleryTransition(GalleryDeliveryState.CANCELLING, GalleryDeliveryState.CANCELLED)
        requireGalleryTransition(GalleryDeliveryState.SAVED, GalleryDeliveryState.UNAVAILABLE)
        rejected { requireGalleryTransition(GalleryDeliveryState.SAVED, GalleryDeliveryState.QUEUED) }
        rejected { requireGalleryTransition(GalleryDeliveryState.UNAVAILABLE, GalleryDeliveryState.SAVED) }
        rejected { requireGalleryTransition(GalleryDeliveryState.INTERRUPTED, GalleryDeliveryState.RUNNING) }
        rejected { requireGalleryTransition(GalleryDeliveryState.CANCELLING, GalleryDeliveryState.RUNNING) }
    }

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Invalid gallery delivery record or transition accepted.")
        } catch (_: IllegalArgumentException) {
        }
    }
}
