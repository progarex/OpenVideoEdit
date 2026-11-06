package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.gclip

class TimelineTextTest {
    @Test
    fun spokenDurationRoundsToTenthsThenMinutes() {
        assertEquals("0 seconds", TimelineText.spokenDuration(0L))
        assertEquals("0 seconds", TimelineText.spokenDuration(-5 * SEC))
        assertEquals("2.5 seconds", TimelineText.spokenDuration(2_500_000L))
        assertEquals("1 second", TimelineText.spokenDuration(SEC))
        assertEquals("59.9 seconds", TimelineText.spokenDuration(59_940_000L))
        assertEquals("1 minute", TimelineText.spokenDuration(59_960_000L))
        assertEquals("1 minute 5 seconds", TimelineText.spokenDuration(65 * SEC))
        assertEquals("2 minutes", TimelineText.spokenDuration(120 * SEC))
        assertEquals("60 minutes", TimelineText.spokenDuration(3_600 * SEC))
    }

    @Test
    fun speedLabelDropsTrailingZeroes() {
        assertEquals("2\u00D7", TimelineText.speedLabel(2f))
        assertEquals("0.5\u00D7", TimelineText.speedLabel(0.5f))
        assertEquals("1.25\u00D7", TimelineText.speedLabel(1.25f))
        assertTrue(TimelineText.isNormalSpeed(1f))
        assertTrue(TimelineText.isNormalSpeed(1.004f))
        assertFalse(TimelineText.isNormalSpeed(1.01f))
    }

    @Test
    fun clipTitleFallsBackFromTextToLabelToFileName() {
        assertEquals("Hello", TimelineText.clipTitle(textClip("t", 0L, SEC, "Hello")))
        assertEquals("First line", TimelineText.clipTitle(textClip("t", 0L, SEC, "\n  First line \nSecond")))
        assertEquals("Beach", TimelineText.clipTitle(videoClip("v", 0L, SEC, label = "Beach")))
        assertEquals("v.mp4", TimelineText.clipTitle(videoClip("v", 0L, SEC, label = "")))
    }

    @Test
    fun longTitlesAreCutWithAnEllipsis() {
        val title = TimelineText.clipTitle(videoClip("v", 0L, SEC, label = "x".repeat(50)))
        assertEquals(40, title.length)
        assertTrue(title.endsWith("\u2026"))
        assertEquals("x".repeat(40), TimelineText.clipTitle(videoClip("v", 0L, SEC, label = "x".repeat(40))))
    }

    @Test
    fun clipDescriptionReadsKindTitleTimingAndFlags() {
        val clip = videoClip("beach", 12 * SEC, 5_500_000L, speed = 2f, label = "Beach").copy(muted = true)
        assertEquals(
            "Video clip, Beach, starts at 12 seconds, length 5.5 seconds, 2\u00D7 speed, muted",
            TimelineText.clipDescription(TrackType.VIDEO, clip, trackLocked = false, sourceMissing = false),
        )
        assertEquals(
            "Overlay clip, Beach, starts at 12 seconds, length 5.5 seconds, 2\u00D7 speed, muted, track locked, source file missing",
            TimelineText.clipDescription(TrackType.OVERLAY_VIDEO, clip, trackLocked = true, sourceMissing = true),
        )
        assertEquals(
            "Text clip, Hello, starts at 0 seconds, length 1 second",
            TimelineText.clipDescription(TrackType.TEXT, textClip("t", 0L, SEC), trackLocked = false, sourceMissing = false),
        )
    }

    @Test
    fun graphicClipsSaySticker_orPictureForAnImportedPhoto() {
        val sticker = gclip("s", 0L, 3 * SEC).copy(label = "")
        assertEquals("Hello", TimelineText.clipTitle(sticker))
        assertEquals(
            "Sticker clip, Hello, starts at 0 seconds, length 3 seconds",
            TimelineText.clipDescription(TrackType.GRAPHIC, sticker, trackLocked = false, sourceMissing = false),
        )
        val picture = sticker.copy(
            label = "beach.jpg",
            graphic = GraphicContent(kind = GraphicKind.PICTURE, uri = "content://media/1", widthPx = 1200, heightPx = 800),
        )
        assertEquals(
            "Picture clip, beach.jpg, starts at 0 seconds, length 3 seconds, source file missing",
            TimelineText.clipDescription(TrackType.GRAPHIC, picture, trackLocked = false, sourceMissing = true),
        )
    }

    @Test
    fun trackNamesFollowZIndexRankWithinEachType() {
        val project = projectOf(
            mainTrack(),
            track("ov-b", TrackType.OVERLAY_VIDEO, 2),
            track("ov-a", TrackType.OVERLAY_VIDEO, 1),
            track("tx", TrackType.TEXT, 3, name = "  Intro  "),
        )
        assertEquals("Overlay 1", TrackNaming.displayName(project, project.track("ov-a")!!))
        assertEquals("Overlay 2", TrackNaming.displayName(project, project.track("ov-b")!!))
        assertEquals("Intro", TrackNaming.displayName(project, project.track("tx")!!))
        assertEquals("Main", TrackNaming.displayName(project, project.mainTrack))
    }

    @Test
    fun trackDescriptionNamesTypeAndFlags() {
        val project = projectOf(
            mainTrack(),
            track("au1", TrackType.AUDIO, 0),
            track("au2", TrackType.AUDIO, 1, muted = true, locked = true),
            track("voice", TrackType.AUDIO, 2, name = "Narration"),
            track("tx", TrackType.TEXT, 3, muted = true, hidden = true),
            track("ov", TrackType.OVERLAY_VIDEO, 4, hidden = true, solo = true),
        )
        assertEquals("Main video track", TimelineText.trackDescription(project, project.mainTrack))
        assertEquals("Audio 2 track, muted, locked", TimelineText.trackDescription(project, project.track("au2")!!))
        assertEquals("Narration, audio track", TimelineText.trackDescription(project, project.track("voice")!!))
        assertEquals("Text 1 track, hidden", TimelineText.trackDescription(project, project.track("tx")!!))
        assertEquals("Overlay 1 track, solo, hidden", TimelineText.trackDescription(project, project.track("ov")!!))
    }

    @Test
    fun playheadDescriptionIncludesTheTotal() {
        assertEquals(
            "Playhead at 12.3 seconds of 1 minute 5 seconds",
            TimelineText.playheadDescription(12_300_000L, 65 * SEC),
        )
    }

    @Test
    fun remainingTimeCountsDownAndIsFlaggedWhenLow() {
        assertEquals("58:37 left", TimelineText.remainingLabel((58 * 60 + 37) * SEC))
        assertEquals("0:01 left", TimelineText.remainingLabel(SEC))
        assertEquals("Limit reached", TimelineText.remainingLabel(0L))
        assertEquals("Limit reached", TimelineText.remainingLabel(-SEC))
        assertEquals("37 seconds left", TimelineText.remainingSpoken(37 * SEC))
        assertEquals("1 minute 5 seconds left", TimelineText.remainingSpoken(65 * SEC))
        assertEquals("The 60 minute project limit is reached", TimelineText.remainingSpoken(0L))
        assertTrue(TimelineText.isRemainingLow(60 * SEC))
        assertFalse(TimelineText.isRemainingLow(60 * SEC + 1L))
    }

    @Test
    fun readoutDescriptionCombinesPositionTotalAndRemaining() {
        assertEquals(
            "Position 12.3 seconds of 1 minute 5 seconds, 58 minutes 55 seconds left",
            TimelineText.readoutDescription(12_300_000L, 65 * SEC, 3_535 * SEC),
        )
    }
}
