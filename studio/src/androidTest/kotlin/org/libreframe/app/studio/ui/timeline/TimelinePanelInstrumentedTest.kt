package org.libreframe.app.studio.ui.timeline

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.center
import androidx.compose.ui.test.centerX
import androidx.compose.ui.test.centerY
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.width
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.presentation.DragPhase
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.Selection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Real touch, semantics and media-window behaviour of [TimelinePanel] without a ViewModel: the intents it emits are
 * recorded, never applied, so every test starts from the same project and a playhead that only the test moves.
 */
@RunWith(AndroidJUnit4::class)
class TimelinePanelInstrumentedTest {
    @get:Rule
    val rule = createComposeRule()

    private val intents = CopyOnWriteArrayList<EditorIntent>()
    private val thumbnails = RecordingThumbnails()
    private val waveforms = RecordingWaveforms()
    private val screenDensity = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
    private var state by mutableStateOf(EditorUiState(project = project()))
    private var playhead = PlayheadState(PLAYHEAD_US)

    private fun show(initial: EditorUiState = EditorUiState(project = project())) {
        state = initial
        playhead = PlayheadState(PLAYHEAD_US)
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(PANEL_WIDTH, PANEL_HEIGHT)) {
                    TimelinePanel(state, playhead, thumbnails, waveforms, { intent -> intents.add(intent) }, Modifier.fillMaxSize())
                }
            }
        }
        rule.waitForIdle()
    }

    private fun lanesWidthPx() = rule.onNodeWithTag("timeline.lanes").fetchSemanticsNode().size.width

    private fun timeScale() = TimeScale(TimeScale.pxPerUs(DP_PER_SECOND, screenDensity), playhead.positionUs, lanesWidthPx() / 2f)

    private fun customAction(tag: String, label: String): Boolean {
        val actions = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val action = actions.first { it.label == label }
        return rule.runOnUiThread { action.action() }
    }

    @Test
    fun panelExposesTransportRulerLanesPlayheadAndANodePerNearbyClip() {
        show()
        for (tag in listOf("panel", "ruler", "lanes", "playhead", "readout", "playPause", "zoomIn", "zoomOut", "addTrack")) {
            rule.onNodeWithTag("timeline.$tag").assertExists()
        }
        for (id in listOf("tx1", "ov1", "m1", "m2", "au1")) rule.onNodeWithTag("timeline.clip.$id").assertExists()

        val overlay = project().track("o1")!!.clip("ov1")!!
        rule.onNodeWithTag("timeline.clip.ov1")
            .assertContentDescriptionEquals(TimelineText.clipDescription(TrackType.OVERLAY_VIDEO, overlay, false, false))
    }

    @Test
    fun tappingAClipSelectsItAndTappingBelowTheLanesClearsTheSelection() {
        show()
        rule.onNodeWithTag("timeline.clip.ov1").performClick()
        assertEquals(listOf<EditorIntent>(EditorIntent.SelectClip("o1", "ov1")), intents.toList())

        intents.clear()
        state = state.copy(selection = Selection("o1", "ov1"))
        rule.waitForIdle()
        val belowLastLane = LaneLayout.build(state.project, screenDensity).totalHeight + BELOW_MARGIN_PX
        rule.onNodeWithTag("timeline.lanes").performTouchInput { click(Offset(width / 2f, belowLastLane)) }
        assertEquals(listOf<EditorIntent>(EditorIntent.ClearSelection), intents.toList())
    }

    @Test
    fun tappingAJoinOpensItsTransitionWithoutCommittingAnEdit() {
        show()
        rule.onNodeWithTag("timeline.transition.m1").performClick()
        assertEquals(listOf<EditorIntent>(EditorIntent.OpenTransition("m1")), intents.toList())
    }

    @Test
    fun tappingTheRulerSeeksToThePressedTime() {
        show()
        rule.onNodeWithTag("timeline.ruler").performTouchInput { click(Offset(centerX + DP_PER_SECOND * screenDensity, centerY)) }
        val seek = intents.single() as EditorIntent.Seek
        assertFalse(seek.scrubbing)
        assertEquals((PLAYHEAD_US + SEC).toDouble(), seek.positionUs.toDouble(), SEEK_TOLERANCE_US)
    }

    @Test
    fun draggingOnTheRulerScrubsAndEndsWithOneExactSeek() {
        show()
        rule.onNodeWithTag("timeline.ruler").performTouchInput {
            down(center)
            repeat(SCRUB_STEPS) { moveBy(Offset(-SCRUB_STEP_PX, 0f)) }
            up()
        }
        val seeks = intents.filterIsInstance<EditorIntent.Seek>()
        assertEquals("only seeks are expected: $intents", seeks.size, intents.size)
        assertTrue("two scrubbing seeks and the exact one are expected: $seeks", seeks.size >= 3)
        assertTrue(seeks.dropLast(1).all { it.scrubbing })
        assertFalse(seeks.last().scrubbing)
        assertEquals(seeks[seeks.size - 2].positionUs, seeks.last().positionUs)
        assertTrue(seeks.last().positionUs > PLAYHEAD_US)
        assertTrue(seeks.map { it.positionUs }.zipWithNext().all { (earlier, later) -> later >= earlier })
    }

    @Test
    fun playheadNodeIsAnAdjustableValueWithSeekActions() {
        show()
        val node = rule.onNodeWithTag("timeline.playhead")
        val info = node.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(PLAYHEAD_US / 1e6f, info.current, 0.05f)
        assertEquals(project().totalDurationUs / 1e6f, info.range.endInclusive, 0.001f)

        node.performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        assertEquals(listOf<EditorIntent>(EditorIntent.Seek(5 * SEC, scrubbing = false)), intents.toList())

        intents.clear()
        assertTrue(customAction("timeline.playhead", "Forward 1 second"))
        assertTrue(customAction("timeline.playhead", "Next clip edge"))
        assertEquals(
            listOf<EditorIntent>(EditorIntent.Seek(PLAYHEAD_US + SEC), EditorIntent.Seek(4 * SEC)),
            intents.toList(),
        )
    }

    @Test
    fun clipAccessibilityActionsEmitDomainCommandsAndSelection() {
        show()
        assertTrue(customAction("timeline.clip.ov1", "Trim end by 1 second"))
        val trim = (intents.single() as EditorIntent.Edit).command as TrimClip
        assertEquals("ov1", trim.clipId)
        assertEquals(TrimEdge.END, trim.edge)
        assertEquals(2 * SEC, trim.sourceUs)

        intents.clear()
        rule.onNodeWithTag("timeline.clip.tx1").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals(listOf<EditorIntent>(EditorIntent.SelectClip("t1", "tx1")), intents.toList())
    }

    @Test
    fun draggingTheEndHandleOfTheSelectedClipPreviewsThenCommitsOnce() {
        show(EditorUiState(project = project(), selection = Selection("o1", "ov1")))
        val lane = LaneLayout.build(state.project, screenDensity).lane("o1")!!
        val grab = Offset(timeScale().xOf(5 * SEC) - HANDLE_GRAB_INSET_PX, lane.top + lane.height / 2f)
        rule.onNodeWithTag("timeline.lanes").performTouchInput {
            down(grab)
            repeat(TRIM_STEPS) { moveBy(Offset(-TRIM_STEP_PX, 0f)) }
            up()
        }
        val drags = intents.filterIsInstance<EditorIntent.TrimDrag>()
        assertEquals("only trim drags are expected: $intents", drags.size, intents.size)
        assertEquals(DragPhase.START, drags.first().phase)
        assertEquals(1, drags.count { it.phase == DragPhase.END })
        assertEquals(DragPhase.END, drags.last().phase)
        assertTrue(drags.any { it.phase == DragPhase.MOVE })
        assertTrue(drags.none { it.phase == DragPhase.CANCEL })
        assertTrue(drags.all { it.clipId == "ov1" && it.edge == TrimEdge.END })
        assertTrue("the end must move earlier: ${drags.last()}", drags.last().sourceUs < 3 * SEC)
        assertTrue(drags.last().sourceUs > 0L)
    }

    @Test
    fun pinchingOutOnTheLanesRequestsAHigherZoom() {
        show()
        rule.onNodeWithTag("timeline.lanes").performTouchInput {
            val mid = Offset(centerX, PINCH_Y_PX)
            pinch(
                start0 = mid - Offset(PINCH_NEAR_PX, 0f),
                end0 = mid - Offset(PINCH_FAR_PX, 0f),
                start1 = mid + Offset(PINCH_NEAR_PX, 0f),
                end1 = mid + Offset(PINCH_FAR_PX, 0f),
            )
        }
        val zooms = intents.filterIsInstance<EditorIntent.SetZoom>()
        assertTrue("a pinch must emit zoom intents: $intents", zooms.isNotEmpty())
        assertTrue(zooms.last().dpPerSecond > DP_PER_SECOND)
        assertTrue(zooms.all { it.dpPerSecond in EditorUiState.MIN_DP_PER_SECOND..EditorUiState.MAX_DP_PER_SECOND })
    }

    @Test
    fun clipNodesFollowThePlayheadWithoutAnEditorStateChange() {
        show()
        val before = rule.onNodeWithTag("timeline.clip.ov1").fetchSemanticsNode().boundsInRoot.left
        rule.runOnIdle { playhead.positionUs = PLAYHEAD_US + SEC / 2 }
        rule.waitForIdle()
        val after = rule.onNodeWithTag("timeline.clip.ov1").fetchSemanticsNode().boundsInRoot.left
        assertEquals(-DP_PER_SECOND * screenDensity / 2f, after - before, 2f)
        assertTrue(intents.isEmpty())
    }

    @Test
    fun mediaIsRequestedForTheVisibleWindowOnly() {
        show(EditorUiState(project = project(withFarClip = true)))
        rule.waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) {
            "content://media/m1" in thumbnails.loaded && "content://media/au1" in waveforms.requested
        }
        assertTrue("content://media/ov1" in thumbnails.loaded)
        assertFalse("a clip 200 s away must not be decoded", "content://media/far" in thumbnails.loaded)
        assertFalse("content://media/far" in waveforms.requested)
    }

    @Test
    fun transportButtonsEmitPlayAndZoomIntents() {
        show()
        rule.onNodeWithTag("timeline.playPause").performClick()
        rule.onNodeWithTag("timeline.zoomIn").performClick()
        rule.onNodeWithTag("timeline.zoomOut").performClick()
        assertEquals(
            listOf(
                EditorIntent.TogglePlay,
                EditorIntent.SetZoom(TimelineZoom.zoomIn(DP_PER_SECOND)),
                EditorIntent.SetZoom(TimelineZoom.zoomOut(DP_PER_SECOND)),
            ),
            intents.toList(),
        )
    }

    private class RecordingThumbnails : ThumbnailProvider {
        val loaded: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val frame = Bitmap.createBitmap(32, 18, Bitmap.Config.RGB_565).also { it.eraseColor(FRAME_COLOR) }

        override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? = if (uri in loaded) frame else null

        override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? {
            loaded.add(uri)
            return frame
        }
    }

    private class RecordingWaveforms : WaveformProvider {
        val requested: MutableSet<String> = ConcurrentHashMap.newKeySet()

        override fun cached(uri: String): Waveform? = null

        override suspend fun load(uri: String, durationUs: Long): Waveform? {
            requested.add(uri)
            return Waveform(PEAKS_PER_SECOND, FloatArray(PEAKS_PER_SECOND * 60) { (it % PEAKS_PER_SECOND) / PEAKS_PER_SECOND.toFloat() })
        }
    }

    private companion object {
        val PANEL_WIDTH = 360.dp
        val PANEL_HEIGHT = 480.dp
        const val DP_PER_SECOND = EditorUiState.DEFAULT_DP_PER_SECOND
        const val SEC = 1_000_000L
        const val PLAYHEAD_US = 3 * SEC
        const val SEEK_TOLERANCE_US = 30_000.0
        const val BELOW_MARGIN_PX = 40f
        const val SCRUB_STEPS = 6
        const val SCRUB_STEP_PX = 50f
        const val TRIM_STEPS = 4
        const val TRIM_STEP_PX = 40f
        const val HANDLE_GRAB_INSET_PX = 8f
        const val PINCH_Y_PX = 200f
        const val PINCH_NEAR_PX = 80f
        const val PINCH_FAR_PX = 240f
        const val LOAD_TIMEOUT_MS = 5_000L
        const val PEAKS_PER_SECOND = 50
        const val FRAME_COLOR = 0xFF785A3C.toInt()

        fun videoClip(id: String, startUs: Long, durationUs: Long) = Clip(
            id = id,
            media = MediaInfo(uri = "content://media/$id", displayName = "$id.mp4", durationUs = 600 * SEC, width = 1920, height = 1080, frameRate = 30f),
            startInTimelineUs = startUs,
            sourceInUs = 0L,
            sourceOutUs = durationUs,
            label = id,
        )

        fun audioClip(id: String, startUs: Long, durationUs: Long) = Clip(
            id = id,
            media = MediaInfo(uri = "content://media/$id", displayName = "$id.m4a", durationUs = 600 * SEC, hasVideo = false),
            startInTimelineUs = startUs,
            sourceInUs = 0L,
            sourceOutUs = durationUs,
            label = id,
        )

        fun textClip(id: String, startUs: Long, durationUs: Long) = Clip(
            id = id,
            startInTimelineUs = startUs,
            sourceInUs = 0L,
            sourceOutUs = durationUs,
            text = TextContent(text = "Title"),
            label = "Title",
        )

        /** Text, overlay, main and audio lanes; the far clip sits well outside the window around the playhead. */
        fun project(withFarClip: Boolean = false) = Project(
            id = "p",
            tracks = listOf(
                Track(id = "t1", type = TrackType.TEXT, zIndex = 2, clips = listOf(textClip("tx1", 1 * SEC, 2 * SEC))),
                Track(
                    id = "o1",
                    type = TrackType.OVERLAY_VIDEO,
                    zIndex = 1,
                    clips = listOfNotNull(videoClip("ov1", 2 * SEC, 3 * SEC), if (withFarClip) videoClip("far", 200 * SEC, 5 * SEC) else null),
                ),
                Track(
                    id = Project.MAIN_TRACK_ID,
                    type = TrackType.VIDEO,
                    zIndex = 0,
                    clips = listOf(videoClip("m1", 0L, 4 * SEC), videoClip("m2", 4 * SEC, 6 * SEC)),
                ),
                Track(id = "a1", type = TrackType.AUDIO, zIndex = 0, clips = listOf(audioClip("au1", 0L, 8 * SEC))),
            ),
        )
    }
}
