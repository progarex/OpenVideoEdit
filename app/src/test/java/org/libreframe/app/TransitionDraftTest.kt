package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TransitionDraftTest {
    @Test fun failedApplyRetainsTheOriginalRevisionOperationTransitionAndBothNeighbors() {
        val edit = edit()
        val clips = edit.project.sequence.clips
        val draft = TransitionDraft(edit.project.id, edit.revision, id(), id(), clips[0].id, clips[1].id)
        val submitted = draft.copy(submitted = true)
        assertEquals(draft, submitted.copy(submitted = false))
        assertEquals(draft.change, submitted.change)
        assertEquals(6, submitted.change.transition!!.durationFrames)
        assertFalse(draft.isStale(edit))
        assertTrue(draft.isStale(ProjectEditState(edit.project, revision = edit.revision + 1)))
        assertTrue(draft.copy(incomingClipId = id()).isStale(edit))
        val removal = submitted.copy(removal = true)
        assertNull(removal.change.transition)
        assertEquals(submitted.operationId, removal.operationId)
        assertEquals(submitted.transitionId, removal.transitionId)
        assertEquals(submitted.outgoingClipId, removal.outgoingClipId)
        assertEquals(submitted.incomingClipId, removal.incomingClipId)
        assertTrue(removal.matchesRemovedTransition(submitted.change.transition))
        assertFalse(removal.matchesRemovedTransition(null))
        assertFalse(removal.matchesRemovedTransition(submitted.change.transition!!.copy(id = id())))
        assertFalse(removal.matchesRemovedTransition(submitted.change.transition!!.copy(incomingClipId = id())))
    }

    @Test fun anExactAcceptedReceiptReconcilesWithoutANativePlanAndUndoRedoAreExact() {
        val before = edit()
        val clips = before.project.sequence.clips
        val draft = TransitionDraft(before.project.id, before.revision, id(), id(), clips[0].id, clips[1].id,
            submitted = true)
        val accepted = EditCommands.apply(before, draft.expectedRevision, draft.operationId,
            EditAction.SetTransition(draft.change))
        val receipt = TransitionReview(draft.projectId, draft.expectedRevision, draft.operationId, draft.change,
            accepted.project, null, null, emptyList(), true, "Already saved.", alreadyAccepted = true)
        assertTrue(draft.matches(receipt))
        assertTrue(draft.isStale(accepted))
        assertNull(receipt.plan)
        assertNull(receipt.frameIndex)
        assertEquals(before.project.sequence.durationUs, accepted.project.sequence.durationUs)
        val undone = EditCommands.apply(accepted, accepted.revision, id(), EditAction.Undo)
        assertEquals(before.project, undone.project)
        val redone = EditCommands.apply(undone, undone.revision, id(), EditAction.Redo)
        assertEquals(accepted.project, redone.project)
    }

    @Test fun receiptMatchingNeverRetargetsAnOperationOrSubstitutesAChange() {
        val edit = edit()
        val clips = edit.project.sequence.clips
        val draft = TransitionDraft(edit.project.id, 0, id(), id(), clips[0].id, clips[1].id)
        fun review(project: String = draft.projectId, revision: Long = 0, operation: String = draft.operationId,
            change: TransitionChange = draft.change) =
            TransitionReview(project, revision, operation, change, null, null, null,
                listOf("Retained exact proposal"), false, "Cannot apply.")
        assertTrue(draft.matches(review()))
        assertFalse(draft.matches(review(project = id())))
        assertFalse(draft.matches(review(revision = 1)))
        assertFalse(draft.matches(review(operation = id())))
        assertFalse(draft.matches(review(change = TransitionChange(null))))
        assertFalse(draft.matches(review(change = draft.copy(transitionId = id()).change)))
        assertFalse(draft.matches(review(change = draft.copy(outgoingClipId = id()).change)))
        assertFalse(draft.matches(review(change = draft.copy(incomingClipId = id()).change)))
        assertTrue(draft.copy(removal = true).matches(review(change = TransitionChange(null))))
    }

    private fun edit(): ProjectEditState {
        val outgoing = ProjectSource(id(), "content://fixture/transition-a", "outgoing.mp4", 1_000_000)
        val incoming = ProjectSource(id(), "content://fixture/transition-b", "incoming.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), outgoing.id, 100_000, 500_000, 0),
            SequenceClip(id(), incoming.id, 100_000, 600_000, 400_000))
        return ProjectEditState(EditProject(id(), "Transition",
            EditSequence(id(), listOf(outgoing, incoming), clips, CanvasVisual())))
    }

    private fun id() = UUID.randomUUID().toString()
}
