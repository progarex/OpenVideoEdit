package org.libreframe.app

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VideoOverlayRenderPlanTest {
    @Test fun exactIndependentClocksKeepTheFull51FrameProjectAndEndExclusiveInterval() {
        val (project, sources) = fixture()
        val mapping = VideoOverlayMapping(project, sources)
        validatePlatformVideoOverlayProfile(project, sources)
        assertEquals(51, mapping.frameCount)
        assertEquals(1_700_000L, mapping.durationUs)
        assertEquals(9, mapping.startFrame)
        assertEquals(45, mapping.endFrameExclusive)
        assertNull(mapping.frame(8).overlay)
        assertEquals(200_000L, mapping.frame(9).overlay!!.sourceTimeUs)
        assertEquals(1_000_000L, mapping.frame(27).base.sourceTimeUs)
        assertEquals(800_000L, mapping.frame(27).overlay!!.sourceTimeUs)
        assertEquals(1_366_667L, mapping.frame(44).overlay!!.sourceTimeUs)
        assertNull(mapping.frame(45).overlay)
        assertEquals(1_766_667L, mapping.frame(50).base.sourceTimeUs)
        assertEquals(listOf(VideoOverlayRole.BASE, VideoOverlayRole.OVERLAY), mapping.frame(27).inputs.map { it.role })
        assertEquals(project, mapping.project)
    }

    @Test fun sameOriginalUsesTwoRealRolesAndDoesNotInventAnotherSourceIdentity() {
        val (project, sources) = fixture(sharedOriginal = true)
        val mapping = VideoOverlayMapping(project, sources)
        validatePlatformVideoOverlayProfile(project, sources)
        assertEquals(1, project.videoSources.size)
        assertEquals(mapping.frame(27).base.sourceId, mapping.frame(27).overlay!!.sourceId)
        assertNotEquals(mapping.frame(27).base.sourceTimeUs, mapping.frame(27).overlay!!.sourceTimeUs)
        assertEquals(project.sources, mapping.baselineProject.sources)
        assertEquals(2, mapping.frame(27).inputs.map { it.role }.distinct().size)
    }

    @Test fun floorQuantizedOriginalPtsUseIndependentFrameIndicesAndCanonicalOutputClock() {
        val (project, sources) = fixture(floorPts = true)
        val mapping = VideoOverlayMapping(project, sources)
        validatePlatformVideoOverlayProfile(project, sources)
        val frames = (0 until mapping.frameCount).map(mapping::frame)
        assertEquals(51, frames.size)
        assertEquals((0 until 51).map(::renderFrameTimeUs), frames.map { it.projectTimeUs })
        assertEquals((3 until 54).toList(), frames.map { it.base.sourceFrameIndex })
        assertEquals((3 until 54).map { sources[0].videoPresentationTimesUs[it] }, frames.map { it.base.sourceTimeUs })
        val overlays = frames.mapNotNull { it.overlay }
        assertEquals((6 until 42).toList(), overlays.map { it.sourceFrameIndex })
        assertEquals((6 until 42).map { sources[1].videoPresentationTimesUs[it] }, overlays.map { it.sourceTimeUs })
        assertEquals(66_667L, mapping.frame(2).projectTimeUs)
        assertEquals(166_666L, mapping.frame(2).base.sourceTimeUs)
        assertEquals(266_666L, mapping.frame(11).overlay!!.sourceTimeUs)
        assertEquals(1_000_000L, mapping.frame(27).base.sourceTimeUs)
        assertEquals(800_000L, mapping.frame(27).overlay!!.sourceTimeUs)
        assertEquals(1_366_666L, mapping.frame(44).overlay!!.sourceTimeUs)
        assertNull(mapping.frame(8).overlay)
        assertNull(mapping.frame(45).overlay)
        val node = project.sequence.videoOverlay!!
        for (bad in listOf(node.copy(projectStartUs = 300_001), node.copy(sourceStartUs = 200_001),
            node.copy(sourceEndUs = 1_399_999))) {
            assertThrows(IllegalArgumentException::class.java) {
                VideoOverlayMapping(videoOverlayProject(project, VideoOverlayChange(bad)), sources)
            }
        }
    }

    @Test fun hiddenAndZeroAlphaStillMapAndOwnTheExactOriginal() {
        val (project, sources) = fixture()
        for (node in listOf(project.sequence.videoOverlay!!.copy(visible = false),
            project.sequence.videoOverlay!!.copy(opacity = 0.0))) {
            val full = videoOverlayProject(project, VideoOverlayChange(node))
            val mapping = VideoOverlayMapping(full, sources)
            assertNotNull(mapping.frame(27).overlay)
            assertEquals(sources, mapping.sources)
            assertNotEquals(VideoOverlayMapping(project, sources).fingerprint, mapping.fingerprint)
        }
    }

    @Test fun baselineRemovesOnlyOverlayAndItsNowUnreferencedCatalogEntry() {
        val (project, _) = fixture()
        val baseline = videoOverlayBaselineProject(project)
        assertNull(baseline.sequence.videoOverlay)
        assertEquals(listOf(project.sources.first()), baseline.sources)
        assertEquals(project.sequence.clips, baseline.sequence.clips)
        assertEquals(project.sequence.canvas, baseline.sequence.canvas)
        assertEquals(project.sequence.staticTitle, baseline.sequence.staticTitle)
        assertEquals(project.sequence.musicTrack, baseline.sequence.musicTrack)
        assertEquals(project.sequence.graphicAssets, baseline.sequence.graphicAssets)
        assertEquals(project.sequence.graphicOverlays, baseline.sequence.graphicOverlays)
        assertEquals(project.sequence.captionTrack, baseline.sequence.captionTrack)
        assertEquals(project.createdAtEpochMillis, baseline.createdAtEpochMillis)
        assertEquals(project.updatedAtEpochMillis, baseline.updatedAtEpochMillis)
        assertNotNull(project.sequence.videoOverlay)
        assertEquals(2, project.sources.size)
    }

    @Test fun sourcePtsPlacementAndOneFrameRangesAreNotRounded() {
        val (project, sources) = fixture()
        val node = project.sequence.videoOverlay!!
        val single = videoOverlayProject(project, VideoOverlayChange(node.copy(sourceStartUs = 0,
            sourceEndUs = 33_333, projectStartUs = 0)))
        assertEquals(1, VideoOverlayMapping(single, sources).endFrameExclusive)
        for (bad in listOf(node.copy(projectStartUs = 300_001), node.copy(sourceStartUs = 200_001),
            node.copy(sourceEndUs = 1_399_999))) {
            assertThrows(IllegalArgumentException::class.java) {
                VideoOverlayMapping(videoOverlayProject(project, VideoOverlayChange(bad)), sources)
            }
        }
    }

    @Test fun overlayAacCannotChangeBaseAudioLayoutAndMissingNativeProofFailsClosed() {
        val (project, sources) = fixture(overlayChannels = 2)
        validatePlatformVideoOverlayProfile(project, sources)
        val schedule = SequenceFrameSchedule(project, sources)
        assertEquals(51, schedule.frameCount)
        val error = assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, 7, SequenceRenderProfile.P720P30_V1, sources)
        }
        assertTrue(error.message.orEmpty().contains("VIDEO_OVERLAY_PROOF_REQUIRED"))
        assertEquals(9, renderApprovalVersion(project))
        assertEquals(1, renderApprovalVersion(videoOverlayBaselineProject(project)))
        assertThrows(IllegalArgumentException::class.java) { sequenceVideoSpans(project) }
    }

    @Test fun boxUsesEqualNormalizedFractionsAndZeroAlphaOutsideItsExclusiveBoundary() {
        val node = fixture().first.sequence.videoOverlay!!
        val geometry = VideoOverlayGeometry(node)
        assertEquals(.575, geometry.left, 1e-12)
        assertEquals(.075, geometry.top, 1e-12)
        assertEquals(.925, geometry.right, 1e-12)
        assertEquals(.425, geometry.bottom, 1e-12)
        assertEquals(.5, geometry.alphaAt(900_000, .75, .25), 0.0)
        assertEquals(0.0, geometry.alphaAt(299_999, .75, .25), 0.0)
        assertEquals(0.0, geometry.alphaAt(1_500_000, .75, .25), 0.0)
        assertEquals(0.0, geometry.alphaAt(900_000, geometry.right, .25), 0.0)
        assertEquals(0.0, geometry.alphaAt(900_000, .75, geometry.bottom), 0.0)
        val inverse = geometry.inverseMatrix()
        assertEquals(640.0, inverse[0] * (.75 * 1280) + inverse[6], 1e-3)
        assertEquals(360.0, inverse[4] * (.25 * 720) + inverse[7], 1e-3)
    }

    @Test fun fingerprintBindsCompleteContentBaselineSourceMappingNativeProfileAndPcm() {
        val values = listOf("a", "b", "c", "d", "e").map { it.repeat(64) }
        fun fingerprint(v: List<String>) = videoOverlayRenderProofFingerprint(v[0], v[1], v[2], v[3], v[4])
        val expected = fingerprint(values)
        values.indices.forEach { index ->
            assertNotEquals(expected, fingerprint(values.mapIndexed { i, value -> if (i == index) "f".repeat(64) else value }))
        }
        assertNotEquals(expected, videoOverlayRenderProofFingerprint(values[0], values[1], values[2], values[3], null))
    }

    @Test fun wrongOverlayGeometryOrOrientationIsRejectedWithoutAProfileFallback() {
        val (project, sources) = fixture()
        val original = sources.last()
        for ((width, height, rotation) in listOf(Triple(720, 1280, 0), Triple(1280, 720, 90), Triple(640, 360, 0))) {
            val unsupported = SequenceSourceSnapshot(original.sourceId, original.uri, original.durationUs,
                original.byteCount, original.sha256, original.formatFingerprint, width, height, rotation,
                original.videoPresentationTimesUs, original.audioChannels, original.audioSampleRate)
            assertThrows(IllegalArgumentException::class.java) {
                validatePlatformVideoOverlayProfile(project, listOf(sources.first(), unsupported))
            }
        }
    }

    private fun fixture(
        sharedOriginal: Boolean = false, overlayChannels: Int = 0, floorPts: Boolean = false,
    ): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val a = ProjectSource(id(), "content://offline/a", "a.mp4", 4_000_000)
        val b = if (sharedOriginal) a else ProjectSource(id(), "content://offline/b", "b.mp4", 4_000_000)
        val project = EditProject(id(), "Independent PiP clocks", EditSequence(id(), listOf(a, b).distinct(),
            listOf(SequenceClip(id(), a.id, 100_000, 1_800_000, 0)),
            videoOverlay = VideoOverlay(id(), b.id, 200_000, 1_400_000, 300_000, opacity = .5)), 1, 1)
        return project to project.videoSources.map { source ->
            val channels = if (source.id == b.id && !sharedOriginal) overlayChannels else 0
            SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 128, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 120).map { if (floorPts) it * 1_000_000L / 30 else renderFrameTimeUs(it) },
                channels, if (channels == 0) 0 else 48_000)
        }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
