package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SegmentNavigationTest {
    @Test fun selectionIsReceiptOnlyDurableNavigationIncludingSameIdRequests() {
        val initial = ProjectEditState(project())
        val selected = apply(initial, EditAction.SelectClip(id(4)))
        assertEquals(id(4), selected.selectedClipId)
        assertSame(initial.project, selected.project)
        assertEquals(initial.project.updatedAtEpochMillis, selected.project.updatedAtEpochMillis)
        assertEquals(initial.history, selected.history)
        assertEquals(initial.cursor, selected.cursor)
        assertEquals(1L, selected.revision)
        val same = apply(selected, EditAction.SelectClip(id(4)))
        assertEquals(2L, same.revision)
        assertEquals(selected.project, same.project)
        assertSame(same, EditCommands.apply(same, 1, "op-1", EditAction.SelectClip(id(4))))
    }

    @Test fun navigationBetweenEditsPreservesExactGraphChainsAndUndoRedoEntrySelections() {
        val initial = ProjectEditState(project())
        val first = apply(initial, EditAction.SplitClip(id(3), 100_000, id(10)))
        val navigated = apply(first, EditAction.SelectClip(id(4)))
        val second = apply(navigated, EditAction.SplitClip(id(4), 400_000, id(11)))
        assertEquals(2, second.history.size)
        assertEquals(first.project, second.history.last().before)
        assertEquals(id(10), second.history.first().afterSelection)
        assertEquals(id(4), second.history.last().beforeSelection)
        assertThrows(IllegalArgumentException::class.java) { requireLegacySelectionCoherence(second) }
        val undone = apply(second, EditAction.Undo)
        assertEquals(id(4), undone.selectedClipId)
        val duringUndo = apply(undone, EditAction.SelectClip(id(3)))
        assertEquals(undone.history, duringUndo.history)
        assertEquals(undone.cursor, duringUndo.cursor)
        val redone = apply(duringUndo, EditAction.Redo)
        assertEquals(second.project, redone.project)
        assertEquals(id(11), redone.selectedClipId)
        var state = apply(redone, EditAction.Undo)
        state = apply(state, EditAction.SelectClip(id(10)))
        state = apply(state, EditAction.Undo)
        assertEquals(initial.project, state.project)
        assertEquals(id(3), state.selectedClipId)
        state = apply(state, EditAction.Redo)
        assertEquals(first.project, state.project)
        assertEquals(id(10), state.selectedClipId)
    }

    @Test fun onlyNewEditNotNavigationPrunesRedo() {
        val initial = ProjectEditState(project())
        val first = apply(initial, EditAction.SplitClip(id(3), 100_000, id(10)))
        val undone = apply(first, EditAction.Undo)
        val selected = apply(undone, EditAction.SelectClip(id(4)))
        assertEquals(first.history, selected.history)
        val branch = apply(selected, EditAction.SplitClip(id(4), 400_000, id(11)))
        assertEquals(1, branch.history.size)
        assertEquals(id(4), branch.history.single().beforeSelection)
        assertEquals(id(11), branch.selectedClipId)
        assertFalse(branch.project.sequence.clips.any { it.id == id(10) })
    }

    @Test fun fullHistoryStillAllowsSelectionWithoutPruningOrResettingAnything() {
        var state = ProjectEditState(project())
        repeat(100) { index ->
            val clip = state.project.sequence.clips.single { it.id == state.selectedClipId }
            state = apply(state, EditAction.SplitClip(clip.id, clip.projectStartUs + 1, id(100 + index)))
        }
        val full = state
        val navigation = apply(full, EditAction.SelectClip(id(4)))
        assertEquals(100, navigation.history.size)
        assertEquals(full.history, navigation.history)
        assertEquals(full.cursor, navigation.cursor)
        assertEquals(full.project, navigation.project)
        assertEquals(101L, navigation.revision)
        assertThrows(IllegalArgumentException::class.java) {
            apply(navigation, EditAction.SplitClip(id(4), 400_000, id(300)))
        }
    }

    @Test fun navigationRejectsMissingIdsStaleOrConflictingReceiptsAndOverflow() {
        val initial = ProjectEditState(project())
        assertThrows(IllegalArgumentException::class.java) { apply(initial, EditAction.SelectClip("bad")) }
        assertThrows(IllegalArgumentException::class.java) { apply(initial, EditAction.SelectClip(id(99))) }
        val selected = apply(initial, EditAction.SelectClip(id(4)))
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(selected, 0, "op-0", EditAction.SelectClip(id(3)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(selected, 0, "stale", EditAction.SelectClip(id(3)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectEditState(selected.project, selected.revision, selected.history, selected.cursor,
                id(3), selected.lastOperation)
        }
        val maximum = ProjectEditState(initial.project, Long.MAX_VALUE, lastOperation =
            EditReceipt("maximum", Long.MAX_VALUE - 1, EditAction.ResetHistory))
        assertThrows(ArithmeticException::class.java) { apply(maximum, EditAction.SelectClip(id(4))) }
    }

    @Test fun undoRedoAndEditReceiptsCannotForgeTheirRestoredSelections() {
        val initial = ProjectEditState(project())
        val split = apply(initial, EditAction.SplitClip(id(3), 100_000, id(10)))
        val undo = apply(split, EditAction.Undo)
        val redo = apply(undo, EditAction.Redo)
        for (state in listOf(split, undo, redo)) {
            assertThrows(IllegalArgumentException::class.java) {
                ProjectEditState(state.project, state.revision, state.history, state.cursor, id(4), state.lastOperation)
            }
        }
    }

    @Test fun splitAfterNavigationInheritsVisualAudioTitleAndMusicWithoutMovingClocks() {
        val base = project().withTitle(TitleChange(
            StaticTitle(id(20), "Kept", 1, 599_999), CanvasVisual(),
        ))
        val musicSource = ProjectSource(id(21), "content://music", "m.m4a", 600_000)
        val music = MusicTrack(id(22), musicSource.id, 0, 600_000, 0)
        val edited = base.withVisuals(VisualChange(clips = mapOf(id(4) to ClipVisual(positionX = .1))))
            .withAudio(AudioChange(mapOf(id(4) to ClipAudio(true, -6000)), MusicEdit.Put(musicSource, music)))
        val selected = apply(ProjectEditState(edited), EditAction.SelectClip(id(4)))
        val split = apply(selected, EditAction.SplitClip(id(4), 400_000, id(11)))
        val original = edited.sequence.clips.single { it.id == id(4) }
        val children = split.project.sequence.clips.filter { it.id in setOf(id(4), id(11)) }
        assertTrue(children.all { it.visual == original.visual && it.audio == original.audio })
        assertEquals(edited.sequence.staticTitle, split.project.sequence.staticTitle)
        assertEquals(edited.sequence.musicTrack, split.project.sequence.musicTrack)
        assertEquals(edited.sequence.canvas, split.project.sequence.canvas)
        assertEquals(edited.outputDurationUs, split.project.outputDurationUs)
        assertEquals(edited.updatedAtEpochMillis, split.project.updatedAtEpochMillis)
    }

    @Test fun plainMulticlipRequiresRenderedExportButLegacySingleClipStillUsesCopy() {
        assertTrue(project().requiresRenderedExport)
        val source = ProjectSource(id(2), "content://source", "v.mp4", 600_000)
        val single = EditProject(id(1), "Single", EditSequence(id(5), listOf(source),
            listOf(SequenceClip(id(3), source.id, 0, 600_000, 0))), 7, 11)
        assertFalse(single.requiresRenderedExport)
        assertTrue(single.supportsSingleClipWorkflow)
        assertFalse(project().supportsSingleClipWorkflow)
    }

    @Test fun splitFrameProofUsesExactScheduledGlobalAndMappedSourceTimeWithoutNominalSnapping() {
        val source = ProjectSource(id(2), "content://source", "v.mp4", 1_000_000)
        val original = EditProject(id(1), "Frames", EditSequence(id(5), listOf(source),
            listOf(SequenceClip(id(3), source.id, 0, 1_000_000, 0))), 7, 11)
        val action = EditAction.SplitClip(id(3), 66_666, id(10))
        val split = apply(ProjectEditState(original), action)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 30).map { it * 1_000_000L / 30 }, 0, 0)
        val plan = SequenceRenderPlan(split.project, split.revision, SequenceRenderProfile.P720P30_V1, listOf(proof))
        assertEquals(2, requireSequenceSplitFrame(plan, action, 66_666))
        assertEquals(66_667L, renderFrameTimeUs(2))
        assertThrows(IllegalArgumentException::class.java) {
            requireSequenceSplitFrame(plan, action.copy(projectTimeUs = 66_667), 66_667)
        }
        assertThrows(IllegalArgumentException::class.java) { requireSequenceSplitFrame(plan, action, 66_667) }
        val offGrid = apply(ProjectEditState(original), action.copy(projectTimeUs = 66_667))
        assertEquals(66_667L, offGrid.project.sequence.clips.last().sourceStartUs)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(offGrid.project, offGrid.revision, SequenceRenderProfile.P720P30_V1, listOf(proof))
        }
    }

    private fun project(): EditProject {
        val source = ProjectSource(id(2), "content://unreadable", "v.mp4", 900_000)
        return EditProject(id(1), "Segments", EditSequence(id(5), listOf(source), listOf(
            SequenceClip(id(3), source.id, 100_000, 400_000, 0),
            SequenceClip(id(4), source.id, 400_000, 700_000, 300_000),
        )), 7, 11)
    }

    private fun apply(state: ProjectEditState, action: EditAction): ProjectEditState =
        EditCommands.apply(state, state.revision, "op-${state.revision}", action)

    private fun id(value: Int) = UUID(0, value.toLong()).toString()
}
