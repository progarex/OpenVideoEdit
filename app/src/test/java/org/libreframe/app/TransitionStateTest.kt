package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TransitionStateTest {
    @Test fun addRemoveUndoRedoAndReceiptRetryRetainExactCompleteGraphAndHistoricalSelection() {
        val original = ProjectEditState(project())
        val change = change(original.project)
        val added = apply(original, EditAction.SetTransition(change), "add")
        assertEquals(EditKind.TRANSITION, added.history.single().kind)
        assertEquals(original.selectedClipId, added.selectedClipId)
        assertEquals(original.project, added.project.withTransition(TransitionChange(null)))
        assertEquals(original.project.outputDurationUs, added.project.outputDurationUs)
        assertEquals(original.referencedMedia, added.referencedMedia)
        assertSame(added, EditCommands.apply(added, 0, "add", EditAction.SetTransition(change)))
        val selected = apply(added, EditAction.SelectClip(added.project.sequence.clips.last().id))
        val removed = apply(selected, EditAction.SetTransition(TransitionChange(null)))
        assertEquals(selected.selectedClipId, removed.selectedClipId)
        assertNull(removed.project.sequence.crossDissolve)
        val undoRemove = apply(removed, EditAction.Undo)
        assertEquals(selected.project, undoRemove.project)
        assertEquals(selected.selectedClipId, undoRemove.selectedClipId)
        val undoAdd = apply(undoRemove, EditAction.Undo)
        assertEquals(original.project, undoAdd.project)
        assertEquals(original.selectedClipId, undoAdd.selectedClipId)
        val redoAdd = apply(undoAdd, EditAction.Redo)
        assertEquals(added.project, redoAdd.project)
        assertEquals(added.selectedClipId, redoAdd.selectedClipId)
        val redoRemove = apply(redoAdd, EditAction.Redo)
        assertEquals(removed.project, redoRemove.project)
        assertEquals(removed.selectedClipId, redoRemove.selectedClipId)
    }

    @Test fun durationIdentityAdjacencySameSourceAndSelectionFailClosed() {
        val original = ProjectEditState(project())
        val clips = original.project.sequence.clips
        val transition = change(original.project).transition!!
        for (frames in listOf(0, 1, 5, 7, Int.MAX_VALUE)) invalid { transition.copy(durationFrames = frames) }
        invalid { transition.copy(id = "invalid") }
        invalid { transition.copy(incomingClipId = transition.outgoingClipId) }
        invalid { original.project.withTransition(TransitionChange(transition.copy(incomingClipId = clips.last().id))) }
        invalid { original.project.withTransition(TransitionChange(
            transition.copy(outgoingClipId = clips[1].id, incomingClipId = clips[2].id))) }
        val selectedIncoming = apply(original, EditAction.SelectClip(clips[1].id))
        invalid { apply(selectedIncoming, EditAction.SetTransition(TransitionChange(transition))) }
        assertNull(original.project.sequence.crossDissolve)
    }

    @Test fun fixedWindowAndThreeFrameSourceHandlesAreExactNotAutoshrunk() {
        val original = project()
        val clips = original.sequence.clips
        val change = change(original)
        val exact = trimClipProject(original, clips[0].id, 100_000, 200_000)
        assertEquals(6, exact.withTransition(change).sequence.crossDissolve!!.durationFrames)
        invalid { trimClipProject(original, clips[0].id, 100_000, 199_999).withTransition(change) }
        invalid { trimClipProject(original, clips[1].id, 99_999, 400_000).withTransition(change) }
        val tail = trimClipProject(original, clips[0].id, 100_000, 900_000)
        assertNotNull(tail.withTransition(change).sequence.crossDissolve)
        invalid { trimClipProject(original, clips[0].id, 100_000, 900_001).withTransition(change) }
        val short = assertThrows(TransitionHandleBoundsException::class.java) {
            trimClipProject(original, clips[1].id, 66_667, 400_000).withTransition(change)
        }
        assertEquals(66_667L, short.incomingHeadUs)
        assertTrue(short.message!!.contains("metadata maximumCenteredDurationUs=133334"))
        assertFalse(short.message!!.contains("maximumCenteredFrames"))
        assertNull(original.sequence.crossDissolve)
    }

    @Test fun topologyBreaksAndAnyRetimeRejectUntilTransitionIsExplicitlyRemoved() {
        val original = project()
        val added = apply(ProjectEditState(original), EditAction.SetTransition(change(original)))
        val clips = added.project.sequence.clips
        invalid { deleteProject(added.project, clips[0].id) }
        invalid { deleteProject(added.project, clips[1].id) }
        invalid { moveProject(added.project, clips[1].id, 0) }
        invalid { duplicateProject(added.project, clips[0].id, id()) }
        invalid { apply(added, EditAction.SplitClip(clips[0].id, 200_000, id())) }
        invalid { trimClipProject(added.project, clips[1].id, 0, 400_000) }
        invalid { speedProject(added.project, clips.last().id, ClipSpeed.HALF) }
        invalid { speedProject(original, clips.last().id, ClipSpeed.DOUBLE).withTransition(change(original)) }
        assertEquals(change(original).transition, added.project.sequence.crossDissolve)
        val removed = apply(added, EditAction.SetTransition(TransitionChange(null)))
        assertNull(deleteProject(removed.project, clips[0].id).sequence.crossDissolve)
        assertNull(speedProject(removed.project, clips.last().id, ClipSpeed.HALF).sequence.crossDissolve)
    }

    @Test fun everyAdmissibleLegacyEditingHelperPreservesTheTransitionAndAllOtherNodes() {
        val original = project().withTransition(change(project()))
        val sequence = original.sequence
        val clips = sequence.clips
        val candidates = listOf(
            visualProject(original, VisualChange(clips = mapOf(clips[0].id to ClipVisual(exposureEv = .5)))),
            titleProject(original, TitleChange(sequence.staticTitle!!.copy(text = "Updated"))),
            captionProject(original, CaptionChange(sequence.captionTrack!!.copyStyle())),
            audioProject(original, AudioChange(mapOf(clips[0].id to ClipAudio(gainMilliDb = -1000)))),
            audioProject(original, AudioChange(music = MusicEdit.Remove)),
            graphicProject(original, GraphicChange(sequence.graphicAssets,
                sequence.graphicOverlays.map { it.copy(visible = false) })),
            deleteProject(original, clips.last().id),
            moveProject(original, clips.last().id, 0),
            duplicateProject(original, clips[1].id, id()),
            trimClipProject(original, clips[0].id, 100_000, 300_000),
            mergeNextProject(original, clips[1].id, clips[2].id),
            apply(ProjectEditState(original), EditAction.SplitClip(clips[2].id, 700_000, id())).project,
        )
        candidates.forEach {
            assertEquals(sequence.crossDissolve, it.sequence.crossDissolve)
            assertTrue(it.requiresRenderedExport)
        }
        val minimal = EditProject.create("Append", "content://transition/a", "a.mp4", 1_000_000)
        val appended = appendVideoProject(minimal, ProjectSource(id(), "content://transition/b", "b.mp4", 1_000_000), id())
        assertNull(appended.sequence.crossDissolve)
    }

    @Test fun invalidCanvasAndForgedHistoryCannotDropOrChangeTheTransition() {
        val original = project()
        val added = apply(ProjectEditState(original), EditAction.SetTransition(change(original)))
        invalid { visualProject(added.project, VisualChange(canvas = CanvasVisual(CanvasAspect.PORTRAIT))) }
        val forgedAfter = visualProject(added.project, VisualChange(clips =
            mapOf(added.selectedClipId!! to ClipVisual(exposureEv = .5)))).withTransition(TransitionChange(null))
        invalid {
            ProjectEditState(forgedAfter, 2, added.history + EditHistoryEntry("forged", EditKind.VISUAL,
                added.project, forgedAfter, added.selectedClipId, added.selectedClipId))
        }
        invalid {
            ProjectEditState(added.project, 1, listOf(added.history.single().copy(afterSelection = original.sequence.clips[1].id)))
        }
        assertSame(added, apply(added, EditAction.SetTransition(change(original))))
    }

    @Test fun staleAndReusedOperationIdentitiesNeverOverwriteAcceptedGraphs() {
        val original = ProjectEditState(project())
        val action = EditAction.SetTransition(change(original.project))
        val saved = EditCommands.apply(original, 0, "transition", action)
        invalid { EditCommands.apply(saved, 0, "other", EditAction.SetTransition(TransitionChange(null))) }
        invalid { EditCommands.apply(saved, 0, "transition", EditAction.SetTransition(TransitionChange(null))) }
        invalid { EditCommands.apply(saved, 1, "transition", action) }
        val undone = apply(saved, EditAction.Undo)
        invalid { EditCommands.apply(undone, undone.revision, "transition", action) }
        assertEquals(original.project, undone.project)
    }

    private fun CaptionTrack.copyStyle() = CaptionTrack(id, cues, style.copy(bold = !style.bold))
    private fun apply(state: ProjectEditState, action: EditAction, operation: String = id()) =
        EditCommands.apply(state, state.revision, operation, action)
    private fun invalid(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java, block) }
    private fun change(project: EditProject) = TransitionChange(CrossDissolveTransition(
        stable(90), project.sequence.clips[0].id, project.sequence.clips[1].id))

    private fun project(): EditProject {
        val a = ProjectSource(stable(1), "content://transition/a", "a.mp4", 1_000_000)
        val b = ProjectSource(stable(2), "content://transition/b", "b.mp4", 1_000_000)
        val music = ProjectSource(stable(3), "content://transition/music", "music.m4a", 1_000_000)
        val graphic = GraphicAsset(stable(4), "content://transition/png", "g.png", 4, 4, 100, "a".repeat(64))
        return EditProject(stable(5), "Complete graph", EditSequence(stable(6), listOf(a, b, music), listOf(
            SequenceClip(stable(10), a.id, 100_000, 400_000, 0),
            SequenceClip(stable(11), b.id, 100_000, 400_000, 300_000),
            SequenceClip(stable(12), b.id, 400_000, 600_000, 600_000),
        ), CanvasVisual(), StaticTitle(stable(20), "Title", 0, 100_000),
            MusicTrack(stable(21), music.id, 0, 300_000, 0),
            listOf(graphic), listOf(GraphicOverlay(stable(22), graphic.id, 0, 100_000)),
            CaptionTrack(stable(23), listOf(CaptionCue(stable(24), "Caption", 100_000, 200_000)))), 7, 11)
    }

    private fun stable(value: Long) = UUID(0, value).toString()
    private fun id() = UUID.randomUUID().toString()
}
