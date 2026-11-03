package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

class SequenceRenderPlanTest {
    @Test fun nonIdrAbaMapsFiftyOneFramesWithoutRewritingMicroseconds() {
        val (project, sources) = fixture()
        val plan = SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, sources)
        assertEquals(51, plan.schedule.frameCount)
        assertEquals(1_700_000L, plan.schedule.durationUs)
        assertEquals(100_000L, plan.schedule.frame(0).sourceTimeUs)
        assertEquals(600_000L, plan.schedule.frame(18).projectTimeUs)
        assertEquals(sources[1].sourceId, plan.schedule.frame(18).sourceId)
        assertEquals(200_000L, plan.schedule.frame(18).sourceTimeUs)
        assertEquals(1_300_000L, plan.schedule.frame(39).projectTimeUs)
        assertEquals(1_100_000L, plan.schedule.frame(39).sourceTimeUs)
        assertEquals(1_666_666L, plan.schedule.frame(50).projectTimeUs)
        assertNull(plan.schedule.selectedFrameIndex(-33_333))
        assertNull(plan.schedule.selectedFrameIndex(plan.schedule.durationUs))
        assertThrows(IllegalArgumentException::class.java) { plan.schedule.selectedFrameIndex(12_345) }
        for (index in 0 until plan.schedule.frameCount) {
            assertEquals(index, plan.schedule.selectedFrameIndex(plan.schedule.frame(index).projectTimeUs))
            val requestedUs = plan.schedule.pausedSeekPositionMs(index) * 1000L
            assertTrue(requestedUs <= plan.schedule.frame(index).projectTimeUs)
            if (index > 0) assertTrue(requestedUs > plan.schedule.frame(index - 1).projectTimeUs)
        }
        assertEquals(33L, plan.schedule.pausedSeekPositionMs(1))
        assertEquals(600L, plan.schedule.pausedSeekPositionMs(18))
        assertEquals(1666L, plan.schedule.pausedSeekPositionMs(50))
        assertEquals(project, plan.project)
    }

    @Test fun offGridDraftRemainsUnchangedAndCannotBecomeRenderEligible() {
        val (project, sources) = fixture()
        val original = project.sequence.clips.first()
        val changed = original.copy(sourceStartUs = 100_001)
        val clips = listOf(changed) + project.sequence.clips.drop(1).map { it.copy(projectStartUs = it.projectStartUs - 1) }
        val draft = project.copy(sequence = EditSequence(project.sequence.id, project.sources, clips))
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(draft, 0, SequenceRenderProfile.P720P30_V1, sources)
        }
        assertEquals(100_001L, draft.sequence.clips.first().sourceStartUs)
        assertEquals(100_000L, project.sequence.clips.first().sourceStartUs)
    }

    @Test fun snapshotsAndPlanCollectionsAreOwnedAndUnmodifiable() {
        val (project, sources) = fixture()
        val mutable = sources.toMutableList()
        val plan = SequenceRenderPlan(project, 1, SequenceRenderProfile.P720P30_V1, mutable)
        mutable.clear()
        assertEquals(2, plan.sources.size)
        assertThrows(UnsupportedOperationException::class.java) { (plan.sources as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) {
            (plan.sources.first().videoPresentationTimesUs as MutableList).clear()
        }
        val bytes = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))
        val frame = SequencePresentedFrame(0, 1, 1, 4, 4, bytes)
        assertTrue(frame.rgba.isReadOnly)
    }

    @Test fun approvalsBindRevisionProfileOrderedGraphAndEverySourceHash() {
        val (project, sources) = fixture()
        val a = SequenceRenderPlan(project, 1, SequenceRenderProfile.P720P30_V1, sources)
        val b = SequenceRenderPlan(project, 2, SequenceRenderProfile.P720P30_V1, sources)
        val same = SequenceRenderPlan(project.copy(), 1, SequenceRenderProfile.P720P30_V1, sources.toList())
        assertEquals(a, same)
        assertEquals(a.hashCode(), same.hashCode())
        assertEquals(RenderApproval(a, true), RenderApproval(same, true))
        assertNotEquals(a, b)
        assertNotEquals(a.fingerprint, b.fingerprint)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 2, SequenceRenderProfile.P720P30_V1, sources, fingerprint = a.fingerprint)
        }
        assertFalse(RenderApproval(a).confirmed)
        assertEquals(ExportMode.RENDER, RenderApproval(a).mode)
        assertTrue(RenderApproval(a).boundsText.contains("byte-exact"))
    }

    @Test fun mixedAudioAndUnboundedSourcesAreRejected() {
        val (project, sources) = fixture()
        val audio = source(project.sources[1], 1)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(sources.first(), audio))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceSourceSnapshot(
                project.sources[0].id, project.sources[0].uri, 4_000_000,
                SequenceRenderLimits.SOURCE_BYTES + 1, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 120).map { it * 1_000_000L / 30 }, 0, 0,
            )
        }
        assertThrows(IllegalArgumentException::class.java) { renderFrameTimeUs(301) }
    }

    @Test fun frameAlignedSourceCutsStillRequireGlobalClockPhaseCompatibility() {
        val source = ProjectSource(UUID.randomUUID().toString(), "content://fixture/a", "a.mp4", 4_000_000)
        val proof = SequenceSourceSnapshot(
            source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64),
            1280, 720, 0, (0 until 120).map(::renderFrameTimeUs), 0, 0,
        )
        val clips = (0 until 4).map { index ->
            SequenceClip(UUID.randomUUID().toString(), source.id, 33_333, 66_667, index * 33_334L)
        }
        val project = EditProject(UUID.randomUUID().toString(), "phase", EditSequence(
            UUID.randomUUID().toString(), listOf(source), clips,
        ))
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof))
        }
        assertEquals(100_002L, project.sequence.clips.last().projectStartUs)
    }

    @Test fun approvedNativeMicrosecondRepresentationIsPreservedNotResampled() {
        val source = ProjectSource(UUID.randomUUID().toString(), "content://fixture/a", "a.mp4", 1_000_000)
        val times = (0 until 30).map { it * 1_000_000L / 30 }.toMutableList().apply { this[1] = 33_332 }
        val proof = SequenceSourceSnapshot(
            source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64),
            1280, 720, 0, times, 0, 0,
        )
        val project = EditProject(UUID.randomUUID().toString(), "native", EditSequence(
            UUID.randomUUID().toString(), listOf(source), listOf(
                SequenceClip(UUID.randomUUID().toString(), source.id, 0, 100_000, 0),
            ),
        ))
        val plan = SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof))
        assertEquals(3, plan.schedule.frameCount)
        assertEquals(33_332L, plan.schedule.frame(1).sourceTimeUs)
        assertEquals(33_332L, plan.schedule.frame(1).projectTimeUs)
        assertEquals(33_332L, proof.videoPresentationTimesUs[1])
    }

    @Test fun workspaceDescriptorCannotImportPathsOrDuplicateSourceIdentities() {
        val source = UUID.randomUUID().toString()
        assertThrows(IllegalArgumentException::class.java) { RenderWorkspace("../other-job", listOf(source)) }
        assertThrows(IllegalArgumentException::class.java) { RenderWorkspace(UUID.randomUUID().toString(), listOf(source, source)) }
        val ids = mutableListOf(source)
        val workspace = RenderWorkspace(UUID.randomUUID().toString(), ids)
        ids.clear()
        assertEquals(listOf(source), workspace.sourceIds)
        assertThrows(UnsupportedOperationException::class.java) { (workspace.sourceIds as MutableList).clear() }
    }

    private fun fixture(): Pair<EditProject, List<SequenceSourceSnapshot>> {
        fun id() = UUID.randomUUID().toString()
        val a = ProjectSource(id(), "content://fixture/a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(), "content://fixture/b", "b.mp4", 4_000_000)
        val project = EditProject(id(), "A/B/A", EditSequence(id(), listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000),
        )))
        return project to listOf(source(a), source(b))
    }

    private fun source(source: ProjectSource, channels: Int = 0) = SequenceSourceSnapshot(
        source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64), 1280, 720, 0,
        (0 until 120).map { it * 1_000_000L / 30 }, channels, if (channels == 0) 0 else 48_000,
    )
}
