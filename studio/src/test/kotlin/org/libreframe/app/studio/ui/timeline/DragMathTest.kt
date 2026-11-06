package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.SnapEngine
import org.libreframe.app.studio.domain.edit.SnapKind
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.domain.edit.TrimBounds
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.edit.TrimLimit
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType

class TrimDragMathTest {
    private val a = videoClip("a", 0L, 4 * SEC, mediaDurationUs = 10 * SEC)
    private val b = videoClip("b", 4 * SEC, 4 * SEC, sourceInUs = 10 * SEC)
    private val project = projectOf(mainTrack(a, b))
    private val targets = SnapEngine.targets(project, playheadUs = 0L, excludeClipIds = setOf("a"))
    private val range = TrimBounds.compute(project, "a", TrimEdge.END)!!
    private val threshold = 100_000L

    private fun resolveEnd(desiredUs: Long) = TrimDragMath.resolve(a, TrimEdge.END, desiredUs, range, targets, threshold)

    @Test
    fun freeDragIsPassedThroughWithoutSnapOrLimit() {
        val step = resolveEnd(3 * SEC)
        assertEquals(3 * SEC, step.sourceUs)
        assertEquals(3 * SEC, step.edgeTimelineUs)
        assertNull(step.snap)
        assertEquals(TrimLimit.NONE, step.limit)
        assertNull(step.message)
    }

    @Test
    fun edgeSnapsToANeighbourWithinTheThreshold() {
        val step = resolveEnd(4 * SEC - 50_000L)
        assertEquals(4 * SEC, step.sourceUs)
        assertEquals(4 * SEC, step.edgeTimelineUs)
        assertEquals(SnapKind.CLIP_EDGE, step.snap?.kind)
        assertEquals(4 * SEC, step.snap?.positionUs)
    }

    @Test
    fun clampBeatsSnapAndExplainsTheMinimumLength() {
        val step = resolveEnd(50_000L)
        assertEquals(StudioLimits.MIN_CLIP_DURATION_US, step.sourceUs)
        assertEquals(StudioLimits.MIN_CLIP_DURATION_US, step.edgeTimelineUs)
        assertNull(step.snap)
        assertEquals(TrimLimit.MIN_DURATION, step.limit)
        assertEquals("Minimum length", step.message)
    }

    @Test
    fun draggingPastTheSourceEndStopsThereAndSaysSo() {
        val step = resolveEnd(12 * SEC)
        assertEquals(10 * SEC, step.sourceUs)
        assertEquals(10 * SEC, step.edgeTimelineUs)
        assertEquals(TrimLimit.SOURCE, step.limit)
        assertEquals("End of source", step.message)
    }

    @Test
    fun freeTrackStartStopsAtTheTimelineOrigin() {
        val clip = videoClip("o1", 3 * SEC, 3 * SEC, sourceInUs = 5 * SEC)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(clip)))
        val startRange = TrimBounds.compute(p, "o1", TrimEdge.START)!!
        val step = TrimDragMath.resolve(clip, TrimEdge.START, -SEC, startRange, emptyList(), threshold)
        assertEquals(2 * SEC, step.sourceUs)
        assertEquals(0L, step.edgeTimelineUs)
        assertEquals(TrimLimit.NEIGHBOR, step.limit)
        assertEquals("Timeline start", step.message)
    }

    @Test
    fun freeTrackEndStopsAtTheNextClip() {
        val first = videoClip("f1", 0L, 3 * SEC)
        val second = videoClip("f2", 5 * SEC, 2 * SEC)
        val p = projectOf(mainTrack(), track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(first, second)))
        val endRange = TrimBounds.compute(p, "f1", TrimEdge.END)!!
        val step = TrimDragMath.resolve(first, TrimEdge.END, 7 * SEC, endRange, emptyList(), threshold)
        assertEquals(5 * SEC, step.sourceUs)
        assertEquals(TrimLimit.NEIGHBOR, step.limit)
        assertEquals("Neighbouring clip", step.message)
    }

    @Test
    fun mainTrackExtensionStopsAtTheSixtyMinuteCap() {
        val long = videoClip("long", 0L, 3_590 * SEC, mediaDurationUs = 7_200 * SEC)
        val p = projectOf(mainTrack(long))
        val capRange = TrimBounds.compute(p, "long", TrimEdge.END)!!
        val step = TrimDragMath.resolve(long, TrimEdge.END, 3_700 * SEC, capRange, emptyList(), threshold)
        assertEquals(StudioLimits.MAX_PROJECT_DURATION_US, step.sourceUs)
        assertEquals(TrimLimit.DURATION_CAP, step.limit)
        assertEquals("60:00 limit", step.message)
    }

    @Test
    fun rippleFollowsTheChangeInClipDuration() {
        assertEquals(-SEC, TrimDragMath.rippleDeltaUs(a, TrimEdge.END, 3 * SEC))
        assertEquals(-SEC, TrimDragMath.rippleDeltaUs(a, TrimEdge.START, SEC))
        assertEquals(2 * SEC, TrimDragMath.rippleDeltaUs(a, TrimEdge.END, 6 * SEC))
        val fast = videoClip("fast", 0L, 4 * SEC, speed = 2f)
        assertEquals(-SEC, TrimDragMath.rippleDeltaUs(fast, TrimEdge.END, 6 * SEC))
        assertEquals(3 * SEC, TrimDragMath.durationAfterTrim(fast, TrimEdge.END, 6 * SEC))
    }

    @Test
    fun currentSourcePositionIdentifiesAnUnchangedDrag() {
        assertEquals(a.sourceInUs, TrimDragMath.currentSourceUs(a, TrimEdge.START))
        assertEquals(a.sourceOutUs, TrimDragMath.currentSourceUs(a, TrimEdge.END))
    }
}

class MoveDragMathTest {
    private fun clips(vararg spans: Pair<Long, Long>): List<Clip> =
        spans.mapIndexed { i, (start, end) -> videoClip("c$i", start * SEC, (end - start) * SEC) }

    @Test
    fun aFreeSlotKeepsTheDesiredStart() {
        val others = clips(2L to 4L, 6L to 8L)
        assertEquals(4_200_000L, MoveDragMath.nearestFreeStart(4_200_000L, 1_500_000L, others, 20 * SEC))
    }

    @Test
    fun anOccupiedSpotMovesToTheNearestGap() {
        val others = clips(2L to 4L, 6L to 8L)
        assertEquals(4 * SEC, MoveDragMath.nearestFreeStart(3 * SEC, 1_500_000L, others, 20 * SEC))
    }

    @Test
    fun largeClipsSkipGapsThatAreTooSmall() {
        val others = clips(2L to 4L, 6L to 8L)
        assertEquals(8 * SEC, MoveDragMath.nearestFreeStart(5 * SEC, 3 * SEC, others, 20 * SEC))
        assertNull(MoveDragMath.nearestFreeStart(0L, SEC, clips(0L to 4L, 4L to 8L), 8 * SEC))
    }

    @Test
    fun startsStayInsideTheTimelineAndTheCap() {
        assertEquals(0L, MoveDragMath.nearestFreeStart(-3 * SEC, SEC, emptyList(), 20 * SEC))
        assertEquals(18 * SEC, MoveDragMath.nearestFreeStart(25 * SEC, 2 * SEC, emptyList(), 20 * SEC))
        assertNull(MoveDragMath.nearestFreeStart(0L, 30 * SEC, emptyList(), 20 * SEC))
    }

    @Test
    fun equalDistanceGapsPreferTheEarlierOne() {
        assertEquals(3 * SEC, MoveDragMath.nearestFreeStart(4_500_000L, SEC, clips(4L to 6L), 20 * SEC))
    }

    @Test
    fun snapIsKeptWhenTheSnappedSpotIsFree() {
        val others = clips(2L to 4L)
        val targets = listOf(SnapTarget(SnapKind.CLIP_EDGE, 4 * SEC, "c0"))
        val step = MoveDragMath.resolveFreeStart(4_050_000L, SEC, others, targets, 100_000L, 20 * SEC)!!
        assertEquals(4 * SEC, step.startUs)
        assertEquals(4 * SEC, step.snap?.positionUs)
    }

    @Test
    fun snapIsDroppedWhenOverlapAvoidanceMovesTheClip() {
        val others = clips(2L to 4L, 5L to 6L)
        val targets = listOf(SnapTarget(SnapKind.CLIP_EDGE, 5 * SEC, "c1"))
        val step = MoveDragMath.resolveFreeStart(3_050_000L, 2 * SEC, others, targets, 100_000L, 20 * SEC)!!
        assertEquals(0L, step.startUs)
        assertNull(step.snap)
    }

    @Test
    fun noRoomMeansNoStep() {
        val others = clips(0L to 4L, 4L to 8L)
        assertNull(MoveDragMath.resolveFreeStart(SEC, SEC, others, emptyList(), 0L, 8 * SEC))
    }

    @Test
    fun reorderPlanCountsTheOtherClipsBeforeTheGhostCentre() {
        val main = clips(0L to 4L, 4L to 8L, 8L to 12L)
        val stay = MoveDragMath.planMainReorder(main, "c0", 5 * SEC)!!
        assertFalse(stay.changed)
        assertEquals(0L, stay.insertionTimeUs)

        val middle = MoveDragMath.planMainReorder(main, "c0", 7 * SEC)!!
        assertEquals(1, middle.toIndex)
        assertEquals(8 * SEC, middle.insertionTimeUs)

        val end = MoveDragMath.planMainReorder(main, "c0", 11 * SEC)!!
        assertEquals(2, end.toIndex)
        assertEquals(12 * SEC, end.insertionTimeUs)

        val front = MoveDragMath.planMainReorder(main, "c2", SEC)!!
        assertEquals(0, front.toIndex)
        assertEquals(0L, front.insertionTimeUs)
        assertTrue(front.changed)
    }

    @Test
    fun reorderPlanKeepsTheMiddleClipInPlaceNearItsOwnSlot() {
        val main = clips(0L to 4L, 4L to 8L, 8L to 12L)
        val plan = MoveDragMath.planMainReorder(main, "c1", 6 * SEC)!!
        assertFalse(plan.changed)
        assertEquals(4 * SEC, plan.insertionTimeUs)
        assertNull(MoveDragMath.planMainReorder(main, "missing", 6 * SEC))
    }

    @Test
    fun laneChoiceStaysOnEligibleLanes() {
        val p = projectOf(
            mainTrack(),
            track("au1", TrackType.AUDIO, 0),
            track("au2", TrackType.AUDIO, 1),
            track("au3", TrackType.AUDIO, 2, locked = true),
        )
        val layout = LaneLayout.build(p, 1f)
        val eligible = { lane: LaneBox -> lane.type == TrackType.AUDIO && p.track(lane.trackId)?.locked == false }
        // main 0..64, au1 66..118, au2 120..172, au3 174..226 (locked)
        assertEquals("au1", MoveDragMath.nearestLane(90f, layout, eligible)?.trackId)
        assertEquals("au1", MoveDragMath.nearestLane(119f, layout, eligible)?.trackId)
        assertEquals("au2", MoveDragMath.nearestLane(130f, layout, eligible)?.trackId)
        assertEquals("au2", MoveDragMath.nearestLane(400f, layout, eligible)?.trackId)
        assertEquals("au1", MoveDragMath.nearestLane(0f, layout, eligible)?.trackId)
        assertNull(MoveDragMath.nearestLane(10f, layout) { false })
    }
}
