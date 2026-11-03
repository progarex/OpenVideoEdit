package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceVideoSpansTest {
    @Test fun splitAtFirstInteriorFrameLowersToOneExactSpanWithoutChangingTheAcceptedGraph() {
        val original = project(listOf(clip(3, 100_000, 1_800_000, 0)))
        val state = EditCommands.apply(ProjectEditState(original), 0, "split",
            EditAction.SplitClip(id(3), 33_333, id(4)))
        val spans = sequenceVideoSpans(state.project)
        assertEquals(2, state.project.sequence.clips.size)
        assertEquals(1, spans.size)
        assertEquals(SequenceVideoSpan(id(2), 100_000, 1_800_000, 0, ClipVisual()), spans.single())
        assertEquals(1_700_000L, spans.single().projectEndUs)
        assertEquals(id(4), state.selectedClipId)
        assertEquals(133_333L, state.project.sequence.clips.last().sourceStartUs)
        assertEquals(original, state.history.single().before)
    }

    @Test fun differentVisualsOrNoncontiguousSourceRangesCannotLoseTheirBoundary() {
        val left = clip(3, 100_000, 133_333, 0)
        val right = clip(4, 133_333, 1_800_000, 33_333)
        assertEquals(2, sequenceVideoSpans(project(listOf(left, right.copy(visual = ClipVisual(exposureEv = .2))))).size)
        assertEquals(2, sequenceVideoSpans(project(listOf(left,
            right.copy(sourceStartUs = 166_666)))).size)
    }

    @Test fun sourceIdentityNeverCoalescesEvenWhenMediaGeometryAndRangesMatch() {
        val a = ProjectSource(id(2), "content://a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(20), "content://b", "b.mp4", 4_000_000)
        val project = EditProject(id(1), "Sources", EditSequence(id(5), listOf(a, b), listOf(
            clip(3, 100_000, 133_333, 0), clip(4, 133_333, 1_800_000, 33_333).copy(sourceId = b.id),
        ), CanvasVisual()), 7, 11)
        assertEquals(2, sequenceVideoSpans(project).size)
    }

    @Test fun compareUsesEffectivePictureSettingsBeforeConsideringAnyBoundaryRemoval() {
        val left = clip(3, 100_000, 133_333, 0)
        val right = clip(4, 133_333, 1_800_000, 33_333).copy(visual = ClipVisual(exposureEv = .2))
        val candidate = project(listOf(left, right))
        assertEquals(2, sequenceVideoSpans(candidate).size)
        assertEquals(1, sequenceVideoSpans(candidate, right.id).size)
        val both = project(listOf(left.copy(visual = right.visual), right))
        assertEquals(1, sequenceVideoSpans(both).size)
        assertEquals(2, sequenceVideoSpans(both, right.id).size)
        assertThrows(IllegalArgumentException::class.java) { sequenceVideoSpans(candidate, id(99)) }
    }

    @Test fun independentlyMixedAudioDoesNotCreateAnUnnecessaryVideoDecoderBoundary() {
        val left = clip(3, 100_000, 133_333, 0)
        val right = clip(4, 133_333, 1_800_000, 33_333).copy(audio = ClipAudio(true, -6000))
        val project = project(listOf(left, right))
        val before = project.sequence.clips.toList()
        assertEquals(1, sequenceVideoSpans(project).size)
        assertEquals(before, project.sequence.clips)
        assertEquals(ClipAudio(true, -6000), project.sequence.clips.last().audio)
        assertTrue(project.hasAudioEdits)
    }

    private fun project(clips: List<SequenceClip>): EditProject = EditProject(
        id(1), "Spans", EditSequence(id(5), listOf(ProjectSource(id(2), "content://a", "a.mp4", 4_000_000)),
            clips, CanvasVisual()), 7, 11)
    private fun clip(value: Int, start: Long, end: Long, projectStart: Long) =
        SequenceClip(id(value), id(2), start, end, projectStart)
    private fun id(value: Int) = UUID(0, value.toLong()).toString()
}
