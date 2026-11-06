package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceMoveCommandsTest {
    @Test fun movingEitherDirectionChangesOnlyOrderAndGapFreeStartsWithExactStableSelection() {
        val before = selected()
        val old = before.project.sequence
        for ((target, order) in listOf(0 to listOf(1, 0, 2), 2 to listOf(0, 2, 1))) {
            val saved = move(before, target)
            val sequence = saved.project.sequence
            assertEquals(order.map { old.clips[it].id }, sequence.clips.map { it.id })
            assertEquals(before.project.outputDurationUs, saved.project.outputDurationUs)
            assertEquals(before.selectedClipId, saved.selectedClipId)
            assertEquals(EditKind.MOVE, saved.history.single().kind)
            assertEquals(EditAction.MoveClip(before.selectedClipId!!, target), saved.lastOperation!!.action)
            assertEquals(old.sources, sequence.sources)
            assertEquals(old.canvas, sequence.canvas)
            assertEquals(old.staticTitle, sequence.staticTitle)
            assertEquals(old.musicTrack, sequence.musicTrack)
            assertEquals(old.graphicAssets, sequence.graphicAssets)
            assertEquals(old.graphicOverlays, sequence.graphicOverlays)
            assertEquals(before.referencedMedia, saved.referencedMedia)
            assertEquals(before.project.copy(sequence = sequence), saved.project)
            var startUs = 0L
            sequence.clips.forEach { clip ->
                assertEquals(startUs, clip.projectStartUs)
                assertEquals(old.clips.single { it.id == clip.id }.copy(projectStartUs = startUs), clip)
                startUs = clip.projectEndUs
            }
        }
    }

    @Test fun nonAdjacentReorderAndEverySpeedKeepExactSourceIntervalsAndTotalDuration() {
        for (speed in ClipSpeed.entries) {
            val initial = selected(0)
            val sequence = initial.project.sequence
            val sourceOnly = initial.project.copy(sequence = EditSequence(sequence.id, sequence.sources,
                sequence.clips, sequence.canvas))
            val project = speedProject(sourceOnly, initial.selectedClipId!!, speed)
            val before = ProjectEditState(project, selectedClipId = initial.selectedClipId)
            val saved = move(before, 2)
            assertEquals(project.sequence.clips.drop(1).map { it.id } + before.selectedClipId,
                saved.project.sequence.clips.map { it.id })
            assertEquals(project.outputDurationUs, saved.project.outputDurationUs)
            saved.project.sequence.clips.forEach { clip ->
                assertEquals(project.sequence.clips.single { it.id == clip.id }, clip.copy(
                    projectStartUs = project.sequence.clips.single { it.id == clip.id }.projectStartUs))
            }
        }
    }

    @Test fun boundaryNoOpMissingSelectionWrongSelectionAndStaleRevisionRejectWithoutChangingTheDraft() {
        val before = selected()
        for (target in listOf(-1, 1, 3, Int.MAX_VALUE)) invalid { move(before, target) }
        invalid { apply(before, EditAction.MoveClip(before.project.sequence.clips.first().id, 2)) }
        invalid { apply(before, EditAction.MoveClip(id(), 2)) }
        invalid { moveProject(before.project, id(), 2) }
        invalid { moveProject(before.project, "invalid", 2) }
        invalid { move(ProjectEditState(before.project, selectedClipId = null), 2) }
        invalid { EditCommands.apply(before, 1, id(), EditAction.MoveClip(before.selectedClipId!!, 2)) }
        val first = before.project.sequence.clips.first()
        val one = ProjectEditState(before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, listOf(first), before.project.sequence.canvas)))
        invalid { move(one, 0) }
        invalid { move(one, 1) }
        assertTrue(before.history.isEmpty())
    }

    @Test fun exactOperationReceiptRetriesBeforePositionValidationAndRejectsChangedTargetOrIdentity() {
        val before = selected()
        val action = EditAction.MoveClip(before.selectedClipId!!, 2)
        val saved = EditCommands.apply(before, 0, "accepted-move", action)
        assertSame(saved, EditCommands.apply(saved, 0, "accepted-move", action))
        invalid { EditCommands.apply(saved, 0, "accepted-move", action.copy(targetIndex = 0)) }
        invalid { EditCommands.apply(saved, 0, "accepted-move", action.copy(clipId = saved.project.sequence.clips.first().id)) }
        invalid { EditCommands.apply(saved, 1, "accepted-move", action) }
        invalid { EditCommands.apply(saved, 0, "stale", action) }
        invalid { move(saved, 2) }
    }

    @Test fun undoRedoRestoreExactGraphAndHistoricalSelectionDespiteInterveningNavigation() {
        val before = selected()
        val saved = move(before, 2)
        val navigation = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.first().id))
        val undo = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val navigateUndo = apply(undo, EditAction.SelectClip(before.project.sequence.clips.last().id))
        val redo = apply(navigateUndo, EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(saved.history, redo.history)
        val reset = apply(redo, EditAction.ResetHistory)
        assertEquals(before.referencedMedia, reset.referencedMedia)
    }

    @Test fun historyAndReceiptCannotForgeClipPropertiesFixedLayersSelectionOrMoveTarget() {
        val before = selected()
        val saved = move(before, 2)
        val entry = saved.history.single()
        val changedSound = saved.project.withAudio(AudioChange(mapOf(saved.selectedClipId!! to ClipAudio(true))))
        for (changed in listOf(
            entry.copy(beforeSelection = before.project.sequence.clips.first().id),
            entry.copy(afterSelection = saved.project.sequence.clips.first().id),
            entry.copy(after = changedSound),
            entry.copy(after = saved.project.copy(name = "Forged")),
            entry.copy(after = saved.project.withTitle(TitleChange(saved.project.sequence.staticTitle!!.copy(startUs = 1)))),
            entry.copy(kind = EditKind.SPEED),
        )) invalid { ProjectEditState(changed.after, 1, listOf(changed), selectedClipId = changed.afterSelection) }
        invalid { ProjectEditState(saved.project, 1, saved.history, selectedClipId = saved.selectedClipId,
            lastOperation = saved.lastOperation!!.copy(action = EditAction.MoveClip(before.selectedClipId!!, 0))) }
        invalid { apply(before, EditAction.ReplaceProject(saved.project, EditKind.MOVE)) }
    }

    @Test fun twelveFrameRetimedCandidateUsesExactOrderAndFirstFrameOfTheMovedSelection() {
        val source = ProjectSource(id(), "content://move/source", "source.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000))
        val before = ProjectEditState(EditProject(id(), "Twelve frames", EditSequence(id(), listOf(source), clips)),
            selectedClipId = clips[1].id)
        val saved = move(before, 2)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val schedule = SequenceFrameSchedule(saved.project, listOf(proof))
        assertEquals(400_000L, saved.project.outputDurationUs)
        assertEquals(listOf(0L, 100_000L, 200_000L), saved.project.sequence.clips.map { it.projectStartUs })
        assertEquals(12, schedule.frameCount)
        assertEquals(listOf(0, 1, 2, 15, 16, 17, 6, 6, 7, 7, 8, 8), (0 until 12).map {
            proof.videoPresentationTimesUs.indexOf(schedule.frame(it).sourceTimeUs)
        })
        assertEquals(6, (0 until schedule.frameCount).first { schedule.frame(it).clipId == clips[1].id })
        assertTrue(sequenceMoveSummary(saved.project, clips[1].id).contains("[200000, 400000) us"))
    }

    @Test fun blockedDiagnosticsAreImmutableAndUnprovedApplyOrWrongSavedPositionRejects() {
        val before = selected()
        val candidate = move(before, 2).project
        val messages = mutableListOf("MOVE_RENDER_UNAVAILABLE")
        val review = SequenceMoveReview(before.project.id, 0, "blocked", before.selectedClipId!!, 2,
            candidate, null, null, messages, false, "Not saved.")
        messages.clear()
        assertEquals(listOf("MOVE_RENDER_UNAVAILABLE"), review.diagnostics)
        assertThrows(UnsupportedOperationException::class.java) { (review.diagnostics as MutableList).clear() }
        invalid { SequenceMoveReview(before.project.id, 0, "unproved", before.selectedClipId, 2,
            candidate, null, null, emptyList(), true, "Unproved.") }
        invalid { SequenceMoveReview(before.project.id, 0, "not-moved", before.selectedClipId, 2,
            before.project, null, null, emptyList(), true, "Wrong position.", alreadyAccepted = true) }
    }

    private fun selected(index: Int = 1): ProjectEditState {
        val video = ProjectSource(id(), "content://move/video", "v.mp4", 2_000_000)
        val other = ProjectSource(id(), "content://move/other", "other.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://move/music", "m.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), other.id, 400_007, 600_007, 200_000, audio = ClipAudio(true, -1000), speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = listOf(GraphicAsset(id(), "content://move/hidden", "hidden.png", 4, 4, 100, "a".repeat(64)))
        val layers = listOf(GraphicOverlay(id(), assets[0].id, 3, 800_000, visible = false))
        val project = EditProject(id(), "Move keeps metadata", EditSequence(id(), listOf(video, other, music), clips,
            CanvasVisual(CanvasAspect.PORTRAIT, 0x234567), StaticTitle(id(), "Exact\nالعربية", 17, 800_000),
            MusicTrack(id(), music.id, 100_019, 800_019, 100_000, -2500, 20_003, 30_007), assets, layers), 23, 31)
        return ProjectEditState(project, selectedClipId = clips[index].id)
    }

    private fun move(state: ProjectEditState, target: Int) =
        apply(state, EditAction.MoveClip(requireNotNull(state.selectedClipId), target))
    private fun apply(state: ProjectEditState, action: EditAction) = EditCommands.apply(state, state.revision, id(), action)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
