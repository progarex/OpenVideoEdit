package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.aclip
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.main
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Transform

class SplitClipTest {
    private val min = StudioLimits.MIN_CLIP_DURATION_US

    /** Everything except the fields a split is allowed to change must be identical on both halves. */
    private fun Clip.sameSettingsAs(other: Clip) =
        copy(id = "", startInTimelineUs = 0L, sourceInUs = 0L, sourceOutUs = 0L, fadeInUs = 0L, fadeOutUs = 0L) ==
            other.copy(id = "", startInTimelineUs = 0L, sourceInUs = 0L, sourceOutUs = 0L, fadeInUs = 0L, fadeOutUs = 0L)

    @Test
    fun splitsTheMainTrackIntoTwoContiguousClipsWithoutMovingTheRest() {
        val project = project(listOf(vclip("a", 0, 10 * SEC, srcInUs = 5 * SEC), vclip("b", 10 * SEC, 5 * SEC)))
        val after = project.ok(SplitClip("a", 4 * SEC, "a2"))

        assertEquals(listOf("a", "a2", "b"), after.main.clips.map { it.id })
        val first = after.clip("a")!!
        val second = after.clip("a2")!!
        assertEquals(0L, first.startInTimelineUs)
        assertEquals(9 * SEC, first.sourceOutUs)
        assertEquals(4 * SEC, first.durationUs)
        assertEquals(4 * SEC, second.startInTimelineUs)
        assertEquals(9 * SEC, second.sourceInUs)
        assertEquals(15 * SEC, second.sourceOutUs)
        assertEquals(10 * SEC, after.clip("b")!!.startInTimelineUs)
        assertEquals(project.totalDurationUs, after.totalDurationUs)
    }

    @Test
    fun splitsClipsOnEveryTrackType() {
        val project = project(
            listOf(vclip("v", 0, 10 * SEC)),
            overlay("o", 1, vclip("ov", 2 * SEC, 8 * SEC)),
            audio("au", 0, aclip("ac", 1 * SEC, 6 * SEC)),
            titles("tt", 1000, tclip("tx", 3 * SEC, 5 * SEC)),
        )
        var after = project
        for ((clipId, at) in listOf("v" to 5 * SEC, "ov" to 6 * SEC, "ac" to 4 * SEC, "tx" to 5 * SEC)) {
            after = after.ok(SplitClip(clipId, at, "$clipId-2"))
        }
        assertEquals(listOf("v", "v-2"), after.clipIdsOf("main"))
        assertEquals(listOf("ov", "ov-2"), after.clipIdsOf("o"))
        assertEquals(listOf("ac", "ac-2"), after.clipIdsOf("au"))
        assertEquals(listOf("tx", "tx-2"), after.clipIdsOf("tt"))
        for (clipId in listOf("v", "ov", "ac", "tx")) {
            val first = after.clip(clipId)!!
            val second = after.clip("$clipId-2")!!
            assertEquals(first.endInTimelineUs, second.startInTimelineUs)
            assertEquals(project.clip(clipId)!!.endInTimelineUs, second.endInTimelineUs)
        }
    }

    private fun Project.clipIdsOf(trackId: String) = track(trackId)!!.clips.map { it.id }

    @Test
    fun bothHalvesKeepEveryProperty() {
        val styled = vclip("a", 0, 10 * SEC, srcInUs = 2 * SEC, speed = 2f, media = media(durationUs = 40 * SEC)).copy(
            transform = Transform(x = 0.1f, y = -0.2f, scale = 0.6f, rotationDegrees = 15f, opacity = 0.5f, flipHorizontal = true, crop = CropRect(0.1f, 0f, 0.9f, 1f)),
            volume = 1.5f,
            muted = true,
            effects = ClipEffects(adjustments = ColorAdjustments(brightness = 0.2f, contrast = 0.1f)),
            blendMode = BlendMode.SCREEN,
            label = "Beach",
        )
        val after = project(listOf(styled)).ok(SplitClip("a", 4 * SEC, "a2"))
        val first = after.clip("a")!!
        val second = after.clip("a2")!!
        assertTrue(first.sameSettingsAs(styled))
        assertTrue(second.sameSettingsAs(styled))
        assertEquals(2f, second.speed, 0f)
        assertEquals(styled.sourceUri, second.sourceUri)
    }

    @Test
    fun textHalvesKeepTheTextAndStayNormalised() {
        val content = TextContent(text = "Hello", bold = true)
        val project = project(emptyList(), titles("tt", 1000, tclip("t", 2 * SEC, 6 * SEC, content)))
        val after = project.ok(SplitClip("t", 5 * SEC, "t2"))
        val first = after.clip("t")!!
        val second = after.clip("t2")!!
        assertEquals(content, first.text)
        assertEquals(content, second.text)
        assertEquals(0L to 3 * SEC, first.sourceInUs to first.sourceOutUs)
        assertEquals(0L to 3 * SEC, second.sourceInUs to second.sourceOutUs)
        assertEquals(5 * SEC, second.startInTimelineUs)
        assertEquals(8 * SEC, second.endInTimelineUs)
    }

    @Test
    fun fadeInStaysOnTheFirstHalfAndFadeOutOnTheSecond() {
        val faded = vclip("a", 0, 10 * SEC).copy(fadeInUs = 2 * SEC, fadeOutUs = 3 * SEC)
        val after = project(listOf(faded)).ok(SplitClip("a", 5 * SEC, "a2"))
        assertEquals(2 * SEC to 0L, after.clip("a")!!.fadeInUs to after.clip("a")!!.fadeOutUs)
        assertEquals(0L to 3 * SEC, after.clip("a2")!!.fadeInUs to after.clip("a2")!!.fadeOutUs)
    }

    @Test
    fun aFadeIsShortenedWhenItsHalfIsShorter() {
        val faded = vclip("a", 0, 10 * SEC).copy(fadeInUs = 6 * SEC, fadeOutUs = 6 * SEC)
        val after = project(listOf(faded)).ok(SplitClip("a", 3 * SEC, "a2"))
        assertTrue(after.clip("a")!!.fadeInUs + after.clip("a")!!.fadeOutUs <= after.clip("a")!!.durationUs)
        assertTrue(after.clip("a2")!!.fadeInUs + after.clip("a2")!!.fadeOutUs <= after.clip("a2")!!.durationUs)
        assertEquals(3 * SEC, after.clip("a")!!.fadeInUs)
        assertEquals(6 * SEC, after.clip("a2")!!.fadeOutUs)
    }

    @Test
    fun bothHalvesMustBeAtLeastTheMinimumDuration() {
        val project = project(listOf(vclip("a", 0, 10 * SEC)))
        assertEquals(Rejection.SplitOutsideClip, project.rejection(SplitClip("a", min - 1, "a2")))
        assertEquals(min, project.ok(SplitClip("a", min, "a2")).clip("a")!!.durationUs)
        assertEquals(Rejection.SplitOutsideClip, project.rejection(SplitClip("a", 10 * SEC - min + 1, "a2")))
        assertEquals(min, project.ok(SplitClip("a", 10 * SEC - min, "a2")).clip("a2")!!.durationUs)
    }

    @Test
    fun rejectsSplitsOutsideTheClipOrOnItsEdges() {
        val project = project(listOf(vclip("a", 2 * SEC, 10 * SEC)))
        for (at in listOf(0L, 2 * SEC, 12 * SEC, 13 * SEC)) {
            assertEquals("at $at", Rejection.SplitOutsideClip, project.rejection(SplitClip("a", at, "a2")))
        }
    }

    @Test
    fun rejectsLockedTracksMissingClipsAndReusedIds() {
        val locked = project(emptyList(), overlay("o", 1, vclip("ov", 0, 10 * SEC), locked = true))
        assertTrue(locked.rejection(SplitClip("ov", 5 * SEC, "x")) is Rejection.TrackLocked)
        val project = project(listOf(vclip("a", 0, 10 * SEC)))
        assertEquals(Rejection.ClipNotFound("zzz"), project.rejection(SplitClip("zzz", 5 * SEC, "x")))
        assertTrue(project.rejection(SplitClip("a", 5 * SEC, "a")) is Rejection.InvalidArgument)
    }

    @Test
    fun theHalvesNeverAddUpToMoreThanTheOriginalWhateverTheSpeed() {
        for (speed in listOf(0.3f, 0.7f, 1.7f, 3.3f)) {
            val source = 10_000_001L
            val clip = Clip("a", media(durationUs = 60 * SEC), 0L, 1_234_567L, 1_234_567L + source, speed)
            val original = project(listOf(clip))
            var at = min
            while (at <= clip.durationUs - min) {
                val after = original.ok(SplitClip("a", at, "a2"))
                val first = after.clip("a")!!
                val second = after.clip("a2")!!
                assertTrue("speed $speed at $at", first.durationUs + second.durationUs <= clip.durationUs)
                assertEquals(first.endInTimelineUs, second.startInTimelineUs)
                assertEquals(first.sourceOutUs, clip.timelineToSourceUs(at))
                assertTrue("speed $speed at $at", second.sourceInUs - first.sourceOutUs in 0L..16L)
                assertEquals(clip.sourceOutUs, second.sourceOutUs)
                at += 777_777L
            }
        }
    }

    @Test
    fun theSplitPointMapsThroughTheSpeed() {
        val sped = vclip("a", 0, 10 * SEC, srcInUs = 4 * SEC, speed = 2f, media = media(durationUs = 60 * SEC))
        val after = project(listOf(sped)).ok(SplitClip("a", 3 * SEC, "a2"))
        assertEquals(10 * SEC, after.clip("a")!!.sourceOutUs)
        assertEquals(10 * SEC, after.clip("a2")!!.sourceInUs)
        assertNotEquals(after.clip("a")!!.id, after.clip("a2")!!.id)
    }
}
