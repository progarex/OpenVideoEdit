package org.libreframe.app.studio.ui.preview

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.center
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.height
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.width
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.Selection
import org.libreframe.app.studio.presentation.TrimPreview
import java.util.concurrent.CopyOnWriteArrayList

/** Real touch, semantics and composition behaviour of [PreviewPanel] with no player attached. */
@RunWith(AndroidJUnit4::class)
class PreviewPanelInstrumentedTest {
    @get:Rule
    val rule = createComposeRule()

    private val intents = CopyOnWriteArrayList<EditorIntent>()

    private fun show(state: EditorUiState, thumbnails: ThumbnailProvider = NoThumbnails) {
        val playhead = PlayheadState(PLAYHEAD_US)
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(STAGE_WIDTH, STAGE_HEIGHT)) {
                    PreviewPanel(state, playhead, null, thumbnails, { intent -> intents.add(intent) }, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun selected(locked: Boolean = false) =
        EditorUiState(project = project(locked), selection = Selection(OVERLAY_TRACK, OVERLAY_CLIP))

    private fun canvas() = rule.onNodeWithContentDescription(CANVAS_DESCRIPTION)

    private fun dragAcrossTheCanvas() {
        canvas().performTouchInput { swipe(center, center + Offset(width * 0.2f, height * 0.2f), durationMillis = 300L) }
        rule.waitForIdle()
    }

    @Test
    fun dragStreamsLiveUpdatesAndCommitsExactlyOneEditAtTheEnd() {
        show(selected())
        dragAcrossTheCanvas()

        val all = intents.toList()
        val live = all.filterIsInstance<EditorIntent.LiveUpdate>()
        val edits = all.filterIsInstance<EditorIntent.Edit>()
        assertTrue("expected several live frames, got ${live.size}", live.size >= 3)
        assertTrue(live.all { it.clipId == OVERLAY_CLIP && it.params?.transform != null })
        assertEquals(1, edits.size)
        assertTrue("the commit must be the last intent: $all", all.last() is EditorIntent.Edit)

        val commit = edits.single().command as SetClipTransform
        assertEquals(OVERLAY_CLIP, commit.clipId)
        assertNull(commit.mergeKey)
        assertTrue("x=${commit.transform.x}", commit.transform.x in 0.1f..0.3f)
        assertTrue("y=${commit.transform.y}", commit.transform.y in 0.1f..0.3f)
        assertEquals(0.5f, commit.transform.scale, 1e-4f)
        assertEquals(0f, commit.transform.rotationDegrees, 1e-3f)
        assertEquals(live.last().params?.transform, commit.transform)
    }

    @Test
    fun draggingALockedLayerCommitsOneUnchangedEditAndNoLiveFrames() {
        show(selected(locked = true))
        dragAcrossTheCanvas()

        val command = (intents.single() as EditorIntent.Edit).command as SetClipTransform
        assertEquals(Transform(scale = 0.5f), command.transform)
        assertNull(command.mergeKey)
    }

    @Test
    fun tapSelectsTheTopmostClipUnderTheFinger() {
        show(EditorUiState(project = project()))
        canvas().performTouchInput { click(center) }
        rule.waitForIdle()
        canvas().performTouchInput { click(Offset(width * 0.06f, height * 0.06f)) }
        rule.waitForIdle()

        assertEquals(
            listOf<EditorIntent>(
                EditorIntent.SelectClip(OVERLAY_TRACK, OVERLAY_CLIP),
                EditorIntent.SelectClip(Project.MAIN_TRACK_ID, MAIN_CLIP),
            ),
            intents.toList(),
        )
    }

    @Test
    fun tapOnTheSelectedElementKeepsItAndTapOnEmptyStageClearsTheSelection() {
        show(selected())
        canvas().performTouchInput { click(center) }
        rule.waitForIdle()
        assertTrue(intents.isEmpty())

        rule.onRoot().performTouchInput { click(Offset(24f, 24f)) }
        rule.waitForIdle()
        assertEquals(listOf<EditorIntent>(EditorIntent.ClearSelection), intents.toList())
    }

    @Test
    fun selectedElementExposesItsPlacementAndEveryNamedTransformAction() {
        show(selected())
        val semantics = rule.onNodeWithContentDescription("Selected overlay layer").fetchSemanticsNode().config

        assertEquals("centered, scale 50%, upright", semantics.getOrNull(SemanticsProperties.StateDescription))
        val actions = semantics.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(
            listOf(
                "Move left 5%",
                "Move right 5%",
                "Move up 5%",
                "Move down 5%",
                "Scale up 10%",
                "Scale down 10%",
                "Rotate clockwise 15 degrees",
                "Rotate counterclockwise 15 degrees",
                "Reset position, scale and rotation",
            ),
            actions.map { it.label },
        )

        val moveRight = actions.first { it.label == "Move right 5%" }
        assertTrue(rule.runOnIdle { moveRight.action() })
        val command = (intents.single() as EditorIntent.Edit).command as SetClipTransform
        assertEquals("transform:$OVERLAY_CLIP", command.mergeKey)
        assertEquals(0.05f, command.transform.x, 1e-3f)
        assertEquals(0.5f, command.transform.scale, 1e-4f)
    }

    @Test
    fun lockedLayerIsAnnouncedAndOffersNoTransformActions() {
        show(selected(locked = true))
        val semantics = rule.onNodeWithContentDescription("Selected overlay layer, locked").fetchSemanticsNode().config
        assertNull(semantics.getOrNull(SemanticsActions.CustomActions))
    }

    @Test
    fun emptyProjectShowsTheCardAndItsButtonOpensAddMedia() {
        show(EditorUiState(project = Project(id = "p")))
        rule.onNodeWithContentDescription("Preview, 16:9, empty").assertExists()
        rule.onNodeWithText("Your canvas is empty").assertExists()

        rule.onNodeWithText("Add media").performClick()
        rule.waitForIdle()
        assertEquals(listOf<EditorIntent>(EditorIntent.ToggleTool(PrimaryTool.ADD_MEDIA)), intents.toList())
    }

    @Test
    fun emptyProjectButtonLeavesAnAlreadyOpenAddMediaToolAlone() {
        show(EditorUiState(project = Project(id = "p"), expandedTool = PrimaryTool.ADD_MEDIA))
        rule.onNodeWithText("Add media").performClick()
        rule.waitForIdle()
        assertTrue(intents.isEmpty())
    }

    @Test
    fun emptyCardStaysInsideAShortCanvasWithItsPadding() {
        show(EditorUiState(project = Project(id = "p")))
        val padding = with(rule.density) { EMPTY_CARD_PADDING.toPx() }
        val canvas = rule.onNodeWithContentDescription("Preview, 16:9, empty").fetchSemanticsNode().boundsInRoot
        val title = rule.onNodeWithText("Your canvas is empty").fetchSemanticsNode().boundsInRoot
        val button = rule.onNodeWithText("Add media").fetchSemanticsNode().boundsInRoot

        assertTrue("title ${title.top} canvas ${canvas.top}", title.top >= canvas.top + padding)
        assertTrue("button ${button.bottom} canvas ${canvas.bottom}", button.bottom <= canvas.bottom - padding)
    }

    @Test
    fun trimPreviewLoadsTheExactFrameHidesTheHandlesAndSuspendsTransformGestures() {
        val thumbnails = RecordingThumbnails()
        show(selected().copy(trimPreview = TrimPreview(SOURCE_URI, TRIM_SOURCE_US)), thumbnails)
        rule.waitUntil(timeoutMillis = 5_000L) { thumbnails.loads.isNotEmpty() }

        val request = thumbnails.loads.first()
        assertEquals(SOURCE_URI, request.uri)
        assertEquals(TRIM_SOURCE_US, request.timeUs)
        assertTrue(request.exact)
        assertTrue("heightPx=${request.heightPx}", request.heightPx in 8..720 && request.heightPx % 8 == 0)
        rule.onNodeWithContentDescription("Trimming: live frame from the source video").assertExists()
        rule.onNode(hasContentDescription("Selected", substring = true)).assertDoesNotExist()

        dragAcrossTheCanvas()
        assertTrue(intents.isEmpty())
    }

    private class LoadRequest(val uri: String, val timeUs: Long, val heightPx: Int, val exact: Boolean)

    private class RecordingThumbnails : ThumbnailProvider {
        val loads = CopyOnWriteArrayList<LoadRequest>()

        override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? = null

        override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? {
            loads.add(LoadRequest(uri, timeUs, heightPx, exact))
            return Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        }
    }

    private object NoThumbnails : ThumbnailProvider {
        override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? = null

        override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? = null
    }

    private companion object {
        val STAGE_WIDTH = 360.dp
        val STAGE_HEIGHT = 640.dp
        val EMPTY_CARD_PADDING = 20.dp
        const val PLAYHEAD_US = 1_000_000L
        const val TRIM_SOURCE_US = 2_500_000L
        const val SOURCE_URI = "content://media/1"
        const val OVERLAY_TRACK = "o1"
        const val OVERLAY_CLIP = "ov"
        const val MAIN_CLIP = "m1"
        const val CANVAS_DESCRIPTION = "Preview, 16:9, 2 layers"

        fun clip(id: String, transform: Transform = Transform()) = Clip(
            id = id,
            media = MediaInfo(uri = SOURCE_URI, durationUs = 10_000_000L, width = 1920, height = 1080),
            startInTimelineUs = 0L,
            sourceInUs = 0L,
            sourceOutUs = 10_000_000L,
            transform = transform,
        )

        fun project(overlayLocked: Boolean = false) = Project(
            id = "p",
            tracks = listOf(
                Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, zIndex = 0, clips = listOf(clip(MAIN_CLIP))),
                Track(
                    OVERLAY_TRACK,
                    TrackType.OVERLAY_VIDEO,
                    zIndex = 1,
                    locked = overlayLocked,
                    clips = listOf(clip(OVERLAY_CLIP, Transform(scale = 0.5f))),
                ),
            ),
        )
    }
}
