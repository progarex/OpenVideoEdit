package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionType

class PrepareTransitionTest {
    @Test
    fun confirmedPreparationCreatesMissingHandlesAndTransitionAsOneUndoableEdit() {
        val source = media(durationUs = 2 * SEC)
        val original = project(listOf(vclip("a", 0, 2 * SEC, media = source), vclip("b", 2 * SEC, 2 * SEC, media = source)))
        val transition = Transition("seam", "a", "b", TransitionType.SPIN, 400_000L)
        val editor = TimelineEditor(original)
        assertTrue(editor.execute(PrepareAndSetTransition(transition)) is EditOutcome.Applied)
        assertEquals(1_800_000L, editor.project.clip("a")!!.sourceOutUs)
        assertEquals(200_000L, editor.project.clip("b")!!.sourceInUs)
        assertEquals(3_600_000L, editor.project.mainTrack.durationUs)
        assertEquals(original.clip("a")!!.media, editor.project.clip("a")!!.media)
        assertEquals(listOf(transition), editor.project.transitions)
        editor.undo()
        assertEquals(original, editor.project)
        editor.redo()
        assertEquals(listOf(transition), editor.project.transitions)
    }

    @Test
    fun impossibleOrNonAdjacentPreparationCannotCommitPartialTrims() {
        val original = project(listOf(vclip("a", 0, 200_000L), vclip("b", 200_000L, 200_000L)))
        val editor = TimelineEditor(original)
        assertTrue(editor.execute(PrepareAndSetTransition(Transition("x", "a", "b", TransitionType.SPIN, 400_000L))) is EditOutcome.Rejected)
        assertEquals(original, editor.project)
        assertTrue(editor.execute(PrepareAndSetTransition(Transition("x", "b", "a", TransitionType.IRIS, 100_000L))) is EditOutcome.Rejected)
        assertEquals(original, editor.project)
    }
}
