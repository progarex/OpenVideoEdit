package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class ManualCaptionDraftTest {
    @Test fun twoAuthoredCuesStageAsOneExactProjectClockTrackWithoutChangingAcceptedGraph() {
        val edit = edit()
        val before = edit.project
        val first = ManualCaptionDraft.from(token(edit), null).add(100_000, 200_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("H\u0301H")))
        }
        val firstId = first.selectedCueId
        val draft = first.add(300_000, 400_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("إدخال e\u0301")))
        }
        val track = requireNotNull(draft.change().track)
        assertEquals(before, edit.project)
        assertEquals(first.trackId, track.id)
        assertEquals(listOf(firstId, draft.selectedCueId), track.cues.map { it.id })
        assertEquals(listOf("H\u0301H", "إدخال e\u0301"), track.cues.map { it.text })
        assertEquals(listOf(100_000L, 300_000L), track.cues.map { it.startUs })
        assertEquals(listOf(200_000L, 400_000L), track.cues.map { it.endUs })
        assertEquals(CaptionStyle(), track.style)
        assertNull(track.activeAt(200_000))
        assertEquals(track.cues[1], track.activeAt(300_000))
    }

    @Test fun explicitReviewedTimesOrderLedgerWithoutChangingStableCueIdsOrText() {
        val edit = edit()
        val first = ManualCaptionDraft.from(token(edit), null).add(300_000, 400_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("late")))
        }
        val lateId = first.selectedCueId
        val next = first.add(100_000, 200_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("early")))
        }
        val result = requireNotNull(next.change().track)
        assertEquals(listOf(next.selectedCueId, lateId), result.cues.map { it.id })
        assertEquals(listOf("early", "late"), result.cues.map { it.text })
        assertEquals(listOf(lateId, next.selectedCueId), next.cues.map { it.titleId })
    }

    @Test fun sharedStyleChangesAllCuesButNeverRetimesOrDropsInvalidRawInput() {
        val edit = edit()
        val first = ManualCaptionDraft.from(token(edit), null).add(100_000, 200_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("one"),
                numbers = it.selected!!.numbers + (TitleNumber.START to "-")))
        }
        val staged = first.add(300_000, 400_000)
        val styled = staged.withCue(staged.selected!!.copy(text = TitleTextState("two"), bold = true,
            rgb = 0xffc93c, alignment = TitleAlignment.END,
            numbers = staged.selected!!.numbers + (TitleNumber.SIZE to ".08")))
        assertTrue(styled.cues.all { it.bold && it.rgb == 0xffc93c && it.alignment == TitleAlignment.END })
        assertTrue(styled.cues.all { it.numbers[TitleNumber.SIZE] == ".08" })
        assertEquals("-", styled.cues[0].numbers[TitleNumber.START])
        assertEquals("200000", styled.cues[0].numbers[TitleNumber.END])
        assertEquals("300000", styled.cues[1].numbers[TitleNumber.START])
        assertTrue(runCatching { styled.change() }.isFailure)
    }

    @Test fun rawInvalidTimingCompositionAndOverflowAreRetainedWithoutACandidate() {
        val edit = edit()
        val staged = ManualCaptionDraft.from(token(edit), null).add(100_000, 200_000)
        val invalid = staged.withCue(staged.selected!!.copy(
            text = TitleTextState("H\u0301H", 1, 2, 0, 3),
            numbers = staged.selected!!.numbers + (TitleNumber.END to "-"),
            numberSelections = mapOf(TitleNumber.END to TitleSelectionState(0, 1, 0, 1)),
        ))
        assertTrue(invalid.isComposing)
        assertEquals("-", invalid.selected!!.numbers[TitleNumber.END])
        assertTrue(runCatching { invalid.change() }.isFailure)
        val caret = invalid.withCue(invalid.selected!!.copy(text = invalid.selected!!.text.copy(selectionStart = 0)))
        assertEquals(invalid.operationId, caret.operationId)
        val overflow = staged.withCue(staged.selected!!.copy(text = TitleTextState("a".repeat(257))))
        assertEquals(257, overflow.selected!!.text.text.length)
        assertTrue(runCatching { overflow.change() }.isFailure)
    }

    @Test fun deletingLastCueStagesNullRemovalAndKeepsTransactionTrackIdentity() {
        val edit = edit()
        val staged = ManualCaptionDraft.from(token(edit), null).add(100_000, 200_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("manual")))
        }
        val removed = staged.deleteSelected()
        assertEquals(staged.trackId, removed.trackId)
        assertNull(removed.selectedCueId)
        assertTrue(removed.cues.isEmpty())
        assertEquals(CaptionChange(null), removed.copy(adoptDefaultCanvas = true).change())
        assertNotEquals(staged.operationId, removed.operationId)
    }

    @Test fun receiptMatchesWholeTrackRevisionOperationAndExplicitCanvasConsent() {
        val edit = edit()
        val draft = ManualCaptionDraft.from(token(edit), null).add(100_000, 200_000).let {
            it.withCue(it.selected!!.copy(text = TitleTextState("H\u0301H")))
        }.copy(submitted = true)
        fun receipt(revision: Long = 0, operation: String = draft.operationId,
                    change: CaptionChange = draft.change()) = CaptionReview(
            edit.project.id, revision, operation, change, edit.project, null, null,
            emptyList(), true, "Already saved", alreadyAccepted = true,
        )
        assertTrue(draft.matches(receipt()))
        assertFalse(draft.matches(receipt(revision = 1)))
        assertFalse(draft.matches(receipt(operation = "different")))
        assertFalse(draft.matches(receipt(change = CaptionChange(null))))
        assertFalse(draft.matches(receipt(change = draft.change().copy(adoptCanvas = CanvasVisual()))))
        assertTrue(draft.copy(adoptDefaultCanvas = true).matches(
            receipt(change = draft.change().copy(adoptCanvas = CanvasVisual()))))
        assertTrue(draft.isStale(ProjectEditState(edit.project, revision = 1)))
    }

    private fun edit() = ProjectEditState(EditProject.create("Manual captions",
        "content://manual/video", "video.mp4", 400_000))
    private fun token(edit: ProjectEditState) = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, 5)
}
