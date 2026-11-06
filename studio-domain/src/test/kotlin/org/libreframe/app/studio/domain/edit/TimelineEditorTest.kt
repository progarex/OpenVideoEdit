package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.main
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project

class TimelineEditorTest {
    private fun original(): Project = project(listOf(vclip("a", 0, 10 * SEC)))

    private fun TimelineEditor.volume() = project.clip("a")!!.volume

    @Test
    fun anAcceptedCommandIsUndoableWithItsLabel() {
        val start = original()
        val editor = TimelineEditor(start)
        assertFalse(editor.canUndo)
        assertNull(editor.undoLabel)

        assertTrue(editor.execute(SplitClip("a", 4 * SEC, "a2")) is EditOutcome.Applied)
        assertTrue(editor.canUndo)
        assertEquals("Split clip", editor.undoLabel)
        assertEquals(2, editor.project.main.clips.size)

        assertTrue(editor.undo())
        assertEquals(start, editor.project)
        assertEquals("Split clip", editor.redoLabel)
        assertTrue(editor.canRedo)

        assertTrue(editor.redo())
        assertEquals(2, editor.project.main.clips.size)
        assertFalse(editor.canRedo)
    }

    @Test
    fun undoAndRedoWithoutHistoryDoNothing() {
        val editor = TimelineEditor(original())
        assertFalse(editor.undo())
        assertFalse(editor.redo())
        assertEquals(original(), editor.project)
    }

    @Test
    fun rejectedAndNoOpCommandsAreNotRecorded() {
        val editor = TimelineEditor(original())

        val rejected = editor.execute(SplitClip("a", 0, "x"))
        assertEquals(EditOutcome.Rejected(Rejection.SplitOutsideClip), rejected)
        assertFalse(editor.canUndo)

        assertTrue(editor.execute(SetClipVolume("a", 1f)) is EditOutcome.Applied)
        assertFalse(editor.canUndo)
        assertEquals(original(), editor.project)
    }

    @Test
    fun aRejectedCommandKeepsTheRedoHistory() {
        val editor = TimelineEditor(original())
        editor.execute(SplitClip("a", 4 * SEC, "a2"))
        editor.undo()

        assertTrue(editor.execute(SplitClip("a", 0, "x")) is EditOutcome.Rejected)
        assertTrue(editor.canRedo)
    }

    @Test
    fun aNewEditClearsTheRedoHistory() {
        val editor = TimelineEditor(original())
        editor.execute(SplitClip("a", 4 * SEC, "a2"))
        editor.undo()
        assertTrue(editor.canRedo)

        editor.execute(RenameProject("Trip"))
        assertFalse(editor.canRedo)
        assertNull(editor.redoLabel)
    }

    @Test
    fun commandsSharingAMergeKeyBecomeOneUndoStep() {
        val editor = TimelineEditor(original())
        for (volume in listOf(0.8f, 0.6f, 0.4f)) editor.execute(SetClipVolume("a", volume, mergeKey = "volume:a:1"))
        assertEquals(0.4f, editor.volume(), 0f)

        assertTrue(editor.undo())
        assertEquals(1f, editor.volume(), 0f)
        assertFalse(editor.canUndo)

        assertTrue(editor.redo())
        assertEquals(0.4f, editor.volume(), 0f)
    }

    @Test
    fun differentMergeKeysStaySeparateSteps() {
        val editor = TimelineEditor(original())
        editor.execute(SetClipVolume("a", 0.8f, mergeKey = "volume:a:1"))
        editor.execute(SetClipVolume("a", 0.5f, mergeKey = "volume:a:2"))

        editor.undo()
        assertEquals(0.8f, editor.volume(), 0f)
        editor.undo()
        assertEquals(1f, editor.volume(), 0f)
        assertFalse(editor.canUndo)
    }

    @Test
    fun aCommandWithoutAKeyEndsTheMergeRun() {
        val editor = TimelineEditor(original())
        editor.execute(SetClipVolume("a", 0.8f, mergeKey = "g"))
        editor.execute(RenameProject("Trip"))
        editor.execute(SetClipVolume("a", 0.5f, mergeKey = "g"))

        var steps = 0
        while (editor.undo()) steps++
        assertEquals(3, steps)
    }

    @Test
    fun aGestureThatEndsWhereItStartedLeavesNoUndoStep() {
        val editor = TimelineEditor(original())
        editor.execute(SetClipVolume("a", 0.5f, mergeKey = "g"))
        assertTrue(editor.canUndo)
        editor.execute(SetClipVolume("a", 1f, mergeKey = "g"))

        assertFalse(editor.canUndo)
        assertEquals(original(), editor.project)
    }

    @Test
    fun theMergedStepKeepsTheStateBeforeTheFirstCommandOfTheGesture() {
        val editor = TimelineEditor(original())
        editor.execute(RenameProject("Trip"))
        editor.execute(SetClipVolume("a", 0.5f, mergeKey = "g"))
        editor.execute(SetClipVolume("a", 0.25f, mergeKey = "g"))

        editor.undo()
        assertEquals("Trip", editor.project.name)
        assertEquals(1f, editor.volume(), 0f)
        assertEquals("Rename project", editor.undoLabel)
    }

    @Test
    fun theHistoryIsLimitedToTheConfiguredDepth() {
        val editor = TimelineEditor(original(), maxDepth = 3)
        for (color in 1..5) editor.execute(SetBackgroundColor(color))
        assertEquals(5, editor.project.backgroundColorArgb)

        var steps = 0
        while (editor.undo()) steps++
        assertEquals(3, steps)
        assertEquals(2, editor.project.backgroundColorArgb)
    }

    @Test
    fun resetReplacesTheProjectAndForgetsTheHistory() {
        val editor = TimelineEditor(original())
        editor.execute(SplitClip("a", 4 * SEC, "a2"))
        editor.undo()

        val replacement = original().copy(id = "other")
        editor.reset(replacement)

        assertEquals(replacement, editor.project)
        assertFalse(editor.canUndo)
        assertFalse(editor.canRedo)
    }
}
