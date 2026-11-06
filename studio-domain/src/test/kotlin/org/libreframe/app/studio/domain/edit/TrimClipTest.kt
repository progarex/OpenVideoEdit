package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits

class TrimClipTest {
    private val m30 = media(durationUs = 30 * SEC)
    private val min = StudioLimits.MIN_CLIP_DURATION_US

    /** Main track: a = source 5..15 s at 0 s, b = source 0..10 s at 10 s. */
    private fun twoClipMain(): Project = project(
        listOf(
            vclip("a", 0, 10 * SEC, srcInUs = 5 * SEC, media = m30),
            vclip("b", 10 * SEC, 10 * SEC, media = m30),
        ),
    )

    private fun Project.starts(trackId: String = Project.MAIN_TRACK_ID) =
        track(trackId)!!.clips.map { it.id to it.startInTimelineUs }

    @Test
    fun mainEndTrimShortensAndRipplesLaterClips() {
        val after = twoClipMain().ok(TrimClip("a", TrimEdge.END, 12 * SEC))
        val a = after.clip("a")!!
        assertEquals(5 * SEC, a.sourceInUs)
        assertEquals(12 * SEC, a.sourceOutUs)
        assertEquals(listOf("a" to 0L, "b" to 7 * SEC), after.starts())
        assertEquals(17 * SEC, after.totalDurationUs)
    }

    @Test
    fun mainEndTrimExtendsWithinTheSource() {
        val after = twoClipMain().ok(TrimClip("a", TrimEdge.END, 20 * SEC))
        assertEquals(15 * SEC, after.clip("a")!!.durationUs)
        assertEquals(15 * SEC, after.clip("b")!!.startInTimelineUs)
    }

    @Test
    fun mainStartTrimKeepsTheStartAndRipples() {
        val after = twoClipMain().ok(TrimClip("a", TrimEdge.START, 8 * SEC))
        val a = after.clip("a")!!
        assertEquals(0L, a.startInTimelineUs)
        assertEquals(8 * SEC, a.sourceInUs)
        assertEquals(7 * SEC, a.durationUs)
        assertEquals(7 * SEC, after.clip("b")!!.startInTimelineUs)
    }

    @Test
    fun mainStartTrimCanExtendBackToTheStartOfTheSource() {
        val after = twoClipMain().ok(TrimClip("a", TrimEdge.START, 0L))
        assertEquals(15 * SEC, after.clip("a")!!.durationUs)
        assertEquals(0L, after.clip("a")!!.startInTimelineUs)
        assertEquals(15 * SEC, after.clip("b")!!.startInTimelineUs)
    }

    @Test
    fun freeTrackStartTrimKeepsTheEndFixed() {
        val project = project(emptyList(), overlay("o1", 1, vchip(5 * SEC, 10 * SEC, srcIn = 0L)))
        val trimmed = project.ok(TrimClip("o", TrimEdge.START, 3 * SEC)).clip("o")!!
        assertEquals(3 * SEC, trimmed.sourceInUs)
        assertEquals(7 * SEC, trimmed.durationUs)
        assertEquals(15 * SEC, trimmed.endInTimelineUs)
        assertEquals(8 * SEC, trimmed.startInTimelineUs)
    }

    @Test
    fun freeTrackStartTrimExtendingLeftKeepsTheEndFixed() {
        val project = project(emptyList(), overlay("o1", 1, vchip(5 * SEC, 10 * SEC, srcIn = 4 * SEC)))
        val trimmed = project.ok(TrimClip("o", TrimEdge.START, 1 * SEC)).clip("o")!!
        assertEquals(15 * SEC, trimmed.endInTimelineUs)
        assertEquals(2 * SEC, trimmed.startInTimelineUs)
        assertEquals(13 * SEC, trimmed.durationUs)
    }

    @Test
    fun freeTrackEndTrimKeepsTheStart() {
        val project = project(emptyList(), overlay("o1", 1, vchip(5 * SEC, 10 * SEC, srcIn = 0L)))
        val trimmed = project.ok(TrimClip("o", TrimEdge.END, 6 * SEC)).clip("o")!!
        assertEquals(5 * SEC, trimmed.startInTimelineUs)
        assertEquals(11 * SEC, trimmed.endInTimelineUs)
    }

    @Test
    fun trimPositionsAreSourceTimeEvenWhenTheClipIsSpedUp() {
        val project = project(listOf(vclip("f", 0, 5 * SEC, speed = 2f, media = m30)))
        val after = project.ok(TrimClip("f", TrimEdge.END, 16 * SEC))
        assertEquals(16 * SEC, after.clip("f")!!.sourceOutUs)
        assertEquals(8 * SEC, after.clip("f")!!.durationUs)
    }

    @Test
    fun trimToTheCurrentEdgeIsANoOp() {
        val project = twoClipMain()
        assertEquals(project, project.ok(TrimClip("a", TrimEdge.END, 15 * SEC)))
    }

    @Test
    fun rejectsAnEndBeyondTheSourceButAllowsItsLastMicrosecond() {
        val project = twoClipMain()
        assertTrue(project.rejection(TrimClip("a", TrimEdge.END, 30 * SEC + 1)) is Rejection.OutOfSourceRange)
        assertEquals(30 * SEC, project.ok(TrimClip("a", TrimEdge.END, 30 * SEC)).clip("a")!!.sourceOutUs)
    }

    @Test
    fun rejectsAStartBeforeTheBeginningOfTheSource() {
        assertTrue(twoClipMain().rejection(TrimClip("a", TrimEdge.START, -1L)) is Rejection.OutOfSourceRange)
    }

    @Test
    fun enforcesTheMinimumDurationExactly() {
        val project = twoClipMain()
        assertEquals(Rejection.MinDuration(min), project.rejection(TrimClip("a", TrimEdge.END, 5 * SEC + min - 1)))
        assertEquals(min, project.ok(TrimClip("a", TrimEdge.END, 5 * SEC + min)).clip("a")!!.durationUs)
        assertEquals(Rejection.MinDuration(min), project.rejection(TrimClip("a", TrimEdge.START, 15 * SEC - min + 1)))
        assertEquals(min, project.ok(TrimClip("a", TrimEdge.START, 15 * SEC - min)).clip("a")!!.durationUs)
    }

    @Test
    fun freeTrackRejectsTrimsThatRunIntoANeighbourButAllowsTouching() {
        val first = vclip("o1", 0, 10 * SEC, media = m30)
        val second = vclip("o2", 12 * SEC, 10 * SEC, srcInUs = 5 * SEC, media = m30)
        val project = project(emptyList(), overlay("t", 1, first, second))
        assertTrue(project.rejection(TrimClip("o1", TrimEdge.END, 13 * SEC)) is Rejection.Overlap)
        assertEquals(12 * SEC, project.ok(TrimClip("o1", TrimEdge.END, 12 * SEC)).clip("o1")!!.endInTimelineUs)
        // Extending o2 to the left by 4 s would start it at 8 s, inside o1 (0..10 s).
        assertTrue(project.rejection(TrimClip("o2", TrimEdge.START, 1 * SEC)) is Rejection.Overlap)
        assertEquals(10 * SEC, project.ok(TrimClip("o2", TrimEdge.START, 3 * SEC)).clip("o2")!!.startInTimelineUs)
    }

    @Test
    fun rejectsLockedTracksAndMissingClips() {
        val locked = project(emptyList(), overlay("t", 1, vchip(0, 10 * SEC, srcIn = 0L), locked = true))
        assertTrue(locked.rejection(TrimClip("o", TrimEdge.END, 5 * SEC)) is Rejection.TrackLocked)
        assertEquals(Rejection.ClipNotFound("nope"), twoClipMain().rejection(TrimClip("nope", TrimEdge.END, 5 * SEC)))
    }

    @Test
    fun textClipsHaveAVirtualSourceThatStaysNormalised() {
        val project = project(emptyList(), titles("tt", 1000, tclip("t", 2 * SEC, 3 * SEC)))

        val longer = project.ok(TrimClip("t", TrimEdge.END, 5 * SEC)).clip("t")!!
        assertEquals(0L, longer.sourceInUs)
        assertEquals(5 * SEC, longer.sourceOutUs)
        assertEquals(2 * SEC, longer.startInTimelineUs)

        val shorterFromStart = project.ok(TrimClip("t", TrimEdge.START, 1 * SEC)).clip("t")!!
        assertEquals(3 * SEC, shorterFromStart.startInTimelineUs)
        assertEquals(5 * SEC, shorterFromStart.endInTimelineUs)
        assertEquals(0L, shorterFromStart.sourceInUs)

        val earlier = project.ok(TrimClip("t", TrimEdge.START, -1 * SEC)).clip("t")!!
        assertEquals(1 * SEC, earlier.startInTimelineUs)
        assertEquals(5 * SEC, earlier.endInTimelineUs)

        assertEquals(Rejection.MinDuration(min), project.rejection(TrimClip("t", TrimEdge.END, min - 1)))
    }

    @Test
    fun textCannotBeExtendedBeforeTheTimelineOrigin() {
        val project = project(emptyList(), titles("tt", 1000, tclip("t", 1 * SEC, 3 * SEC)))
        assertTrue(project.rejection(TrimClip("t", TrimEdge.START, -2 * SEC)) is Rejection.InvalidArgument)
        assertEquals(0L, project.ok(TrimClip("t", TrimEdge.START, -1 * SEC)).clip("t")!!.startInTimelineUs)
    }

    @Test
    fun fadesAreClampedWhenTheClipGetsShorter() {
        val faded = vclip("a", 0, 10 * SEC, media = m30).copy(fadeInUs = 4 * SEC, fadeOutUs = 4 * SEC)
        val after = project(listOf(faded)).ok(TrimClip("a", TrimEdge.END, 5 * SEC)).clip("a")!!
        assertEquals(5 * SEC, after.durationUs)
        assertTrue(after.fadeInUs + after.fadeOutUs <= after.durationUs)
    }

    private fun vchip(startUs: Long, lenUs: Long, srcIn: Long) = vclip("o", startUs, lenUs, srcInUs = srcIn, media = m30)
}
