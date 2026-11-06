package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceDuplicateCommandsTest {
    @Test fun insertsImmediatelyAfterEachPositionWithExactPropertiesSharedSourcesAndFixedLayers() {
        for (index in 0..2) {
            val before = selected(index)
            val duplicate = id()
            val saved = duplicate(before, duplicate)
            val old = before.project.sequence
            val sequence = saved.project.sequence
            val original = old.clips[index]
            assertEquals(old.clips.take(index + 1).map { it.id } + duplicate + old.clips.drop(index + 1).map { it.id },
                sequence.clips.map { it.id })
            assertEquals(duplicate, saved.selectedClipId)
            assertEquals(before.project.outputDurationUs + original.durationUs, saved.project.outputDurationUs)
            assertEquals(EditKind.DUPLICATE, saved.history.single().kind)
            assertEquals(EditAction.DuplicateClip(original.id, duplicate), saved.lastOperation!!.action)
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
                val copied = if (clip.id == duplicate) original.copy(id = duplicate) else old.clips.single { it.id == clip.id }
                assertEquals(copied.copy(projectStartUs = startUs), clip)
                startUs = clip.projectEndUs
            }
        }
    }

    @Test fun singleClipAndEverySpeedKeepExactSourceTimeMappingWithoutNewMedia() {
        for (speed in ClipSpeed.entries) {
            val initial = selected(0)
            val old = initial.project.sequence
            val clip = old.clips.first().copy(speed = speed)
            val before = ProjectEditState(initial.project.copy(sequence = EditSequence(old.id, old.sources,
                listOf(clip), old.canvas)))
            val saved = duplicate(before)
            val copy = saved.project.sequence.clips.last()
            assertEquals(clip.copy(id = copy.id, projectStartUs = clip.projectEndUs), copy)
            assertEquals(clip.sourceTimeUs(0), copy.sourceTimeUs(copy.projectStartUs))
            assertEquals(clip.sourceTimeUs(clip.projectEndUs - 1), copy.sourceTimeUs(copy.projectEndUs - 1))
            assertEquals(before.project.sources, saved.project.sources)
        }
    }

    @Test fun missingWrongSelectionStaleAndActiveOrHistoricalIdentityCollisionReject() {
        val before = selected()
        invalid { apply(before, EditAction.DuplicateClip(before.project.sequence.clips.first().id, id())) }
        invalid { apply(before, EditAction.DuplicateClip(id(), id())) }
        invalid { duplicateProject(before.project, before.selectedClipId!!, "bad") }
        invalid { duplicate(before, before.selectedClipId!!) }
        invalid { duplicate(before, before.project.sequence.clips.first().id) }
        invalid { duplicate(ProjectEditState(before.project, selectedClipId = null)) }
        invalid { EditCommands.apply(before, 1, id(), EditAction.DuplicateClip(before.selectedClipId!!, id())) }
        val duplicateId = id()
        val saved = duplicate(before, duplicateId)
        val undone = apply(saved, EditAction.Undo)
        invalid { duplicate(undone, duplicateId) }
        val deleted = apply(saved, EditAction.DeleteClip(duplicateId))
        invalid { duplicate(deleted, duplicateId) }
        assertTrue(before.history.isEmpty())
    }

    @Test fun acceptedExactReceiptPrecedesChangedSelectionRevisionAndDuplicateIdCollision() {
        val before = selected()
        val action = EditAction.DuplicateClip(before.selectedClipId!!, id())
        val saved = EditCommands.apply(before, 0, "accepted-duplicate", action)
        assertSame(saved, EditCommands.apply(saved, 0, "accepted-duplicate", action))
        assertEquals(action.duplicateClipId, saved.selectedClipId)
        invalid { EditCommands.apply(saved, 0, "accepted-duplicate", action.copy(duplicateClipId = id())) }
        invalid { EditCommands.apply(saved, 0, "accepted-duplicate", action.copy(clipId = action.duplicateClipId)) }
        invalid { EditCommands.apply(saved, 1, "accepted-duplicate", action) }
        invalid { EditCommands.apply(saved, 0, "stale", action) }
    }

    @Test fun undoRedoRestoreExactOriginalAndNewSelectionDespiteInterveningNavigation() {
        val before = selected()
        val saved = duplicate(before)
        val navigation = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.first().id))
        val undo = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val redo = apply(apply(undo, EditAction.SelectClip(before.project.sequence.clips.last().id)), EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(saved.history, redo.history)
        assertEquals(before.referencedMedia, apply(redo, EditAction.ResetHistory).referencedMedia)
    }

    @Test fun historyAndReceiptCannotForgePropertiesGlobalLayersOrSelection() {
        val before = selected()
        val saved = duplicate(before)
        val entry = saved.history.single()
        val changedSound = saved.project.withAudio(AudioChange(mapOf(saved.selectedClipId!! to ClipAudio(true))))
        for (changed in listOf(
            entry.copy(beforeSelection = before.project.sequence.clips.first().id),
            entry.copy(afterSelection = before.selectedClipId),
            entry.copy(after = changedSound),
            entry.copy(after = saved.project.copy(name = "Forged")),
            entry.copy(after = saved.project.withTitle(TitleChange(saved.project.sequence.staticTitle!!.copy(startUs = 1)))),
            entry.copy(kind = EditKind.SPEED),
        )) invalid { ProjectEditState(changed.after, 1, listOf(changed), selectedClipId = changed.afterSelection) }
        invalid { ProjectEditState(saved.project, 1, saved.history, selectedClipId = saved.selectedClipId,
            lastOperation = saved.lastOperation!!.copy(action = EditAction.DuplicateClip(before.selectedClipId!!, id()))) }
        invalid { apply(before, EditAction.ReplaceProject(saved.project, EditKind.DUPLICATE)) }
    }

    @Test fun eighteenFrameRetimedCandidateUsesExactRepeatedRangeAndFixedProjectClocks() {
        val source = ProjectSource(id(), "content://duplicate/source", "source.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000))
        val title = StaticTitle(id(), "Fixed", 0, 100_000)
        val asset = GraphicAsset(id(), "content://duplicate/png", "g.png", 4, 4, 100, "a".repeat(64))
        val overlay = GraphicOverlay(id(), asset.id, 0, 400_000)
        val before = ProjectEditState(EditProject(id(), "Eighteen frames", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(overlay))),
            selectedClipId = clips[1].id)
        val saved = duplicate(before)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val schedule = SequenceFrameSchedule(saved.project, listOf(proof))
        assertEquals(600_000L, saved.project.outputDurationUs)
        assertEquals(listOf(0L, 100_000L, 300_000L, 500_000L), saved.project.sequence.clips.map { it.projectStartUs })
        assertEquals(18, schedule.frameCount)
        assertEquals(listOf(0, 1, 2, 6, 6, 7, 7, 8, 8, 6, 6, 7, 7, 8, 8, 15, 16, 17), (0 until 18).map {
            proof.videoPresentationTimesUs.indexOf(schedule.frame(it).sourceTimeUs)
        })
        assertEquals(saved.selectedClipId, schedule.frame(9).clipId)
        assertEquals(title, saved.project.sequence.staticTitle)
        assertEquals(listOf(overlay), saved.project.sequence.graphicOverlays)
        val summary = sequenceDuplicateSummary(saved.project, saved.selectedClipId!!)
        assertTrue(summary.contains("0.4 s before → 0.6 s after"))
        assertTrue(summary.contains("Not copied or moved: project-clock title, music and PNG"))
    }

    @Test fun blockedDiagnosticsAreImmutableAndUnprovedOrNonAdjacentSavedCandidateRejects() {
        val before = selected()
        val duplicateId = id()
        val candidate = duplicate(before, duplicateId).project
        val messages = mutableListOf("DUPLICATE_RENDER_UNAVAILABLE")
        val review = SequenceDuplicateReview(before.project.id, 0, "blocked", before.selectedClipId!!, duplicateId,
            candidate, null, null, messages, false, "Not saved.")
        messages.clear()
        assertEquals(listOf("DUPLICATE_RENDER_UNAVAILABLE"), review.diagnostics)
        assertThrows(UnsupportedOperationException::class.java) { (review.diagnostics as MutableList).clear() }
        invalid { SequenceDuplicateReview(before.project.id, 0, "unproved", before.selectedClipId, duplicateId,
            candidate, null, null, emptyList(), true, "Unproved.") }
        invalid { SequenceDuplicateReview(before.project.id, 0, "wrong", before.selectedClipId, duplicateId,
            before.project, null, null, emptyList(), true, "No duplicate.", alreadyAccepted = true) }
    }

    private fun selected(index: Int = 1): ProjectEditState {
        val video = ProjectSource(id(), "content://duplicate/video", "v.mp4", 2_000_000)
        val other = ProjectSource(id(), "content://duplicate/other", "other.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://duplicate/music", "m.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), other.id, 400_007, 600_007, 200_000,
                ClipVisual(rotationDegrees = 90), ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val asset = GraphicAsset(id(), "content://duplicate/hidden", "hidden.png", 4, 4, 100, "a".repeat(64))
        val project = EditProject(id(), "Duplicate keeps metadata", EditSequence(id(), listOf(video, other, music), clips,
            CanvasVisual(CanvasAspect.PORTRAIT, 0x234567), StaticTitle(id(), "Exact\nالعربية", 17, 800_000),
            MusicTrack(id(), music.id, 100_019, 800_019, 100_000, -2500, 20_003, 30_007),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 3, 800_000, visible = false))), 23, 31)
        return ProjectEditState(project, selectedClipId = clips[index].id)
    }

    private fun duplicate(state: ProjectEditState, duplicateId: String = id()) =
        apply(state, EditAction.DuplicateClip(requireNotNull(state.selectedClipId), duplicateId))
    private fun apply(state: ProjectEditState, action: EditAction) = EditCommands.apply(state, state.revision, id(), action)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
