package org.libreframe.app.studio.media.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Project

class LayerPlannerTest {
    private fun plan(
        project: Project,
        purpose: RenderPurpose = RenderPurpose.EXPORT,
    ): LayerPlan = LayerPlanner.plan(project, CANVAS_720, purpose)

    @Test
    fun emptyProjectPlansNothing() {
        val plan = plan(Project(id = "p"))
        assertTrue(plan.isEmpty)
        assertTrue(plan.videoLanes.isEmpty())
        assertTrue(plan.audioLanes.isEmpty())
        assertTrue(plan.issues.isEmpty())
    }

    @Test
    fun singleMainClipIsTheBaseLaneAndKeepsItsAudio() {
        val plan = plan(projectOf(mainTrack(mediaClip("a", 0, 4 * SEC))), RenderPurpose.PREVIEW)
        assertEquals(4 * SEC, plan.durationUs)
        val lane = plan.videoLanes.single()
        assertEquals(LaneRole.BASE, lane.role)
        val item = lane.items.single() as ClipItem
        assertEquals(0L, item.startUs)
        assertEquals(4 * SEC, item.durationUs)
        assertTrue(item.keepAudio)
        assertTrue(item.keepVideo)
        assertTrue(lane.hasAudio)
        assertTrue(plan.audioLanes.isEmpty())
        assertTrue(plan.issues.isEmpty())
        assertTrue(plan.notices.isEmpty())
        assertFalse(plan.placementViaCompositor)
    }

    @Test
    fun leadingGapBecomesAGapItem() {
        val lane = plan(projectOf(mainTrack(mediaClip("a", SEC, 2 * SEC)))).videoLanes.single()
        assertEquals(2, lane.items.size)
        assertEquals(GapItem(0L, SEC), lane.items[0])
        assertEquals(SEC, lane.items[1].startUs)
        assertEquals(3 * SEC, lane.items[1].endUs)
    }

    @Test
    fun gapBetweenClipsKeepsTheTimelinePositions() {
        val lane = plan(
            projectOf(mainTrack(mediaClip("a", 0, SEC), mediaClip("b", 3 * SEC, SEC))),
        ).videoLanes.single()
        assertEquals(listOf(0L, SEC, 3 * SEC), lane.items.map { it.startUs })
        assertEquals(listOf(SEC, 2 * SEC, SEC), lane.items.map { it.durationUs })
        assertTrue(lane.items[1] is GapItem)
    }

    @Test
    fun clipsWithinTheSnapToleranceAreButtJoined() {
        val lane = plan(
            projectOf(
                mainTrack(
                    mediaClip("a", 0, 2 * SEC),
                    mediaClip("b", 2 * SEC + 500, 2 * SEC),
                    mediaClip("c", 4 * SEC - 500, SEC),
                ),
            ),
        ).videoLanes.single()
        assertEquals(3, lane.items.size)
        assertTrue(lane.items.all { it is ClipItem })
        assertEquals(listOf(0L, 2 * SEC, 4 * SEC), lane.items.map { it.startUs })
        assertEquals(5 * SEC, lane.items.last().endUs)
    }

    @Test
    fun overlappingClipIsDroppedWithAnIssue() {
        val plan = plan(projectOf(mainTrack(mediaClip("a", 0, 3 * SEC), mediaClip("b", 2 * SEC, 3 * SEC))))
        val lane = plan.videoLanes.single()
        assertEquals(listOf("a"), lane.clipItems().map { it.clip.id })
        assertEquals(3 * SEC, plan.durationUs)
        assertEquals(listOf(IssueKind.OVERLAPPING_CLIP), plan.issues.map { it.kind })
        assertEquals("b", plan.issues.single().clipId)
    }

    @Test
    fun itemDurationFollowsMedia3FlooringForConstantSpeed() {
        val clip = mediaClip("a", 0, 1_000_001L, speed = 3f)
        assertEquals(333_333L, LayerPlanner.itemDurationUs(clip))
        assertEquals(4 * SEC, LayerPlanner.itemDurationUs(mediaClip("b", 0, 2 * SEC, speed = 0.5f)))
        assertEquals(SEC, LayerPlanner.itemDurationUs(mediaClip("c", 0, SEC)))
        val plan = plan(projectOf(mainTrack(clip)))
        assertEquals(333_333L, plan.durationUs)
    }

    @Test
    fun exportKeepsEveryDrawableLaneTopFirstWithMainLastAndPadsToTheFullDuration() {
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 5 * SEC)),
                overlayTrack("o1", 1, mediaClip("a", SEC, 2 * SEC)),
                overlayTrack("o2", 2, mediaClip("b", 2 * SEC, 4 * SEC)),
            ),
        )
        assertEquals(6 * SEC, plan.durationUs)
        assertEquals(listOf("o2", "o1", Project.MAIN_TRACK_ID), plan.laneIds())
        assertEquals(listOf(LaneRole.OVERLAY, LaneRole.OVERLAY, LaneRole.BASE), plan.videoLanes.map { it.role })
        assertTrue(plan.placementViaCompositor)
        assertTrue(plan.notices.isEmpty())

        val (o2, o1, main) = plan.videoLanes
        assertEquals(listOf(GapItem(0L, 2 * SEC)), o2.items.filterIsInstance<GapItem>())
        assertEquals(listOf(GapItem(0L, SEC), GapItem(3 * SEC, 3 * SEC)), o1.items.filterIsInstance<GapItem>())
        assertEquals(GapItem(5 * SEC, SEC), main.items.last())
        for (lane in plan.videoLanes) {
            assertEquals(0L, lane.items.first().startUs)
            assertEquals(plan.durationUs, lane.items.last().endUs)
        }
    }

    @Test
    fun previewDrawsOnlyTheMainLaneAndSendsOverlayAudioToAnAudioLane() {
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 5 * SEC)),
                overlayTrack("o1", 1, mediaClip("a", 2 * SEC, 6 * SEC)),
            ),
            RenderPurpose.PREVIEW,
        )
        assertEquals(listOf(Project.MAIN_TRACK_ID), plan.laneIds())
        assertEquals(setOf(PlanNotice.OVERLAYS_EXPORT_ONLY), plan.notices)
        assertEquals(8 * SEC, plan.durationUs)
        assertEquals(GapItem(5 * SEC, 3 * SEC), plan.videoLanes.single().items.last())
        val audio = plan.audioLanes.single()
        assertEquals("o1", audio.trackId)
        val item = audio.items.filterIsInstance<ClipItem>().single()
        assertFalse(item.keepVideo)
        assertTrue(item.keepAudio)
        assertEquals(2 * SEC, item.startUs)
        assertFalse(plan.placementViaCompositor)
    }

    @Test
    fun previewFallsBackToTheLowestOverlayWhenTheMainTrackHasNoPicture() {
        val plan = plan(
            projectOf(
                mainTrack(),
                overlayTrack("o1", 1, mediaClip("a", SEC, 2 * SEC)),
                overlayTrack("o2", 2, mediaClip("b", 0, 3 * SEC)),
            ),
            RenderPurpose.PREVIEW,
        )
        assertEquals(listOf("o1"), plan.laneIds())
        assertEquals(LaneRole.BASE, plan.videoLanes.single().role)
        assertEquals(listOf("o2"), plan.audioLanes.map { it.trackId })
        assertTrue(PlanNotice.OVERLAYS_EXPORT_ONLY in plan.notices)
        assertEquals(3 * SEC, plan.durationUs)
    }

    @Test
    fun hiddenTrackIsNotDrawnButStillContributesAudio() {
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 2 * SEC)),
                overlayTrack("o1", 1, mediaClip("a", 0, 2 * SEC), hidden = true),
            ),
        )
        assertEquals(listOf(Project.MAIN_TRACK_ID), plan.laneIds())
        assertEquals(listOf("o1"), plan.audioLanes.map { it.trackId })
        assertFalse((plan.audioLanes.single().items.single() as ClipItem).keepVideo)
        assertTrue(plan.notices.isEmpty())
    }

    @Test
    fun hiddenMainTrackLeavesABlackBaseLaneAndItsAudio() {
        val plan = plan(projectOf(mainTrack(mediaClip("m", 0, 2 * SEC), hidden = true)))
        val lane = plan.videoLanes.single()
        assertEquals(listOf(GapItem(0L, 2 * SEC)), lane.items)
        assertEquals(LaneRole.BASE, lane.role)
        assertEquals(listOf(Project.MAIN_TRACK_ID), plan.audioLanes.map { it.trackId })
    }

    @Test
    fun mutedTrackAndMutedClipAndSilentMediaKeepNoAudio() {
        val muted = plan(projectOf(mainTrack(mediaClip("a", 0, SEC), muted = true)))
        assertFalse(muted.videoLanes.single().hasAudio)

        val mutedClip = plan(projectOf(mainTrack(mediaClip("a", 0, SEC, muted = true))))
        assertFalse((mutedClip.videoLanes.single().items.single() as ClipItem).keepAudio)

        val silent = plan(projectOf(mainTrack(mediaClip("a", 0, SEC, media = testMedia(hasAudio = false)))))
        assertFalse((silent.videoLanes.single().items.single() as ClipItem).keepAudio)

        val audioMuted = plan(projectOf(mainTrack(), audioTrack("au", 0, mediaClip("x", 0, SEC), muted = true)))
        assertTrue(audioMuted.audioLanes.isEmpty())

        val clipMutedAudio = plan(projectOf(mainTrack(mediaClip("m", 0, SEC)), audioTrack("au", 0, mediaClip("x", 0, SEC, muted = true))))
        assertTrue(clipMutedAudio.audioLanes.isEmpty())
    }

    @Test
    fun soloSilencesEveryTrackThatIsNotSoloed() {
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 2 * SEC)),
                audioTrack("music", 0, mediaClip("x", 0, 2 * SEC)),
                audioTrack("voice", 1, mediaClip("y", 0, 2 * SEC), solo = true),
            ),
        )
        assertFalse(plan.videoLanes.single().hasAudio)
        assertEquals(listOf("voice"), plan.audioLanes.map { it.trackId })
    }

    @Test
    fun trackVolumeIsCarriedAndZeroOrInvalidSilencesTheTrack() {
        val half = plan(projectOf(mainTrack(mediaClip("m", 0, SEC), volume = 0.5f)))
        val halfItem = half.videoLanes.single().items.single() as ClipItem
        assertTrue(halfItem.keepAudio)
        assertEquals(0.5f, halfItem.trackGain, 0f)

        for (volume in listOf(0f, -1f, Float.NaN)) {
            val silent = plan(projectOf(mainTrack(mediaClip("m", 0, SEC), volume = volume)))
            val item = silent.videoLanes.single().items.single() as ClipItem
            assertFalse(item.keepAudio)
            assertEquals(0f, item.trackGain, 0f)
        }
    }

    @Test
    fun textOnlyProjectGetsABlackBaseLane() {
        val plan = plan(projectOf(mainTrack(), textTrack("t1", 1000, textClip("title", SEC, 2 * SEC))))
        assertEquals(3 * SEC, plan.durationUs)
        val lane = plan.videoLanes.single()
        assertEquals(LaneRole.BASE, lane.role)
        assertEquals(listOf(GapItem(0L, 3 * SEC)), lane.items)
        assertEquals(listOf("title"), plan.textEntries.map { it.clip.id })
        assertTrue(plan.issues.isEmpty())
    }

    @Test
    fun audioOnlyProjectGetsABlackBaseLaneAndAnAudioLane() {
        val voice = mediaClip("v", 0, 5 * SEC, media = testMedia(hasVideo = false))
        val plan = plan(projectOf(mainTrack(), audioTrack("au", 0, voice)))
        assertEquals(5 * SEC, plan.durationUs)
        assertEquals(listOf(GapItem(0L, 5 * SEC)), plan.videoLanes.single().items)
        val item = plan.audioLanes.single().items.single() as ClipItem
        assertFalse(item.keepVideo)
        assertTrue(item.keepAudio)
    }

    @Test
    fun audioLanesAreNotPaddedWithTrailingGaps() {
        val plan = plan(
            projectOf(mainTrack(mediaClip("m", 0, 5 * SEC)), audioTrack("au", 0, mediaClip("x", SEC, SEC))),
        )
        val audio = plan.audioLanes.single()
        assertEquals(listOf(GapItem(0L, SEC)), audio.items.filterIsInstance<GapItem>())
        assertEquals(2 * SEC, audio.items.last().endUs)
        assertEquals(5 * SEC, plan.durationUs)
    }

    @Test
    fun blendModesAreExportBlockersButOnlyPreviewNotices() {
        val project = projectOf(mainTrack(mediaClip("a", 0, SEC, blend = BlendMode.SCREEN)))
        val export = plan(project, RenderPurpose.EXPORT)
        assertEquals(listOf(IssueKind.UNSUPPORTED_BLEND), export.issues.map { it.kind })
        assertEquals("Screen", export.issues.single().detail)
        assertTrue(export.notices.isEmpty())

        val preview = plan(project, RenderPurpose.PREVIEW)
        assertTrue(preview.issues.isEmpty())
        assertEquals(setOf(PlanNotice.BLEND_NOT_PREVIEWED), preview.notices)
    }

    @Test
    fun unusableClipsAreReportedInsteadOfPlanned() {
        val plan = plan(
            projectOf(
                mainTrack(
                    mediaClip("nomedia", 0, SEC, media = null),
                    mediaClip("novideo", SEC, SEC, media = testMedia(hasVideo = false)),
                    mediaClip("empty", 2 * SEC, 0L),
                    mediaClip("negative", -SEC, SEC),
                    mediaClip("text", 3 * SEC, SEC, media = null).copy(text = textClip("t", 0, SEC).text),
                    mediaClip("ok", 4 * SEC, SEC),
                ),
            ),
        )
        assertEquals(listOf("ok"), plan.videoLanes.single().clipItems().map { it.clip.id })
        val byId = plan.issues.associate { it.clipId to it.kind }
        assertEquals(IssueKind.MISSING_MEDIA, byId["nomedia"])
        assertEquals(IssueKind.NO_VIDEO_STREAM, byId["novideo"])
        assertEquals(IssueKind.INVALID_TIMING, byId["empty"])
        assertEquals(IssueKind.INVALID_TIMING, byId["negative"])
        assertEquals(IssueKind.MISSING_MEDIA, byId["text"])
        assertEquals(5, plan.issues.size)
    }

    @Test
    fun textEntriesSortByTrackZThenStart() {
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 10 * SEC)),
                textTrack("t2", 1001, textClip("c", 0, SEC)),
                textTrack("t1", 1000, textClip("b", 3 * SEC, SEC), textClip("a", SEC, SEC)),
            ),
        )
        assertEquals(listOf("a", "b", "c"), plan.textEntries.map { it.clip.id })
    }

    @Test
    fun hiddenTextTrackIsSkipped() {
        val hidden = textTrack("t1", 1000, textClip("a", 0, SEC)).copy(hidden = true)
        val plan = plan(projectOf(mainTrack(mediaClip("m", 0, 2 * SEC)), hidden))
        assertTrue(plan.textEntries.isEmpty())
    }

    @Test
    fun stickerOnlyProjectGetsABlackBaseLaneAndAGraphicEntry() {
        val plan = plan(projectOf(mainTrack(), graphicTrack("g1", 500, graphicClip("wave", SEC, 4 * SEC))))
        assertEquals(5 * SEC, plan.durationUs)
        val lane = plan.videoLanes.single()
        assertEquals(LaneRole.BASE, lane.role)
        assertEquals(listOf(GapItem(0L, 5 * SEC)), lane.items)
        assertEquals(listOf("wave"), plan.graphicEntries.map { it.clip.id })
        assertTrue(plan.textEntries.isEmpty())
        assertTrue(plan.issues.isEmpty())
    }

    @Test
    fun graphicEntriesSortByTrackZThenStartAndSkipHiddenOrBrokenOnes() {
        val broken = graphicClip("broken", 0, SEC).copy(graphic = null)
        val plan = plan(
            projectOf(
                mainTrack(mediaClip("m", 0, 10 * SEC)),
                graphicTrack("g2", 501, graphicClip("c", 0, SEC)),
                graphicTrack("g1", 500, graphicClip("b", 3 * SEC, SEC), graphicClip("a", SEC, SEC), broken),
                graphicTrack("g3", 502, graphicClip("hidden", 0, SEC), hidden = true),
                textTrack("t1", 1000, textClip("title", 0, SEC)),
            ),
        )
        assertEquals(listOf("a", "b", "c"), plan.graphicEntries.map { it.clip.id })
        assertEquals(listOf("title"), plan.textEntries.map { it.clip.id })
        // Stickers never become video lanes.
        assertEquals(listOf(Project.MAIN_TRACK_ID), plan.laneIds())
    }

    @Test
    fun stickerBeyondTheVideoExtendsTheDurationWithBlackBase() {
        val plan = plan(projectOf(mainTrack(mediaClip("m", 0, SEC)), graphicTrack("g1", 500, graphicClip("a", 0, 3 * SEC))))
        assertEquals(3 * SEC, plan.durationUs)
        assertEquals(GapItem(SEC, 2 * SEC), plan.videoLanes.single().items.last())
    }

    @Test
    fun textBeyondTheVideoExtendsTheDurationWithBlackBase() {
        val plan = plan(projectOf(mainTrack(mediaClip("m", 0, SEC)), textTrack("t1", 1000, textClip("a", 0, 3 * SEC))))
        assertEquals(3 * SEC, plan.durationUs)
        assertEquals(GapItem(SEC, 2 * SEC), plan.videoLanes.single().items.last())
    }

    @Test
    fun clipAtUsesHalfOpenWindows() {
        val lane = plan(
            projectOf(mainTrack(mediaClip("a", SEC, SEC), mediaClip("b", 2 * SEC, SEC))),
        ).videoLanes.single()
        assertNull(lane.clipAt(-1L))
        assertNull(lane.clipAt(0L))
        assertNull(lane.clipAt(SEC - 1))
        assertEquals("a", lane.clipAt(SEC)?.clip?.id)
        assertEquals("a", lane.clipAt(2 * SEC - 1)?.clip?.id)
        assertEquals("b", lane.clipAt(2 * SEC)?.clip?.id)
        assertEquals("b", lane.clipAt(3 * SEC - 1)?.clip?.id)
        assertNull(lane.clipAt(3 * SEC))
    }

    @Test
    fun identicalProjectsProduceEqualPlans() {
        val project = projectOf(
            mainTrack(mediaClip("m", 0, 5 * SEC)),
            overlayTrack("o1", 1, mediaClip("a", SEC, 2 * SEC)),
            textTrack("t1", 1000, textClip("title", 0, SEC)),
        )
        assertEquals(plan(project), plan(project.copy()))
        val moved = project.copy(tracks = project.tracks.map { t ->
            if (t.id == "o1") t.copy(clips = t.clips.map { it.copy(startInTimelineUs = 2 * SEC) }) else t
        })
        assertFalse(plan(project) == plan(moved))
    }

    @Test
    fun planIsNotMutatedBySourceTrimButTracksTheNewWindow() {
        val a = plan(projectOf(mainTrack(mediaClip("m", 0, 4 * SEC, sourceInUs = SEC))))
        val item = a.videoLanes.single().items.single() as ClipItem
        assertEquals(SEC, item.clip.sourceInUs)
        assertEquals(4 * SEC, item.durationUs)
    }

    @Test
    fun canvasMatchesTheProjectAspectRatioAndIsEven() {
        assertEquals(Canvas(1280, 720), Canvas.forProject(Project(id = "p"), 720))
        assertEquals(Canvas(720, 1280), Canvas.forProject(Project(id = "p", aspectRatio = AspectRatio.R9_16), 720))
        assertEquals(Canvas(720, 720), Canvas.forProject(Project(id = "p", aspectRatio = AspectRatio.R1_1), 720))
        val small = Canvas.forProject(Project(id = "p"), 1)
        assertTrue(small.width >= 2 && small.height >= 2)
    }
}
