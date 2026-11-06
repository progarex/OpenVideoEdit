package org.libreframe.app.studio.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.EditorPanel
import org.libreframe.app.studio.ui.panels.panelBlocker
import org.libreframe.app.studio.ui.panels.title

private const val S = StudioLimits.US_PER_SECOND

private fun media(id: String, hasAudio: Boolean = true, hasVideo: Boolean = true) = MediaInfo(
    uri = "content://media/$id",
    displayName = "$id.mp4",
    durationUs = 10 * S,
    width = 1920,
    height = 1080,
    hasVideo = hasVideo,
    hasAudio = hasAudio,
)

private fun clip(id: String, media: MediaInfo? = media(id), text: TextContent? = null) = Clip(
    id = id,
    media = media,
    startInTimelineUs = 0L,
    sourceInUs = 0L,
    sourceOutUs = 10 * S,
    text = text,
)

private fun track(type: TrackType) = Track("t-$type", type, 0, type.name)

private val videoOnMain = clip("v") to track(TrackType.VIDEO)
private val silentVideo = clip("s", media("s", hasAudio = false)) to track(TrackType.VIDEO)
private val overlay = clip("o") to track(TrackType.OVERLAY_VIDEO)
private val caption = clip("t", media = null, text = TextContent()) to track(TrackType.TEXT)
private val music = clip("m", media("m", hasVideo = false)) to track(TrackType.AUDIO)
private val silentMusic = clip("n", media("n", hasAudio = false, hasVideo = false)) to track(TrackType.AUDIO)

private val visualPanels = listOf(EditorPanel.COLOR, EditorPanel.FILTERS, EditorPanel.CROP, EditorPanel.OPACITY, EditorPanel.BLEND)

private fun blocker(panel: EditorPanel, target: Pair<Clip, Track>?) = panelBlocker(panel, target?.first, target?.second)

class PanelBlockerTest {
    @Test
    fun canvasNeverNeedsAClip() {
        assertNull(blocker(EditorPanel.CANVAS, null))
        assertNull(blocker(EditorPanel.CANVAS, caption))
        assertNull(blocker(EditorPanel.CANVAS, music))
    }

    @Test
    fun textPanelsNeedATextClip() {
        listOf(EditorPanel.TEXT_EDITOR, EditorPanel.TEXT_ANIMATION).forEach { panel ->
            assertNull("$panel", blocker(panel, caption))
            assertEquals("$panel", "Select a text clip on the timeline to edit it.", blocker(panel, videoOnMain))
            assertNotNull("$panel", blocker(panel, null))
            assertNotNull("$panel", blocker(panel, music))
        }
    }

    @Test
    fun pictureAdjustmentsNeedAVideoOrOverlayClip() {
        visualPanels.forEach { panel ->
            assertNull("$panel", blocker(panel, videoOnMain))
            assertNull("$panel", blocker(panel, overlay))
            assertNull("$panel", blocker(panel, silentVideo))
            val message = "Select a video or overlay clip on the timeline."
            assertEquals("$panel", message, blocker(panel, null))
            assertEquals("$panel", message, blocker(panel, caption))
            assertEquals("$panel", message, blocker(panel, music))
        }
    }

    @Test
    fun speedAppliesToAnyNonTextClip() {
        assertNull(blocker(EditorPanel.SPEED, videoOnMain))
        assertNull(blocker(EditorPanel.SPEED, overlay))
        assertNull(blocker(EditorPanel.SPEED, music))
        assertNotNull(blocker(EditorPanel.SPEED, caption))
        assertNotNull(blocker(EditorPanel.SPEED, null))
    }

    @Test
    fun volumeAndFadeNeedAudio() {
        listOf(EditorPanel.VOLUME, EditorPanel.FADE).forEach { panel ->
            assertNull("$panel", blocker(panel, videoOnMain))
            assertNull("$panel", blocker(panel, overlay))
            assertNull("$panel", blocker(panel, music))
            assertEquals("$panel", "This clip has no audio.", blocker(panel, silentVideo))
            assertEquals("$panel", "Select a video or audio clip on the timeline.", blocker(panel, caption))
            assertEquals("$panel", "Select a video or audio clip on the timeline.", blocker(panel, null))
        }
    }

    @Test
    fun anAudioTrackClipCountsAsHavingAudio() {
        assertNull(blocker(EditorPanel.VOLUME, silentMusic))
    }

    @Test
    fun everyPanelHasADistinctNonBlankTitle() {
        val titles = EditorPanel.entries.map { it.title() }
        assertTrue(titles.all { it.isNotBlank() })
        assertEquals(titles.size, titles.toSet().size)
    }
}
