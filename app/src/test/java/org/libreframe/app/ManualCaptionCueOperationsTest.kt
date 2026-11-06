package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ManualCaptionCueOperationsTest {
    @Test fun splitUsesExplicitProjectTimeAndCaretWithoutInferringTextTimingOrRewritingWhitespace() {
        val before = draft(listOf(cue(" e\u0301B ", 100_000, 300_000), cue("later", 300_000, 400_000)))
        val selected = before.selected!!
        val raw = before.withCue(selected.copy(text = TitleTextState(selected.text.text, 3)))
            .copy(projectTime = TitleTextState("200000", 1, 4))
        val split = raw.splitAtProjectTime(400_000) { text, index -> text == " e\u0301B " && index == 3 }
        val cues = split.change().track!!.cues
        assertEquals(listOf(" e\u0301", "B ", "later"), cues.map { it.text })
        assertEquals(listOf(100_000L, 200_000L, 300_000L), cues.map { it.startUs })
        assertEquals(listOf(200_000L, 300_000L, 400_000L), cues.map { it.endUs })
        assertEquals(raw.trackId, split.trackId)
        assertEquals(raw.selectedCueId, split.selectedCueId)
        assertEquals(raw.selectedCueId, cues[0].id)
        assertNotEquals(cues[0].id, cues[1].id)
        assertEquals(raw.cues[1], split.cues[2])
        assertEquals(raw.projectTime, split.projectTime)
        assertEquals(3, split.selected!!.text.selectionStart)
        assertEquals(raw.change().track!!.style, split.change().track!!.style)
        assertEquals(" e\u0301B ", raw.selected!!.text.text)
        assertNotEquals(raw.operationId, split.operationId)
        assertEquals(cues, split.change().track!!.cues)
    }

    @Test fun rejectedSplitNeverAllocatesIdentityOrChangesTheOriginalLedger() {
        val track = CaptionTrack(id(), listOf(cue("AB", 100_000, 300_000)))
        var allocated = 0
        fun split(start: Int = 1, end: Int = start, time: Long = 200_000, boundary: Boolean = true) =
            ManualCaptionCueOperations.split(track, track.cues.single().id, start, end, time, 400_000,
                { _, _ -> boundary }, { allocated++; id() })
        invalid("Collapse") { split(0, 1) }
        invalid("inside the cue text") { split(0) }
        invalid("inside the cue text") { split(2) }
        invalid("Unicode grapheme") { split(boundary = false) }
        invalid("strictly inside") { split(time = 100_000) }
        invalid("strictly inside") { split(time = 300_000) }
        assertEquals(0, allocated)
        val result = split()
        assertEquals(1, allocated)
        assertEquals("AB", track.cues.single().text)
        assertEquals(2, result.cues.size)
    }

    @Test fun bothSplitHalvesMustContainCanonicalEndExclusiveCfrFrames() {
        val start = draft(listOf(cue("AB", 100_001, 200_000)))
        val raw = at(start, 1, "133333")
        invalid("no admitted") { raw.splitAtProjectTime(400_000, ::asciiBoundary) }
        val end = at(draft(listOf(cue("AB", 100_000, 166_667))), 1, "166666")
        invalid("no admitted") { end.splitAtProjectTime(400_000, ::asciiBoundary) }
        val oneFrame = at(draft(listOf(cue("AB", 100_000, 166_668))), 1, "166667")
            .splitAtProjectTime(400_000, ::asciiBoundary).change().track!!
        assertEquals(166_667L, oneFrame.cues[1].startUs)
        assertEquals(166_668L, oneFrame.cues[1].endUs)
    }

    @Test fun mergeUsesNextChronologicalTouchingCueAndExactlyOneAuthoredLineBreak() {
        val ordered = draft(listOf(cue(" later ", 300_000, 400_000), cue(" right ", 200_000, 300_000),
            cue(" left ", 100_000, 200_000)))
        val raw = ordered.copy(cues = ordered.cues.reversed())
        val left = raw.cues.first { it.text.text == " left " }
        val selected = raw.copy(selectedCueId = left.titleId)
        val merged = selected.mergeWithNext(400_000)
        assertEquals(listOf(" left \n right ", " later "), merged.change().track!!.cues.map { it.text })
        assertEquals(left.titleId, merged.selectedCueId)
        assertEquals(left.titleId, merged.change().track!!.cues[0].id)
        assertEquals(100_000L, merged.change().track!!.cues[0].startUs)
        assertEquals(300_000L, merged.change().track!!.cues[0].endUs)
        assertEquals(6, merged.selected!!.text.selectionStart)
        assertEquals(selected.cues.first { it.text.text == " later " }, merged.cues.first { it.text.text == " later " })
        assertNotEquals(selected.operationId, merged.operationId)
        assertEquals(3, selected.cues.size)
    }

    @Test fun mergeRejectsGapsOverlapsLastCueAndInvalidOtherRawCuesWithoutDroppingAnything() {
        val gap = draft(listOf(cue("left", 100_000, 200_000), cue("right", 200_001, 300_000)))
        invalid("touching") { gap.mergeWithNext(400_000) }
        invalid("last chronological") { gap.copy(selectedCueId = gap.cues[1].titleId).mergeWithNext(400_000) }
        val overlap = gap.copy(cues = gap.cues.mapIndexed { index, cue ->
            if (index == 1) cue.copy(numbers = cue.numbers + (TitleNumber.START to "199999")) else cue
        })
        invalid("overlaps") { overlap.mergeWithNext(400_000) }
        val broken = gap.copy(cues = gap.cues + gap.cues[1].copy(titleId = id(), text = TitleTextState("unfinished"),
            numbers = gap.cues[1].numbers + (TitleNumber.END to "-")))
        invalid("Cue 3") { broken.mergeWithNext(400_000) }
        assertEquals("-", broken.cues[2].numbers[TitleNumber.END])
        assertEquals(3, broken.cues.size)
        assertEquals("unfinished", broken.cues[2].text.text)
    }

    @Test fun rawCompositionSelectionTimeAndSubmittedReceiptBlockWithoutChangingDraft() {
        val base = at(draft(listOf(cue("AB", 100_000, 300_000))), 1, "200000")
        invalid("exact integer") { base.copy(projectTime = TitleTextState("-")).splitAtProjectTime(400_000, ::asciiBoundary) }
        invalid("keyboard composition") {
            base.copy(projectTime = TitleTextState("200000", 0, 1, 0, 2)).splitAtProjectTime(400_000, ::asciiBoundary)
        }
        val composing = base.withCue(base.selected!!.copy(text = TitleTextState("AB", 1, 1, 0, 2)))
        invalid("keyboard composition") { composing.splitAtProjectTime(400_000, ::asciiBoundary) }
        invalid("Reconcile") { base.copy(submitted = true).splitAtProjectTime(400_000, ::asciiBoundary) }
        invalid("Reconcile") { base.copy(submitted = true).mergeWithNext(400_000) }
        val blank = at(base.withCue(base.selected!!.copy(text = TitleTextState("A "))), 1, "200000")
        invalid("nonblank") { blank.splitAtProjectTime(400_000, ::asciiBoundary) }
        assertEquals(TitleTextState("200000"), base.projectTime)
        assertEquals(TitleTextState("AB", 1), base.selected!!.text)
        assertEquals(TitleTextState("AB", 1, 1, 0, 2), composing.selected!!.text)
    }

    @Test fun sharedStyleMismatchCannotBeSilentlyOverwrittenBySplitOrMerge() {
        val raw = draft(listOf(cue("AB", 100_000, 200_000), cue("CD", 200_000, 300_000)))
        val mismatch = at(raw.copy(cues = raw.cues.mapIndexed { index, cue ->
            if (index == 1) cue.copy(bold = true) else cue
        }), 1, "150000")
        invalid("shared style") { mismatch.splitAtProjectTime(400_000, ::asciiBoundary) }
        invalid("shared style") { mismatch.mergeWithNext(400_000) }
        assertTrue(mismatch.cues[1].bold)
        assertFalse(mismatch.cues[0].bold)
    }

    @Test fun splitRejectsCueCountAndInvalidRawTextBoundsRatherThanRepairingOrTruncating() {
        val full = draft((0 until 32).map { cue("AB", it * 100_000L, (it + 1) * 100_000L) })
        invalid("32") { at(full, 1, "50000").splitAtProjectTime(3_200_000, ::asciiBoundary) }
        val overflow = at(draft(listOf(cue("AB", 100_000, 300_000))), 1, "200000").let {
            it.withCue(it.selected!!.copy(text = TitleTextState("A".repeat(257), 128)))
        }
        invalid("256") { overflow.splitAtProjectTime(400_000, ::asciiBoundary) }
        assertEquals(257, overflow.selected!!.text.text.length)
        val acceptedMaximum = draft((0 until 16).map { cue("A".repeat(256), it * 100_000L, (it + 1) * 100_000L) })
        val split = at(acceptedMaximum, 128, "50000").splitAtProjectTime(1_600_000, ::asciiBoundary)
        assertEquals(4096, split.change().track!!.cues.sumOf { it.text.length })
    }

    @Test fun mergeEnforcesBothPerCueAndTotalLimitsIncludingTheInsertedLineBreak() {
        val exact = draft(listOf(cue("A".repeat(127), 0, 100_000), cue("B".repeat(128), 100_000, 200_000)))
        assertEquals(256, exact.mergeWithNext(400_000).change().track!!.cues.single().text.length)
        val oversized = draft(listOf(cue("A".repeat(128), 0, 100_000), cue("B".repeat(128), 100_000, 200_000)))
        invalid("256") { oversized.mergeWithNext(400_000) }
        val full = draft(listOf(cue("A".repeat(127), 0, 100_000), cue("B".repeat(128), 100_000, 200_000)) +
            (2..16).map { cue("C".repeat(256), it * 100_000L, (it + 1) * 100_000L) } +
            cue("D", 1_700_000, 1_800_000))
        assertEquals(4096, full.change().track!!.cues.sumOf { it.text.length })
        invalid("4096") { full.mergeWithNext(1_800_000) }
    }

    @Test fun splitAndMergeUseExistingAtomicWholeGraphHistoryAndIdempotentOperationReceipts() {
        val captions = CaptionTrack(id(), listOf(cue("e\u0301B", 100_000, 300_000)))
        val before = ProjectEditState(EditProject.create("Cue operations", "content://manual/video", "video.mp4", 400_000)
            .withTitle(TitleChange(StaticTitle(id(), "Existing title", 0, 100_000), CanvasVisual()))
            .withCaptions(CaptionChange(captions)))
        val split = at(ManualCaptionDraft.from(token(before), captions), 2, "200000")
            .splitAtProjectTime(400_000) { _, index -> index == 2 }
        val saved = EditCommands.apply(before, before.revision, split.operationId, EditAction.SetCaptions(split.change()))
        assertEquals(EditKind.CAPTIONS, saved.history.single().kind)
        assertSame(saved, EditCommands.apply(saved, before.revision, split.operationId, EditAction.SetCaptions(split.change())))
        val undo = EditCommands.apply(saved, saved.revision, "undo-split", EditAction.Undo)
        val redo = EditCommands.apply(undo, undo.revision, "redo-split", EditAction.Redo)
        assertEquals(before.project, undo.project)
        assertEquals(saved.project, redo.project)
        assertEquals(before.selectedClipId, redo.selectedClipId)
        val merged = ManualCaptionDraft.from(token(redo), redo.project.sequence.captionTrack).mergeWithNext(400_000)
        val accepted = EditCommands.apply(redo, redo.revision, merged.operationId, EditAction.SetCaptions(merged.change()))
        assertEquals(captions.cues.single().id, accepted.project.sequence.captionTrack!!.cues.single().id)
        assertEquals("e\u0301\nB", accepted.project.sequence.captionTrack!!.cues.single().text)
        assertEquals(before.project.sequence.staticTitle, accepted.project.sequence.staticTitle)
        assertEquals(before.project.sequence.clips, accepted.project.sequence.clips)
        assertEquals(before.project.sequence.sources, accepted.project.sequence.sources)
        val undoMerge = EditCommands.apply(accepted, accepted.revision, "undo-merge", EditAction.Undo)
        val redoMerge = EditCommands.apply(undoMerge, undoMerge.revision, "redo-merge", EditAction.Redo)
        assertEquals(redo.project, undoMerge.project)
        assertEquals(accepted.project, redoMerge.project)
    }

    @Test fun acceptedReceiptReconciliationKeepsExactProposalIdentityCaretAndTimeWithoutAllocatingAgain() {
        val initial = at(draft(listOf(cue("e\u0301B", 100_000, 300_000))), 2, "200000")
        val split = initial.splitAtProjectTime(400_000) { _, index -> index == 2 }
            .copy(submitted = true)
        val next = split.token.copy(revision = split.token.revision + 1, generation = split.token.generation + 1)
        val reconciled = requireNotNull(split.reconcileAccepted(next, split.change().track))
        assertEquals(split.operationId, reconciled.operationId)
        assertEquals(split.cues.map { it.titleId }, reconciled.cues.map { it.titleId })
        assertEquals(split.selectedCueId, reconciled.selectedCueId)
        assertEquals(split.selected!!.text, reconciled.selected!!.text)
        assertEquals(split.projectTime, reconciled.projectTime)
        assertFalse(reconciled.submitted)
        assertEquals(next, reconciled.token)
        assertTrue(reconciled.cues.all { it.token == next })
        assertEquals(split.change(), reconciled.change())
        assertNull(split.reconcileAccepted(next, null))
    }

    private fun draft(cues: List<CaptionCue>): ManualCaptionDraft {
        val edit = ProjectEditState(EditProject.create("Cue operations", "content://manual/video", "video.mp4", 400_000))
        return ManualCaptionDraft.from(token(edit), CaptionTrack(id(), cues))
    }

    private fun at(raw: ManualCaptionDraft, caret: Int, time: String) = raw.copy(
        cues = raw.cues.map {
            if (it.titleId == raw.selectedCueId) it.copy(text = it.text.copy(selectionStart = caret, selectionEnd = caret))
            else it
        },
        projectTime = TitleTextState(time),
    )

    private fun token(edit: ProjectEditState) = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, 5)
    private fun cue(text: String, start: Long, end: Long) = CaptionCue(id(), text, start, end)
    private fun id() = UUID.randomUUID().toString()
    private fun asciiBoundary(@Suppress("UNUSED_PARAMETER") text: String, @Suppress("UNUSED_PARAMETER") index: Int) = true
    private fun invalid(message: String, action: () -> Any?) {
        val failure = assertThrows(Exception::class.java) { action() }
        assertTrue("Expected '$message', got '${failure.message}'", failure.message.orEmpty().contains(message))
    }
}
