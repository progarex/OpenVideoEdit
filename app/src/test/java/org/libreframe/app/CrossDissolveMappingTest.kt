package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CrossDissolveMappingTest {
    @Test fun centeredSeamUsesExtraHandlesAndKeepsAllFiftyOneProjectFrames() {
        val (project, sources) = fixture()
        val originalClips = project.sequence.clips.toList()
        val baseline = SequenceFrameSchedule(project, sources)
        val mapping = mapping(project, sources)
        assertSame(project, mapping.project)
        assertEquals(51, mapping.frameCount)
        assertEquals(1_700_000L, mapping.durationUs)
        assertEquals(baseline, mapping.baselineSchedule)
        assertEquals(18, mapping.seamFrame)
        assertEquals(15, mapping.windowStartFrame)
        assertEquals(21, mapping.windowEndFrameExclusive)
        assertEquals(21, mapping.outgoingEndIndex)
        assertEquals(6, mapping.incomingStartIndex)
        assertEquals(500_000L, mapping.frame(15).projectTimeUs)
        assertEquals(700_000L, mapping.frame(21).projectTimeUs)
        for (index in 0 until 51) {
            val frame = mapping.frame(index)
            assertEquals(index, frame.index)
            assertEquals(renderFrameTimeUs(index), frame.projectTimeUs)
            assertEquals(1.0, frame.inputs.sumOf { it.weight }, 0.0)
            if (index in 15..20) {
                assertEquals(2, frame.inputs.size)
                val outgoing = frame.inputs[0]
                val incoming = frame.inputs[1]
                assertEquals(originalClips[0].id, outgoing.clipId)
                assertEquals(originalClips[1].id, incoming.clipId)
                assertEquals(sources[0].sourceId, outgoing.sourceId)
                assertEquals(sources[1].sourceId, incoming.sourceId)
                assertEquals(index + 3, outgoing.sourceFrameIndex)
                assertEquals(index - 12, incoming.sourceFrameIndex)
                assertEquals(sources[0].videoPresentationTimesUs[index + 3], outgoing.sourceTimeUs)
                assertEquals(sources[1].videoPresentationTimesUs[index - 12], incoming.sourceTimeUs)
                assertEquals((index - 15) / 6.0, incoming.weight, 0.0)
                assertEquals(1.0 - (index - 15) / 6.0, outgoing.weight, 0.0)
            } else {
                val old = baseline.frame(index)
                val only = frame.inputs.single()
                assertEquals(old.clipId, only.clipId)
                assertEquals(old.sourceId, only.sourceId)
                assertEquals(old.sourceTimeUs, only.sourceTimeUs)
                assertEquals(1.0, only.weight, 0.0)
            }
        }
        assertEquals(5, (15..20).count { mapping.frame(it).inputs.all { input -> input.weight > 0 } })
        assertEquals(600_000L, mapping.frame(15).inputs[0].sourceTimeUs)
        assertEquals(100_000L, mapping.frame(15).inputs[1].sourceTimeUs)
        assertEquals(766_667L, mapping.frame(20).inputs[0].sourceTimeUs)
        assertEquals(266_667L, mapping.frame(20).inputs[1].sourceTimeUs)
        assertEquals(700_000L, sources[0].videoPresentationTimesUs[mapping.outgoingEndIndex])
        assertEquals(800_000L, sources[0].videoPresentationTimesUs[mapping.outgoingEndIndex + 3])
        assertEquals(100_000L, sources[1].videoPresentationTimesUs[mapping.incomingStartIndex - 3])
        assertEquals(originalClips, project.sequence.clips)
    }

    @Test fun sourcePtsAreSelectedByProofIndexNotRoundedProjectOffsets() {
        val (project, sources) = fixture()
        val perturbed = sources[0].videoPresentationTimesUs.toMutableList().apply { this[22] = 733_332 }
        val proofs = listOf(proof(project.videoSources[0], perturbed), sources[1])
        val mapping = mapping(project, proofs)
        assertEquals(633_333L, mapping.frame(19).projectTimeUs)
        assertEquals(733_332L, mapping.frame(19).inputs.first().sourceTimeUs)
        assertEquals(22, mapping.frame(19).inputs.first().sourceFrameIndex)
        assertEquals(project.sequence.clips[0].sourceEndUs, 700_000L)
    }

    @Test fun exactlyThreeOwnFramesAndThreeExtraHandlesAreSufficient() {
        val a = source("a", 200_000)
        val b = source("b", 200_000)
        val project = project(listOf(a, b), listOf(
            SequenceClip(id(), a.id, 0, 100_000, 0),
            SequenceClip(id(), b.id, 100_000, 200_000, 100_000),
        ))
        val mapping = mapping(project, listOf(proof(a), proof(b)))
        assertEquals(6, mapping.frameCount)
        assertEquals(0, mapping.windowStartFrame)
        assertEquals(6, mapping.windowEndFrameExclusive)
        assertEquals(166_667L, mapping.frame(5).inputs.first().sourceTimeUs)
    }

    @Test fun insufficientTailReportsExactMaximumWithoutChangingTrims() {
        val a = source("a", 800_000)
        val b = source("b", 1_000_000)
        val project = project(listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 733_333, 0),
            SequenceClip(id(), b.id, 200_000, 700_000, 633_333),
        ))
        val error = assertThrows(CrossDissolveHandleException::class.java) {
            mapping(project, listOf(proof(a), proof(b)))
        }
        assertEquals(2, error.outgoingTailFrames)
        assertEquals(6, error.incomingHeadFrames)
        assertEquals(4, error.maximumCenteredFrames)
        assertTrue(error.message!!.contains("maximumCenteredFrames=4"))
        assertEquals(733_333L, project.sequence.clips[0].sourceEndUs)
        assertEquals(1_133_333L, project.outputDurationUs)
    }

    @Test fun insufficientHeadAndTooShortOwnRangeReportExactMaxima() {
        val a = source("a", 1_000_000)
        val b = source("b", 1_000_000)
        for ((start, end, expectedHead, expectedOwn) in listOf(
            listOf(33_333L, 433_333L, 1L, 12L),
            listOf(100_000L, 166_667L, 3L, 2L),
        )) {
            val project = project(listOf(a, b), listOf(
                SequenceClip(id(), a.id, 100_000, 700_000, 0),
                SequenceClip(id(), b.id, start, end, 600_000),
            ))
            val error = assertThrows(CrossDissolveHandleException::class.java) {
                mapping(project, listOf(proof(a), proof(b)))
            }
            assertEquals(expectedHead.toInt(), error.incomingHeadFrames)
            assertEquals(expectedOwn.toInt(), error.incomingOwnFrames)
            assertEquals(2 * minOf(expectedHead, expectedOwn).toInt(), error.maximumCenteredFrames)
        }
        val project = project(listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 166_667, 0),
            SequenceClip(id(), b.id, 100_000, 700_000, 66_667),
        ))
        val error = assertThrows(CrossDissolveHandleException::class.java) {
            mapping(project, listOf(proof(a), proof(b)))
        }
        assertEquals(2, error.outgoingOwnFrames)
        assertEquals(4, error.maximumCenteredFrames)
    }

    @Test fun zeroExtraHandleHasZeroMaximumAndNeverBecomesAHardCutSuccess() {
        val a = source("a", 1_000_000)
        val b = source("b", 1_000_000)
        val project = project(listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 0, 600_000, 600_000),
        ))
        val error = assertThrows(CrossDissolveHandleException::class.java) {
            mapping(project, listOf(proof(a), proof(b)))
        }
        assertEquals(0, error.maximumCenteredFrames)
        assertEquals(0L, project.sequence.clips[1].sourceStartUs)
    }

    @Test fun rejectsWrongIdentityOrderBoundsGridGeometryAndRetimeWithoutQuantizing() {
        val (project, sources) = fixture()
        val clips = project.sequence.clips
        for ((outgoing, incoming) in listOf(
            clips[1].id to clips[0].id,
            clips[0].id to clips[2].id,
            clips[0].id to clips[0].id,
            id() to clips[1].id,
            clips[0].id to id(),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                CrossDissolveMapping(project, sources, outgoing, incoming)
            }
        }
        val mapping = mapping(project, sources)
        for (index in listOf(-1, 51, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { mapping.frame(index) }
        }
        val offGrid = project(listOf(project.sources[0], project.sources[1]), listOf(
            clips[0].copy(sourceStartUs = 100_001),
            clips[1].copy(projectStartUs = 599_999),
            clips[2].copy(projectStartUs = 1_299_999),
        ))
        assertThrows(IllegalArgumentException::class.java) { mapping(offGrid, sources) }
        assertEquals(100_001L, offGrid.sequence.clips[0].sourceStartUs)
        val fast = project(project.sources, listOf(
            clips[0].copy(speed = ClipSpeed.DOUBLE),
            clips[1].copy(projectStartUs = 300_000),
            clips[2].copy(projectStartUs = 1_000_000),
        ))
        val error = assertThrows(IllegalArgumentException::class.java) { mapping(fast, sources) }
        assertTrue(error.message!!.contains("DISSOLVE_RETIME_UNSUPPORTED"))
        assertThrows(IllegalArgumentException::class.java) {
            mapping(project, listOf(sources[0], proof(project.sources[1], width = 640, height = 360)))
        }
        assertThrows(IllegalArgumentException::class.java) { mapping(project, sources.reversed()) }
        val square = project.copy(sequence = EditSequence(project.sequence.id, project.sources, clips,
            CanvasVisual(CanvasAspect.SQUARE)))
        assertThrows(IllegalArgumentException::class.java) { mapping(square, sources) }
    }

    @Test fun fingerprintsBindSourcesFramesSeamAndGraphButInputsCannotAliasCollections() {
        val (project, proofs) = fixture()
        val aliased = proofs.toMutableList()
        val mapping = mapping(project, aliased)
        val fingerprint = mapping.fingerprint
        aliased.clear()
        assertEquals(2, mapping.sources.size)
        assertEquals(fingerprint, mapping.fingerprint)
        assertEquals(fingerprint, mapping(project.copy(), proofs.toList()).fingerprint)
        assertThrows(UnsupportedOperationException::class.java) { (mapping.sources as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (mapping.frame(18).inputs as MutableList).clear() }
        val changedHash = listOf(proof(project.sources[0], hash = "c".repeat(64)), proofs[1])
        assertNotEquals(fingerprint, mapping(project, changedHash).fingerprint)
        val pts = proofs[0].videoPresentationTimesUs.toMutableList().apply { this[22] = 733_332 }
        val changedPts = listOf(proof(project.sources[0], pts), proofs[1])
        val owned = mapping(project, changedPts)
        pts[22] = 733_333
        assertEquals(733_332L, owned.frame(19).inputs[0].sourceTimeUs)
        assertNotEquals(fingerprint, owned.fingerprint)
        val otherSeam = CrossDissolveMapping(project, proofs, project.sequence.clips[1].id, project.sequence.clips[2].id)
        assertNotEquals(fingerprint, otherSeam.fingerprint)
        val trimmed = project(project.sources, listOf(
            project.sequence.clips[0].copy(sourceStartUs = 200_000),
            project.sequence.clips[1].copy(projectStartUs = 500_000),
            project.sequence.clips[2].copy(projectStartUs = 1_200_000),
        ))
        assertNotEquals(fingerprint, mapping(trimmed, proofs).fingerprint)
        assertEquals(100_000L, project.sequence.clips[0].sourceStartUs)
        assertEquals(1_700_000L, mapping.durationUs)
    }

    private fun fixture(): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val a = source("a", 4_000_000)
        val b = source("b", 4_000_000)
        val project = project(listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000),
        ))
        return project to listOf(proof(a), proof(b))
    }

    private fun mapping(project: EditProject, sources: List<SequenceSourceSnapshot>) =
        CrossDissolveMapping(project, sources, project.sequence.clips[0].id, project.sequence.clips[1].id)

    private fun project(sources: List<ProjectSource>, clips: List<SequenceClip>) =
        EditProject(id(), "Fixed centered dissolve", EditSequence(id(), sources, clips), 1, 1)

    private fun source(name: String, duration: Long) =
        ProjectSource(id(), "content://fixture/$name", "$name.mp4", duration)

    private fun proof(
        source: ProjectSource,
        pts: List<Long> = (0 until (source.durationUs * 30 / 1_000_000).toInt()).map(::renderFrameTimeUs),
        hash: String = "a".repeat(64),
        width: Int = 1280,
        height: Int = 720,
    ) = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, hash, "b".repeat(64),
        width, height, 0, pts, 0, 0)

    private fun id(): String = UUID.randomUUID().toString()
}
