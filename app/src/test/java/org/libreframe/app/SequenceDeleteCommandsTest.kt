package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceDeleteCommandsTest {
    @Test fun middleDeleteClosesExactOutputGapAndKeepsEverySurvivorAndProjectClockLayer() {
        val before = selected()
        val removed = before.project.sequence.clips[1]
        val after = delete(before)
        val old = before.project.sequence
        val sequence = after.project.sequence
        assertEquals(listOf(old.clips.first(), old.clips.last().copy(projectStartUs = 200_000)), sequence.clips)
        assertEquals(400_000L, after.project.outputDurationUs)
        assertEquals(removed.durationUs, before.project.outputDurationUs - after.project.outputDurationUs)
        assertEquals(old.sources, sequence.sources)
        assertEquals(old.canvas, sequence.canvas)
        assertEquals(old.staticTitle, sequence.staticTitle)
        assertEquals(old.musicTrack, sequence.musicTrack)
        assertEquals(old.graphicAssets, sequence.graphicAssets)
        assertEquals(old.graphicOverlays, sequence.graphicOverlays)
        assertEquals(before.project.copy(sequence = sequence), after.project)
        assertEquals(old.clips.last().id, after.selectedClipId)
        assertEquals(EditKind.DELETE, after.history.single().kind)
        assertEquals(EditAction.DeleteClip(removed.id), after.lastOperation!!.action)
    }

    @Test fun firstDeleteSelectsTheNextRightSurvivorAtZero() {
        val before = selected(0)
        val after = delete(before)
        assertEquals(before.project.sequence.clips[1].id, after.selectedClipId)
        assertEquals(0L, after.project.sequence.clips.first().projectStartUs)
        assertEquals(before.project.sequence.clips[1].copy(projectStartUs = 0), after.project.sequence.clips.first())
        assertEquals(600_000L, after.project.outputDurationUs)
        assertEquals(before.project.sequence.clips.last().copy(projectStartUs = 400_000), after.project.sequence.clips.last())
    }

    @Test fun lastDeleteSelectsPreviousAndDoesNotMoveEarlierClips() {
        val before = selected(2)
        val after = delete(before)
        assertEquals(before.project.sequence.clips.take(2), after.project.sequence.clips)
        assertEquals(before.project.sequence.clips[1].id, after.selectedClipId)
        assertEquals(600_000L, after.project.outputDurationUs)
    }

    @Test fun deletedSpeedUsesItsOutputDurationWithoutRoundingSourceOrSurvivorClocks() {
        for (speed in ClipSpeed.entries) {
            val initial = selected()
            val target = initial.selectedClipId!!
            val project = speedProject(initial.project, target, speed)
            val before = ProjectEditState(project, selectedClipId = target)
            val after = delete(before)
            assertEquals(400_000L, after.project.outputDurationUs)
            assertEquals(speed.outputDurationUs(200_000), before.project.outputDurationUs - after.project.outputDurationUs)
            assertEquals(project.sequence.clips.last().copy(projectStartUs = 200_000), after.project.sequence.clips.last())
            assertEquals(project.sequence.musicTrack, after.project.sequence.musicTrack)
        }
    }

    @Test fun anyTitleMusicOrPngOverrunRejectsInsteadOfRetimingClampingOrDropping() {
        val initial = selected()
        val project = initial.project
        val title = project.sequence.staticTitle!!
        val track = project.sequence.musicTrack!!
        val layers = project.sequence.graphicOverlays
        val cases = listOf(
            project.withTitle(TitleChange(title.copy(endUs = 400_001))) to "DELETE_TITLE_RANGE",
            project.withAudio(AudioChange(music = MusicEdit.Put(project.sources.single { it.id == track.sourceId },
                track.copy(sourceEndUs = track.sourceEndUs + 1)))) to "DELETE_MUSIC_RANGE",
            project.withGraphics(GraphicChange(project.sequence.graphicAssets,
                layers.map { it.copy(endUs = 400_001) })) to "DELETE_GRAPHIC_RANGE",
        )
        for ((candidate, diagnostic) in cases) {
            val before = ProjectEditState(candidate, selectedClipId = initial.selectedClipId)
            val error = assertThrows(IllegalArgumentException::class.java) { delete(before) }
            assertTrue(error.message, error.message!!.contains(diagnostic))
            assertEquals(candidate, before.project)
            assertTrue(before.history.isEmpty())
        }
    }

    @Test fun finalClipWrongSelectionMissingTargetAndStaleRevisionAreExplicitlyRejected() {
        val before = selected()
        val first = before.project.sequence.clips.first()
        val lastOnlyProject = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, listOf(first), before.project.sequence.canvas))
        val final = ProjectEditState(lastOnlyProject)
        assertTrue(assertThrows(IllegalArgumentException::class.java) { delete(final) }
            .message!!.contains("DELETE_FINAL_CLIP"))
        assertTrue(assertThrows(IllegalArgumentException::class.java) {
            apply(before, EditAction.DeleteClip(first.id))
        }.message!!.contains("DELETE_SELECTION"))
        assertTrue(assertThrows(IllegalArgumentException::class.java) {
            apply(before, EditAction.DeleteClip(id()))
        }.message!!.contains("DELETE_MISSING"))
        val noSelection = ProjectEditState(before.project, selectedClipId = null)
        invalid { apply(noSelection, EditAction.DeleteClip(first.id)) }
        invalid { EditCommands.apply(before, 1, "stale", EditAction.DeleteClip(before.selectedClipId!!)) }
        invalid { EditCommands.apply(before, 0, "", EditAction.DeleteClip(before.selectedClipId!!)) }
        invalid { apply(before, EditAction.DeleteClip("invalid-identity")) }
    }

    @Test fun exactAcceptedRetryPrecedesRemovedClipAndChangedSelectionValidation() {
        val before = selected()
        val action = EditAction.DeleteClip(before.selectedClipId!!)
        val saved = EditCommands.apply(before, 0, "accepted-delete", action)
        assertFalse(saved.project.sequence.clips.any { it.id == action.clipId })
        assertNotEquals(action.clipId, saved.selectedClipId)
        assertSame(saved, EditCommands.apply(saved, 0, "accepted-delete", action))
        invalid { EditCommands.apply(saved, 0, "accepted-delete", action.copy(clipId = saved.selectedClipId!!)) }
        invalid { EditCommands.apply(saved, 1, "accepted-delete", action) }
        invalid { EditCommands.apply(saved, 0, "stale-delete", action) }
        assertTrue(assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(saved, saved.revision, "missing-delete", action)
        }.message!!.contains("DELETE_MISSING"))
    }

    @Test fun undoRedoRestoresCompleteGraphsAndHistoricalSelectionsDespiteLaterNavigation() {
        val before = selected()
        val after = delete(before)
        val navigation = apply(after, EditAction.SelectClip(after.project.sequence.clips.first().id))
        val undo = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val navigateUndone = apply(undo, EditAction.SelectClip(before.project.sequence.clips.first().id))
        val redo = apply(navigateUndone, EditAction.Redo)
        assertEquals(after.project, redo.project)
        assertEquals(after.selectedClipId, redo.selectedClipId)
        assertEquals(after.history, redo.history)
        assertEquals(1, redo.cursor)
    }

    @Test fun deleteHistoryCannotForgeSurvivorsMetadataRemovedIdentityOrSelection() {
        val before = selected()
        val after = delete(before)
        val entry = after.history.single()
        val altered = after.project.withAudio(AudioChange(mapOf(after.selectedClipId!! to ClipAudio(true))))
        for (changed in listOf(
            entry.copy(beforeSelection = before.project.sequence.clips.first().id),
            entry.copy(afterSelection = after.project.sequence.clips.first().id),
            entry.copy(after = altered),
            entry.copy(after = after.project.copy(name = "Changed name")),
            entry.copy(kind = EditKind.SPEED),
        )) {
            invalid { ProjectEditState(changed.after, 1, listOf(changed), selectedClipId = changed.afterSelection) }
        }
        invalid { ProjectEditState(after.project, 1, after.history, selectedClipId = after.selectedClipId,
            lastOperation = after.lastOperation!!.copy(action = EditAction.DeleteClip(before.project.sequence.clips.first().id))) }
        invalid { apply(before, EditAction.ReplaceProject(after.project, EditKind.DELETE)) }
    }

    @Test fun sourceCatalogAndReferencesSurviveDeleteUndoRedoAndHistoryReset() {
        val before = selected()
        val removedSource = before.project.sequence.clips[1].sourceId
        val after = delete(before)
        assertTrue(after.project.sequence.clips.none { it.sourceId == removedSource })
        assertEquals(before.project.sources, after.project.sources)
        assertEquals(before.referencedMedia, after.referencedMedia)
        val undo = apply(after, EditAction.Undo)
        val redo = apply(undo, EditAction.Redo)
        val reset = apply(redo, EditAction.ResetHistory)
        assertTrue(reset.history.isEmpty())
        assertEquals(before.referencedMedia, reset.referencedMedia)
    }

    @Test fun splitCannotReuseAnIdentityDeletedFromTheRetainedHistoryTipOrRedoBranch() {
        val before = selected()
        val removedId = before.selectedClipId!!
        val after = delete(before)
        val selected = apply(after, EditAction.SelectClip(after.project.sequence.clips.first().id))
        invalid { apply(selected, EditAction.SplitClip(selected.selectedClipId!!, 100_000, removedId)) }
        val undone = apply(after, EditAction.Undo)
        val split = apply(undone, EditAction.SplitClip(removedId, 400_000, id()))
        val deletedRight = delete(split)
        val rightId = split.selectedClipId!!
        val branch = apply(deletedRight, EditAction.Undo)
        invalid { apply(branch, EditAction.SplitClip(removedId, 300_000, rightId)) }
    }

    @Test fun exactSixFrameCandidateChoosesFirstFrameOfRightSurvivorAndRemapsOrdinals() {
        val source = ProjectSource(id(), "content://delete/source", "source.mp4", 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val before = ProjectEditState(EditProject(id(), "Six frames", EditSequence(id(), listOf(source), clips)),
            selectedClipId = clips[1].id)
        val after = delete(before)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val plan = SequenceRenderPlan(after.project, after.revision, visualRenderProfile(after.project), listOf(proof))
        assertEquals(200_000L, plan.project.outputDurationUs)
        assertEquals(6, plan.schedule.frameCount)
        assertEquals(listOf(0, 1, 2, 15, 16, 17), (0 until 6).map {
            proof.videoPresentationTimesUs.indexOf(plan.schedule.frame(it).sourceTimeUs)
        })
        assertEquals(3, requireSequenceDeleteFrame(plan, after.selectedClipId!!))
        assertEquals(100_000L, plan.schedule.frame(3).projectTimeUs)
        val review = SequenceDeleteReview(before.project.id, before.revision, "review", clips[1].id,
            after.project, plan, 3, emptyList(), true, "Reviewed.", selectedClipId = after.selectedClipId)
        assertEquals(clips[2].id, review.selectedClipId)
        invalid { requireSequenceDeleteFrame(plan, clips[1].id) }
        invalid { SequenceDeleteReview(before.project.id, 0, "bad-frame", clips[1].id,
            after.project, plan, 2, emptyList(), true, "Wrong frame.", selectedClipId = after.selectedClipId) }
        val normal = speedProject(before.project, clips[1].id, ClipSpeed.NORMAL)
        val firstDeleted = delete(ProjectEditState(normal, selectedClipId = clips.first().id))
        val firstPlan = SequenceRenderPlan(firstDeleted.project, firstDeleted.revision, visualRenderProfile(firstDeleted.project),
            listOf(proof))
        assertEquals(0, requireSequenceDeleteFrame(firstPlan, firstDeleted.selectedClipId!!))
        val lastDeleted = delete(ProjectEditState(normal, selectedClipId = clips.last().id))
        val lastPlan = SequenceRenderPlan(lastDeleted.project, lastDeleted.revision, visualRenderProfile(lastDeleted.project),
            listOf(proof))
        assertEquals(3, requireSequenceDeleteFrame(lastPlan, lastDeleted.selectedClipId!!))
    }

    @Test fun reviewDiagnosticsAreImmutableAndUnprovedOrIncoherentApplyIsRejected() {
        val before = selected()
        val after = delete(before)
        val diagnostics = mutableListOf("DELETE_RENDER_UNAVAILABLE: Missing media.")
        val blocked = SequenceDeleteReview(before.project.id, 0, "blocked", before.selectedClipId!!,
            after.project, null, null, diagnostics, false, "Not saved.", selectedClipId = after.selectedClipId)
        diagnostics.clear()
        assertEquals(1, blocked.diagnostics.size)
        assertThrows(UnsupportedOperationException::class.java) { (blocked.diagnostics as MutableList).clear() }
        invalid { SequenceDeleteReview(before.project.id, 0, "unproved", before.selectedClipId!!,
            after.project, null, null, emptyList(), true, "Not proved.", selectedClipId = after.selectedClipId) }
        invalid { SequenceDeleteReview(before.project.id, 0, "unremoved", before.selectedClipId!!,
            before.project, null, null, emptyList(), true, "Not deleted.", true, before.selectedClipId) }
        invalid { SequenceDeleteReview(before.project.id, 0, "unselected", before.selectedClipId!!,
            after.project, null, null, emptyList(), true, "No selection.", true) }
    }

    private fun selected(index: Int = 1): ProjectEditState {
        val video = ProjectSource(id(), "content://delete/video", "v.mp4", 2_000_000)
        val other = ProjectSource(id(), "content://delete/other", "other.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://delete/music", "m.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), other.id, 400_007, 600_007, 200_000, audio = ClipAudio(true, -1000), speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = listOf(
            GraphicAsset(id(), "content://delete/hidden", "hidden.png", 4, 4, 100, "a".repeat(64)),
            GraphicAsset(id(), "content://delete/transparent", "transparent.png", 4, 4, 100, "b".repeat(64)),
        )
        val layers = listOf(
            GraphicOverlay(id(), assets[0].id, 3, 400_000, visible = false),
            GraphicOverlay(id(), assets[1].id, 11, 399_999, opacity = 0.0),
        )
        val project = EditProject(id(), "Delete keeps metadata", EditSequence(id(), listOf(video, other, music), clips,
            CanvasVisual(CanvasAspect.PORTRAIT, 0x234567), StaticTitle(id(), "Exact\nالعربية", 17, 400_000),
            MusicTrack(id(), music.id, 100_019, 400_019, 100_000, -2500, 20_003, 30_007), assets, layers), 23, 31)
        return ProjectEditState(project, selectedClipId = clips[index].id)
    }

    private fun delete(state: ProjectEditState) = apply(state, EditAction.DeleteClip(state.selectedClipId!!))
    private fun apply(state: ProjectEditState, action: EditAction) =
        EditCommands.apply(state, state.revision, id(), action)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
