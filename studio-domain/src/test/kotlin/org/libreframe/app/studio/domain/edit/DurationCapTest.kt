package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType

/** The 60:00 cap is enforced by [TimelineEditor] for every command; commands themselves never look at it. */
class DurationCapTest {
    private val cap = StudioLimits.MAX_PROJECT_DURATION_US
    private val long = media(durationUs = 5000 * SEC)
    private val main = Project.MAIN_TRACK_ID

    private fun TimelineEditor.assertApplied(command: EditCommand, message: String = command.label) {
        val outcome = execute(command)
        assertTrue("$message should apply but got $outcome", outcome is EditOutcome.Applied)
    }

    private fun TimelineEditor.assertCapRejected(command: EditCommand, attemptedUs: Long, currentUs: Long) {
        assertEquals(
            EditOutcome.Rejected(Rejection.DurationCapExceeded(attemptedUs, currentUs)),
            execute(command),
        )
    }

    /** A free-track clip with odd source bounds whose end sits exactly on the cap. */
    private fun clipEndingAtTheCap(speed: Float, sourceUs: Long): Clip {
        val probe = Clip("o", media(durationUs = 5000 * SEC), 0L, 1_234_567L, 1_234_567L + sourceUs, speed)
        return probe.copy(startInTimelineUs = cap - probe.durationUs)
    }

    @Test
    fun anAddThatEndsExactlyAtTheCapIsAcceptedAndOneMicrosecondMoreIsNot() {
        val editor = TimelineEditor(project(listOf(vclip("a", 0, 3590 * SEC, media = long))))
        editor.assertCapRejected(AddClip(main, vclip("n", 0, 10 * SEC + 1L)), cap + 1L, 3590 * SEC)
        assertEquals(1, editor.project.track(main)!!.clips.size)
        editor.assertApplied(AddClip(main, vclip("n", 0, 10 * SEC)))
        assertEquals(cap, editor.project.totalDurationUs)
    }

    @Test
    fun shrinkingOrKeepingTheLengthIsAllowedOnAnOverCapDraft() {
        val editor = TimelineEditor(project(listOf(vclip("a", 0, 3700 * SEC, media = long))))
        editor.assertCapRejected(TrimClip("a", TrimEdge.END, 3750 * SEC), 3750 * SEC, 3700 * SEC)
        editor.assertApplied(SetClipVolume("a", 0.5f))
        editor.assertApplied(AddTrack("t", TrackType.OVERLAY_VIDEO))
        editor.assertApplied(AddClip("t", vclip("o", 1 * SEC, 5 * SEC)))
        editor.assertApplied(TrimClip("a", TrimEdge.END, 3650 * SEC))
        assertEquals(3650 * SEC, editor.project.totalDurationUs)
    }

    @Test
    fun aCompositeThatCrossesTheCapIsRejectedAsAWholeWithoutTouchingTheHistory() {
        val editor = TimelineEditor(project(listOf(vclip("a", 0, 3590 * SEC, media = long))))
        editor.assertApplied(RenameProject("Trip"))
        val before = editor.project
        val imports = (1..3).map { AddClip(main, vclip("n$it", 0, 5 * SEC)) }

        editor.assertCapRejected(CompositeCommand("Add videos", imports), 3605 * SEC, 3590 * SEC)
        assertEquals(before, editor.project)
        assertEquals("Rename project", editor.undoLabel)
        assertFalse(editor.canRedo)

        editor.assertApplied(CompositeCommand("Add videos", imports.take(2)))
        assertEquals(cap, editor.project.totalDurationUs)
        assertEquals("Add videos", editor.undoLabel)
    }

    @Test
    fun slowingAClipDownAtTheCapIsRejectedButSpeedingItUpIsAllowed() {
        val editor = TimelineEditor(
            project(listOf(vclip("a", 0, 3000 * SEC, media = long), vclip("b", 3000 * SEC, 600 * SEC, media = media(durationUs = 1000 * SEC)))),
        )
        assertEquals(cap, editor.project.totalDurationUs)
        editor.assertCapRejected(SetClipSpeed("b", 0.5f), 4200 * SEC, cap)
        editor.assertApplied(SetClipSpeed("b", 2f))
        assertEquals(3300 * SEC, editor.project.totalDurationUs)
    }

    @Test
    fun extendingOrMovingAFreeTrackClipPastTheCapIsRejected() {
        val editor = TimelineEditor(project(emptyList(), overlay("t", 1, vclip("o", 3590 * SEC, 5 * SEC))))
        editor.assertCapRejected(TrimClip("o", TrimEdge.END, 10 * SEC + 1L), cap + 1L, 3595 * SEC)
        editor.assertCapRejected(MoveClip("o", "t", 3596 * SEC), 3601 * SEC, 3595 * SEC)

        editor.assertApplied(MoveClip("o", "t", 3595 * SEC))
        assertEquals(cap, editor.project.totalDurationUs)
        editor.assertCapRejected(TrimClip("o", TrimEdge.END, 5 * SEC + 1L), cap + 1L, cap)
    }

    @Test
    fun duplicatingPastTheCapIsRejectedWhileDeletingIsAlwaysAllowed() {
        val editor = TimelineEditor(
            project(listOf(vclip("a", 0, 3000 * SEC, media = long), vclip("b", 3000 * SEC, 600 * SEC, media = media(durationUs = 1000 * SEC)))),
        )
        editor.assertCapRejected(DuplicateClip("b", "b2"), 4200 * SEC, cap)
        editor.assertApplied(DeleteClip("b"))
        assertEquals(3000 * SEC, editor.project.totalDurationUs)
    }

    @Test
    fun splittingAtTheCapNeverGrowsTheProjectWhateverTheSpeed() {
        for (speed in listOf(0.3f, 1.7f, 3.3f)) {
            val clip = clipEndingAtTheCap(speed, sourceUs = 300 * SEC)
            val original = project(emptyList(), overlay("t", 1, clip))
            assertEquals("speed $speed", cap, original.totalDurationUs)

            var offset = StudioLimits.MIN_CLIP_DURATION_US
            while (offset <= clip.durationUs - StudioLimits.MIN_CLIP_DURATION_US) {
                val editor = TimelineEditor(original)
                editor.assertApplied(SplitClip("o", clip.startInTimelineUs + offset, "o2"), "split at +$offset us, speed $speed")
                assertTrue("speed $speed at +$offset", editor.project.totalDurationUs <= cap)
                offset += 9_999_991L
            }
        }
    }

    @Test
    fun theRejectionExplainsHowMuchRoomIsLeft() {
        val editor = TimelineEditor(project(listOf(vclip("a", 0, 3590 * SEC, media = long))))
        val outcome = editor.execute(AddClip(main, vclip("n", 0, 15 * SEC)))
        val message = (outcome as EditOutcome.Rejected).rejection.message
        assertEquals("Project limit is 60:00. Only 0:10 left, but this needs 0:15 more.", message)
    }
}
