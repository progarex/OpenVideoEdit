package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class ExportFailureDiagnosticsTest {
    @Test fun rootAndNestedSuppressedCleanupSurviveGenericMuxerEnvelopes() {
        val root = IOException("ENOSPC injected writer")
        val error = IOException("Muxer error", IOException("sample writer", root))
        error.addSuppressed(IOException("close failed", IOException("fsync failed")))
        val text = ExportFailureDiagnostics.describe(error)
        assertTrue(text.startsWith("ROOT: java.io.IOException: ENOSPC injected writer"))
        for (detail in listOf("Muxer error", "sample writer", "close failed", "fsync failed")) {
            assertTrue(text, text.contains(detail))
        }
    }

    @Test fun twoTrackLastAcceptedPtsAndFailingAttemptAreFrozenBeforeClose() {
        val diagnostics = SequenceExportDiagnostics()
        diagnostics.stage("ENCODE_NATIVE")
        diagnostics.format("video", 0, "mime=video/avc width=1280 height=720")
        diagnostics.format("audio", 1, "mime=audio/mp4a-latm rate=48000 channels=2")
        diagnostics.sample(0, 33_333, 10, 0)
        diagnostics.accepted(0, 33_333, 10)
        diagnostics.sample(1, -21_333, 5, 0)
        diagnostics.accepted(1, -21_333, 5)
        diagnostics.muxer("writeSampleData")
        diagnostics.sample(1, 0, 15, 0)
        diagnostics.writer("write", 48, 48, 15)
        val error = assertThrows(IOException::class.java) {
            diagnostics.guarded { throw IOException("Nested writer failure", IOException("EIO")) }
        }
        diagnostics.muxer("close")
        diagnostics.writer("close", 48, 48)
        val text = ExportFailureDiagnostics.describe(error)
        for (detail in listOf("ROOT: java.io.IOException: EIO", "stage=ENCODE_NATIVE",
            "muxer=writeSampleData", "writer=write", "attemptTrack=1", "attemptPtsUs=0", "attemptBytes=15",
            "writerPosition=48", "channels=2", "lastAcceptedPtsUs=-21333", "lastAcceptedPtsUs=33333")) {
            assertTrue("$detail absent from $text", text.contains(detail))
        }
        assertFalse(text.contains("muxer=close"))
        assertFalse(text.contains("writer=close"))
    }

    @Test fun boundedTraversalReportsCyclesAndDoesNotInventARoot() {
        val a = IOException("cycle-a")
        val b = IOException("cycle-b", a)
        a.initCause(b)
        a.addSuppressed(b)
        val text = ExportFailureDiagnostics.describe(a)
        assertTrue(text.startsWith("DEEPEST_OBSERVED (cause traversal bounded/cyclic)"))
        assertTrue(text.length <= ExportFailureDiagnostics.MAX_CHARS)
        var deep: Throwable = IOException("root outside declared traversal")
        repeat(40) { deep = IOException("wrapper-$it", deep) }
        assertTrue(ExportFailureDiagnostics.describe(deep).startsWith("DEEPEST_OBSERVED"))
    }

    @Test fun largeExceptionTreesReserveNumericContextAndRedactDocumentPaths() {
        val diagnostics = SequenceExportDiagnostics()
        diagnostics.stage("VERIFY_STAGE")
        val error = IOException("content://provider/document/private-title /storage/private-title " + "x".repeat(20_000),
            IOException("EIO"))
        repeat(100) { error.addSuppressed(IOException("close-$it " + "y".repeat(20_000))) }
        diagnostics.retain(error)
        val text = ExportFailureDiagnostics.describe(error)
        assertTrue(text.startsWith("ROOT: java.io.IOException: EIO"))
        assertTrue(text.length <= ExportFailureDiagnostics.MAX_CHARS)
        assertTrue(text.contains("SUPPRESSED traversal bounded"))
        assertTrue(text.contains("stage=VERIFY_STAGE"))
        assertFalse(text.contains("private-title"))
    }

    @Test fun cancellationIdentityIsNotWrappedOrConvertedIntoSuccess() {
        val cancellation = CancellationException("Test cancellation")
        val actual = assertThrows(CancellationException::class.java) {
            SequenceExportDiagnostics().guarded { throw cancellation }
        }
        assertSame(cancellation, actual)
        assertTrue(ExportFailureDiagnostics.describe(actual).contains("CancellationException"))
    }

    @Test fun ledgerLookupRetainsOnlyTheMatchingLastJob() {
        val first = SequenceExportDiagnostics()
        val second = SequenceExportDiagnostics()
        SequenceExportDiagnostics.register("first", first)
        SequenceExportDiagnostics.register("second", second)
        assertNull(SequenceExportDiagnostics.forJob("first"))
        assertSame(second, SequenceExportDiagnostics.forJob("second"))
    }
}
