package org.libreframe.app

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class LayeredVideoRenderPlanTest {
    @Test fun genuineDissolveAndSameOriginalPipKeepThreeDistinctRoleClocksOnAll51Frames() {
        val (project, sources) = fixture()
        val mapping = LayeredVideoMapping(project, sources)
        assertEquals(51, mapping.frameCount)
        assertEquals(1_700_000L, mapping.durationUs)
        assertEquals(18, mapping.transitionMapping!!.seamFrame)
        assertEquals(15, mapping.transitionMapping.windowStartFrame)
        assertEquals(21, mapping.transitionMapping.windowEndFrameExclusive)
        val review = mapping.frame(18)
        assertEquals(listOf(700_000L, 200_000L, 500_000L), review.inputs.map { it.sourceTimeUs })
        assertEquals(listOf(layeredBaseRole(sources[0].sourceId), layeredBaseRole(sources[1].sourceId),
            layeredOverlayRole(project.sequence.videoOverlay!!)), review.inputs.map { it.roleId })
        assertEquals(review.inputs[1].sourceId, review.inputs[2].sourceId)
        assertEquals(listOf(.5, .5), review.base.inputs.map { it.weight })
        for (index in 0 until 51) {
            val frame = mapping.frame(index)
            assertEquals(renderFrameTimeUs(index), frame.projectTimeUs)
            assertEquals(if (index in 15..20) 2 else 1, frame.base.inputs.size)
            assertEquals(index in 9..44, frame.overlay != null)
            assertEquals(1.0, frame.base.inputs.sumOf { it.weight }, 1e-12)
            frame.inputs.forEach { input ->
                assertEquals(sources.single { it.sourceId == input.sourceId }.videoPresentationTimesUs[input.sourceFrameIndex],
                    input.sourceTimeUs)
            }
        }
        assertEquals(3, mapping.decoderRoles.size)
        assertEquals(2, mapping.decoderRoles.map { it.source.sourceId }.distinct().size)
    }

    @Test fun originalFloorPtsAreIndexedWhileOutputUsesCanonicalOneMicrosecondQuantization() {
        val (project, sources) = fixture(floorPts = true)
        val mapping = LayeredVideoMapping(project, sources)
        assertEquals(66_667L, mapping.frame(2).projectTimeUs)
        assertEquals(166_666L, mapping.frame(2).base.inputs.single().sourceTimeUs)
        assertEquals(266_666L, mapping.frame(11).overlay!!.sourceTimeUs)
        assertEquals(666_666L, mapping.frame(17).base.inputs[0].sourceTimeUs)
        val last = mutableMapOf<String, Long>()
        repeat(mapping.frameCount) { index ->
            mapping.frame(index).inputs.forEach { input ->
                assertTrue(input.sourceTimeUs >= (last[input.roleId] ?: -1L))
                last[input.roleId] = input.sourceTimeUs
            }
        }
    }

    @Test fun removingDissolveKeepsTheWholeMulticlipPipGraphAndIndependentDecoderRoles() {
        val (project, sources) = fixture()
        val unchanged = transitionProject(project, TransitionChange(null))
        assertTrue(unchanged.requiresLayeredVideoRender)
        assertEquals(project.sequence.videoOverlay, unchanged.sequence.videoOverlay)
        val mapping = LayeredVideoMapping(unchanged, sources)
        assertNull(mapping.transitionMapping)
        assertEquals(3, mapping.decoderRoles.size)
        assertTrue((0 until mapping.frameCount).all { mapping.frame(it).base.inputs.size == 1 })
        assertEquals(listOf(200_000L, 500_000L), mapping.frame(18).inputs.map { it.sourceTimeUs })
        assertEquals(project.outputDurationUs, mapping.durationUs)
    }

    @Test fun independentThirdOriginalStillUsesOnlyTwoBaseRolesAndOnePipRole() {
        val (project, sources) = fixture(thirdOriginal = true)
        val mapping = LayeredVideoMapping(project, sources)
        assertEquals(3, project.videoSources.size)
        assertEquals(3, mapping.decoderRoles.size)
        assertEquals(3, mapping.frame(18).inputs.map { it.sourceId }.distinct().size)
        assertEquals(51, SequenceFrameSchedule(project, sources).frameCount)
        assertEquals(11, renderApprovalVersion(project))
    }

    @Test fun hiddenAndZeroAlphaPipRetainTheirRoleSourceAndClockProof() {
        val (project, sources) = fixture()
        val mapping = LayeredVideoMapping(project, sources)
        val original = project.sequence.videoOverlay!!
        for (node in listOf(original.copy(visible = false), original.copy(opacity = 0.0))) {
            val changed = videoOverlayProject(project, VideoOverlayChange(node))
            val hidden = LayeredVideoMapping(changed, sources)
            assertEquals(mapping.decoderRoles, hidden.decoderRoles)
            assertEquals(mapping.frame(18).inputs, hidden.frame(18).inputs)
            assertNotEquals(mapping.fingerprint, hidden.fingerprint)
        }
    }

    @Test fun offGridSourcePlacementAndUnsupportedSourceFormatNeverSynthesizePts() {
        val (project, sources) = fixture()
        val original = project.sequence.videoOverlay!!
        for (node in listOf(original.copy(projectStartUs = 300_001),
            original.copy(sourceStartUs = 200_001), original.copy(sourceEndUs = 1_399_999))) {
            assertThrows(IllegalArgumentException::class.java) {
                LayeredVideoMapping(videoOverlayProject(project, VideoOverlayChange(node)), sources)
            }
        }
        val source = sources[1]
        val rotated = SequenceSourceSnapshot(source.sourceId, source.uri, source.durationUs, source.byteCount,
            source.sha256, source.formatFingerprint, 720, 1280, 90, source.videoPresentationTimesUs, 0, 0)
        assertThrows(IllegalArgumentException::class.java) { LayeredVideoMapping(project, listOf(sources[0], rotated)) }
    }

    @Test fun threeVideoDecodersAreProfileLocalEachInitializedOnceWithSerialAudioAndOneEncoder() {
        val resources = PlatformDissolveResources(layeredVideo = true)
        resources.audioDecoderCreated("original-B")
        assertThrows(IllegalStateException::class.java) { resources.decoderCreated("BASE:A") }
        resources.audioDecoderReleased()
        for (role in listOf("BASE:A", "BASE:B", "OVERLAY:pip/B")) resources.decoderCreated(role)
        resources.encoderCreated()
        assertThrows(IllegalStateException::class.java) { resources.decoderCreated("fourth") }
        assertThrows(IllegalStateException::class.java) { resources.audioDecoderCreated("music0") }
        assertThrows(IllegalStateException::class.java) { resources.audioEncoderCreated() }
        repeat(3) { resources.decoderReleased() }
        resources.encoderReleased()
        assertThrows(IllegalStateException::class.java) { resources.decoderCreated("BASE:B") }
        resources.audioEncoderCreated()
        resources.audioEncoderReleased()
        resources.finish()
        val snapshot = resources.snapshot()
        assertEquals(3, snapshot.peakTotalDecoders)
        assertEquals(1, snapshot.peakTotalEncoders)
        assertTrue(snapshot.allResourcesReleased)
        assertTrue(snapshot.decoderInitializations.values.all { it == 1 })
    }

    @Test fun oldProfilesStillRejectAThirdVideoDecoderAndLayeredGraphCannotOmitItsProof() {
        val resources = PlatformDissolveResources()
        resources.decoderCreated("A"); resources.decoderCreated("B")
        assertThrows(IllegalStateException::class.java) { resources.decoderCreated("C") }
        repeat(2) { resources.decoderReleased() }
        resources.finish()
        val (project, sources) = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, sources)
        }
        assertEquals(11, renderApprovalVersion(project))
        assertEquals(SEQUENCE_FOUR_LANE_PCM_PROFILE, sequencePcmProfile(project))
        assertTrue(project.requiresPcmPreparation)
    }

    private fun fixture(floorPts: Boolean = false, thirdOriginal: Boolean = false): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val catalog = (0 until (if (thirdOriginal) 3 else 2)).map {
            ProjectSource(id(), "content://offline-layered/$it", "$it.mp4", 2_000_000)
        }
        val clips = listOf(SequenceClip(id(), catalog[0].id, 100_000, 700_000, 0),
            SequenceClip(id(), catalog[1].id, 200_000, 900_000, 600_000),
            SequenceClip(id(), catalog[0].id, 1_100_000, 1_500_000, 1_300_000))
        val project = EditProject(id(), "Three role mapping", EditSequence(id(), catalog, clips,
            crossDissolve = CrossDissolveTransition(id(), clips[0].id, clips[1].id),
            videoOverlay = VideoOverlay(id(), catalog.last().id, 200_000, 1_400_000, 300_000, opacity = .5)), 1, 1)
        val sources = catalog.map {
            SequenceSourceSnapshot(it.id, it.uri, it.durationUs, 128, "a".repeat(64), "b".repeat(64), 1280, 720, 0,
                (0 until 60).map { index -> if (floorPts) index * 1_000_000L / 30 else renderFrameTimeUs(index) }, 0, 0)
        }
        return project to sources
    }
    private fun id(): String = UUID.randomUUID().toString()
}
