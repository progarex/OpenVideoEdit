package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits

class TrimBoundsTest {
    private val m30 = media(durationUs = 30 * SEC)
    private val min = StudioLimits.MIN_CLIP_DURATION_US

    private fun twoClipMain(): Project = project(
        listOf(
            vclip("a", 0, 10 * SEC, srcInUs = 5 * SEC, media = m30),
            vclip("b", 10 * SEC, 10 * SEC, media = m30),
        ),
    )

    /** Main track at 3590 s of 3600 s: x is 3000 s long, y is 590 s long. */
    private fun mainNearCap(): Project = project(
        listOf(
            vclip("x", 0, 3000 * SEC, srcInUs = 100 * SEC, media = media(durationUs = 4000 * SEC)),
            vclip("y", 3000 * SEC, 590 * SEC, media = media(durationUs = 1000 * SEC)),
        ),
    )

    private fun overlayNearCap(speed: Float, lenUs: Long, mediaUs: Long, srcIn: Long = 0L): Project = project(
        listOf(vclip("m", 0, 10 * SEC)),
        overlay("t", 1, vclip("o", 3590 * SEC, lenUs, srcInUs = srcIn, speed = speed, media = media(durationUs = mediaUs))),
    )

    @Test
    fun mainTrackBoundsComeFromTheSourceAndTheMinimumDuration() {
        val project = twoClipMain()
        assertEquals(
            TrimRange(5 * SEC + min, 30 * SEC, TrimLimit.MIN_DURATION, TrimLimit.SOURCE),
            TrimBounds.compute(project, "a", TrimEdge.END),
        )
        assertEquals(
            TrimRange(0L, 15 * SEC - min, TrimLimit.SOURCE, TrimLimit.MIN_DURATION),
            TrimBounds.compute(project, "a", TrimEdge.START),
        )
    }

    @Test
    fun freeTrackNeighboursLimitBothEdges() {
        val first = vclip("o1", 5 * SEC, 10 * SEC, media = m30)
        val second = vclip("o2", 20 * SEC, 10 * SEC, srcInUs = 8 * SEC, media = m30)
        val project = project(emptyList(), overlay("t", 1, first, second))

        // o1 can grow until it touches o2 at 20 s: 15 s of source from its start.
        assertEquals(
            TrimRange(min, 15 * SEC, TrimLimit.MIN_DURATION, TrimLimit.NEIGHBOR),
            TrimBounds.compute(project, "o1", TrimEdge.END),
        )
        // o2 can grow to the left until it touches o1's end at 15 s: 15 s long, so its source starts at 18 - 15 = 3 s.
        assertEquals(
            TrimRange(3 * SEC, 18 * SEC - min, TrimLimit.NEIGHBOR, TrimLimit.MIN_DURATION),
            TrimBounds.compute(project, "o2", TrimEdge.START),
        )
    }

    @Test
    fun theTimelineOriginLimitsAFreeTrackStart() {
        val project = project(emptyList(), titles("tt", 1000, tclip("t", 1 * SEC, 3 * SEC)))
        val range = TrimBounds.compute(project, "t", TrimEdge.START)!!
        assertEquals(-1 * SEC, range.minSourceUs)
        assertEquals(TrimLimit.NEIGHBOR, range.minLimit)
    }

    @Test
    fun theCapLimitsTheMainTrackInSourceTime() {
        val project = mainNearCap()
        // y may grow to 600 s (3000 + 600 = 3600); its source is 1000 s long, so the cap is what stops it.
        assertEquals(
            TrimRange(min, 600 * SEC, TrimLimit.MIN_DURATION, TrimLimit.DURATION_CAP),
            TrimBounds.compute(project, "y", TrimEdge.END),
        )
        // x may grow by 10 s at either edge.
        assertEquals(
            TrimRange(100 * SEC + min, 3110 * SEC, TrimLimit.MIN_DURATION, TrimLimit.DURATION_CAP),
            TrimBounds.compute(project, "x", TrimEdge.END),
        )
        assertEquals(
            TrimRange(90 * SEC, 3100 * SEC - min, TrimLimit.DURATION_CAP, TrimLimit.MIN_DURATION),
            TrimBounds.compute(project, "x", TrimEdge.START),
        )

        // The editor, not the command, enforces the cap: one microsecond past the bound is DurationCapExceeded.
        val outcome = TimelineEditor(project).execute(TrimClip("y", TrimEdge.END, 600 * SEC + 1L))
        assertEquals(
            EditOutcome.Rejected(Rejection.DurationCapExceeded(StudioLimits.MAX_PROJECT_DURATION_US + 1L, 3590 * SEC)),
            outcome,
        )
    }

    @Test
    fun theCapWinsWhenItCoincidesWithTheEndOfTheSource() {
        val project = overlayNearCap(speed = 1f, lenUs = 5 * SEC, mediaUs = 10 * SEC)
        val range = TrimBounds.compute(project, "o", TrimEdge.END)!!
        assertEquals(10 * SEC, range.maxSourceUs)
        assertEquals(TrimLimit.DURATION_CAP, range.maxLimit)
    }

    @Test
    fun theCapIsConvertedToSourceTimeThroughTheSpeed() {
        val project = overlayNearCap(speed = 2f, lenUs = 2 * SEC + 500_000L, mediaUs = 100 * SEC)
        val range = TrimBounds.compute(project, "o", TrimEdge.END)!!
        // 10 s of timeline are left after 3590 s, which is 20 s of source at 2x.
        assertEquals(20 * SEC, range.maxSourceUs)
        assertEquals(TrimLimit.DURATION_CAP, range.maxLimit)
    }

    @Test
    fun aLockedTrackAllowsNoMovement() {
        val project = project(emptyList(), overlay("t", 1, vclip("o", 0, 10 * SEC, srcInUs = 2 * SEC, media = m30), locked = true))
        assertEquals(
            TrimRange(12 * SEC, 12 * SEC, TrimLimit.NONE, TrimLimit.NONE),
            TrimBounds.compute(project, "o", TrimEdge.END),
        )
    }

    @Test
    fun anUnknownClipHasNoRange() {
        assertNull(TrimBounds.compute(twoClipMain(), "nope", TrimEdge.END))
    }

    @Test
    fun rangeHelpersClampAndExplainTheBindingLimit() {
        val range = TrimRange(10L, 20L, TrimLimit.SOURCE, TrimLimit.DURATION_CAP)
        assertEquals(10L, range.clamp(-5L))
        assertEquals(20L, range.clamp(99L))
        assertEquals(15L, range.clamp(15L))
        assertEquals(TrimLimit.SOURCE, range.limitFor(9L))
        assertEquals(TrimLimit.DURATION_CAP, range.limitFor(21L))
        assertEquals(TrimLimit.NONE, range.limitFor(20L))
    }

    @Test
    fun boundsAgreeWithWhatTrimClipAcceptsThroughTheEditor() {
        val cases = listOf(
            twoClipMain() to listOf("a", "b"),
            mainNearCap() to listOf("x", "y"),
            project(
                emptyList(),
                overlay(
                    "t",
                    1,
                    vclip("o1", 5 * SEC, 10 * SEC, media = m30),
                    vclip("o2", 20 * SEC, 10 * SEC, srcInUs = 8 * SEC, media = m30),
                ),
            ) to listOf("o1", "o2"),
            overlayNearCap(speed = 1f, lenUs = 5 * SEC, mediaUs = 10 * SEC) to listOf("o"),
            overlayNearCap(speed = 1.5f, lenUs = 5 * SEC, mediaUs = 100 * SEC, srcIn = 2 * SEC) to listOf("o"),
            overlayNearCap(speed = 3f, lenUs = 3 * SEC, mediaUs = 100 * SEC) to listOf("o"),
            project(emptyList(), titles("tt", 1000, tclip("t", 1 * SEC, 3 * SEC))) to listOf("t"),
        )
        for ((project, clipIds) in cases) {
            for (clipId in clipIds) {
                for (edge in TrimEdge.entries) assertBoundsMatchTrimClip(project, clipId, edge)
            }
        }
    }

    private fun assertBoundsMatchTrimClip(project: Project, clipId: String, edge: TrimEdge) {
        val range = TrimBounds.compute(project, clipId, edge)!!
        val name = "$clipId/$edge $range"
        assertTrue("$name should be bounded on both sides", range.minLimit != TrimLimit.NONE && range.maxLimit != TrimLimit.NONE)

        for (inside in listOf(range.minSourceUs, range.maxSourceUs)) {
            val outcome = TimelineEditor(project).execute(TrimClip(clipId, edge, inside))
            assertTrue("$name should accept $inside but got $outcome", outcome is EditOutcome.Applied)
        }
        assertRefused(project, clipId, edge, range.minSourceUs - 1L, range.minLimit, name)
        assertRefused(project, clipId, edge, range.maxSourceUs + 1L, range.maxLimit, name)
    }

    private fun assertRefused(project: Project, clipId: String, edge: TrimEdge, value: Long, limit: TrimLimit, name: String) {
        val outcome = TimelineEditor(project).execute(TrimClip(clipId, edge, value))
        assertTrue("$name should refuse $value but got $outcome", outcome is EditOutcome.Rejected)
        val rejection = (outcome as EditOutcome.Rejected).rejection
        val matches = when (limit) {
            TrimLimit.SOURCE -> rejection is Rejection.OutOfSourceRange
            TrimLimit.NEIGHBOR -> rejection is Rejection.Overlap || rejection is Rejection.InvalidArgument
            TrimLimit.MIN_DURATION -> rejection is Rejection.MinDuration
            // When the cap coincides with the end of the source the bound is reported as the cap, but TrimClip checks the source first.
            TrimLimit.DURATION_CAP -> rejection is Rejection.DurationCapExceeded || rejection is Rejection.OutOfSourceRange
            TrimLimit.NONE -> false
        }
        assertTrue("$name: $limit should explain $value with a matching rejection, got $rejection", matches)
    }
}
