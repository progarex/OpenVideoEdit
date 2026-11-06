package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GraphicRenderPlanTest {
    @Test fun nativeSnapshotHashBindsEncodedDecodedColorGeometryAndDeviceFields() {
        val (project, _) = fixture()
        val asset = project.sequence.graphicAssets.single()
        val proof = graphicProof(asset)
        val hash = titleFieldHash(proof.fields())
        assertEquals(hash, titleFieldHash(proof.copy().fields()))
        listOf(
            proof.copy(assetId = id()),
            proof.copy(encodedSha256 = "e".repeat(64)),
            proof.copy(decodedPixelSha256 = "e".repeat(64)),
            proof.copy(width = 15),
            proof.copy(height = 15),
            proof.copy(rowBytes = 68),
            proof.copy(colorProfile = "sRGB-explicit-8-v1"),
            proof.copy(sdkInt = 35),
            proof.copy(buildFingerprint = "different-native-decoder-build"),
        ).forEach { changed ->
            assertNotEquals("Every native proof field must participate in its snapshot hash.",
                hash, titleFieldHash(changed.fields()))
        }
        assertThrows(IllegalArgumentException::class.java) { proof.copy(profile = "unknown-image-profile") }
        assertThrows(IllegalArgumentException::class.java) { proof.copy(decodedPixelSha256 = "not-a-hash") }
    }

    @Test fun hiddenAndZeroAlphaOriginalsStayInAllPinsWorkspaceAndProofSets() {
        val (project, source) = fixture()
        val asset = project.sequence.graphicAssets.single()
        assertEquals(listOf(source.sourceId, asset.id), project.referencedMedia.map { it.id })
        assertEquals(project.renderSourceIds.toList(), renderWorkspace(id(), project).sourceIds)
        assertEquals(3, renderWorkspace(id(), project).version)
        assertEquals(1, project.videoSources.size)
        val layer = project.sequence.graphicOverlays.single()
        val hidden = project.withGraphics(GraphicChange(listOf(asset), listOf(layer.copy(visible = false, opacity = 0.0))))
        assertNotEquals(project, hidden)
        assertTrue(hidden.hasGraphics)
        assertEquals(project.renderSourceUris, hidden.renderSourceUris)
        assertEquals(project.referencedMedia, hidden.referencedMedia)
        assertEquals(project.renderSourceIds.toList(), renderWorkspace(id(), hidden).sourceIds)
        assertEquals(listOf(asset), hidden.sequence.graphicAssets)
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(hidden, 0, 100_000, "copy", true) }
    }

    @Test fun noGraphicsKeepsPureLegacySnapshotsAndRejectsInjectedNativeProofs() {
        val (graphics, source) = fixture()
        val plain = graphicAvProject(graphics)
        val plan = SequenceRenderPlan(plain, 0, visualRenderProfile(plain), listOf(source))
        val same = SequenceRenderPlan(plain.copy(), 0, plan.profile, listOf(source))
        assertEquals(plan, same)
        assertEquals(plan.fingerprint, same.fingerprint)
        assertTrue(plan.graphicProofs.isEmpty())
        assertEquals(listOf(source.sourceId), plan.allRenderSources.map { it.sourceId })
        assertFalse(plan.requiresVisualPipeline)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(plain, 0, plan.profile, listOf(source),
                graphicProofs = listOf(graphicProof(graphics.sequence.graphicAssets.single())))
        }
        val visual = plain.copy(sequence = EditSequence(plain.sequence.id, plain.sources, plain.sequence.clips, CanvasVisual()))
        val visualPlan = SequenceRenderPlan(visual, 0, visualRenderProfile(visual), listOf(source))
        assertNotEquals(plan.fingerprint, visualPlan.fingerprint)
        assertTrue(visualPlan.requiresVisualPipeline)
        assertTrue(visualPlan.graphicProofs.isEmpty())
    }

    private fun fixture(): Pair<EditProject, SequenceSourceSnapshot> {
        val source = ProjectSource(id(), "content://fixture/a", "a.mp4", 1_000_000)
        val asset = GraphicAsset(id(), "content://fixture/graphic.png", "graphic.png", 16, 16, 1024, "c".repeat(64))
        val project = EditProject(id(), "Graphic proof", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 0, 100_000, 0)),
            graphicAssets = listOf(asset), graphicOverlays = listOf(GraphicOverlay(id(), asset.id, 0, 100_000))))
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        return project to proof
    }
    private fun graphicProof(asset: GraphicAsset) = GraphicRenderProof(asset.id, asset.sha256, "d".repeat(64), 16, 16,
        "sRGB-untagged-8-v1", 36, "owned-fixture-build", 64)
    private fun id() = UUID.randomUUID().toString()
}
