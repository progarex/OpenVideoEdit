package org.libreframe.app.studio.actionbar

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.presentation.ActionReasons
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorPanel
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.RecordingUiState
import org.libreframe.app.studio.presentation.Selection
import org.libreframe.app.studio.presentation.SubAction
import org.libreframe.app.studio.presentation.ToolState
import org.libreframe.app.studio.presentation.buildActionBar
import org.libreframe.app.studio.ui.EditorScreen
import org.libreframe.app.studio.ui.actionbar.BottomActionBar
import org.libreframe.app.studio.ui.actionbar.SubActionStrip
import org.libreframe.app.studio.ui.theme.CortoStudioTheme

private const val S = 1_000_000L
private const val SCREENSHOT_ARG = "shellScreenshots"
private const val SCREENSHOT_SETTLE_MS = 400L

private val AUDIO_LABELS = listOf("Extract", "Add music", "Record voice", "Volume", "Fade", "Mute")
private val SPEED_LABELS = listOf("0.5\u00D7", "1\u00D7", "2\u00D7", "Custom")

/**
 * Bottom action bar + sub-action strip driven by a tiny fake reducer (the ViewModel's role), plus a portrait and a
 * landscape-sized render of the whole [EditorScreen]. Screenshots are only written when the run passes
 * `-Pandroid.testInstrumentationRunnerArguments.shellScreenshots=true`.
 */
@RunWith(AndroidJUnit4::class)
class ActionBarInstrumentedTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var harness: Harness

    @Test
    fun audioExpandsToItsSixChipsAndTheSecondTapCollapsesThem() {
        showActionBar()
        AUDIO_LABELS.forEach { node(it).assertDoesNotExist() }
        node("Audio").assert(hasStateDescription("Collapsed")).assert(hasClickLabel("Show Audio options"))

        tap("Audio")

        node("Audio")
            .assertIsSelected()
            .assert(hasStateDescription("Expanded"))
            .assert(hasClickLabel("Collapse Audio"))
        rule.onNode(hasPaneTitle("Audio options")).assertExists()
        AUDIO_LABELS.forEach { node(it).assertExists() }
        val lefts = AUDIO_LABELS.map { node(it).fetchSemanticsNode().positionInRoot.x }
        assertEquals("chips keep the contract order", lefts.sorted(), lefts)

        tap("Audio")

        AUDIO_LABELS.forEach { node(it).assertDoesNotExist() }
        node("Audio").assertIsNotSelected()
        assertEquals(
            listOf(EditorIntent.ToggleTool(PrimaryTool.AUDIO), EditorIntent.ToggleTool(PrimaryTool.AUDIO)),
            intents(),
        )
    }

    @Test
    fun expandingAnotherToolSwapsTheChips() {
        showActionBar()

        tap("Audio")
        tap("Speed")

        AUDIO_LABELS.forEach { node(it).assertDoesNotExist() }
        SPEED_LABELS.forEach { node(it).assertExists() }
        rule.onNode(hasPaneTitle("Speed options")).assertExists()
        node("Speed").assertIsSelected()
        node("Audio").assertIsNotSelected()
        assertEquals(
            listOf(EditorIntent.ToggleTool(PrimaryTool.AUDIO), EditorIntent.ToggleTool(PrimaryTool.SPEED)),
            intents(),
        )
    }

    @Test
    fun unavailableChipsAreDescribedAndStillReportTheTap() {
        showActionBar(selection = Selection.None, expanded = PrimaryTool.AUDIO)

        val unavailable = "Unavailable. ${ActionReasons.SELECT_CLIP}"
        listOf("Extract", "Volume", "Fade", "Mute").forEach { label ->
            node(label).assert(hasStateDescription(unavailable)).assertIsEnabled().assertHasClickAction()
        }
        node("Volume").assert(hasClickLabel("Show why unavailable"))
        listOf("Add music", "Record voice").forEach { node(it).assert(NoStateDescription) }

        tap("Volume")
        tap("Mute")

        assertEquals(
            listOf(
                EditorIntent.RunSubAction(SubAction.AUDIO_VOLUME),
                EditorIntent.RunSubAction(SubAction.AUDIO_MUTE),
            ),
            intents(),
        )
    }

    @Test
    fun muteIsASwitchThatFollowsTheClip() {
        showActionBar(expanded = PrimaryTool.AUDIO)

        node("Mute").assert(hasRole(Role.Switch)).assertIsOff()
        tap("Mute")
        node("Mute").assertIsOn()
        tap("Mute")
        node("Mute").assertIsOff()

        assertEquals(
            List(2) { EditorIntent.RunSubAction(SubAction.AUDIO_MUTE) },
            intents(),
        )
    }

    @Test
    fun speedPresetsAreRadioChipsThatFollowTheClip() {
        showActionBar(expanded = PrimaryTool.SPEED)

        SPEED_LABELS.forEach { node(it).assert(hasRole(Role.RadioButton)) }
        node("1\u00D7").assertIsSelected()
        node("2\u00D7").assertIsNotSelected()

        tap("2\u00D7")

        node("2\u00D7").assertIsSelected()
        node("1\u00D7").assertIsNotSelected()
        assertEquals(listOf(EditorIntent.RunSubAction(SubAction.SPEED_DOUBLE)), intents())
    }

    @Test
    fun playheadMovesFlipTrimAvailabilityWithoutAnyIntent() {
        showActionBar(expanded = PrimaryTool.TRIM, playheadUs = 15 * S)
        val outside = hasStateDescription("Unavailable. ${ActionReasons.PLAYHEAD_INSIDE_CLIP}")

        node("Start here").assert(outside)
        node("End here").assert(outside)
        node("Duplicate").assert(NoStateDescription)

        movePlayhead(5 * S)

        node("Start here").assert(NoStateDescription)
        node("End here").assert(NoStateDescription)

        movePlayhead(12 * S)

        node("Start here").assert(outside)
        assertEquals(emptyList<EditorIntent>(), intents())
    }

    @Test
    fun everyToolAndChipIsAClickableTargetOfAtLeast48dp() {
        showActionBar(expanded = PrimaryTool.AUDIO)

        PrimaryTool.entries.forEach { node(it.label).assertTarget() }
        AUDIO_LABELS.forEach { node(it).assertTarget() }
        tap("Speed")
        SPEED_LABELS.forEach { node(it).assertTarget() }
    }

    @Test
    fun recordingBarReplacesTheChipsUntilStopped() {
        showActionBar(expanded = PrimaryTool.AUDIO)

        tap("Record voice")

        rule.onNodeWithContentDescription("Recording voice, 0:00.0").assertExists()
        AUDIO_LABELS.forEach { node(it).assertDoesNotExist() }
        node("Stop").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        node("Cancel").assertHasClickAction().assertHeightIsAtLeast(48.dp)

        press("Stop")

        rule.onNodeWithContentDescription("Recording voice, 0:00.0").assertDoesNotExist()
        AUDIO_LABELS.forEach { node(it).assertExists() }
        assertEquals(
            listOf(EditorIntent.RunSubAction(SubAction.AUDIO_RECORD), EditorIntent.StopRecording),
            intents(),
        )
    }

    @Test
    fun cancellingARecordingLeavesNoStripBehindWhenNoToolWasExpanded() {
        showActionBar(recording = RecordingUiState(elapsedMs = 3_400))
        rule.onNodeWithContentDescription("Recording voice, 0:03.4").assertExists()

        press("Cancel")

        rule.onNodeWithContentDescription("Recording voice, 0:03.4").assertDoesNotExist()
        node("Stop").assertDoesNotExist()
        AUDIO_LABELS.forEach { node(it).assertDoesNotExist() }
        assertEquals(listOf<EditorIntent>(EditorIntent.CancelRecording), intents())
    }

    @Test
    fun systemBackClosesThePanelBeforeCollapsingTheTool() {
        showScreen(landscape = false)

        pressBack()

        rule.onNode(hasPaneTitle("Color")).assertDoesNotExist()
        node("Adjust").assertIsSelected()

        pressBack()

        node("Adjust").assertIsNotSelected()
        assertEquals(
            listOf(EditorIntent.ClosePanel, EditorIntent.ToggleTool(PrimaryTool.ADJUST)),
            intents(),
        )
    }

    @Test
    fun portraitScreenStacksTopBarPreviewAreaPanelStripAndBar() {
        showScreen(landscape = false)

        node("Export").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        node("Beach trip").assertIsDisplayed()
        rule.onNodeWithText("Beach trip", useUnmergedTree = true).assertWidthIsAtLeast(60.dp)
        node("59:40 left").assertIsDisplayed()
        node("Done").assertIsDisplayed()
        node("Rotate").assertIsDisplayed()
        node("Add Media").assertIsDisplayed()
        node("Adjust").assertIsSelected()

        val back = rule.onNodeWithContentDescription("Back").getBoundsInRoot()
        val panel = rule.onNode(hasPaneTitle("Color")).getBoundsInRoot()
        val strip = rule.onNode(hasPaneTitle("Adjust options")).getBoundsInRoot()
        val bar = node("Add Media").getBoundsInRoot()
        assertTrue("preview keeps room above the panel", panel.top - back.bottom >= 140.dp)
        assertTrue("panel sits above the strip", panel.bottom <= strip.top + 1.dp)
        assertTrue("strip sits above the bar", strip.bottom <= bar.top + 1.dp)

        captureScreenshot("portrait")
    }

    @Test
    fun landscapeScreenKeepsPanelStripAndBarReachable() {
        showScreen(landscape = true)

        node("Export").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        node("Done").assertIsDisplayed()
        node("Rotate").assertIsDisplayed()
        node("Add Media").assertIsDisplayed()
        node("Adjust").assertIsSelected()
        rule.onNode(hasPaneTitle("Color")).assertExists()
        rule.onNode(hasPaneTitle("Adjust options")).assertExists()

        captureScreenshot("landscape")
    }

    private fun node(label: String): SemanticsNodeInteraction = rule.onNodeWithText(label)

    /** Tool buttons and chips live in horizontal scrollers, so bring them into view before tapping. */
    private fun tap(label: String) {
        node(label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun press(label: String) {
        node(label).performClick()
        rule.waitForIdle()
    }

    private fun intents(): List<EditorIntent> = rule.runOnIdle { harness.intents.toList() }

    private fun movePlayhead(us: Long) {
        rule.runOnIdle { harness.playhead.positionUs = us }
        rule.waitForIdle()
    }

    private fun pressBack() {
        val activity = rule.activity
        rule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertTarget(): SemanticsNodeInteraction =
        assertHasClickAction().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

    private fun showActionBar(
        selection: Selection = Selection(MAIN, "a"),
        expanded: PrimaryTool? = null,
        recording: RecordingUiState? = null,
        playheadUs: Long = 5 * S,
    ) {
        harness = Harness(Fixtures.project(), selection, expanded, recording, panel = null, playheadUs = playheadUs)
        rule.setContent { CortoStudioTheme { ActionBarHost(harness) } }
        rule.waitForIdle()
    }

    private fun showScreen(landscape: Boolean) {
        harness = Harness(
            Fixtures.screenProject(),
            Selection(MAIN, "a"),
            expanded = PrimaryTool.ADJUST,
            recording = null,
            panel = EditorPanel.COLOR,
            playheadUs = 5 * S,
        )
        val activity = rule.activity
        rule.runOnUiThread { activity.enableEdgeToEdge() }
        rule.setContent {
            CortoStudioTheme {
                if (landscape) {
                    // A landscape-sized layout rotated by 90 degrees fills the portrait test window exactly.
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.requiredSize(maxHeight, maxWidth).rotate(90f)) { ScreenHost(harness) }
                    }
                } else {
                    ScreenHost(harness)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun captureScreenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString(SCREENSHOT_ARG) != "true") return
        rule.waitForIdle()
        Thread.sleep(SCREENSHOT_SETTLE_MS)
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p /sdcard/Download/e-ui-shell-$name.png")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }
}

private const val MAIN = "main"

private fun hasStateDescription(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

private val NoStateDescription = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

private fun hasPaneTitle(title: String) = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title)

private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

private fun hasClickLabel(label: String) = SemanticsMatcher("click label is '$label'") { node ->
    node.config.getOrNull(SemanticsActions.OnClick)?.label == label
}

/** Stands in for the ViewModel: records every intent and applies the few that change what the shell renders. */
private class Harness(
    project: Project,
    selection: Selection,
    expanded: PrimaryTool?,
    recording: RecordingUiState?,
    panel: EditorPanel?,
    playheadUs: Long,
) {
    val intents = mutableListOf<EditorIntent>()
    val playhead = PlayheadState(playheadUs)

    var state by mutableStateOf(
        EditorUiState(
            project = project,
            selection = selection,
            expandedTool = expanded,
            panel = panel,
            recording = recording,
        ),
    )
        private set

    fun dispatch(intent: EditorIntent) {
        intents += intent
        state = when (intent) {
            is EditorIntent.ToggleTool ->
                state.copy(expandedTool = if (state.expandedTool == intent.tool) null else intent.tool)
            is EditorIntent.RunSubAction -> runSubAction(intent.action)
            EditorIntent.ClosePanel -> state.copy(panel = null)
            EditorIntent.StopRecording, EditorIntent.CancelRecording -> state.copy(recording = null)
            else -> state
        }
    }

    private fun runSubAction(action: SubAction): EditorUiState = when (action) {
        SubAction.AUDIO_RECORD -> state.copy(recording = RecordingUiState())
        SubAction.AUDIO_MUTE -> editSelected { it.copy(muted = !it.muted) }
        SubAction.SPEED_NORMAL -> editSelected { it.copy(speed = 1f) }
        SubAction.SPEED_DOUBLE -> editSelected { it.copy(speed = 2f) }
        else -> state
    }

    private fun editSelected(change: (Clip) -> Clip): EditorUiState {
        val clipId = state.selection.clipId
        val project = state.project
        return state.copy(
            project = project.copy(
                tracks = project.tracks.map { track ->
                    track.copy(clips = track.clips.map { if (it.id == clipId) change(it) else it })
                },
            ),
        )
    }
}

/** The same derivation EditorScreen uses: the playhead is read only inside derivedStateOf and only while a tool is expanded. */
@Composable
private fun ActionBarHost(harness: Harness) {
    val toolStates = remember(harness) {
        derivedStateOf<List<ToolState>> {
            val state = harness.state
            if (state.expandedTool == null) emptyList() else buildActionBar(state, harness.playhead.positionUs)
        }
    }
    Column {
        SubActionStrip(
            expandedTool = harness.state.expandedTool,
            recording = harness.state.recording,
            toolStates = { toolStates.value },
            onIntent = harness::dispatch,
        )
        BottomActionBar(expandedTool = harness.state.expandedTool, onIntent = harness::dispatch)
    }
}

@Composable
private fun ScreenHost(harness: Harness) {
    val snackbarHostState = remember { SnackbarHostState() }
    EditorScreen(
        state = harness.state,
        playhead = harness.playhead,
        player = null,
        thumbnails = NoThumbnails,
        waveforms = NoWaveforms,
        snackbarHostState = snackbarHostState,
        onIntent = harness::dispatch,
    )
}

private object NoThumbnails : ThumbnailProvider {
    override fun peek(uri: String, timeUs: Long, heightPx: Int): Bitmap? = null

    override suspend fun load(uri: String, timeUs: Long, heightPx: Int, exact: Boolean): Bitmap? = null
}

private object NoWaveforms : WaveformProvider {
    override fun cached(uri: String): Waveform? = null

    override suspend fun load(uri: String, durationUs: Long): Waveform? = null
}

private object Fixtures {
    private fun media(id: String, seconds: Long, hasVideo: Boolean = true) = MediaInfo(
        uri = "content://media/$id",
        displayName = "$id.mp4",
        durationUs = seconds * S,
        width = 1920,
        height = 1080,
        hasVideo = hasVideo,
        hasAudio = true,
    )

    private fun videoClip(id: String, startS: Long, seconds: Long) = Clip(
        id = id,
        media = media(id, seconds),
        startInTimelineUs = startS * S,
        sourceInUs = 0L,
        sourceOutUs = seconds * S,
    )

    private fun audioClip(id: String, startS: Long, seconds: Long) = Clip(
        id = id,
        media = media(id, seconds, hasVideo = false),
        startInTimelineUs = startS * S,
        sourceInUs = 0L,
        sourceOutUs = seconds * S,
    )

    private fun textClip(id: String, startS: Long, seconds: Long) = Clip(
        id = id,
        startInTimelineUs = startS * S,
        sourceInUs = 0L,
        sourceOutUs = seconds * S,
        text = TextContent(),
    )

    private fun mainTrack() = Track(
        MAIN,
        TrackType.VIDEO,
        0,
        "Main",
        clips = listOf(videoClip("a", 0, 10), videoClip("b", 10, 10)),
    )

    /** main: a [0,10) b [10,20). */
    fun project() = Project(id = "p", name = "Beach trip", tracks = listOf(mainTrack()))

    /** Adds an overlay, a text and an audio lane so the screen has something to show. */
    fun screenProject() = project().copy(
        tracks = listOf(
            mainTrack(),
            Track("ov1", TrackType.OVERLAY_VIDEO, 1, "Overlay 1", clips = listOf(videoClip("o1", 2, 6))),
            Track("tx1", TrackType.TEXT, StudioLimits.TEXT_Z_BASE, "Text 1", clips = listOf(textClip("t1", 3, 3))),
            Track("au1", TrackType.AUDIO, 0, "Audio 1", clips = listOf(audioClip("m1", 0, 8))),
        ),
    )
}
