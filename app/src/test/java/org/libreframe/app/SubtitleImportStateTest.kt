package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SubtitleImportStateTest {
    @Test fun wholeImportedLedgerKeepsExistingTrackStyleAndRequestAllocatedIdsWithoutEditingSavedCues() {
        val request = request()
        val existing = CaptionTrack(request.trackId, listOf(CaptionCue(id(), "old", 0, 100_000)),
            CaptionStyle(bold = true, rgb = 0xffc93c))
        val pending = pending(request)
        val first = pending.track(existing)
        val retry = pending.copy(reviewConfirmed = true).track(existing)
        assertEquals(first, retry)
        assertEquals(request.trackId, first.id)
        assertEquals(request.cueIds.take(2), first.cues.map { it.id })
        assertEquals(existing.style, first.style)
        assertEquals(listOf("H\u0301H", "MM"), first.cues.map { it.text })
        assertEquals(listOf("old"), existing.cues.map { it.text })
        val raw = ManualCaptionDraft.from(EditorWidgetToken(request.projectId, request.expectedRevision, null, 2), first)
            .copy(operationId = request.operationId)
        assertEquals(first, raw.change().track)
        assertEquals(request.operationId, raw.operationId)
    }

    @Test fun emptyOrFailedParseCannotProduceNullRemovalOrBeConfirmed() {
        val request = request()
        val failure = pending(request).copy(result = SubtitleParseResult(emptyList(),
            listOf(SubtitleDiagnostic(3, 1, "Malformed timing"))))
        assertThrows(IllegalStateException::class.java) { failure.track(null) }
        assertThrows(IllegalArgumentException::class.java) { failure.copy(reviewConfirmed = true) }
        assertTrue(failure.receipt().contains("Line 3"))
        assertTrue(failure.receipt().contains("SHA-256"))
        assertTrue(failure.receipt().contains(failure.uri))
        val empty = failure.copy(result = SubtitleParseResult(emptyList(), emptyList()))
        assertThrows(IllegalStateException::class.java) { empty.track(null) }
    }

    @Test fun aDifferentSavedTrackOrRepeatedRequestIdsAreRejectedRatherThanRemapped() {
        val request = request()
        assertThrows(IllegalArgumentException::class.java) {
            pending(request).track(CaptionTrack(id(), listOf(CaptionCue(id(), "other", 0, 100_000))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            request.copy(cueIds = List(CaptionTrack.MAX_CUES) { request.cueIds.first() })
        }
        assertThrows(IllegalArgumentException::class.java) {
            request.copy(cueIds = request.cueIds.drop(1))
        }
        assertEquals(CaptionStyle(), pending(request).track(null).style)
    }

    private fun pending(request: SubtitlePickerContext) = PendingSubtitleImport(request,
        "content://subtitles/input", 65, false, "captions.srt", "a".repeat(64),
        SubtitleParseResult(listOf(SubtitleParsedCue("1", "H\u0301H", 100_000, 200_000, 1),
            SubtitleParsedCue("2", "MM", 300_000, 400_000, 5)), emptyList()))
    private fun request() = SubtitlePickerContext(id(), 7, id(), id(), id(), SubtitleFormat.SRT,
        List(CaptionTrack.MAX_CUES) { id() })
    private fun id() = UUID.randomUUID().toString()
}
