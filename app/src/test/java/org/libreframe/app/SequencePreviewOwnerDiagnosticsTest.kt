package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SequencePreviewOwnerDiagnosticsTest {
    @Test fun firstCleanupCauseAndPhaseSurviveLaterWrappingAndPoisonAttempts() {
        val recorder = SequenceFirstPoisonRecorder()
        val root = IllegalStateException("Native player stop has no proved playback looper; ownership cannot be acknowledged.")
        val context = SequenceOwnerFailureContext(SequenceOwnerPhase.QUEUE_STOP_BARRIER, "workspace",
            playerCreated = true, graphCreated = false, inputRegistered = false, playbackLooperObserved = false,
            applicationThreadAlive = true, stopAcknowledged = false, cancellationRequested = true)
        val first = requireNotNull(recorder.retain(root, context))
        val wrapped = IOException("Live or unacknowledged engine still owns workspace.", root)
        assertNull(recorder.retain(wrapped, context.copy(phase = SequenceOwnerPhase.CLOSE_READER)))
        assertSame(first, recorder.snapshot())
        assertEquals(SequenceOwnerPhase.QUEUE_STOP_BARRIER, first.context.phase)
        assertTrue(first.cause.contains("Native player stop has no proved playback looper"))
        assertFalse(first.cause.contains("Live or unacknowledged engine"))
        assertEquals(true, first.context.playerCreated)
        assertEquals(false, first.context.playbackLooperObserved)
        assertEquals(true, first.context.cancellationRequested)
        assertEquals(root.stackTrace.first().toString().take(256), first.failureStack.first())
    }

    @Test fun retentionIsBoundedAndUsesTheExistingRedactedCauseFormatter() {
        val recorder = SequenceFirstPoisonRecorder()
        val root = IOException("content://example/private/document " + "x".repeat(20_000))
        val first = requireNotNull(recorder.retain(root,
            SequenceOwnerFailureContext(SequenceOwnerPhase.ENGINE_CLOSE, "w".repeat(1000))))
        assertTrue(first.cause.length <= ExportFailureDiagnostics.MAX_CHARS)
        assertFalse(first.cause.contains("content://"))
        assertEquals(64, first.context.workspaceId!!.length)
        assertTrue(first.threadName.length <= 128)
        assertTrue(first.origin.size <= 12)
        assertTrue(first.origin.all { it.length <= 256 })
        assertTrue(first.failureStack.size <= 16)
        assertTrue(first.failureStack.all { it.length <= 256 })
    }

    @Test fun anUninstrumentedPoisonHasAnExplicitUnknownCauseAndRetainedOrigin() {
        val first = requireNotNull(SequenceFirstPoisonRecorder().retain(null,
            SequenceOwnerFailureContext(SequenceOwnerPhase.UNSPECIFIED)))
        assertTrue(first.cause.contains("without a supplied cause"))
        assertTrue(first.origin.isNotEmpty())
        assertEquals(SequenceOwnerPhase.UNSPECIFIED, first.context.phase)
    }
}
