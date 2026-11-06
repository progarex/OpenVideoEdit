package org.libreframe.app.studio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.libreframe.app.studio.presentation.EditorPanel
import org.libreframe.app.studio.presentation.ExportUiState
import org.libreframe.app.studio.presentation.buildActionBar
import org.libreframe.app.studio.ui.actionbar.BottomActionBar
import org.libreframe.app.studio.ui.actionbar.SubActionStrip
import org.libreframe.app.studio.ui.common.BannerTone
import org.libreframe.app.studio.ui.common.BusyBar
import org.libreframe.app.studio.ui.common.StatusBanner
import org.libreframe.app.studio.ui.panels.ExportSheet
import org.libreframe.app.studio.ui.panels.PanelHost
import org.libreframe.app.studio.ui.preview.PreviewPanel
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.StudioMotion
import org.libreframe.app.studio.ui.timeline.TimelinePanel
import org.libreframe.app.studio.ui.topbar.TopBar
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.media3.common.Player
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState

private val MinPreviewHeight = 140.dp
// Share of the body (below the top bar) given to the preview: about 42 % of the whole screen on a phone.
private const val PREVIEW_SHARE = 0.52f
private const val LANDSCAPE_PREVIEW_WEIGHT = 0.45f
private const val DRAFT_BANNER_MS = 6_000L

/**
 * Preview on top, timeline below, the docked panel at the bottom. The panel is measured first (capped so the preview
 * and the timeline keep a usable minimum), the timeline takes its share of the rest, the preview gets what is left.
 * A hidden timeline stays composed (it keeps its scroll state) but is neither measured nor placed.
 */
@Composable
private fun PortraitBody(
    showTimeline: Boolean,
    preview: @Composable (Modifier) -> Unit,
    timeline: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
) {
    val panelFraction = if (showTimeline) 0.55f else 0.62f
    Layout(
        content = {
            Box { preview(Modifier.fillMaxSize()) }
            Box { timeline(Modifier.fillMaxSize()) }
            Box { panel(Modifier.fillMaxWidth()) }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val minTimeline = if (showTimeline) StudioDimens.minTimelineHeight.roundToPx() else 0
        val minPreview = MinPreviewHeight.roundToPx().coerceAtMost(height)
        val panelCap = minOf((height * panelFraction).roundToInt(), height - minPreview - minTimeline).coerceAtLeast(0)
        val panelPlaceable = measurables[2].measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = panelCap))
        val rest = height - panelPlaceable.height
        val timelineHeight = if (showTimeline) {
            (rest - (rest * PREVIEW_SHARE).roundToInt()).coerceIn(minTimeline, maxOf(minTimeline, rest - minPreview))
        } else {
            0
        }
        val previewHeight = (rest - timelineHeight).coerceAtLeast(0)
        val previewPlaceable = measurables[0].measure(Constraints.fixed(width, previewHeight))
        val timelinePlaceable = if (showTimeline) measurables[1].measure(Constraints.fixed(width, timelineHeight)) else null
        layout(width, height) {
            previewPlaceable.place(0, 0)
            timelinePlaceable?.place(0, previewHeight)
            panelPlaceable.place(0, previewHeight + timelineHeight)
        }
    }
}

/** Preview on the left; timeline and docked panel share the right column. */
@Composable
private fun LandscapeBody(
    showTimeline: Boolean,
    preview: @Composable (Modifier) -> Unit,
    timeline: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
) {
    val panelFraction = if (showTimeline) 0.6f else 1f
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(LANDSCAPE_PREVIEW_WEIGHT).fillMaxHeight()) { preview(Modifier.fillMaxSize()) }
        Layout(
            content = {
                Box { timeline(Modifier.fillMaxSize()) }
                Box { panel(Modifier.fillMaxWidth()) }
            },
            modifier = Modifier.weight(1f - LANDSCAPE_PREVIEW_WEIGHT).fillMaxHeight(),
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val minTimeline = if (showTimeline) StudioDimens.minTimelineHeight.roundToPx() else 0
            val panelCap = minOf((height * panelFraction).roundToInt(), height - minTimeline).coerceAtLeast(0)
            val panelPlaceable = measurables[1].measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = panelCap))
            val timelineHeight = if (showTimeline) (height - panelPlaceable.height).coerceAtLeast(0) else 0
            val timelinePlaceable = if (showTimeline) measurables[0].measure(Constraints.fixed(width, timelineHeight)) else null
            layout(width, height) {
                timelinePlaceable?.place(0, 0)
                panelPlaceable.place(0, timelineHeight)
            }
        }
    }
}

@Immutable
private data class BannerSpec(
    val key: String,
    val message: String,
    val tone: BannerTone,
    val icon: ImageVector,
    val onDismiss: (() -> Unit)?,
)

internal fun missingSourcesMessage(count: Int): String {
    val files = if (count == 1) "1 media file is" else "$count media files are"
    return "$files no longer accessible. Delete those clips or add the videos again to export."
}

/** Messages under the top bar. Landscape has little height to spare, so only the most urgent one shows there. */
@Composable
private fun StatusArea(state: EditorUiState, singleBanner: Boolean, onIntent: (EditorIntent) -> Unit) {
    var draftDismissed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.draftRestored) {
        if (state.draftRestored) {
            delay(DRAFT_BANNER_MS)
            draftDismissed = true
        }
    }
    var dismissedNotice by rememberSaveable { mutableStateOf<String?>(null) }
    val missing = state.missingSources.size
    val banners = buildList {
        state.previewError?.let { message ->
            add(BannerSpec("preview", message, BannerTone.Error, Icons.Filled.ErrorOutline) { onIntent(EditorIntent.DismissPreviewError) })
        }
        if (missing > 0) {
            add(BannerSpec("missing", missingSourcesMessage(missing), BannerTone.Warning, Icons.Filled.Warning, null))
        }
        state.previewNotice?.takeIf { it != dismissedNotice }?.let { message ->
            add(BannerSpec("previewNotice", message, BannerTone.Info, Icons.Filled.Info) { dismissedNotice = message })
        }
        if (state.draftRestored && !draftDismissed) {
            add(BannerSpec("draft", "Restored your unsaved edits.", BannerTone.Info, Icons.Filled.Info) { draftDismissed = true })
        }
    }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        banners.take(if (singleBanner) 1 else banners.size).forEach { spec ->
            key(spec.key) { StatusBanner(spec.message, spec.tone, spec.icon, onDismiss = spec.onDismiss) }
        }
        state.busyMessage?.let { BusyBar(it) }
    }
}

/**
 * FROZEN signature. Owner: E-UI-Shell. The whole single-screen editor: top bar, preview, timeline, bottom action bar
 * with the animated sub-action strip, panels, export sheet, in portrait and landscape.
 * Stateless: everything comes from [state]/[playhead]; everything leaves through [onIntent].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    state: EditorUiState,
    playhead: PlayheadState,
    player: Player?,
    thumbnails: ThumbnailProvider,
    waveforms: WaveformProvider,
    snackbarHostState: SnackbarHostState,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateRef = rememberUpdatedState(state)
    val playheadRef = rememberUpdatedState(playhead)
    val playerRef = rememberUpdatedState(player)
    val thumbnailsRef = rememberUpdatedState(thumbnails)
    val waveformsRef = rememberUpdatedState(waveforms)
    val intentRef = rememberUpdatedState(onIntent)
    val dispatch: (EditorIntent) -> Unit = remember { { intent -> intentRef.value(intent) } }

    // The activity handles orientation itself, so these three move between the portrait and landscape arrangement
    // with their state (player surface, timeline scroll, text field) instead of being recreated.
    val preview = remember {
        movableContentOf<Modifier> { m ->
            PreviewPanel(stateRef.value, playheadRef.value, playerRef.value, thumbnailsRef.value, dispatch, m)
        }
    }
    val timeline = remember {
        movableContentOf<Modifier> { m ->
            TimelinePanel(stateRef.value, playheadRef.value, thumbnailsRef.value, waveformsRef.value, dispatch, m)
        }
    }
    val panel = remember {
        movableContentOf<Modifier> { m -> PanelHost(stateRef.value, dispatch, m) }
    }

    // The playhead is read only inside the derivation, and only while a tool is expanded, so playback does not
    // recompose the screen; the strip recomposes only when a chip's enabled state actually changes.
    val toolStates = remember(playhead) {
        derivedStateOf {
            val s = stateRef.value
            if (s.expandedTool == null) emptyList() else buildActionBar(s, playhead.positionUs)
        }
    }
    val toolStatesProvider = remember(toolStates) { { toolStates.value } }

    val panelOpen = state.panel != null
    val typing = state.panel == EditorPanel.TEXT_EDITOR && WindowInsets.isImeVisible

    BackHandler(enabled = panelOpen || state.expandedTool != null) {
        val current = stateRef.value
        val expanded = current.expandedTool
        when {
            current.panel != null -> dispatch(EditorIntent.ClosePanel)
            expanded != null -> dispatch(EditorIntent.ToggleTool(expanded))
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Decided from the whole window: the body shrinks under the keyboard and must not flip the arrangement.
            val landscape = maxWidth > maxHeight
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            ) {
                TopBar(state, snackbarHostState, dispatch)
                StatusArea(state, singleBanner = landscape, onIntent = dispatch)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().imePadding()) {
                    val showTimeline = !typing && !(panelOpen && maxHeight < StudioDimens.compactBodyHeight)
                    if (landscape) {
                        LandscapeBody(showTimeline, preview, timeline, panel)
                    } else {
                        PortraitBody(showTimeline, preview, timeline, panel)
                    }
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
                AnimatedVisibility(
                    visible = !typing,
                    enter = expandVertically(tween(StudioMotion.ENTER_MS)) + fadeIn(tween(StudioMotion.ENTER_MS)),
                    exit = shrinkVertically(tween(StudioMotion.EXIT_MS)) + fadeOut(tween(StudioMotion.EXIT_MS)),
                ) {
                    Column {
                        SubActionStrip(
                            expandedTool = state.expandedTool,
                            recording = state.recording,
                            toolStates = toolStatesProvider,
                            onIntent = dispatch,
                        )
                        BottomActionBar(expandedTool = state.expandedTool, onIntent = dispatch)
                    }
                }
            }
        }
    }

    if (state.export !is ExportUiState.Idle) {
        ExportSheet(export = state.export, project = state.project, onIntent = dispatch)
    }
}
