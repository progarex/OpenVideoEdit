package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedPictureCommandsTest {
    @Test fun middleRetimedClipChangesOnlyItsPictureWithBothNonzeroClockOrigins() {
        val before = selected()
        val target = before.project.sequence.clips[1]
        assertTrue(target.sourceStartUs > 0 && target.projectStartUs > 0)
        assertEquals(ClipSpeed.HALF, target.speed)
        val visual = picture()
        val after = picture(before, visual)
        assertEquals(target.copy(visual = visual), after.project.sequence.clips[1])
        assertEquals(before.project.sequence.clips.first(), after.project.sequence.clips.first())
        assertEquals(before.project.sequence.clips.last(), after.project.sequence.clips.last())
        assertEquals(before.project, after.project.copy(sequence = before.project.sequence))
        assertEquals(before.project.sources, after.project.sources)
        assertEquals(before.project.sequence.id, after.project.sequence.id)
        assertEquals(before.project.sequence.canvas, after.project.sequence.canvas)
        assertEquals(before.project.sequence.staticTitle, after.project.sequence.staticTitle)
        assertEquals(before.project.sequence.musicTrack, after.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, after.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, after.project.sequence.graphicOverlays)
        assertEquals(before.project.outputDurationUs, after.project.outputDurationUs)
        assertEquals(before.selectedClipId, after.selectedClipId)
        assertEquals(before.revision + 1, after.revision)
        assertEquals(before.history.size + 1, after.history.size)
        assertEquals(EditKind.VISUAL, after.history.last().kind)
        assertEquals(before.project, after.history.last().before)
        assertEquals(after.project, after.history.last().after)
    }

    @Test fun allQuarterTurnsMirrorsAndFitModesRetainTheAcceptedCanvasAndOtherClips() {
        val before = selected()
        for (rotation in listOf(0, 90, 180, 270)) {
            for (fit in VisualFitMode.entries) {
                for ((x, y) in listOf(false to false, true to false, false to true, true to true)) {
                    val visual = picture().copy(rotationDegrees = rotation, mirrorX = x, mirrorY = y, fitMode = fit)
                    val after = picture(before, visual)
                    assertEquals(visual, after.project.sequence.clips[1].visual)
                    assertEquals(before.project.sequence.canvas, after.project.sequence.canvas)
                    assertEquals(before.project.sequence.clips, after.project.sequence.clips.map {
                        if (it.id == before.selectedClipId) it.copy(visual = before.project.sequence.clips[1].visual) else it
                    })
                }
            }
        }
    }

    @Test fun undoRedoRestoreTheExactGraphAndSavedSelectionAfterNavigation() {
        val before = selected()
        val saved = picture(before)
        val navigated = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.last().id))
        assertEquals(saved.history, navigated.history)
        val undone = apply(navigated, EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(before.selectedClipId, undone.selectedClipId)
        assertEquals(before.cursor, undone.cursor)
        val redone = apply(undone, EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(saved.selectedClipId, redone.selectedClipId)
        assertEquals(saved.history, redone.history)
    }

    @Test fun unchangedCanonicalPictureIsNotAnAcceptedOperationOrNewHistory() {
        val before = selected()
        val unchanged = picture(before, before.project.sequence.clips[1].visual, "no-op")
        assertSame(before, unchanged)
        assertNotEquals("no-op", unchanged.lastOperation?.operationId)
        val canonical = before.project.sequence.clips[1].visual.copy(positionX = -0.0, exposureEv = -0.0)
        assertSame(before, picture(before, canonical, "signed-zero-no-op"))
    }

    @Test fun retryBindsExactRevisionOperationTargetAndCanonicalPayloadBeforeNewChecks() {
        val before = selected()
        val saved = picture(before, operationId = "accepted-picture")
        assertSame(saved, EditCommands.applySelectedPicture(
            saved, before.revision, "accepted-picture", before.selectedClipId!!, picture()))
        invalid { EditCommands.applySelectedPicture(saved, saved.revision, "accepted-picture", before.selectedClipId!!, picture()) }
        invalid { EditCommands.applySelectedPicture(saved, before.revision, "accepted-picture", saved.project.sequence.clips.first().id, picture()) }
        invalid { EditCommands.applySelectedPicture(saved, before.revision, "accepted-picture", before.selectedClipId!!, picture().copy(scale = 1.1)) }
        invalid { EditCommands.applySelectedPicture(saved, before.revision, "stale-picture", before.selectedClipId!!, picture()) }
        assertEquals(before.project, saved.history.last().before)
    }

    @Test fun wrongSelectionMissingTargetAndStaleNavigationCannotMutateTheProposal() {
        val before = selected()
        val snapshot = before.project
        val target = before.selectedClipId!!
        invalid { EditCommands.applySelectedPicture(before, before.revision, "wrong", before.project.sequence.clips.first().id, picture()) }
        invalid { EditCommands.applySelectedPicture(before, before.revision, "missing", id(999), picture()) }
        invalid { EditCommands.applySelectedPicture(before, before.revision, "malformed", "bad", picture()) }
        val navigated = apply(before, EditAction.SelectClip(before.project.sequence.clips.last().id))
        invalid { EditCommands.applySelectedPicture(navigated, before.revision, "stale", target, picture()) }
        invalid { EditCommands.applySelectedPicture(navigated, navigated.revision, "wrong-current", target, picture()) }
        assertSame(snapshot, before.project)
        assertSame(snapshot, navigated.project)
        assertEquals(before.history, navigated.history)
    }

    @Test fun legacyCanvasNeedsSeparateExplicitConsentAndExistingVisualPathIsUnchanged() {
        val legacy = ProjectEditState(EditProject.create("Legacy", "content://picture/source", "source.mp4", 1_000_000))
        val target = legacy.selectedClipId!!
        val error = assertThrows(IllegalArgumentException::class.java) {
            EditCommands.applySelectedPicture(legacy, 0, "picture", target, picture())
        }
        assertTrue(error.message!!.startsWith("PICTURE_CANVAS_REQUIRED:"))
        assertNull(legacy.project.sequence.canvas)
        assertFalse(legacy.project.requiresRenderedExport)
        val existingBehavior = EditCommands.apply(legacy, 0, "existing-visual",
            EditAction.SetVisuals(VisualChange(clips = mapOf(target to picture()))))
        assertEquals(CanvasVisual(), existingBehavior.project.sequence.canvas)
        assertEquals(picture(), existingBehavior.project.sequence.clips.single().visual)
        assertEquals(legacy.project, apply(existingBehavior, EditAction.Undo).project)
    }

    @Test fun consentedLegacyAdoptionIsOneExactRetryableUndoableSelectedPictureCommand() {
        val full = selected().project
        val sequence = full.sequence
        val legacy = full.copy(sequence = EditSequence(sequence.id, sequence.sources,
            sequence.clips.map { it.copy(visual = ClipVisual()) }, null, null, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays))
        val initial = ProjectEditState(legacy)
        val before = apply(initial, EditAction.SelectClip(legacy.sequence.clips[1].id))
        val target = before.selectedClipId!!
        invalid { EditCommands.applySelectedPicture(before, before.revision, "unconfirmed", target, picture()) }
        val saved = EditCommands.applySelectedPicture(before, before.revision, "consented", target, picture(), true)
        assertEquals(CanvasVisual(), saved.project.sequence.canvas)
        assertEquals(before.project.sequence.clips.map {
            if (it.id == target) it.copy(visual = picture()) else it
        }, saved.project.sequence.clips)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.project.sources, saved.project.sources)
        assertEquals(before.project, saved.project.copy(sequence = before.project.sequence))
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(1, saved.history.size)
        assertEquals(EditKind.VISUAL, saved.history.single().kind)
        val action = saved.lastOperation!!.action as EditAction.SetVisuals
        assertEquals(CanvasVisual(), action.change.canvas)
        assertEquals(mapOf(target to picture()), action.change.clips)
        assertSame(saved, EditCommands.applySelectedPicture(saved, before.revision, "consented", target, picture(), true))
        invalid { EditCommands.applySelectedPicture(saved, before.revision, "consented", target, picture(), false) }
        invalid { EditCommands.applySelectedPicture(saved, saved.revision, "replace-canvas", target, picture(), true) }
        val undone = apply(saved, EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(before.selectedClipId, undone.selectedClipId)
        assertNull(undone.project.sequence.canvas)
        assertEquals(saved.project, apply(undone, EditAction.Redo).project)
    }

    @Test fun selectedPictureKeepsHiddenAndZeroAlphaGraphicReferencesAndImmutableReceiptMap() {
        val before = selected()
        val saved = picture(before)
        assertEquals(before.referencedMedia, saved.referencedMedia)
        assertEquals(before.project.renderSourceIds, saved.project.renderSourceIds)
        assertEquals(before.project.renderSourceUris, saved.project.renderSourceUris)
        val assets = saved.project.sequence.graphicAssets
        assertTrue(assets.all { it.uri in saved.project.renderSourceUris })
        assertFalse(saved.project.sequence.graphicOverlays[0].visible)
        assertEquals(0.0, saved.project.sequence.graphicOverlays[1].opacity, 0.0)
        val change = (saved.lastOperation!!.action as EditAction.SetVisuals).change
        assertNull(change.canvas)
        assertEquals(mapOf(before.selectedClipId!! to picture()), change.clips)
        assertThrows(UnsupportedOperationException::class.java) { (change.clips as MutableMap).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (saved.project.sequence.clips as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (saved.project.sequence.graphicAssets as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (saved.project.sequence.graphicOverlays as MutableList).clear() }
    }

    @Test fun reviewCopiesDiagnosticsCanonicalizesValuesAndCannotClaimUnprovedApply() {
        val state = selected()
        val diagnostics = mutableListOf("PICTURE_RENDER_UNAVAILABLE: Source changed.")
        val review = SelectedPictureReview(state.project.id, state.revision, "review", state.selectedClipId!!,
            ClipVisual(positionX = -0.0), null, null, null, diagnostics, false, "Not saved.")
        diagnostics.clear()
        assertEquals(1, review.diagnostics.size)
        assertTrue(review.nativeSourceUnavailable)
        assertEquals(0.0.toBits(), review.visual.positionX.toBits())
        assertThrows(UnsupportedOperationException::class.java) { (review.diagnostics as MutableList).clear() }
        invalid { SelectedPictureReview(state.project.id, state.revision, "unproved", state.selectedClipId!!,
            state.project.sequence.clips[1].visual, state.project, null, null, emptyList(), true, "Not proved.") }
        invalid { SelectedPictureReview(state.project.id, state.revision, "wrong-payload", state.selectedClipId!!,
            picture(), state.project, null, null, emptyList(), true, "Not accepted.", true) }
    }

    private fun selected(): ProjectEditState {
        val source = ProjectSource(id(1), "content://picture/video", "video.mp4", 2_000_000)
        val musicSource = ProjectSource(id(2), "content://picture/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(3), source.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(4), source.id, 400_007, 600_007, 200_000, audio = ClipAudio(true, -1000), speed = ClipSpeed.HALF),
            SequenceClip(id(5), source.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = listOf(
            GraphicAsset(id(6), "content://picture/hidden", "hidden.png", 4, 4, 100, "a".repeat(64)),
            GraphicAsset(id(7), "content://picture/transparent", "transparent.png", 4, 4, 100, "b".repeat(64)),
        )
        val layers = listOf(
            GraphicOverlay(id(8), assets[0].id, 3, 799_999, visible = false),
            GraphicOverlay(id(9), assets[1].id, 11, 700_003, opacity = 0.0),
        )
        val sequence = EditSequence(id(10), listOf(source, musicSource), clips,
            CanvasVisual(CanvasAspect.PORTRAIT, 0x234567),
            StaticTitle(id(11), "Exact title\nالعربية", 17, 799_997),
            MusicTrack(id(12), musicSource.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
            assets, layers)
        val initial = ProjectEditState(EditProject(id(13), "Selected picture", sequence, 23, 31))
        return apply(initial, EditAction.SelectClip(clips[1].id))
    }

    private fun picture(): ClipVisual = ClipVisual(
        crop = NormalizedCrop(.1, .2, .8, .9), rotationDegrees = 90, mirrorX = true, mirrorY = true,
        positionX = -.25, positionY = .125, scale = 1.75, fitMode = VisualFitMode.FILL,
        exposureEv = -.5, contrast = 1.25, saturation = .75)

    private fun picture(state: ProjectEditState, visual: ClipVisual = picture(), operationId: String = "picture") =
        EditCommands.applySelectedPicture(state, state.revision, operationId, state.selectedClipId!!, visual)
    private fun apply(state: ProjectEditState, action: EditAction) =
        EditCommands.apply(state, state.revision, UUID.randomUUID().toString(), action)
    private fun id(value: Long) = UUID(0, value).toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
