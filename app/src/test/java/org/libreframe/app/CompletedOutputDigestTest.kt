package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

class CompletedOutputDigestTest {
    private val bytes = ByteArray(131_079) { (it % 251).toByte() }

    @Test
    fun wholeReadUsesBoundedChunksHandlesShortReadsAndIncludesTrailingBytes() {
        var maximum = 0
        var readBytes = 0L
        var eofChecks = 0
        val proof = digestCompletedOutput(bytes.size.toLong(), { buffer, count, offset ->
            maximum = maxOf(maximum, count)
            if (offset == bytes.size.toLong()) eofChecks++
            val amount = copy(buffer, minOf(count, 4093), offset)
            readBytes += amount
            amount
        }, { bytes.size.toLong() }, {})
        assertTrue(maximum <= 64 * 1024)
        assertEquals(bytes.size.toLong(), readBytes)
        assertEquals(1, eofChecks)
        assertEquals(bytes.size.toLong(), proof.byteCount)
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals(expected, proof.sha256)
    }

    @Test
    fun prematureEofOrNoProgressNeverProducesPartialSuccess() {
        for (result in listOf(0, -1)) rejected {
            digestCompletedOutput(bytes.size.toLong(), { _, _, _ -> result }, { bytes.size.toLong() }, {})
        }
    }

    @Test
    fun declaredSizeMismatchRejectsBeforeReading() {
        rejected {
            digestCompletedOutput(bytes.size.toLong(), { _, _, _ -> fail("Changed size was read."); 0 },
                { bytes.size.toLong() - 1 }, {})
        }
    }

    @Test
    fun trailingByteOrChangedFinalStatCannotBeTruncatedToExpectedSuccess() {
        rejected {
            digestCompletedOutput(bytes.size.toLong(), { buffer, count, offset ->
                if (offset == bytes.size.toLong()) 1 else copy(buffer, count, offset)
            }, { bytes.size.toLong() }, {})
        }
        var sizeCalls = 0
        rejected {
            digestCompletedOutput(bytes.size.toLong(), ::copy,
                { bytes.size.toLong() + if (++sizeCalls == 1) 0 else 1 }, {})
        }
    }

    @Test
    fun cancellationBetweenChunksClosesTheSuccessPath() {
        var checks = 0
        try {
            digestCompletedOutput(bytes.size.toLong(), ::copy, { bytes.size.toLong() }) {
                if (++checks == 2) throw CancellationException("Requested cancellation.")
            }
            fail("Cancelled read returned a proof.")
        } catch (_: CancellationException) {
        }
        assertEquals(2, checks)
    }

    @Test
    fun deadlineAndProviderErrorsAreNotConvertedToCachedOrPartialProofs() {
        for (providerFailure in listOf(false, true)) {
            try {
                digestCompletedOutput(bytes.size.toLong(), { buffer, count, offset ->
                    if (providerFailure) throw IOException("Provider read failed.")
                    copy(buffer, count, offset)
                }, { bytes.size.toLong() }) {
                    if (!providerFailure) throw IOException("Read deadline expired.")
                }
                fail("Unavailable read returned a proof.")
            } catch (_: IOException) {
            }
        }
    }

    private fun copy(buffer: ByteArray, count: Int, offset: Long): Int {
        val start = offset.toInt()
        val size = minOf(count, bytes.size - start)
        if (size > 0) bytes.copyInto(buffer, 0, start, start + size)
        return size
    }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Incomplete read returned a proof.") } catch (_: IllegalArgumentException) {
        }
    }
}
