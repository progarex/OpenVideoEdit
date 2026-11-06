package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform

class PreviewSemanticsTest {
    private val canvas = Rect(0f, 0f, 1280f, 720f)
    private val half = ElementBox(0.5f, 0.5f)

    private fun media(name: String = "") =
        MediaInfo(uri = "content://media/1", durationUs = 10_000_000L, width = 1920, height = 1080, displayName = name)

    private fun clip(id: String, label: String = "", media: MediaInfo? = media(), text: TextContent? = null) =
        Clip(id = id, media = media, startInTimelineUs = 0L, sourceInUs = 0L, sourceOutUs = 10_000_000L, text = text, label = label)

    private fun track(id: String, type: TrackType, zIndex: Int, vararg clips: Clip, hidden: Boolean = false, locked: Boolean = false) =
        Track(id = id, type = type, zIndex = zIndex, hidden = hidden, locked = locked, clips = clips.toList())

    private fun project(vararg tracks: Track, aspect: AspectRatio = AspectRatio.R16_9) =
        Project(id = "p", aspectRatio = aspect, tracks = tracks.toList())

    // ---- canvas --------------------------------------------------------------------------------------------------

    @Test
    fun canvasDescription_emptyProject() {
        assertEquals("Preview, 16:9, empty", canvasDescription(Project(id = "p")))
    }

    @Test
    fun canvasDescription_countsLayersWithSingularAndPlural() {
        val one = project(track("main", TrackType.VIDEO, 0, clip("a")))
        assertEquals("Preview, 16:9, 1 layer", canvasDescription(one))

        val two = project(track("main", TrackType.VIDEO, 0, clip("a")), track("o", TrackType.OVERLAY_VIDEO, 1, clip("b")))
        assertEquals("Preview, 16:9, 2 layers", canvasDescription(two))
    }

    @Test
    fun canvasDescription_mentionsHiddenLayers() {
        val project = project(
            track("main", TrackType.VIDEO, 0, clip("a")),
            track("o", TrackType.OVERLAY_VIDEO, 1, clip("b"), clip("c"), hidden = true),
        )
        assertEquals("Preview, 16:9, 3 layers, 2 hidden", canvasDescription(project))
    }

    @Test
    fun canvasDescription_audioOnlyProjectHasNoPicture() {
        val project = project(track("main", TrackType.VIDEO, 0), track("a", TrackType.AUDIO, 0, clip("m")))
        assertEquals("Preview, 16:9, empty", canvasDescription(project))
    }

    @Test
    fun canvasDescription_usesTheCanvasAspectLabel() {
        assertEquals("Preview, 9:16, empty", canvasDescription(Project(id = "p", aspectRatio = AspectRatio.R9_16)))
    }

    // ---- selected layer ------------------------------------------------------------------------------------------

    @Test
    fun layerDescription_namesTheKindAndTheMediaFile() {
        val clip = clip("a", media = media("Beach.mp4"))
        val main = SelectedClip(track("main", TrackType.VIDEO, 0, clip), clip)
        assertEquals("Selected main video layer, Beach.mp4", layerDescription(main))
    }

    @Test
    fun layerDescription_prefersTheClipLabel() {
        val clip = clip("a", label = "Logo", media = media("logo_final_v3.mov"))
        val overlay = SelectedClip(track("o", TrackType.OVERLAY_VIDEO, 1, clip), clip)
        assertEquals("Selected overlay layer, Logo", layerDescription(overlay))
    }

    @Test
    fun layerDescription_quotesTheTitleTextWithCollapsedWhitespace() {
        val clip = clip("t", media = null, text = TextContent(text = "  Hello \n  world  "))
        val title = SelectedClip(track("t", TrackType.TEXT, 100, clip), clip)
        assertEquals("Selected title layer, Hello world", layerDescription(title))
    }

    @Test
    fun layerDescription_truncatesLongTitles() {
        val clip = clip("t", media = null, text = TextContent(text = "a".repeat(60)))
        val title = SelectedClip(track("t", TrackType.TEXT, 100, clip), clip)
        assertEquals("Selected title layer, ${"a".repeat(40)}…", layerDescription(title))
    }

    @Test
    fun layerDescription_skipsAnEmptyName() {
        val noName = clip("a", media = media(""))
        assertEquals("Selected main video layer", layerDescription(SelectedClip(track("main", TrackType.VIDEO, 0, noName), noName)))

        val blankText = clip("t", media = null, text = TextContent(text = "   "))
        assertEquals("Selected title layer", layerDescription(SelectedClip(track("t", TrackType.TEXT, 100, blankText), blankText)))
    }

    @Test
    fun layerDescription_saysWhenTheLayerIsLocked() {
        val clip = clip("a", media = media("Beach.mp4"))
        val locked = SelectedClip(track("main", TrackType.VIDEO, 0, clip, locked = true), clip)
        assertEquals("Selected main video layer, Beach.mp4, locked", layerDescription(locked))
    }

    // ---- transform in words --------------------------------------------------------------------------------------

    @Test
    fun transformState_identityIsCenteredAndUpright() {
        assertEquals("centered, scale 100%, upright", transformStateDescription(Transform()))
    }

    @Test
    fun transformState_describesPositionScaleAndTurn() {
        val state = transformStateDescription(Transform(x = 0.12f, y = -0.04f, scale = 1.2f, rotationDegrees = 15f))
        assertEquals("12% right, 4% up, scale 120%, rotated 15 degrees clockwise", state)
    }

    @Test
    fun transformState_handlesNegativeTurnsAndOneCenteredAxis() {
        assertEquals(
            "30% left, centered vertically, scale 100%, rotated 1 degree counterclockwise",
            transformStateDescription(Transform(x = -0.3f, rotationDegrees = -1f)),
        )
        assertEquals(
            "centered horizontally, 50% down, scale 100%, upright",
            transformStateDescription(Transform(x = 0.004f, y = 0.5f)),
        )
    }

    // ---- accessibility actions -----------------------------------------------------------------------------------

    @Test
    fun actions_areNamedAndUnique() {
        val labels = TransformAction.entries.map { it.label }
        assertEquals(9, labels.size)
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(labels.all { it.isNotBlank() })
    }

    @Test
    fun actions_moveInFivePercentSteps() {
        val start = Transform()
        assertEquals(-0.05f, TransformAction.MOVE_LEFT.applyTo(start, half, canvas).x, 1e-6f)
        assertEquals(0.05f, TransformAction.MOVE_RIGHT.applyTo(start, half, canvas).x, 1e-6f)
        assertEquals(-0.05f, TransformAction.MOVE_UP.applyTo(start, half, canvas).y, 1e-6f)
        assertEquals(0.05f, TransformAction.MOVE_DOWN.applyTo(start, half, canvas).y, 1e-6f)
        assertEquals(0f, TransformAction.MOVE_LEFT.applyTo(start, half, canvas).y, 0f)
    }

    @Test
    fun actions_scaleByTenPercentAndBack() {
        val start = Transform()
        assertEquals(1.1f, TransformAction.SCALE_UP.applyTo(start, half, canvas).scale, 1e-3f)
        assertEquals(0.909f, TransformAction.SCALE_DOWN.applyTo(start, half, canvas).scale, 1e-3f)
    }

    @Test
    fun actions_stayInsideTheScaleRange() {
        val smallest = Transform(scale = Transform.MIN_SCALE)
        assertEquals(smallest, TransformAction.SCALE_DOWN.applyTo(smallest, half, canvas))
        val largest = Transform(scale = Transform.MAX_SCALE)
        assertEquals(largest, TransformAction.SCALE_UP.applyTo(largest, half, canvas))
    }

    @Test
    fun actions_rotateInFifteenDegreeSteps_andComeBackAroundAfterAFullTurn() {
        assertEquals(15f, TransformAction.ROTATE_CLOCKWISE.applyTo(Transform(), half, canvas).rotationDegrees, 1e-3f)
        assertEquals(-15f, TransformAction.ROTATE_COUNTERCLOCKWISE.applyTo(Transform(), half, canvas).rotationDegrees, 1e-3f)

        var transform = Transform()
        repeat(24) { transform = TransformAction.ROTATE_CLOCKWISE.applyTo(transform, half, canvas) }
        assertEquals(Transform(), transform)
    }

    @Test
    fun actions_reportNoChangeAtTheEdgeLimit() {
        // 8% of a half-canvas-wide element must stay visible, so x can never pass 0.71.
        val atLimit = Transform(x = 0.71f)
        assertEquals(atLimit, TransformAction.MOVE_RIGHT.applyTo(atLimit, half, canvas))
        assertNotEquals(atLimit, TransformAction.MOVE_LEFT.applyTo(atLimit, half, canvas))
    }

    @Test
    fun reset_restoresPlacementButKeepsOpacityAndFlips() {
        val messy = Transform(x = 0.3f, y = -0.2f, scale = 2.5f, rotationDegrees = 40f, opacity = 0.5f, flipHorizontal = true)
        val reset = TransformAction.RESET.applyTo(messy, half, canvas)
        assertEquals(Transform(opacity = 0.5f, flipHorizontal = true), reset)
    }
}
