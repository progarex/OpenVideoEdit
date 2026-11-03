package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class StaticTitleCommandsTest {
    @Test fun titleAndCanvasAreOneAtomicUndoRedoEntryAndRetryIsTimestampStable() {
        val initial = ProjectEditState(project())
        val action = EditAction.SetTitle(TitleChange(title(), CanvasVisual()))
        val saved = EditCommands.apply(initial, 0, "title", action)
        assertEquals(1, saved.history.size)
        assertEquals(EditKind.TITLE, saved.history.single().kind)
        assertEquals(initial.project.updatedAtEpochMillis, saved.project.updatedAtEpochMillis)
        assertSame(saved, EditCommands.apply(saved, 0, "title", action))
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(initial.project, undo.project)
        val redo = EditCommands.apply(undo, 2, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(saved, 0, "title", EditAction.SetTitle(action.change.copy(title = title())))
        }
    }

    @Test fun splitVisualTrimAndRelinkNeverDropTheSequenceTitle() {
        val initial = ProjectEditState(project().withTitle(TitleChange(title(), CanvasVisual())))
        val split = EditCommands.apply(initial, 0, "split", EditAction.SplitClip(
            initial.selectedClipId!!, 500_000, UUID.randomUUID().toString()))
        assertEquals(initial.project.sequence.staticTitle, split.project.sequence.staticTitle)
        val visual = EditCommands.apply(split, 1, "visual", EditAction.SetVisuals(
            VisualChange(clips = mapOf(split.selectedClipId!! to ClipVisual(exposureEv = 1.0)))))
        assertEquals(initial.project.sequence.staticTitle, visual.project.sequence.staticTitle)
        val trim = EditCommands.apply(initial, 0, "trim", EditAction.ReplaceProject(initial.project.withTrim(0, 900_000), EditKind.TRIM))
        assertEquals(initial.project.sequence.staticTitle, trim.project.sequence.staticTitle)
        val relink = EditCommands.apply(initial, 0, "relink", EditAction.ReplaceProject(
            initial.project.withSource("content://replacement", "replacement.mp4", 900_000), EditKind.RELINK))
        assertEquals(initial.project.sequence.staticTitle, relink.project.sequence.staticTitle)
    }

    @Test fun replacementCannotSmuggleTitleChangesAndEditingRetainsIdentity() {
        val initial = ProjectEditState(project().withTitle(TitleChange(title(), CanvasVisual())))
        val changed = initial.project.withTitle(TitleChange(initial.project.sequence.staticTitle!!.copy(text = "Changed")))
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(initial, 0, "smuggle", EditAction.ReplaceProject(changed, EditKind.TRIM))
        }
        assertThrows(IllegalArgumentException::class.java) {
            initial.project.withTitle(TitleChange(title()))
        }
    }

    @Test fun removalPreservesCanvasAndUndoRetainsExactText() {
        val initial = ProjectEditState(project().withTitle(TitleChange(title().copy(text = "e\u0301 עברית"), CanvasVisual())))
        val removed = EditCommands.apply(initial, 0, "remove", EditAction.SetTitle(TitleChange(null)))
        assertNull(removed.project.sequence.staticTitle)
        assertEquals(initial.project.sequence.canvas, removed.project.sequence.canvas)
        assertEquals(initial.project, EditCommands.apply(removed, 1, "undo", EditAction.Undo).project)
    }

    private fun title() = StaticTitle(UUID.randomUUID().toString(), "Manual", 0, 800_000)
    private fun project() = EditProject.create("Title", "content://original", "original.mp4", 1_000_000)
}
