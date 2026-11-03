package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class SequenceRenderTraceTest {
    @Test fun snapshotsAreImmutableAndKeepMeasuredHighWaterAfterAcknowledgedRelease() {
        val trace = SequenceRenderTrace()
        trace.acquired("pcmDecoder")
        trace.pcmAcquired(16)
        trace.processedBlock(4096)
        val active = trace.snapshot()
        trace.released("pcmDecoder")
        trace.pcmReleased(16)
        val closed = trace.snapshot()
        assertEquals(1, active.activeResources.getValue("pcmDecoder"))
        assertEquals(0, closed.activeResources.getValue("pcmDecoder"))
        assertEquals(1, closed.peakResources.getValue("pcmDecoder"))
        assertEquals(0L, closed.pcmBytes)
        assertEquals(16L, closed.peakPcmBytes)
        assertEquals(4096, closed.maxPcmBlockFrames)
        assertThrows(UnsupportedOperationException::class.java) {
            (active.activeResources as MutableMap<String, Int>)["pcmDecoder"] = 99
        }
        assertThrows(IllegalArgumentException::class.java) { trace.processedBlock(4097) }
        assertThrows(IllegalStateException::class.java) { trace.released("pcmDecoder") }
    }

    @Test fun checkpointsAllowAnotherThreadToReadCountersWithoutHoldingTraceLock() {
        val observed = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        lateinit var trace: SequenceRenderTrace
        trace = SequenceRenderTrace {
            val reader = Thread {
                try {
                    assertEquals(SequenceRenderPhase.PCM_DECODE, trace.snapshot().phase)
                } catch (error: Throwable) { failure.set(error) } finally { observed.countDown() }
            }
            reader.start()
            assertTrue("Checkpoint held the trace lock.", observed.await(5, TimeUnit.SECONDS))
            reader.join(5_000)
            assertFalse(reader.isAlive)
        }
        trace.checkpoint(SequenceRenderPhase.PCM_DECODE)
        failure.get()?.let { throw it }
    }

    @Test fun attachmentIsExclusiveAndScopedToExactJobIdentity() {
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val trace = SequenceRenderTrace()
        SequenceRenderTrace.attach(first, trace).use {
            assertSame(trace, SequenceRenderTrace.forJob(first))
            assertNull(SequenceRenderTrace.forJob(second))
            assertThrows(IllegalStateException::class.java) { SequenceRenderTrace.attach(second, SequenceRenderTrace()) }
        }
        assertNull(SequenceRenderTrace.forJob(first))
        SequenceRenderTrace.attach(second, SequenceRenderTrace()).close()
    }

    @Test fun nestedAdmissionRequiresLiveScopedOwnerAndRejectsConcurrentAcquisition() {
        val trace = SequenceRenderTrace()
        SequenceRenderSession.acquire(trace).use { owner ->
            assertThrows(IllegalStateException::class.java) { SequenceRenderSession.acquire() }
            owner.withOwner {
                SequenceRenderSession.acquire().use { nested ->
                    nested.withOwner {
                        assertSame(trace, SequenceRenderSession.currentTrace())
                        assertEquals(1, trace.snapshot().activeResources.getValue("session"))
                    }
                }
                val result = AtomicReference<Throwable?>()
                val competing = Thread {
                    try { SequenceRenderSession.acquire().use {} } catch (error: Throwable) { result.set(error) }
                }
                competing.start()
                competing.join(5_000)
                assertFalse(competing.isAlive)
                assertTrue(result.get() is IllegalStateException)
                assertThrows(IllegalStateException::class.java) {
                    SequenceRenderSession.acquire(SequenceRenderTrace())
                }
            }
            assertNull(SequenceRenderSession.currentTrace())
            assertThrows(IllegalStateException::class.java) { SequenceRenderSession.acquire() }
        }
        assertEquals(0, trace.snapshot().activeResources.getValue("session"))
        assertEquals(1, trace.snapshot().peakResources.getValue("session"))
        SequenceRenderSession.acquire().close()
    }

    @Test fun resourceCountersAreReleasedOnlyAfterSuccessfulClose() {
        val trace = SequenceRenderTrace()
        var closed = false
        val resource = Closeable { closed = true }
        resource.useSequenceResource(trace, "workspaceFile") {
            assertFalse(closed)
            assertEquals(1, trace.snapshot().activeResources.getValue("workspaceFile"))
        }
        assertTrue(closed)
        assertEquals(0, trace.snapshot().activeResources.getValue("workspaceFile"))
        trace.acquired("pcmDecoder")
        trace.checkpoint(SequenceRenderPhase.CLEANUP)
        assertEquals("A checkpoint must not infer native release.", 1,
            trace.snapshot().activeResources.getValue("pcmDecoder"))
    }

    @Test fun cancellationAfterProcessedMixBlockReleasesOnlyTheOwnedMixBuffers() {
        val source = ProjectSource(UUID.randomUUID().toString(), "content://fixture/source", "source.mp4", 1_000_000)
        val project = EditProject(UUID.randomUUID().toString(), "Mix cancellation",
            EditSequence(UUID.randomUUID().toString(), listOf(source), listOf(
                SequenceClip(UUID.randomUUID().toString(), source.id, 0, 1_000_000, 0))))
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 30).map(::renderFrameTimeUs), 1, 48_000)
        val cancelled = AtomicBoolean()
        val trace = SequenceRenderTrace { snapshot ->
            if (snapshot.phase == SequenceRenderPhase.PCM_MIX && snapshot.maxPcmBlockFrames > 0) cancelled.set(true)
        }
        val samples = ShortArray(48_000) { 8192 }
        trace.pcmAcquired(samples.size * 2L)
        DecodedSequencePcm(1, samples, "analytic-fixture", trace).use { decoded ->
            assertThrows(CancellationException::class.java) {
                SequencePcmMix.mixTraced(project, listOf(proof), mapOf(source.id to decoded),
                    trace.cancellation(cancelled::get), trace)
            }
            assertEquals(samples.size * 2L, trace.snapshot().pcmBytes)
        }
        assertTrue(trace.snapshot().cancelObserved)
        assertEquals(4096, trace.snapshot().maxPcmBlockFrames)
        assertEquals(0L, trace.snapshot().pcmBytes)
        assertEquals(48_000L * 2 + 4096L * 10, trace.snapshot().peakPcmBytes)
    }
}
