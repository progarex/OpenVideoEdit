package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedDuplicateDraftTest {
    @Test fun failedApplyRetainsOriginalRevisionOperationSelectedClipAndAllocatedDuplicate() {
        val edit = edit()
        val original = SelectedDuplicateDraft(edit.project.id, edit.revision, id(), edit.selectedClipId!!, id())
        val submitted = original.copy(submitted = true)
        assertEquals(original, submitted.copy(submitted = false))
        assertTrue(submitted.submitted)
        assertFalse(submitted.isStale(edit))
        assertTrue(submitted.isStale(ProjectEditState(edit.project, revision = edit.revision + 1,
            selectedClipId = edit.selectedClipId)))
        assertTrue(submitted.isStale(ProjectEditState(edit.project, selectedClipId = edit.project.sequence.clips.first().id)))
    }

    @Test fun exactSavedReceiptMatchesOriginalProposalAfterTheNewDuplicateIsSelected() {
        val before = edit()
        val draft = SelectedDuplicateDraft(before.project.id, 0, id(), before.selectedClipId!!, id(), submitted = true)
        val saved = EditCommands.apply(before, 0, draft.operationId, EditAction.DuplicateClip(draft.clipId, draft.duplicateClipId))
        val receipt = SequenceDuplicateReview(draft.projectId, 0, draft.operationId, draft.clipId, draft.duplicateClipId,
            saved.project, null, null, emptyList(), true, "Already saved.", alreadyAccepted = true)
        assertTrue(draft.matches(receipt))
        assertTrue(draft.isStale(saved))
        assertNull(receipt.plan)
        assertNull(receipt.frameIndex)
        assertEquals(draft.duplicateClipId, saved.selectedClipId)
    }

    @Test fun matchingNeverSubstitutesAnotherProjectRevisionOperationOrEitherClipIdentity() {
        val edit = edit()
        val draft = SelectedDuplicateDraft(edit.project.id, 0, id(), edit.selectedClipId!!, id())
        fun review(project: String = draft.projectId, revision: Long = 0,
            operation: String = draft.operationId, clip: String = draft.clipId, duplicate: String = draft.duplicateClipId) =
            SequenceDuplicateReview(project, revision, operation, clip, duplicate, null, null, null,
                listOf("Retained proposal"), false, "Cannot apply.")
        assertTrue(draft.matches(review()))
        assertFalse(draft.matches(review(project = id())))
        assertFalse(draft.matches(review(revision = 1)))
        assertFalse(draft.matches(review(operation = id())))
        assertFalse(draft.matches(review(clip = edit.project.sequence.clips.first().id)))
        assertFalse(draft.matches(review(duplicate = id())))
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/duplicate", "duplicate.mp4", 2_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0),
            SequenceClip(id(), source.id, 1_000_000, 2_000_000, 1_000_000))
        return ProjectEditState(EditProject(id(), "Duplicate", EditSequence(id(), listOf(source), clips, CanvasVisual())),
            selectedClipId = clips.last().id)
    }

    private fun id() = UUID.randomUUID().toString()
}
