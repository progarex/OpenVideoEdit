package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedSegmentStateTest {
    @Test fun retainedSpeedBlocksSplitNavigationPreviewExportAndNumericDrafting() {
        val original = state()
        val pending = PendingSegmentSpeed(original.edit.project.id, original.edit.revision,
            requireNotNull(original.edit.selectedClipId), id(), ClipSpeed.HALF)
        val proposed = original.copy(pendingSpeed = pending)
        assertTrue(proposed.hasPendingEdit)
        assertFalse(proposed.canStep)
        assertFalse(proposed.canChooseSpeed)
        assertFalse(proposed.canSplitShownFrame)
        assertFalse(proposed.canExport)
        assertFalse(proposed.canEditRaw)
        assertFalse(proposed.canApply)
        assertTrue(original.canChooseSpeed)
        assertFalse(original.copy(busy = true).canChooseSpeed)
        assertFalse(original.copy(externallyBusy = true).canChooseSpeed)
    }

    @Test fun onlyMatchingPresentedInteriorFramesAuthorizeShownSplit() {
        val state = state()
        assertTrue(state.canSplitShownFrame)
        assertFalse(state.copy(presented = null).canSplitShownFrame)
        val frame = requireNotNull(state.presented)
        assertFalse(state.copy(presented = frame.copy(projectRevision = 9)).canSplitShownFrame)
        assertFalse(state.copy(presented = frame.copy(clipId = id())).canSplitShownFrame)
        assertFalse(state.copy(presented = frame.copy(sourceTimeUs = frame.sourceTimeUs + 1)).canSplitShownFrame)
        assertFalse(state.copy(presented = frame.copy(frameIndex = Int.MAX_VALUE)).canSplitShownFrame)
        assertFalse(state.copy(presented = frame.copy(frameIndex = 0, projectTimeUs = 0, sourceTimeUs = 0)).canSplitShownFrame)
        assertFalse(state.copy(busy = true).canSplitShownFrame)
        assertFalse(state.copy(staging = true).canSplitShownFrame)
        assertFalse(state.copy(externallyBusy = true).canSplitShownFrame)
    }

    @Test fun tenthClipAndRetainedRawDraftGateNewCutsAndExport() {
        val state = state(10)
        assertFalse(state.canSplitShownFrame)
        val one = state()
        val pending = PendingSegmentSplit(one.edit.project.id, one.edit.revision,
            requireNotNull(one.edit.selectedClipId), id(), id(), "invalid")
        val dirty = one.copy(pending = pending, rawTime = pending.rawProjectTimeUs)
        assertFalse(dirty.canSplitShownFrame)
        assertFalse(dirty.canExport)
        assertTrue(dirty.canNavigate)
    }

    @Test fun alreadyAcceptedSplitCanBeAcknowledgedWithoutNativePlanOrFrame() {
        val initial = state()
        val clip = requireNotNull(initial.selectedClip)
        val pending = PendingSegmentSplit(initial.edit.project.id, 0, clip.id, id(), id(), "33333")
        val accepted = EditCommands.apply(initial.edit, 0, pending.operationId,
            EditAction.SplitClip(clip.id, 33_333, pending.rightClipId))
        val review = SequenceSplitReview(initial.edit.project.id, 0, pending.operationId, clip.id,
            pending.rightClipId, 33_333, 33_333, null, accepted.project, null, emptyList(),
            true, "Already saved", alreadyAccepted = true)
        val state = SelectedSegmentUiState(accepted, pending = pending, review = review)
        assertTrue(state.canApply)
        assertFalse(state.canEditRaw)
        assertNull(state.plan)
        assertNull(state.presented)
        assertFalse(state.copy(externallyBusy = true).canApply)
        assertFalse(state.copy(pending = null).canApply)
        assertFalse(SelectedSegmentUiState(accepted, pending = pending).canEditRaw)
    }

    private fun state(clips: Int = 1): SelectedSegmentUiState {
        val source = ProjectSource(id(), "content://fixture/source", "source.mp4", 4_000_000)
        val duration = 4_000_000L / clips
        val project = EditProject(id(), "Segments", EditSequence(id(), listOf(source),
            (0 until clips).map { index ->
                SequenceClip(id(), source.id, index * duration, (index + 1) * duration, index * duration)
            }))
        val edit = ProjectEditState(project)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 120).map { renderFrameTimeUs(it) }, 0, 0)
        val plan = SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof))
        val frame = plan.schedule.frame(1)
        return SelectedSegmentUiState(edit, plan, 1,
            SelectedSegmentPresentation(0, 1, frame.projectTimeUs, frame.clipId, frame.sourceTimeUs))
    }

    private fun id() = UUID.randomUUID().toString()
}
