package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedPictureDraftTest {
    @Test fun invalidRawTextAndFailedProposalKeepOriginalRevisionSelectionAndOperation() {
        val original = edit()
        val token = EditorWidgetToken(original.project.id, 0, original.selectedClipId, 17)
        val candidate = VisualInspectorCandidate(token, CanvasVisual(), ClipVisual(scale = 1.25))
        val pending = SelectedPictureDraft(candidate, id(), mapOf(VisualNumericField.EXPOSURE to "-"), submitted = true)
        val changed = EditCommands.apply(original, 0, id(), EditAction.SelectClip(original.project.sequence.clips.first().id))
        assertTrue(pending.isStale(changed))
        assertEquals(0L, pending.candidate.token.revision)
        assertEquals(original.selectedClipId, pending.candidate.token.selectedClipId)
        assertEquals(17L, pending.candidate.token.generation)
        assertEquals("-", pending.rawValues[VisualNumericField.EXPOSURE])
        assertFalse(pending.hasValidRawValues)
        assertEquals(pending, pending.copy())
    }

    @Test fun rawValuesMustBeFiniteAndMatchTheLastTypedCandidateBeforeReview() {
        val state = edit()
        val candidate = VisualInspectorCandidate(EditorWidgetToken(state.project.id, 0, state.selectedClipId),
            CanvasVisual(), ClipVisual(scale = 1.25, exposureEv = -0.5))
        val draft = SelectedPictureDraft(candidate, id(), mapOf(VisualNumericField.SCALE to " 1.250 ",
            VisualNumericField.EXPOSURE to "-0.50"))
        assertTrue(draft.hasValidRawValues)
        for (invalid in listOf("", "-", "NaN", "Infinity", "0.5")) {
            assertFalse(draft.copy(rawValues = mapOf(VisualNumericField.SCALE to invalid)).hasValidRawValues)
        }
        assertTrue(draft.copy(rawValues = emptyMap()).hasValidRawValues)
    }

    @Test fun alreadyAcceptedReceiptMatchesOnlyOriginalOperationRevisionAndSelectedVisual() {
        val state = edit()
        val clipId = requireNotNull(state.selectedClipId)
        val visual = ClipVisual(rotationDegrees = 90, saturation = 0.75)
        val pending = SelectedPictureDraft(
            VisualInspectorCandidate(EditorWidgetToken(state.project.id, 0, clipId, 9), CanvasVisual(), visual),
            id(), submitted = true,
        )
        val saved = EditCommands.apply(state, 0, pending.operationId,
            EditAction.SetVisuals(VisualChange(clips = mapOf(clipId to visual))))
        fun receipt(revision: Long = 0, operation: String = pending.operationId, target: String = clipId,
            picture: ClipVisual = visual) = SelectedPictureReview(state.project.id, revision, operation,
            target, picture, saved.project.takeIf { target == clipId && picture == visual }, null, null,
            emptyList(), target == clipId && picture == visual, "Saved", alreadyAccepted = target == clipId && picture == visual)
        assertTrue(pending.matches(receipt()))
        assertFalse(pending.matches(receipt(revision = 1)))
        assertFalse(pending.matches(receipt(operation = id())))
        assertFalse(pending.matches(receipt(target = state.project.sequence.clips.first().id)))
        assertFalse(pending.matches(receipt(picture = ClipVisual())))
        assertTrue(pending.isStale(saved))
        assertNull(receipt().plan)
        assertFalse(receipt().nativeSourceUnavailable)
    }

    @Test fun selectedCandidateNeverContainsCanvasChangeOrAnotherSegmentsVisual() {
        val edit = edit()
        val clip = edit.project.sequence.clips.last()
        val token = EditorWidgetToken(edit.project.id, edit.revision, clip.id, 2)
        val state = VisualInspectorUiState(token, CanvasVisual(), clip.visual, 640, 480)
        val candidate = VisualInspectorCandidate(token, state.canvas, clip.visual.copy(mirrorX = true, positionY = 0.2))
        val change = candidate.changesFrom(state)
        assertNull(change.canvas)
        assertEquals(setOf(clip.id), change.clips.keys)
        val saved = EditCommands.apply(edit, edit.revision, id(), EditAction.SetVisuals(change))
        assertEquals(edit.project.sequence.clips.first(), saved.project.sequence.clips.first())
        assertEquals(edit.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(clip.copy(visual = candidate.clip), saved.project.sequence.clips.last())
    }

    @Test fun defaultCanvasConsentIsExplicitRetainedAndPartOfTheExactReceipt() {
        val state = edit()
        val clipId = requireNotNull(state.selectedClipId)
        val picture = ClipVisual(mirrorY = true)
        val draft = SelectedPictureDraft(
            VisualInspectorCandidate(EditorWidgetToken(state.project.id, 0, clipId), CanvasVisual(), picture,
                explicitCanvas = false), id(),
        )
        assertFalse(draft.adoptDefaultCanvas)
        val consented = draft.copy(adoptDefaultCanvas = true)
        val retained = consented.copy(rawValues = mapOf(VisualNumericField.EXPOSURE to "-"), submitted = true)
        assertTrue(retained.adoptDefaultCanvas)
        assertEquals(draft.operationId, retained.operationId)
        assertEquals(draft.candidate.token, retained.candidate.token)
        val accepted = EditCommands.apply(state, 0, draft.operationId,
            EditAction.SetVisuals(VisualChange(clips = mapOf(clipId to picture))))
        val receipt = SelectedPictureReview(state.project.id, 0, draft.operationId, clipId, picture,
            accepted.project, null, null, emptyList(), true, "Saved", alreadyAccepted = true,
            adoptDefaultCanvas = true)
        assertFalse(draft.matches(receipt))
        assertTrue(consented.matches(receipt))
        assertTrue(consented.hasValidRawValues)
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/picture", "picture.mp4", 2_000_000)
        val first = SequenceClip(id(), source.id, 0, 1_000_000, 0)
        val second = SequenceClip(id(), source.id, 1_000_000, 2_000_000, 1_000_000)
        val project = EditProject(id(), "Picture", EditSequence(id(), listOf(source), listOf(first, second), CanvasVisual()))
        return ProjectEditState(project, selectedClipId = second.id)
    }

    private fun id() = UUID.randomUUID().toString()
}
