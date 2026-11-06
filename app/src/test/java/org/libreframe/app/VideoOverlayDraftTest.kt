package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class VideoOverlayDraftTest {
    @Test fun wholeSourceIsAnUnacceptedProposalUntilTheUserTrimsIt() {
        val source = ProjectSource(id(), "content://fixture/pip", "overlay.mp4", 4_000_000)
        val draft = VideoOverlayDraft(id(), 7, id(), id(), source.id, id(), sourceEndUs = source.durationUs)
        val change = draft.change(source)
        assertEquals(4_000_000L, change.overlay!!.sourceEndUs)
        assertEquals(0L, change.overlay!!.sourceStartUs)
        assertEquals(0L, change.overlay!!.projectStartUs)
        val token = EditorWidgetToken(draft.projectId, draft.expectedRevision, draft.nodeId)
        val trimmed = draft.withRange(TrimRangeCandidate(token, 200_000, 1_400_000, TrimEndpoint.END))
            .copy(projectStartUs = 300_000, opacity = .5)
        assertEquals(4_000_000L, draft.sourceEndUs)
        assertEquals(200_000L, trimmed.change(source).overlay!!.sourceStartUs)
        assertEquals(1_500_000L, trimmed.change(source).overlay!!.projectEndUs)
        assertEquals(800_000L, trimmed.change(source).overlay!!.sourceTimeUs(900_000))
        assertEquals(draft.operationId, trimmed.operationId)
        assertEquals(draft.requestId, trimmed.requestId)
    }

    @Test fun handleSnapsUseActualSourcePtsAndSourceEosRatherThanProjectLength() {
        val token = EditorWidgetToken(id(), 3, id())
        val pts = listOf(0L, 33_334L, 66_667L, 100_001L, 133_333L)
        val end = TrimRangeCandidate(token, 0, 98_000, TrimEndpoint.END)
        assertEquals(100_001L, snapVideoOverlayRange(end, pts, 166_667, 0, 166_667).endUs)
        val start = TrimRangeCandidate(token, 65_000, 166_667, TrimEndpoint.START)
        assertEquals(66_667L, snapVideoOverlayRange(start, pts, 166_667, 0, 166_667).startUs)
        assertEquals(133_333L, snapVideoOverlayRange(end.copy(endUs = 166_667), pts, 166_667, 0, 166_667, -1).endUs)
        assertEquals(166_667L, snapVideoOverlayRange(end.copy(endUs = 160_000), pts, 166_667, 0, 100_001, 1).endUs)
    }

    @Test fun invalidRawAndOffCanvasGeometryAreRetainedWithoutSilentClamping() {
        val draft = VideoOverlayDraft(id(), 9, id(), id(), id(), id(),
            sourceStartUs = 200_000, sourceEndUs = 1_400_000, projectStartUs = 300_000)
        val invalid = draft.copy(rawStartText = "-", rawEndText = "999999999999999999999", rawEdited = true)
        assertThrows(IllegalArgumentException::class.java) { invalid.change(null) }
        assertEquals("-", invalid.rawStartText)
        val offCanvas = draft.copy(centerX = .1, sizeFraction = .75)
        assertThrows(IllegalArgumentException::class.java) { offCanvas.change(null) }
        assertEquals(.1, offCanvas.centerX, 0.0)
        assertEquals(.75, offCanvas.sizeFraction, 0.0)
        val submitted = draft.copy(submitted = true)
        assertEquals(draft.change(null), submitted.change(null))
        assertEquals(draft, submitted.copy(submitted = false))
        assertThrows(IllegalStateException::class.java) {
            submitted.withRange(TrimRangeCandidate(EditorWidgetToken(draft.projectId, 9), 0, 1_000_000, TrimEndpoint.START))
        }
    }

    @Test fun exactAcceptedRetryMatchesWithoutANativePlanAndNeverRetargetsSource() {
        val source = ProjectSource(id(), "content://fixture/pip", "b.mp4", 2_000_000)
        val draft = VideoOverlayDraft(id(), 0, id(), id(), source.id, sourceEndUs = 1_000_000, submitted = true)
        val base = ProjectSource(id(), "content://fixture/base", "a.mp4", 2_000_000)
        val before = ProjectEditState(EditProject(draft.projectId, "PiP retry", EditSequence(id(), listOf(base),
            listOf(SequenceClip(id(), base.id, 0, 1_700_000, 0)), CanvasVisual())))
        val action = EditAction.SetVideoOverlay(draft.change(source))
        val accepted = EditCommands.apply(before, draft.expectedRevision, draft.operationId, action)
        val checked = VideoOverlayReview(draft.projectId, 0, draft.operationId, draft.change(source),
            accepted.project, null, null, emptyList(), true, "Already saved", alreadyAccepted = true)
        assertTrue(draft.matches(checked, source))
        assertNull(checked.plan)
        assertNull(checked.frameIndex)
        assertEquals(1L, accepted.revision)
        assertSame(accepted, EditCommands.apply(accepted, draft.expectedRevision, draft.operationId, action))
        assertThrows(IllegalArgumentException::class.java) {
            VideoOverlayReview(draft.projectId, 0, draft.operationId, draft.change(source),
                null, null, null, emptyList(), true, "Missing saved candidate", alreadyAccepted = true)
        }
        assertFalse(draft.copy(operationId = id()).matches(checked, source))
        assertFalse(draft.copy(nodeId = id()).matches(checked, source))
        assertFalse(draft.matches(checked, source.copy(displayName = "changed.mp4")))
        assertEquals(VideoOverlayChange(null), draft.copy(removal = true).change(source))
    }

    private fun id() = UUID.randomUUID().toString()
}
