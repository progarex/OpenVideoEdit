package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TransitionRenderPlanTest {
    @Test fun approvalEightIsReservedForTheCompleteTransitionGraph() {
        val (base, _) = fixture()
        val node = CrossDissolveTransition(id(), base.sequence.clips[0].id, base.sequence.clips[1].id)
        val transitioned = transitionProject(base, TransitionChange(node))
        assertEquals(1, renderApprovalVersion(base))
        assertEquals(8, renderApprovalVersion(transitioned))
        assertEquals(9, RenderApprovalJson.VERSION)
        assertEquals(1, renderApprovalVersion(transitionProject(transitioned, TransitionChange(null))))
        assertEquals(base, transitionProject(transitioned, TransitionChange(null)))
    }

    @Test fun missingNativeProofFailsBeforeAnyJsonOrAndroidRuntimeAccess() {
        val (base, sources) = fixture()
        val project = transitionProject(base, TransitionChange(
            CrossDissolveTransition(id(), base.sequence.clips[0].id, base.sequence.clips[1].id)))
        val error = assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, sources)
        }
        assertTrue(error.message.orEmpty().contains("TRANSITION_PROOF_REQUIRED"))
        assertEquals(51, SequenceFrameSchedule(project, sources).frameCount)
        assertEquals(1_700_000L, project.outputDurationUs)
    }

    @Test fun proofHashBindsNodeFullContentNativeMappingAndPcmWithoutNativeIo() {
        val node = CrossDissolveTransition(id(), id(), id())
        val content = "a".repeat(64)
        val baseline = "b".repeat(64)
        val mapping = "c".repeat(64)
        val native = "d".repeat(64)
        val pcm = "e".repeat(64)
        val fingerprint = transitionRenderProofFingerprint(content, baseline, mapping, native, node, pcm)
        assertEquals(fingerprint, transitionRenderProofFingerprint(content, baseline, mapping, native, node, pcm))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint("f".repeat(64), baseline, mapping, native, node, pcm))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint(content, "f".repeat(64), mapping, native, node, pcm))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint(content, baseline, "f".repeat(64), native, node, pcm))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint(content, baseline, mapping, "f".repeat(64), node, pcm))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint(content, baseline, mapping, native, node, null))
        assertNotEquals(fingerprint, transitionRenderProofFingerprint(content, baseline, mapping, native,
            node.copy(id = id()), pcm))
        assertThrows(IllegalArgumentException::class.java) {
            transitionRenderProofFingerprint("not-a-hash", baseline, mapping, native, node, pcm)
        }
    }

    @Test fun internalAvFingerprintDerivationPreservesEveryAvFieldAndNeverMutatesSavedTransition() {
        val (base, _) = fixture()
        val node = CrossDissolveTransition(id(), base.sequence.clips[0].id, base.sequence.clips[1].id)
        val full = transitionProject(base, TransitionChange(node))
        val av = graphicAvProject(full)
        assertNull(av.sequence.crossDissolve)
        assertEquals(full.sources, av.sources)
        assertEquals(full.sequence.clips, av.sequence.clips)
        assertEquals(full.sequence.canvas, av.sequence.canvas)
        assertEquals(full.sequence.staticTitle, av.sequence.staticTitle)
        assertEquals(full.sequence.musicTrack, av.sequence.musicTrack)
        assertEquals(node, full.sequence.crossDissolve)
        assertEquals(full.createdAtEpochMillis, av.createdAtEpochMillis)
        assertEquals(full.updatedAtEpochMillis, av.updatedAtEpochMillis)
    }

    private fun fixture(): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val a = ProjectSource(id(), "content://offline/a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(), "content://offline/b", "b.mp4", 4_000_000)
        val project = EditProject(id(), "Transition approval", EditSequence(id(), listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000),
        )), 1, 1)
        return project to project.sources.map {
            SequenceSourceSnapshot(it.id, it.uri, it.durationUs, 128, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 120).map(::renderFrameTimeUs), 0, 0)
        }
    }
    private fun id(): String = UUID.randomUUID().toString()
}
