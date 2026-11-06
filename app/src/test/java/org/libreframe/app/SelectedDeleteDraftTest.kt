package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedDeleteDraftTest {
    @Test fun failedApplyRetainsTheOriginalProjectRevisionOperationAndDeletedClip() {
        val edit = edit()
        val original = SelectedDeleteDraft(edit.project.id, edit.revision, id(), requireNotNull(edit.selectedClipId))
        val submitted = original.copy(submitted = true)
        assertEquals(original.projectId, submitted.projectId)
        assertEquals(original.expectedRevision, submitted.expectedRevision)
        assertEquals(original.operationId, submitted.operationId)
        assertEquals(original.clipId, submitted.clipId)
        assertTrue(submitted.submitted)
        assertFalse(submitted.isStale(edit))
        assertTrue(submitted.isStale(ProjectEditState(edit.project, revision = edit.revision + 1,
            selectedClipId = edit.selectedClipId)))
        assertTrue(submitted.isStale(ProjectEditState(edit.project, selectedClipId = edit.project.sequence.clips.first().id)))
    }

    @Test fun exactSavedReceiptMatchesEvenAfterDeletedClipIsNoLongerInTheSavedGraph() {
        val before = edit()
        val clips = before.project.sequence.clips
        val draft = SelectedDeleteDraft(before.project.id, before.revision, id(), clips.last().id, submitted = true)
        val sequence = before.project.sequence
        val candidate = before.project.copy(sequence = EditSequence(sequence.id, sequence.sources,
            listOf(clips.first()), sequence.canvas))
        val receipt = SequenceDeleteReview(draft.projectId, draft.expectedRevision, draft.operationId, draft.clipId,
            candidate, null, null, emptyList(), true, "Already saved", alreadyAccepted = true,
            selectedClipId = clips.first().id)
        assertTrue(draft.matches(receipt))
        assertTrue(draft.isStale(ProjectEditState(candidate, revision = before.revision + 1, selectedClipId = clips.first().id)))
        assertNull(receipt.plan)
        assertNull(receipt.frameIndex)
        assertEquals(clips.last().id, draft.clipId)
        assertEquals(before.revision, draft.expectedRevision)
    }

    @Test fun matchingNeverSubstitutesAnotherRevisionOperationProjectOrClip() {
        val edit = edit()
        val draft = SelectedDeleteDraft(edit.project.id, edit.revision, id(), requireNotNull(edit.selectedClipId))
        fun review(project: String = draft.projectId, revision: Long = draft.expectedRevision,
            operation: String = draft.operationId, clip: String = draft.clipId) =
            SequenceDeleteReview(project, revision, operation, clip, null, null, null,
                listOf("Retained proposal"), false, "Cannot apply")
        assertTrue(draft.matches(review()))
        assertFalse(draft.matches(review(project = id())))
        assertFalse(draft.matches(review(revision = draft.expectedRevision + 1)))
        assertFalse(draft.matches(review(operation = id())))
        assertFalse(draft.matches(review(clip = edit.project.sequence.clips.first().id)))
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/delete", "delete.mp4", 2_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0),
            SequenceClip(id(), source.id, 1_000_000, 2_000_000, 1_000_000))
        val project = EditProject(id(), "Delete", EditSequence(id(), listOf(source), clips, CanvasVisual()))
        return ProjectEditState(project, selectedClipId = clips.last().id)
    }

    private fun id() = UUID.randomUUID().toString()
}
