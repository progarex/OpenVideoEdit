package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CompletedOutputReceiptTest {
    private val receipt = CompletedOutputReceipt(
        "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", "content://provider/document/output%2Fone?generation=1",
        "video/mp4", 123, "a".repeat(64),
    )

    @Test
    fun exactUriAndReceiptIdentityAreNotNormalizedOrReplaced() {
        assertEquals("content://provider/document/output%2Fone?generation=1", receipt.uri)
        assertNotEquals(receipt, receipt.copy(uri = receipt.uri.replace("%2F", "%2f")))
        assertNotEquals(receipt, receipt.copy(jobId = UUID.randomUUID().toString()))
        assertNotEquals(receipt, receipt.copy(sha256 = "b".repeat(64)))
    }

    @Test
    fun jobIdentityMustBeCanonical() {
        for (invalid in listOf("", "not-a-job", receipt.jobId.uppercase(), "1-1-1-1-1")) {
            rejected { receipt.copy(jobId = invalid) }
        }
    }

    @Test
    fun outputUriMustBeExactContentDocumentNotFilePathOrMalformed() {
        for (invalid in listOf("", "file:///private/output.mp4", "https://provider/output",
            "content:/output", "content://provider", "content://user@provider/output",
            "content://provider/output#source", " content://provider/output", "content://provider/a b")) {
            rejected { receipt.copy(uri = invalid) }
        }
    }

    @Test
    fun emptyOrNegativeOutputCannotBeReceipted() {
        rejected { receipt.copy(byteCount = 0) }
        rejected { receipt.copy(byteCount = -1) }
    }

    @Test
    fun hashesAreFullCanonicalLowercaseSha256Only() {
        for (invalid in listOf("", "a".repeat(63), "a".repeat(65), "A".repeat(64), "z".repeat(64))) {
            rejected { receipt.copy(sha256 = invalid) }
        }
    }

    @Test
    fun sidecarOrFallbackMimeCannotMasqueradeAsCompletedMp4() {
        for (invalid in listOf("", "application/octet-stream", "text/vtt", "video/MP4", "video/mp4; charset=UTF-8")) {
            rejected { receipt.copy(mimeType = invalid) }
        }
    }

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Invalid completed-output receipt was accepted.")
        } catch (_: IllegalArgumentException) {
        }
    }
}
