package org.libreframe.app.studio.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.RemoveTransition
import org.libreframe.app.studio.domain.model.TransitionType

class EditorViewModelTransitionTest : ViewModelTestBase() {
    private fun sequence() = projectOf(
        listOf(
            vclip("a", 0L, 2 * SEC, mediaDurationUs = 3 * SEC),
            vclip("b", 2 * SEC, 2 * SEC, srcInUs = SEC),
        ),
    )

    @Test
    fun `a seam opens without editing and apply remove undo and redo reach preview and draft`() = draftTest(sequence()) {
        send(EditorIntent.OpenTransition("a"))
        assertEquals(EditorPanel.TRANSITION, state.panel)
        assertEquals(PrimaryTool.TRANSITIONS, state.expandedTool)
        assertEquals("a", state.selection.clipId)
        assertFalse(state.canUndo)

        send(EditorIntent.ApplyTransition("a", TransitionType.WIPE_LEFT, 400_000L))
        val applied = project
        assertEquals(TransitionType.WIPE_LEFT, applied.transitions.single().type)
        assertEquals(4 * SEC, project.totalDurationUs)
        assertEquals(applied, rig.preview.projects.last())
        vm.flushDraft()
        settle()
        assertEquals(applied.copy(updatedAtMs = rig.clock()), rig.store.saved.last())

        val id = project.transitions.single().id
        send(EditorIntent.ApplyTransition("a", TransitionType.SLIDE_LEFT, 600_000L))
        assertEquals(id, project.transitions.single().id)
        assertEquals(600_000L, project.transitions.single().durationUs)
        send(EditorIntent.Undo)
        assertEquals(applied, project)
        send(EditorIntent.Redo)
        assertEquals(TransitionType.SLIDE_LEFT, project.transitions.single().type)
        send(EditorIntent.Edit(RemoveTransition(id)))
        assertTrue(project.transitions.isEmpty())
        send(EditorIntent.Undo)
        assertEquals(id, project.transitions.single().id)
    }

    @Test
    fun `short handles refuse apply without a draft or history change`() = draftTest(
        projectOf(listOf(vclip("a", 0, SEC), vclip("b", SEC, SEC))),
    ) {
        val before = project
        send(EditorIntent.ApplyTransition("a", TransitionType.CROSS_DISSOLVE, 400_000L))
        assertEquals(before, project)
        assertFalse(state.canUndo)
        assertTrue(!lastMessage().isNullOrBlank())
    }

    @Test
    fun `apply automatically seeks and plays the committed seam rather than silently keeping a draft`() = draftTest(sequence()) {
        seek(0L)
        send(EditorIntent.OpenTransition("a"))
        assertEquals(1_700_000L, playheadUs)
        rig.preview.calls.clear()
        send(EditorIntent.ApplyTransition("a", TransitionType.IRIS, 600_000L))
        assertEquals(TransitionType.IRIS, project.transitions.single().type)
        assertEquals(1_450_000L, playheadUs)
        assertTrue(rig.preview.calls.indexOf("setProject") < rig.preview.calls.indexOf("play"))
        assertTrue(rig.preview.calls.contains("seek:1450000"))
        assertTrue(rig.preview.calls.contains("play"))
    }

    @Test
    fun `preview cannot invent a transition on a join that has not been applied`() = draftTest(sequence()) {
        send(EditorIntent.PreviewTransition("a"))
        assertTrue(project.transitions.isEmpty())
        assertEquals("Apply a transition before previewing it.", lastMessage())
        assertFalse(rig.preview.calls.contains("play"))
    }

    @Test
    fun `confirmed handle preparation reaches preview and save as one undoable edit`() = draftTest(
        projectOf(listOf(
            vclip("a", 0L, 2 * SEC, mediaDurationUs = 2 * SEC),
            vclip("b", 2 * SEC, 2 * SEC, mediaDurationUs = 2 * SEC),
        )),
    ) {
        val before = project
        send(EditorIntent.PrepareTransition("a", TransitionType.BLUR_DISSOLVE, 600_000L))
        val prepared = project
        assertEquals(TransitionType.BLUR_DISSOLVE, prepared.transitions.single().type)
        assertEquals(3_400_000L, prepared.totalDurationUs)
        assertEquals(before.clip("a")?.media, prepared.clip("a")?.media)
        assertEquals(before.clip("b")?.media, prepared.clip("b")?.media)
        assertEquals(prepared, rig.preview.projects.last())
        assertTrue(rig.preview.calls.contains("play"))
        vm.flushDraft()
        settle()
        assertEquals(prepared.copy(updatedAtMs = rig.clock()), rig.store.saved.last())
        send(EditorIntent.Undo)
        assertEquals(before, project)
        assertFalse(state.canUndo)
    }

    @Test
    fun `the last clip opens its preceding seam and missing seams explain themselves`() = draftTest(sequence()) {
        select("b")
        chip(SubAction.TRANSITION_EDIT)
        assertEquals("a", state.selection.clipId)
        assertEquals(EditorPanel.TRANSITION, state.panel)
        send(EditorIntent.OpenTransition("missing"))
        assertEquals("Choose a join between two videos on the main track.", lastMessage())
    }

    @Test
    fun `a locked main track can inspect a join but cannot apply a transition`() = draftTest(
        sequence().let { it.copy(tracks = it.tracks.map { track -> track.copy(locked = true) }) },
    ) {
        send(EditorIntent.OpenTransition("a"))
        assertEquals(EditorPanel.TRANSITION, state.panel)
        send(EditorIntent.ApplyTransition("a", TransitionType.CROSS_DISSOLVE, 400_000L))
        assertTrue(project.transitions.isEmpty())
        assertFalse(state.canUndo)
        assertTrue(!lastMessage().isNullOrBlank())
    }

    @Test
    fun `transition draft retains precise invalid values rather than clamping them`() {
        val project = sequence()
        val seam = transitionSeams(project).single()
        assertEquals(123_457L, parseTransitionSeconds("0.123457"))
        assertEquals("0.123457", transitionSeconds(123_457L))
        assertEquals(null, parseTransitionSeconds("0.1234567"))
        assertEquals(null, parseTransitionSeconds("NaN"))
        assertEquals(null, parseTransitionSeconds("1e30"))
        assertNotNull(transitionDraftError(project, seam, TransitionType.CROSS_DISSOLVE, 2_000_001L))
        assertEquals(null, transitionDraftError(project, seam, TransitionType.CROSS_DISSOLVE, 400_000L))
    }

    @Test
    fun `unsupported preview blocks adding a transition without losing the project`() = draftTest(
        sequence(),
        setup = { transitionPreviewUnavailableReason = "Transitions need Android 9 or newer." },
    ) {
        val before = project
        send(EditorIntent.OpenTransition("a"))
        assertEquals(EditorPanel.TRANSITION, state.panel)
        send(EditorIntent.ApplyTransition("a", TransitionType.CROSS_DISSOLVE, 400_000L))
        assertEquals(before, project)
        assertFalse(state.canUndo)
        assertEquals("Transitions need Android 9 or newer.", lastMessage())
    }
}
