package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.ReorderMainClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType

class ClipActionsTest {
    private val a = videoClip("a", 0L, 4 * SEC, mediaDurationUs = 5 * SEC)
    private val b = videoClip("b", 4 * SEC, 4 * SEC)
    private val c = videoClip("c", 8 * SEC, 4 * SEC)
    private val project = projectOf(mainTrack(a, b, c))

    private fun withOverlay(vararg clips: Clip, locked: Boolean = false): Project =
        projectOf(mainTrack(a, b, c), track("ov", TrackType.OVERLAY_VIDEO, 1, clips.toList(), locked = locked))

    private fun reorderOf(command: EditCommand?): Pair<String, Int> {
        val reorder = command as ReorderMainClip
        return reorder.clipId to reorder.toIndex
    }

    private fun moveOf(command: EditCommand?): Triple<String, String, Long> {
        val move = command as MoveClip
        return Triple(move.clipId, move.toTrackId, move.toStartUs)
    }

    private fun Clip.withFrameRate(fps: Float): Clip = copy(media = media!!.copy(frameRate = fps))

    // ---- trimTargetSourceUs ------------------------------------------------------------------------------------

    @Test
    fun trimTargetMovesTheEdgeByTheSpeedScaledDelta() {
        val fast = videoClip("fast", 0L, 10 * SEC, speed = 2f)
        val fastProject = projectOf(mainTrack(fast))
        assertEquals(18 * SEC, ClipActions.trimTargetSourceUs(fastProject, fast, TrimEdge.END, -SEC))
        assertEquals(2 * SEC, ClipActions.trimTargetSourceUs(fastProject, fast, TrimEdge.START, SEC))
    }

    @Test
    fun trimTargetIsClampedToTheEndOfTheSource() {
        assertEquals(5 * SEC, ClipActions.trimTargetSourceUs(project, a, TrimEdge.END, 3 * SEC))
    }

    @Test
    fun trimTargetStopsAtTheMinimumLength() {
        assertEquals(
            StudioLimits.MIN_CLIP_DURATION_US,
            ClipActions.trimTargetSourceUs(project, a, TrimEdge.END, -10 * SEC),
        )
    }

    @Test
    fun trimTargetStopsAtTheNeighbouringClipOnAFreeTrack() {
        val first = videoClip("o1", 0L, 2 * SEC)
        val second = videoClip("o2", 3 * SEC, 2 * SEC)
        val p = withOverlay(first, second)
        assertEquals(3 * SEC, ClipActions.trimTargetSourceUs(p, first, TrimEdge.END, 5 * SEC))
    }

    @Test
    fun trimTargetKeepsTheRequestWhenClampingWouldChangeNothing() {
        // The start already sits at the beginning of the source, so a silent clamp would hide why nothing happened.
        assertEquals(-SEC, ClipActions.trimTargetSourceUs(project, a, TrimEdge.START, -SEC))
    }

    @Test
    fun trimTargetOnALockedTrackIsTheRequestSoTheEditorCanExplain() {
        val o = videoClip("o", 0L, 2 * SEC)
        assertEquals(3 * SEC, ClipActions.trimTargetSourceUs(withOverlay(o, locked = true), o, TrimEdge.END, SEC))
    }

    @Test
    fun trimTargetOfAClipOutsideTheProjectIsTheUnclampedRequest() {
        val stray = videoClip("stray", 0L, 2 * SEC)
        assertEquals(3 * SEC, ClipActions.trimTargetSourceUs(project, stray, TrimEdge.END, SEC))
    }

    // ---- moveCommand -------------------------------------------------------------------------------------------

    @Test
    fun mainTrackClipsMoveBySwappingOneSlot() {
        val main = project.mainTrack
        assertNull(ClipActions.moveCommand(project, main, a, earlier = true))
        assertEquals("a" to 1, reorderOf(ClipActions.moveCommand(project, main, a, earlier = false)))
        assertEquals("b" to 0, reorderOf(ClipActions.moveCommand(project, main, b, earlier = true)))
        assertEquals("b" to 2, reorderOf(ClipActions.moveCommand(project, main, b, earlier = false)))
        assertEquals("c" to 1, reorderOf(ClipActions.moveCommand(project, main, c, earlier = true)))
        assertNull(ClipActions.moveCommand(project, main, c, earlier = false))
    }

    @Test
    fun lockedTracksOfferNoMove() {
        val locked = withOverlay(videoClip("o", 5 * SEC, 2 * SEC), locked = true)
        val overlay = locked.track("ov")!!
        assertNull(ClipActions.moveCommand(locked, overlay, overlay.clips.single(), earlier = true))
        assertNull(ClipActions.moveCommand(locked, overlay, overlay.clips.single(), earlier = false))
    }

    @Test
    fun freeTrackClipsStepOneSecondEitherWay() {
        val o = videoClip("o", 10 * SEC, 2 * SEC)
        val p = withOverlay(o)
        val overlay = p.track("ov")!!
        assertEquals(Triple("o", "ov", 9 * SEC), moveOf(ClipActions.moveCommand(p, overlay, o, earlier = true)))
        assertEquals(Triple("o", "ov", 11 * SEC), moveOf(ClipActions.moveCommand(p, overlay, o, earlier = false)))
    }

    @Test
    fun freeTrackMoveStopsAtTheTimelineStart() {
        val o = videoClip("o", 500_000L, 2 * SEC)
        val p = withOverlay(o)
        val overlay = p.track("ov")!!
        assertEquals(Triple("o", "ov", 0L), moveOf(ClipActions.moveCommand(p, overlay, o, earlier = true)))

        val atStart = videoClip("s", 0L, 2 * SEC)
        val q = withOverlay(atStart)
        assertNull(ClipActions.moveCommand(q, q.track("ov")!!, atStart, earlier = true))
    }

    @Test
    fun aNeighbourBlocksTheStepTowardsIt() {
        val before = videoClip("before", 8 * SEC, 2 * SEC)
        val o = videoClip("o", 10 * SEC, 2 * SEC)
        val p = withOverlay(before, o)
        val overlay = p.track("ov")!!
        // The nearest free gap lies on the far side of the neighbour, which would be the wrong direction.
        assertNull(ClipActions.moveCommand(p, overlay, o, earlier = true))
        assertEquals(Triple("o", "ov", 11 * SEC), moveOf(ClipActions.moveCommand(p, overlay, o, earlier = false)))
    }

    // ---- frameStepUs -------------------------------------------------------------------------------------------

    @Test
    fun frameStepFollowsTheFrameRateOfTheVisualClipUnderThePosition() {
        val fast = videoClip("fast", 2 * SEC, 2 * SEC).withFrameRate(60f)
        val p = withOverlay(fast)
        assertEquals(33_333L, ClipActions.frameStepUs(p, SEC))
        assertEquals(16_666L, ClipActions.frameStepUs(p, 3 * SEC))
    }

    @Test
    fun frameStepFallsBackToThirtyFramesPerSecond() {
        assertEquals(33_333L, ClipActions.frameStepUs(project, 100 * SEC))
        assertEquals(33_333L, ClipActions.frameStepUs(projectOf(mainTrack()), 0L))
        val unknownRate = videoClip("u", 0L, 4 * SEC).withFrameRate(0f)
        assertEquals(33_333L, ClipActions.frameStepUs(projectOf(mainTrack(unknownRate)), SEC))
    }

    @Test
    fun frameStepRoundsFractionalFrameRatesToTheNominalRate() {
        val ntsc = videoClip("n", 0L, 4 * SEC).withFrameRate(23.976f)
        assertEquals(41_666L, ClipActions.frameStepUs(projectOf(mainTrack(ntsc)), SEC))
    }

    // ---- editPointUs -------------------------------------------------------------------------------------------

    @Test
    fun editPointsWalkEveryClipEdgeAndTheOrigin() {
        // Main edges 0, 4, 8, 12 plus the overlay's 2 and 6.
        val p = withOverlay(videoClip("o", 2 * SEC, 4 * SEC))
        val forward = generateSequence(0L) { ClipActions.editPointUs(p, it, forward = true) }.toList()
        assertEquals(listOf(0L, 2 * SEC, 4 * SEC, 6 * SEC, 8 * SEC, 12 * SEC), forward)
        val backward = generateSequence(12 * SEC) { ClipActions.editPointUs(p, it, forward = false) }.toList()
        assertEquals(listOf(12 * SEC, 8 * SEC, 6 * SEC, 4 * SEC, 2 * SEC, 0L), backward)
    }

    @Test
    fun editPointsAreStrictlyAfterOrBeforeThePosition() {
        val p = withOverlay(videoClip("o", 2 * SEC, 4 * SEC))
        assertEquals(4 * SEC, ClipActions.editPointUs(p, 3 * SEC, forward = true))
        assertEquals(2 * SEC, ClipActions.editPointUs(p, 3 * SEC, forward = false))
        assertEquals(8 * SEC, ClipActions.editPointUs(p, 7_999_999L, forward = true))
        assertEquals(6 * SEC, ClipActions.editPointUs(p, 8 * SEC, forward = false))
    }

    @Test
    fun editPointsEndAtTheLastEdgeAndTheOrigin() {
        val p = withOverlay(videoClip("o", 2 * SEC, 4 * SEC))
        assertNull(ClipActions.editPointUs(p, 12 * SEC, forward = true))
        assertNull(ClipActions.editPointUs(p, 0L, forward = false))
        assertNull(ClipActions.editPointUs(projectOf(mainTrack()), 0L, forward = true))
        assertEquals(0L, ClipActions.editPointUs(projectOf(mainTrack()), 5 * SEC, forward = false))
    }
}
