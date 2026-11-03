package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class EditSequenceTest {
    private val source = ProjectSource(id(), "content://source", "clip.mp4", 10_000_123)
    private val first = SequenceClip(id(), source.id, 123, 1_000_456, 0)
    private val second = SequenceClip(id(), source.id, 2_000_001, 3_000_009, first.projectEndUs)

    @Test
    fun sourceAndProjectClocksAreExactAndEndExclusive() {
        val sequence = EditSequence(id(), listOf(source), listOf(first, second))
        assertEquals(first.durationUs + second.durationUs, sequence.durationUs)
        assertEquals(first.sourceStartUs, first.sourceTimeUs(0))
        assertEquals(first.sourceEndUs - 1, first.sourceTimeUs(first.projectEndUs - 1))
        assertEquals(second.sourceStartUs, second.sourceTimeUs(first.projectEndUs))
        assertEquals(second.projectEndUs - 1, second.projectTimeUs(second.sourceEndUs - 1))
        assertThrows(IllegalArgumentException::class.java) { first.sourceTimeUs(first.projectEndUs) }
        assertThrows(IllegalArgumentException::class.java) { second.sourceTimeUs(first.projectStartUs) }
        assertThrows(IllegalArgumentException::class.java) { second.projectTimeUs(second.sourceEndUs) }
        assertThrows(IllegalArgumentException::class.java) { second.projectTimeUs(second.sourceStartUs - 1) }
    }

    @Test
    fun invalidRangesAndOverflowAreRejected() {
        for ((start, end) in listOf(-1L to 1L, 1L to 1L, 2L to 1L)) {
            assertThrows(IllegalArgumentException::class.java) { first.copy(sourceStartUs = start, sourceEndUs = end) }
        }
        assertThrows(IllegalArgumentException::class.java) { first.copy(projectStartUs = -1) }
        assertThrows(IllegalArgumentException::class.java) { first.copy(projectStartUs = Long.MAX_VALUE) }
        val boundary = first.copy(sourceStartUs = 0, sourceEndUs = 1, projectStartUs = Long.MAX_VALUE - 1)
        assertEquals(Long.MAX_VALUE, boundary.projectEndUs)
        assertEquals(0L, boundary.sourceTimeUs(Long.MAX_VALUE - 1))
    }

    @Test
    fun referencesIdentitiesAndSourceBoundsAreValidated() {
        assertThrows(IllegalArgumentException::class.java) { source.copy(id = "not-a-uuid") }
        assertThrows(IllegalArgumentException::class.java) { first.copy(sourceId = "not-a-uuid") }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source, source), listOf(first)) }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source), listOf(first, second.copy(id = first.id))) }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source), listOf(first.copy(sourceId = id()))) }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source), listOf(first.copy(sourceEndUs = source.durationUs + 1))) }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), emptyList(), listOf(first)) }
        assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source), emptyList()) }
    }

    @Test
    fun orderingGapsAndOverlapsAreNotSilentlyReinterpreted() {
        for (clips in listOf(
            listOf(second, first),
            listOf(first, second.copy(projectStartUs = first.projectEndUs + 1)),
            listOf(first, second.copy(projectStartUs = first.projectEndUs - 1)),
            listOf(first.copy(projectStartUs = 1)),
        )) {
            assertThrows(IllegalArgumentException::class.java) { EditSequence(id(), listOf(source), clips) }
        }
    }

    @Test
    fun sequenceOwnsImmutableSnapshots() {
        val sources = mutableListOf(source)
        val clips = mutableListOf(first, second)
        val sequence = EditSequence(id(), sources, clips)
        val snapshot = EditSequence(sequence.id, sources, clips)
        sources.clear()
        clips.clear()
        assertEquals(snapshot, sequence)
        assertThrows(UnsupportedOperationException::class.java) { (sequence.clips as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (sequence.sources as MutableList).clear() }
    }

    @Test
    fun trimAndConfirmedRelinkKeepStableGraphIdentities() {
        val project = EditProject.create("Draft", source.uri, source.displayName, source.durationUs)
        val updated = project.withTrim(123, 9_000_001).withSource("content://replacement", "new.mp4", 20_000_000)
        assertEquals(project.id, updated.id)
        assertEquals(project.sequence.id, updated.sequence.id)
        assertEquals(project.sources.single().id, updated.sources.single().id)
        assertEquals(project.sequence.clips.single().id, updated.sequence.clips.single().id)
        assertEquals(123L, updated.trimStartUs)
        assertEquals(9_000_001L, updated.trimEndUs)
        assertEquals(source.uri, project.sourceUri)
    }

    @Test
    fun multiClipProjectsCannotBeFlattenedByLegacyAccessors() {
        val sequence = EditSequence(id(), listOf(source), listOf(first, second))
        val project = EditProject(id(), "Sequence", sequence)
        assertFalse(project.supportsSingleClipWorkflow)
        assertEquals(sequence.durationUs, project.outputDurationUs)
        assertThrows(IllegalArgumentException::class.java) { project.sourceUri }
        assertThrows(IllegalArgumentException::class.java) { project.withTrim(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { project.withSource(source.uri, source.displayName, source.durationUs) }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
