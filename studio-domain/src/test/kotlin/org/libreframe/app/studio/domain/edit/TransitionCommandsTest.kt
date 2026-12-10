package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.model.TransitionType

class TransitionCommandsTest {
    private val transition = Transition("t", "a", "b", TransitionType.CROSS_DISSOLVE, 400_001L)

    private fun original(): Project = project(
        listOf(
            vclip("a", 0L, 2 * SEC, srcInUs = SEC),
            vclip("b", 2 * SEC, 2 * SEC, srcInUs = SEC),
            vclip("c", 4 * SEC, 2 * SEC, srcInUs = SEC),
        ),
    )

    @Test
    fun addUpdateAndRemoveAreExactUndoRedoStepsWithoutReflow() {
        val before = original()
        val editor = TimelineEditor(before)
        assertTrue(editor.execute(SetTransition(transition)) is EditOutcome.Applied)
        val added = editor.project
        val replacement = transition.copy(id = "replacement", type = TransitionType.SLIDE_LEFT, durationUs = 600_001L)
        assertTrue(editor.execute(SetTransition(replacement)) is EditOutcome.Applied)
        val updated = editor.project
        assertEquals(listOf(replacement), updated.transitions)
        assertEquals(before.tracks, updated.tracks)
        assertEquals(before.totalDurationUs, updated.totalDurationUs)
        assertTrue(editor.execute(RemoveTransition(replacement.id)) is EditOutcome.Applied)
        assertEquals(before, editor.project)

        for (expected in listOf(updated, added, before)) {
            assertTrue(editor.undo())
            assertEquals(expected, editor.project)
        }
        assertFalse(editor.canUndo)
        for (expected in listOf(added, updated, before)) {
            assertTrue(editor.redo())
            assertEquals(expected, editor.project)
        }
        assertFalse(editor.canRedo)
    }

    @Test
    fun idsCannotBeReusedOnAnotherSeamAndInvalidUpdatesNeverReplaceTheOldTransition() {
        val before = original().ok(SetTransition(transition))
        assertTrue(before.rejection(SetTransition(transition.copy(leftClipId = "b", rightClipId = "c"))).message.contains("another seam"))
        val editor = TimelineEditor(before)
        for (invalid in listOf(transition.copy(durationUs = 99_999L), transition.copy(durationUs = 2_000_001L))) {
            assertTrue(editor.execute(SetTransition(invalid)) is EditOutcome.Rejected)
            assertEquals(before, editor.project)
            assertFalse(editor.canUndo)
        }
        assertTrue(editor.execute(RemoveTransition("missing")) is EditOutcome.Rejected)
        assertEquals(before, editor.project)
    }

    @Test
    fun mainTrackLockBlocksBothTransitionCommandsButIsNotAnInvalidGraph() {
        val before = original().ok(SetTransition(transition))
        val lockedEmpty = original().ok(SetTrackFlags(Project.MAIN_TRACK_ID, locked = true))
        assertTrue(lockedEmpty.rejection(SetTransition(transition)) is Rejection.TrackLocked)
        val editor = TimelineEditor(before)
        assertTrue(editor.execute(SetTrackFlags(Project.MAIN_TRACK_ID, locked = true)) is EditOutcome.Applied)
        val locked = editor.project
        assertNull(TransitionRules.validate(locked))
        assertEquals(2 * SEC, TransitionRules.maxDurationUs(locked, "a", "b"))
        for (command in listOf(SetTransition(transition.copy(type = TransitionType.WIPE_LEFT)), RemoveTransition("t"))) {
            val outcome = editor.execute(command) as EditOutcome.Rejected
            assertTrue(outcome.rejection is Rejection.TrackLocked)
            assertEquals(locked, editor.project)
        }
        assertTrue(editor.execute(SetTrackFlags(Project.MAIN_TRACK_ID, locked = false)) is EditOutcome.Applied)
        assertTrue(editor.execute(RemoveTransition("t")) is EditOutcome.Applied)
    }

    @Test
    fun editsInvalidatingASeamRejectTheWholeCandidateAndKeepRedo() {
        val original = original()
        val editor = TimelineEditor(original)
        editor.execute(SetTransition(transition))
        val before = editor.project
        val updated = transition.copy(type = TransitionType.WIPE_LEFT)
        editor.execute(SetTransition(updated))
        editor.undo()
        val invalidating = listOf(
            TrimClip("a", TrimEdge.END, original.clip("a")!!.media!!.durationUs),
            TrimClip("b", TrimEdge.START, 0L),
            DeleteClip("a"),
            DeleteClip("b"),
            ReorderMainClip("b", 2),
            SetClipSpeed("a", 2f),
            SplitClip("a", SEC, "split"),
            DuplicateClip("a", "duplicate"),
            AddClip(Project.MAIN_TRACK_ID, vclip("insert", 0L, SEC), index = 1),
        )
        for (command in invalidating) {
            assertTrue("fixture must reach graph validation: ${command.label}", command.apply(before) is EditOutcome.Applied)
            val outcome = editor.execute(command) as EditOutcome.Rejected
            assertTrue(outcome.rejection.message, outcome.rejection.message.contains("Remove the transition first"))
            assertEquals(before, editor.project)
            assertTrue(editor.canRedo)
            assertEquals("Set transition", editor.undoLabel)
        }
        assertTrue(editor.redo())
        assertEquals(listOf(updated), editor.project.transitions)
        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertEquals(original, editor.project)
    }

    @Test
    fun validTrimsAndUnrelatedEditsKeepTransitionsAndRemovalExplicitlyUnblocksSpeed() {
        val editor = TimelineEditor(original().ok(SetTransition(transition)))
        assertTrue(editor.execute(TrimClip("a", TrimEdge.END, 3 * SEC + 1L)) is EditOutcome.Applied)
        assertEquals(2 * SEC + 1L, TransitionRules.seamUs(editor.project, transition))
        assertEquals(listOf(transition), editor.project.transitions)
        assertTrue(editor.execute(SetClipVolume("b", 0.5f)) is EditOutcome.Applied)
        assertTrue(editor.execute(RemoveTransition("t")) is EditOutcome.Applied)
        assertTrue(editor.execute(SetClipSpeed("a", 2f)) is EditOutcome.Applied)
        assertTrue(editor.project.transitions.isEmpty())
    }
}
