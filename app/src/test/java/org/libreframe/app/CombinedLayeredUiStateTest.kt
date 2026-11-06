package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CombinedLayeredUiStateTest {
    @Test fun adjacentNormalSegmentsExposeBothInspectorsWithIndependentPipAlreadyPresent() {
        val edit = edit()
        val state = SelectedSegmentUiState(edit)
        assertTrue(state.canOpenTransition)
        assertTrue(state.canOpenVideoOverlay)
        assertNull(edit.project.sequence.videoOverlayUiProfileError())
        val last = ProjectEditState(edit.project, selectedClipId = edit.project.sequence.clips.last().id)
        assertFalse(SelectedSegmentUiState(last).canOpenTransition)
        assertTrue(SelectedSegmentUiState(last).canOpenVideoOverlay)
        val saved = addTransition(edit)
        assertTrue(SelectedSegmentUiState(ProjectEditState(saved.project, selectedClipId = null)).canOpenTransition)
        for (blocked in listOf(state.copy(busy = true), state.copy(staging = true),
            state.copy(externallyBusy = true), state.copy(pendingSpeed =
                PendingSegmentSpeed(edit.project.id, edit.revision, edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))) {
            assertFalse(blocked.canOpenTransition)
            assertFalse(blocked.canOpenVideoOverlay)
        }
    }

    @Test fun unsupportedBaseProfilesAreRejectedWithoutRewritingTheGraph() {
        val project = edit().project
        val sequence = project.sequence
        fun candidate(clips: List<SequenceClip> = sequence.clips, canvas: CanvasVisual = CanvasVisual(),
            sources: List<ProjectSource> = sequence.sources) =
            EditSequence(sequence.id, sources, clips, canvas)
        val a = sequence.clips.first()
        val fast = a.copy(sourceEndUs = 700_000, speed = ClipSpeed.DOUBLE)
        assertTrue(candidate(clips = listOf(fast)).videoOverlayUiProfileError()!!.contains("NORMAL"))
        val duplicate = a.copy(id = id(), projectStartUs = a.projectEndUs)
        assertTrue(candidate(clips = listOf(a, duplicate)).videoOverlayUiProfileError()!!.contains("monotone"))
        assertTrue(candidate(canvas = CanvasVisual(CanvasAspect.PORTRAIT)).videoOverlayUiProfileError()!!.contains("720p30"))
        val third = ProjectSource(id(), "content://combined-ui/third", "third.mp4", 4_000_000)
        val clips = sequence.clips.take(2) + sequence.clips.last().copy(sourceId = third.id)
        assertTrue(candidate(clips, sources = sequence.sources + third).videoOverlayUiProfileError()!!.contains("two base"))
        assertEquals(sequence.clips, project.sequence.clips)
        assertEquals(sequence.videoOverlay, project.sequence.videoOverlay)
    }

    @Test fun fourOriginalCapacityStillAllowsAnIndependentPipRoleFromBaseB() {
        val project = edit().project
        assertEquals(4, project.sources.size)
        assertEquals(project.sequence.clips[1].sourceId, project.sequence.videoOverlay!!.sourceId)
        assertNull(project.sequence.videoOverlayUiProfileError())
        val sequence = project.sequence
        val extra = ProjectSource(id(), "content://combined-ui/extra", "extra.mp4", 4_000_000)
        val unsupported = EditSequence(sequence.id, sequence.sources + extra, sequence.clips, sequence.canvas)
        assertTrue(unsupported.videoOverlayUiProfileError()!!.contains("four media originals"))
        assertEquals(4, project.sources.size)
        assertEquals(3, project.sequence.graphicAssets.size)
    }

    @Test fun shortHandlesRemainReviewableForAnExactMaximumWithoutChangingDuration() {
        val a = ProjectSource(id(), "content://combined-ui/short-a", "short-a.mp4", 1_000_000)
        val b = ProjectSource(id(), "content://combined-ui/short-b", "short-b.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), a.id, 100_000, 950_000, 0),
            SequenceClip(id(), b.id, 100_000, 600_000, 850_000))
        val edit = ProjectEditState(EditProject(id(), "Short handles",
            EditSequence(id(), listOf(a, b), clips, CanvasVisual())))
        assertTrue(SelectedSegmentUiState(edit).canOpenTransition)
        val draft = TransitionDraft(edit.project.id, 0, id(), id(), clips[0].id, clips[1].id)
        val error = assertThrows(TransitionHandleBoundsException::class.java) {
            EditCommands.apply(edit, 0, draft.operationId, EditAction.SetTransition(draft.change))
        }
        assertTrue(error.message!!.contains("metadata maximumCenteredDurationUs=100000"))
        assertEquals(1_350_000L, edit.project.outputDurationUs)
        assertEquals(6, draft.change.transition!!.durationFrames)
        assertFalse(draft.isStale(edit))
    }

    @Test fun transitionRemovalAndUndoRedoKeepMulticlipPipFourAudioAndTheWholeStack() {
        val original = edit()
        val saved = addTransition(original)
        val transition = saved.project.sequence.crossDissolve!!
        val removal = TransitionDraft(saved.project.id, saved.revision, id(), transition.id,
            transition.outgoingClipId, transition.incomingClipId, removal = true, submitted = true)
        assertTrue(removal.matchesRemovedTransition(transition))
        val removed = EditCommands.apply(saved, saved.revision, removal.operationId,
            EditAction.SetTransition(removal.change))
        assertEquals(original.project, removed.project)
        assertTrue(removed.project.requiresLayeredVideoRender)
        assertNull(removed.project.sequence.crossDissolve)
        assertEquals(saved.selectedClipId, removed.selectedClipId)
        val undone = EditCommands.apply(removed, removed.revision, id(), EditAction.Undo)
        assertEquals(saved.project, undone.project)
        val redone = EditCommands.apply(undone, undone.revision, id(), EditAction.Redo)
        assertEquals(removed.project, redone.project)
        assertEquals(original.project.sequence.videoOverlay, redone.project.sequence.videoOverlay)
        assertEquals(original.project.sequence.secondMusicTrack, redone.project.sequence.secondMusicTrack)
        assertEquals(original.project.outputDurationUs, redone.project.outputDurationUs)
    }

    @Test fun rawPipGeometryAudioAndSlotContextSurviveCombinedDraftEdits() {
        val project = addTransition(edit()).project
        val overlay = project.sequence.videoOverlay!!
        val request = id()
        val draft = VideoOverlayDraft(project.id, 4, id(), overlay.id, overlay.sourceId, request,
            overlay.sourceStartUs, overlay.sourceEndUs, overlay.projectStartUs,
            overlay.centerX, overlay.centerY, overlay.sizeFraction, overlay.opacity, overlay.visible,
            audio = overlay.audio).copy(rawStartText = "-", rawEdited = true, rawAudioGainText = "-",
                audioGainSelection = TitleSelectionState(1, 1), audioExactExpanded = true)
        assertTrue(runCatching { draft.change(null) }.isFailure)
        val resized = draft.withRange(TrimRangeCandidate(EditorWidgetToken(project.id, 4, overlay.id),
            200_000, 1_300_000, TrimEndpoint.START)).copy(centerX = .65, opacity = .6, visible = false)
        assertEquals("-", resized.rawAudioGainText)
        assertEquals(draft.audioGainSelection, resized.audioGainSelection)
        assertEquals(request, resized.requestId)
        assertEquals(draft.operationId, resized.operationId)
        assertTrue(resized.audioExactExpanded)
        assertTrue(runCatching { resized.change(null) }.isFailure)
        val valid = resized.copy(rawAudioGainText = "-18.25")
        val changed = videoOverlayProject(project, valid.change(null))
        assertEquals(project.sequence.crossDissolve, changed.sequence.crossDissolve)
        assertEquals(project.sequence.clips, changed.sequence.clips)
        assertEquals(project.sequence.musicTracks, changed.sequence.musicTracks)
        assertEquals(ClipAudio(false, -18_250), changed.sequence.videoOverlay!!.audio)
        val slotOne = EditorAudioDraft.from(EditorWidgetToken(project.id, 4, project.sequence.clips[0].id), project, 1)
        assertEquals(1, slotOne.musicSlot)
        assertEquals(project.sequence.secondMusicTrack!!.id, slotOne.trackId)
    }

    @Test fun exactAcceptedCombinedReceiptDoesNotNeedSourcesOrAFreshNativeFrame() {
        val before = edit()
        val clips = before.project.sequence.clips
        val draft = TransitionDraft(before.project.id, before.revision, id(), id(), clips[0].id, clips[1].id,
            submitted = true)
        val action = EditAction.SetTransition(draft.change)
        val saved = EditCommands.apply(before, draft.expectedRevision, draft.operationId, action)
        val review = TransitionReview(draft.projectId, draft.expectedRevision, draft.operationId, draft.change,
            saved.project, null, null, emptyList(), true, "Already saved", alreadyAccepted = true)
        assertTrue(draft.matches(review))
        assertNull(review.plan)
        assertNull(review.frameIndex)
        assertSame(saved, EditCommands.apply(saved, draft.expectedRevision, draft.operationId, action))
        assertFalse(draft.copy(operationId = id()).matches(review))
        assertFalse(draft.copy(incomingClipId = clips.last().id).matches(review))
        assertEquals(before.project.sequence.videoOverlay, saved.project.sequence.videoOverlay)
    }

    @Test fun legacyCompatibleHistoryKeepsSegmentsUntilAnExplicitReturnClearsItsContext() {
        val source = ProjectSource(id(), "content://combined-ui/legacy", "legacy.mp4", 1_000_000)
        val project = EditProject(id(), "Legacy", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0))))
        assertTrue(project.supportsSingleClipWorkflow)
        assertTrue(project.keepsSegmentEditorContext(project.id))
        assertFalse(project.keepsSegmentEditorContext(null))
        assertFalse(project.keepsSegmentEditorContext(id()))
        assertTrue(edit().project.keepsSegmentEditorContext(null))
    }

    private fun addTransition(edit: ProjectEditState): ProjectEditState {
        val clips = edit.project.sequence.clips
        val draft = TransitionDraft(edit.project.id, edit.revision, id(), id(), clips[0].id, clips[1].id)
        return EditCommands.apply(edit, edit.revision, draft.operationId, EditAction.SetTransition(draft.change))
    }

    private fun edit(): ProjectEditState {
        val a = ProjectSource(id(), "content://combined-ui/a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(), "content://combined-ui/b", "b.mp4", 4_000_000)
        val m0 = ProjectSource(id(), "content://combined-ui/music0", "music0.m4a", 4_000_000)
        val m1 = ProjectSource(id(), "content://combined-ui/music1", "music1.m4a", 4_000_000)
        val clips = listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0, audio = ClipAudio(false, -12_000)),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000, audio = ClipAudio(false, -13_000)),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000, audio = ClipAudio(false, -14_000)))
        val assets = (0..2).map { GraphicAsset(id(), "content://combined-ui/$it.png", "$it.png",
            16, 16, 128, "a".repeat(64)) }
        val sequence = EditSequence(id(), listOf(a, b, m0, m1), clips, CanvasVisual(),
            staticTitle = StaticTitle(id(), "Keep title", 100_000, 1_600_000),
            musicTrack = MusicTrack(id(), m0.id, 0, 1_700_000, 0, gainMilliDb = -18_000),
            graphicAssets = assets,
            graphicOverlays = assets.map { GraphicOverlay(id(), it.id, 0, 1_700_000) },
            captionTrack = CaptionTrack(id(), listOf(CaptionCue(id(), "Keep caption", 300_000, 800_000))),
            videoOverlay = VideoOverlay(id(), b.id, 100_000, 1_300_000, 200_000,
                centerX = .7, centerY = .3, sizeFraction = .3, opacity = .65, audio = ClipAudio(false, -17_000)),
            secondMusicTrack = MusicTrack(id(), m1.id, 100_000, 1_500_000, 200_000, gainMilliDb = -19_000))
        return ProjectEditState(EditProject(id(), "Combined UI", sequence, 1, 1))
    }

    private fun id() = UUID.randomUUID().toString()
}
