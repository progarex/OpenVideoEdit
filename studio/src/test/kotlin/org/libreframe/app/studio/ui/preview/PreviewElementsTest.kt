package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.presentation.Selection

class PreviewElementsTest {
    private val canvas = Rect(0f, 0f, 400f, 225f)
    private val unit = ElementBox(1f, 1f)
    private val everythingFullCanvas: (Clip) -> ElementBox = { unit }

    private fun media(width: Int = 1920, height: Int = 1080, rotation: Int = 0, hasVideo: Boolean = true) =
        MediaInfo(uri = "content://media/1", durationUs = 10_000_000L, width = width, height = height, rotationDegrees = rotation, hasVideo = hasVideo)

    private fun clip(
        id: String,
        startUs: Long = 0L,
        durationUs: Long = 10_000_000L,
        transform: Transform = Transform(),
        media: MediaInfo? = media(),
    ) = Clip(id = id, media = media, startInTimelineUs = startUs, sourceInUs = 0L, sourceOutUs = durationUs, transform = transform)

    private fun track(id: String, type: TrackType, zIndex: Int, vararg clips: Clip, hidden: Boolean = false) =
        Track(id = id, type = type, zIndex = zIndex, hidden = hidden, clips = clips.toList())

    private fun project(vararg tracks: Track) = Project(id = "p", aspectRatio = AspectRatio.R16_9, tracks = tracks.toList())

    // ---- isActiveAt / isShownAt ----------------------------------------------------------------------------------

    @Test
    fun isActiveAt_startIsInclusiveAndEndIsExclusive() {
        val clip = clip("a", startUs = 2_000_000L, durationUs = 3_000_000L)
        assertFalse(isActiveAt(clip, projectEndUs = 20_000_000L, timelineUs = 1_999_999L))
        assertTrue(isActiveAt(clip, 20_000_000L, 2_000_000L))
        assertTrue(isActiveAt(clip, 20_000_000L, 4_999_999L))
        assertFalse(isActiveAt(clip, 20_000_000L, 5_000_000L))
    }

    @Test
    fun isActiveAt_restsOnTheLastFrameAtTheProjectEnd() {
        val last = clip("a", startUs = 0L, durationUs = 5_000_000L)
        assertTrue(isActiveAt(last, projectEndUs = 5_000_000L, timelineUs = 5_000_000L))
        assertFalse(isActiveAt(last, projectEndUs = 9_000_000L, timelineUs = 5_000_000L))
    }

    @Test
    fun isShownAt_requiresVisibleTrackActiveClipAndPicture() {
        val clip = clip("a", durationUs = 5_000_000L)
        val visible = SelectedClip(track("t", TrackType.OVERLAY_VIDEO, 1, clip), clip)
        assertTrue(isShownAt(visible, 5_000_000L, 1_000_000L))
        assertFalse(isShownAt(visible, 5_000_000L, 6_000_000L))
        assertFalse(isShownAt(visible.copy(track = visible.track.copy(hidden = true)), 5_000_000L, 1_000_000L))
        val audioOnly = clip.copy(media = media(hasVideo = false))
        assertFalse(isShownAt(SelectedClip(visible.track, audioOnly), 5_000_000L, 1_000_000L))
    }

    @Test
    fun isShownAt_keepsZeroOpacitySelectedClipsReachable() {
        val clip = clip("a", transform = Transform(opacity = 0f))
        assertTrue(isShownAt(SelectedClip(track("t", TrackType.OVERLAY_VIDEO, 1, clip), clip), 10_000_000L, 1_000_000L))
    }

    // ---- selectedClip --------------------------------------------------------------------------------------------

    @Test
    fun selectedClip_resolvesVisualClipsOnly() {
        val overlay = clip("ov")
        val sound = clip("snd", media = media(hasVideo = false))
        val project = project(
            track("main", TrackType.VIDEO, 0, clip("m")),
            track("o1", TrackType.OVERLAY_VIDEO, 1, overlay),
            track("a1", TrackType.AUDIO, 0, sound),
        )
        assertEquals("o1", selectedClip(project, Selection("o1", "ov"))?.track?.id)
        assertEquals("ov", selectedClip(project, Selection(clipId = "ov"))?.clip?.id)
        assertNull(selectedClip(project, Selection("a1", "snd")))
        assertNull(selectedClip(project, Selection(clipId = "missing")))
        assertNull(selectedClip(project, Selection.None))
    }

    // ---- naturalBoxOf (media path only; titles are measured by studio-media) -----------------------------------

    @Test
    fun naturalBoxOf_usesRotatedDisplayAspectInsideTheCanvas() {
        val portraitByMetadata = clip("p", media = media(width = 1920, height = 1080, rotation = 90))
        val box = naturalBoxOf(portraitByMetadata, AspectRatio.R16_9)
        assertEquals((9f / 16f) / (16f / 9f), box.widthFraction, 1e-4f)
        assertEquals(1f, box.heightFraction, 1e-4f)

        val landscape = naturalBoxOf(clip("l"), AspectRatio.R9_16)
        assertEquals(1f, landscape.widthFraction, 1e-4f)
        assertEquals((9f / 16f) / (16f / 9f), landscape.heightFraction, 1e-4f)
    }

    // ---- pickTopmost ---------------------------------------------------------------------------------------------

    private fun stack(overlayTransform: Transform = Transform(x = 0.25f, scale = 0.5f), overlayHidden: Boolean = false, overlayStartUs: Long = 0L) = project(
        track("main", TrackType.VIDEO, 0, clip("m")),
        track("o1", TrackType.OVERLAY_VIDEO, 1, clip("ov", startUs = overlayStartUs, transform = overlayTransform), hidden = overlayHidden),
        track("a1", TrackType.AUDIO, 0, clip("snd", media = media(hasVideo = false))),
    )

    private fun pick(project: Project, point: Offset, timelineUs: Long = 1_000_000L, minHalfExtent: Float = 0f, natural: (Clip) -> ElementBox = everythingFullCanvas) =
        pickTopmost(project, timelineUs, point, canvas, minHalfExtent, natural)

    @Test
    fun pickTopmost_prefersTheHigherTrack() {
        // The overlay covers x 200..400 (scale 0.5 at +0.25 of a 400 px canvas) and y 56..169.
        assertEquals(Selection("o1", "ov"), pick(stack(), Offset(300f, 112f)))
        assertEquals(Selection("main", "m"), pick(stack(), Offset(50f, 112f)))
    }

    @Test
    fun pickTopmost_textTrackBeatsEveryVideoLayer() {
        val withText = project(
            track("main", TrackType.VIDEO, 0, clip("m")),
            track("o1", TrackType.OVERLAY_VIDEO, 1, clip("ov")),
            track("t1", TrackType.TEXT, 1000, clip("title", media = null)),
        )
        assertEquals(Selection("t1", "title"), pick(withText, Offset(200f, 112f)))
    }

    @Test
    fun pickTopmost_skipsHiddenTracks() {
        assertEquals(Selection("main", "m"), pick(stack(overlayHidden = true), Offset(300f, 112f)))
    }

    @Test
    fun pickTopmost_skipsClipsThatAreNotOnScreenAtThePlayhead() {
        val project = stack(overlayStartUs = 5_000_000L)
        assertEquals(Selection("main", "m"), pick(project, Offset(300f, 112f), timelineUs = 1_000_000L))
        assertEquals(Selection("o1", "ov"), pick(project, Offset(300f, 112f), timelineUs = 6_000_000L))
    }

    @Test
    fun pickTopmost_skipsFullyTransparentClips() {
        assertEquals(Selection("main", "m"), pick(stack(Transform(x = 0.25f, scale = 0.5f, opacity = 0f)), Offset(300f, 112f)))
        assertEquals(Selection("o1", "ov"), pick(stack(Transform(x = 0.25f, scale = 0.5f, opacity = 0.01f)), Offset(300f, 112f)))
    }

    @Test
    fun pickTopmost_ignoresAudioTracksAndMediaWithoutPicture() {
        val onlyAudio = project(track("a1", TrackType.AUDIO, 0, clip("snd", media = media(hasVideo = false))))
        assertNull(pick(onlyAudio, Offset(200f, 112f)))
        val silentPicture = project(track("main", TrackType.VIDEO, 0, clip("m", media = media(hasVideo = false))))
        assertNull(pick(silentPicture, Offset(200f, 112f)))
    }

    @Test
    fun pickTopmost_returnsNullOutsideEveryElement() {
        assertNull(pick(stack(), Offset(-40f, -40f)))
        assertNull(pick(project(track("main", TrackType.VIDEO, 0)), Offset(200f, 112f)))
    }

    @Test
    fun pickTopmost_testsAgainstTheRotatedRectangle() {
        // A 400 x 22.5 bar turned a quarter turn is a vertical bar through the canvas centre.
        val bar = ElementBox(1f, 0.1f)
        val project = project(track("o1", TrackType.OVERLAY_VIDEO, 1, clip("bar", transform = Transform(rotationDegrees = 90f))))
        assertNotNull(pick(project, Offset(200f, 20f), natural = { bar }))
        assertNull(pick(project, Offset(300f, 112f), natural = { bar }))
        val unturned = project(track("o1", TrackType.OVERLAY_VIDEO, 1, clip("bar")))
        assertNull(pick(unturned, Offset(200f, 20f), natural = { bar }))
        assertNotNull(pick(unturned, Offset(300f, 112f), natural = { bar }))
    }

    @Test
    fun pickTopmost_inflatesTinyClipsToTheMinimumTarget() {
        val dot = ElementBox(0.01f, 0.01f)
        val project = project(track("o1", TrackType.OVERLAY_VIDEO, 1, clip("dot")))
        val nearby = Offset(200f + 20f, 112.5f)
        assertNull(pick(project, nearby, minHalfExtent = 0f, natural = { dot }))
        assertEquals(Selection("o1", "dot"), pick(project, nearby, minHalfExtent = 24f, natural = { dot }))
    }

    @Test
    fun pickTopmost_laterClipOnTheSameTrackIsTestedFirst() {
        val overlapping = project(
            track(
                "o1", TrackType.OVERLAY_VIDEO, 1,
                clip("first", startUs = 0L, durationUs = 5_000_000L),
                clip("second", startUs = 5_000_000L, durationUs = 5_000_000L),
            ),
        )
        assertEquals("first", pick(overlapping, Offset(200f, 112f), timelineUs = 4_000_000L)?.clipId)
        assertEquals("second", pick(overlapping, Offset(200f, 112f), timelineUs = 5_000_000L)?.clipId)
    }
}
