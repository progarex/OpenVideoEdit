package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SequencePreviewCleanupTest {
    @Test fun expiredOperatingDeadlineStillAcknowledgesCleanupAndAllowsTheNextAdmission() {
        val nowMs = 120_327L
        val operatingDeadlineMs = 120_000L
        assertTrue(nowMs > operatingDeadlineMs)
        val originalFailure = IOException("Bounded media session timed out.")
        val stopped = CountDownLatch(1)
        val worker = Thread({ stopped.countDown() }, "CortoCleanupTestPlayback")
        var waitedMs = 0L
        var released = false
        try {
            val error = assertThrows(IOException::class.java) {
                SequenceRenderSession.acquire().use { lease ->
                    lease.withOwner {
                        try {
                            throw originalFailure
                        } finally {
                            worker.start()
                            awaitPreviewStopAcknowledgement { timeout ->
                                waitedMs = timeout
                                stopped.await(timeout, TimeUnit.MILLISECONDS)
                            }
                            released = true
                        }
                    }
                }
            }
            assertSame(originalFailure, error)
        } finally {
            worker.join(5_000)
        }
        assertEquals(5_000L, waitedMs)
        assertFalse(worker.isAlive)
        assertTrue(released)
        assertFalse(SequenceRenderSession.isPoisoned())
        SequenceRenderSession.acquire().use { next ->
            next.withOwner { assertTrue(released) }
        }
    }

    @Test fun anUnacknowledgedCleanupIsStillAnExplicitFailure() {
        var waitedMs = 0L
        assertThrows(IllegalStateException::class.java) {
            awaitPreviewStopAcknowledgement { timeout -> waitedMs = timeout; false }
        }
        assertEquals(5_000L, waitedMs)
    }

    @Test fun unregisteredGraphNeverFlushesOrQueriesAnUninitializedNativeProcessor() {
        assertEquals(0, flushInitializedPreviewInput(false,
            { error("SDK processor is not initialized.") }, { error("SDK processor is not initialized.") }))
    }

    @Test fun registeredGraphFlushesThenQueriesWithoutIgnoringEitherNativeFailure() {
        val calls = mutableListOf<String>()
        assertEquals(0, flushInitializedPreviewInput(true, { calls += "flush" }, { calls += "pending"; 0 }))
        assertEquals(listOf("flush", "pending"), calls)
        val failure = IOException("Native flush failed.")
        assertSame(failure, assertThrows(IOException::class.java) {
            flushInitializedPreviewInput(true, { throw failure }, { error("Pending query must follow successful flush.") })
        })
        val pendingFailure = IOException("Native pending query failed.")
        assertSame(pendingFailure, assertThrows(IOException::class.java) {
            flushInitializedPreviewInput(true, {}, { throw pendingFailure })
        })
    }

    @Test fun unacknowledgedNativeReleaseRetainsTheOwnerWithoutClosingItsLiveCallbackResources() {
        var closed = false
        var retained: Closeable? = null
        val resource = Closeable { closed = true }
        val failure = IOException("Native stop was not acknowledged.")
        val observed = assertThrows(IOException::class.java) {
            resource.useAcknowledgedPreviewResource({ false }, { retained = it }) {
                throw failure
            }
        }
        assertSame(failure, observed)
        assertSame(resource, retained)
        assertFalse(closed)
    }

    @Test fun actualNativeAcknowledgementAllowsCloseAndPreservesTheOriginalCancellation() {
        var released = false
        var closed = false
        var retained = false
        val resource = Closeable { assertTrue(released); closed = true }
        val cancelled = java.util.concurrent.CancellationException("Boundary cancellation.")
        val observed = assertThrows(java.util.concurrent.CancellationException::class.java) {
            resource.useAcknowledgedPreviewResource({ released }, { retained = true }) {
                released = true
                throw cancelled
            }
        }
        assertSame(cancelled, observed)
        assertTrue(closed)
        assertFalse(retained)
    }

    @Test fun aCloseFailureRetainsThePartialOwnerAndDoesNotMaskTheOperatingFailure() {
        val operating = IOException("Operating failure.")
        val closing = IOException("Owner close was not acknowledged.")
        val resource = Closeable { throw closing }
        var retained: Closeable? = null
        val observed = assertThrows(IOException::class.java) {
            resource.useAcknowledgedPreviewResource({ true }, { retained = it }) {
                throw operating
            }
        }
        assertSame(operating, observed)
        assertSame(resource, retained)
        assertSame(closing, observed.suppressed.single())
    }
}
