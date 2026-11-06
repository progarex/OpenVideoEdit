package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceTitleDraftTest {
    @Test fun projectClockTitleSpansRetimedSegmentsAndPreservesEntireGraphAndSelection() {
        val before = edit()
        val title = title()
        val change = TitleChange(title)
        val saved = EditCommands.apply(before, 0, "title", EditAction.SetTitle(change))
        assertEquals(before.project.copy(sequence = titleProject(before.project, change).sequence), saved.project)
        assertEquals(before.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(before.project.sources, saved.project.sources)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(1, saved.history.size)
        assertEquals(EditKind.TITLE, saved.history.single().kind)
        assertSame(saved, EditCommands.apply(saved, 0, "title", EditAction.SetTitle(change)))
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        assertEquals(saved.project, EditCommands.apply(undo, 2, "redo", EditAction.Redo).project)
    }

    @Test fun editDeleteAndUndoKeepTitleIdentityAndExactUnicodeAndTiming() {
        val before = edit()
        val created = EditCommands.apply(before, 0, "create", EditAction.SetTitle(TitleChange(title())))
        val changed = created.project.sequence.staticTitle!!.copy(text = "العربية H\u0301H\nעברית 中文 🙂",
            startUs = 99_997, endUs = 699_991, bold = true, alignment = TitleAlignment.END)
        val edited = EditCommands.apply(created, 1, "edit", EditAction.SetTitle(TitleChange(changed)))
        assertEquals(changed, edited.project.sequence.staticTitle)
        val removed = EditCommands.apply(edited, 2, "delete", EditAction.SetTitle(TitleChange(null)))
        assertNull(removed.project.sequence.staticTitle)
        assertEquals(before.project.sequence.canvas, removed.project.sequence.canvas)
        assertEquals(edited.project, EditCommands.apply(removed, 3, "undo", EditAction.Undo).project)
        assertEquals(before.project.sequence.clips, removed.project.sequence.clips)
    }

    @Test fun receiptMustMatchExactProjectRevisionOperationContentAndExplicitCanvasConsent() {
        val edit = edit()
        val raw = EditorTitleDraft.from(EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 8),
            title(), edit.project.outputDurationUs)
        val draft = SequenceTitleDraft(raw, "title", submitted = true)
        fun receipt(revision: Long = 0, operation: String = "title", change: TitleChange = draft.change()) =
            TitleReview(edit.project.id, revision, operation, change, edit.project,
                null, null, emptyList(), true, "Already saved", alreadyAccepted = true)
        assertTrue(draft.matches(receipt()))
        assertFalse(draft.matches(receipt(revision = 1)))
        assertFalse(draft.matches(receipt(operation = "different")))
        assertFalse(draft.matches(receipt(change = TitleChange(title().copy(text = "different")))))
        assertFalse(draft.matches(receipt(change = TitleChange(null))))
        assertFalse(draft.matches(receipt(change = draft.change().copy(adoptCanvas = CanvasVisual()))))
        assertTrue(draft.copy(adoptDefaultCanvas = true).matches(
            receipt(change = draft.change().copy(adoptCanvas = CanvasVisual()))))
        assertEquals(raw.titleId, draft.raw.titleId)
    }

    @Test fun invalidRawAndCompositionRetainIdentityButNeverProduceAChangedValidCandidate() {
        val edit = edit()
        val raw = EditorTitleDraft.from(EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 9),
            title(), edit.project.outputDurationUs)
        val invalid = raw.copy(text = TitleTextState("H\u0301H", 1, 2, 0, 3),
            numbers = raw.numbers + (TitleNumber.END to "-"), exactExpanded = true)
        val draft = SequenceTitleDraft(invalid, "retry", submitted = true)
        assertTrue(draft.raw.isComposing)
        assertEquals("-", draft.raw.numbers[TitleNumber.END])
        assertTrue(runCatching { draft.change() }.isFailure)
        val caret = invalid.copy(text = invalid.text.copy(selectionStart = 0, selectionEnd = 1))
        assertTrue(invalid.sameContent(caret))
        assertEquals("retry", draft.copy(raw = caret).operationId)
        assertTrue(draft.isStale(EditCommands.apply(edit, 0, "navigate",
            EditAction.SelectClip(edit.project.sequence.clips.first().id))))
    }

    @Test fun legacyCanvasAdoptionRequiresExplicitDefaultAndIsOneUndoableTitleEdit() {
        val before = edit(canvas = null)
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(before, 0, "implicit", EditAction.SetTitle(TitleChange(title())))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(before, 0, "different", EditAction.SetTitle(
                TitleChange(title(), CanvasVisual(CanvasAspect.SQUARE))))
        }
        val saved = EditCommands.apply(before, 0, "explicit", EditAction.SetTitle(TitleChange(title(), CanvasVisual())))
        assertEquals(CanvasVisual(), saved.project.sequence.canvas)
        assertEquals(1, saved.history.size)
        assertEquals(before.project, EditCommands.apply(saved, 1, "undo", EditAction.Undo).project)
        assertThrows(IllegalArgumentException::class.java) { before.project.requireSingleClipWorkflow() }
    }

    @Test fun boundsAcceptedLimitAndFormatRulesRemainUnchanged() {
        val before = edit()
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(before, 0, "out-of-bounds",
                EditAction.SetTitle(TitleChange(title().copy(endUs = before.project.outputDurationUs + 1))))
        }
        assertThrows(IllegalArgumentException::class.java) { title().copy(text = "a".repeat(4097)) }
        assertEquals(4096, title().copy(text = "a".repeat(4096)).text.length)
        assertThrows(IllegalArgumentException::class.java) { title().copy(box = TitleBox(left = .9)) }
        assertThrows(IllegalArgumentException::class.java) { title().copy(fontSize = .121) }
        assertThrows(IllegalArgumentException::class.java) { title().copy(rgb = -1) }
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(before, 0, "replace",
                EditAction.ReplaceProject(titleProject(before.project, TitleChange(title())), EditKind.TRIM))
        }
    }

    private fun title() = StaticTitle(id(), "H\u0301H", 100_001, 699_999)
    private fun edit(canvas: CanvasVisual? = CanvasVisual()): ProjectEditState {
        val video = ProjectSource(id(), "content://title/video", "video.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://title/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, audio = ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000,
                if (canvas == null) ClipVisual() else ClipVisual(rotationDegrees = 90),
                ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000,
                if (canvas == null) ClipVisual() else ClipVisual(mirrorX = true)),
        )
        val asset = GraphicAsset(id(), "content://title/png", "overlay.png", 4, 4, 100, "a".repeat(64))
        return ProjectEditState(EditProject(id(), "Project title", EditSequence(id(), listOf(video, music), clips, canvas,
            musicTrack = MusicTrack(id(), music.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
            graphicAssets = listOf(asset), graphicOverlays = listOf(GraphicOverlay(id(), asset.id, 17, 799_997)))),
            selectedClipId = clips[1].id)
    }
    private fun id() = UUID.randomUUID().toString()
}
