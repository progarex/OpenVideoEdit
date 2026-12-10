package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.Selection
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.ui.theme.CortoInk
import org.libreframe.app.studio.ui.theme.CortoInkRaised
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

private const val FALLBACK_WIDTH_DP = 360f
private const val PINCH_SETTLE_MS = 400L

/**
 * FROZEN signature. Owner: E-UI-Timeline. Time readout, ruler, playhead, scrollable multi-track lanes, clips with
 * thumbnails/waveforms, trim handles, drag/reorder, snapping and pinch-to-zoom.
 *
 * The panel needs a bounded height from its parent (the editor shell gives it the rest of the screen); with an
 * unbounded height it sizes itself to show every lane.
 *
 * Composition never reads the playhead: the canvases and the clip nodes read it in their draw/placement lambdas, and
 * the two small readouts go through a tenths-of-a-second bucket. Everything else recomposes only on editor changes.
 */
@Composable
fun TimelinePanel(
    state: EditorUiState,
    playhead: PlayheadState,
    thumbnails: ThumbnailProvider,
    waveforms: WaveformProvider,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val project = state.project
    val selection = state.selection
    val dpPerSecond = state.dpPerSecond
    val missingSources = state.missingSources

    val latestIntent = rememberUpdatedState(onIntent)
    val emit = remember { { intent: EditorIntent -> latestIntent.value(intent) } }

    val lanes = remember(project, density) { LaneLayout.build(project, density) }
    val clipIndexes = remember(project) { project.tracks.associate { it.id to ClipIndex(it.clips) } }
    val headers = remember(project, lanes, selection.trackId) {
        TrackActions.headers(project, lanes, Selection(trackId = selection.trackId))
    }
    val env = remember(project, selection, dpPerSecond, missingSources, lanes, clipIndexes, density, emit) {
        TimelineEnv(project, selection, dpPerSecond, missingSources, lanes, clipIndexes, density, emit)
    }
    val envState = rememberUpdatedState(env)
    val view = remember { TimelineViewState() }
    val media = remember(thumbnails, waveforms) { TimelineMedia(thumbnails, waveforms) }
    val haptics = LocalHapticFeedback.current
    val feedback = remember(haptics) { TimelineFeedback(haptics) }
    val drawer = rememberTimelineDrawer()

    BoxWithConstraints(modifier.testTag("timeline.panel")) {
        val regular = maxWidth >= TimelineDims.REGULAR_HEADER_MIN_PANEL.dp
        val headerWidth = (if (regular) TimelineDims.HEADER_REGULAR else TimelineDims.HEADER_COMPACT).dp
        val panelWidthPx = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            (FALLBACK_WIDTH_DP * density).roundToInt()
        }
        val lanesWidthPx = (panelWidthPx - (headerWidth.value * density).roundToInt()).coerceAtLeast(1)
        val boundedHeight = constraints.hasBoundedHeight

        WindowedMediaLoader(media, project, lanes, density, dpPerSecond, lanesWidthPx, missingSources, playhead)
        PinchOverrideReset(view, dpPerSecond)

        Column(Modifier.fillMaxSize()) {
            TransportRow(project, state.isPlaying, playhead, dpPerSecond, emit)
            TimelineSurface(
                env = env,
                envState = envState,
                headers = headers,
                playhead = playhead,
                view = view,
                media = media,
                drawer = drawer,
                feedback = feedback,
                headerWidth = headerWidth,
                regular = regular,
                lanesWidthPx = lanesWidthPx,
                showTransitionMarkers = selection.clipId == null || state.expandedTool == PrimaryTool.TRANSITIONS,
                modifier = if (boundedHeight) {
                    Modifier.weight(1f)
                } else {
                    Modifier.height((TimelineDims.RULER_HEIGHT + lanes.totalHeight / density).dp)
                },
            )
        }
    }
}

/**
 * Keeps frames and waveforms for about one and a half viewports around the playhead loaded. The window moves in
 * buckets, so during playback this runs a few times per viewport, never per frame.
 */
@Composable
private fun WindowedMediaLoader(
    media: TimelineMedia,
    project: Project,
    lanes: LaneLayout,
    density: Float,
    dpPerSecond: Float,
    lanesWidthPx: Int,
    missingSources: Set<String>,
    playhead: PlayheadState,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(media, project, lanes, density, dpPerSecond, lanesWidthPx, missingSources) {
        val pxPerUs = TimeScale.pxPerUs(dpPerSecond, density)
        val spanUs = ViewWindow.spanUs(lanesWidthPx, pxPerUs)
        val bucketUs = ViewWindow.bucketUs(spanUs)
        val half = ViewWindow.halfWindowUs(spanUs)
        snapshotFlow { playhead.positionUs / bucketUs }.collectLatest { bucket ->
            val centre = bucket * bucketUs + bucketUs / 2
            val from = centre - half
            val to = centre + half
            media.requestWaveforms(scope, ThumbnailPlan.audioSources(project, from, to, missingSources))
            media.loadTiles(ThumbnailPlan.wanted(project, lanes, density, pxPerUs, from, to, centre, missingSources))
        }
    }
}

/**
 * A pinch shows its own live zoom until the editor state carries the same value. This hands the canvases back to the
 * state once it has caught up, or after a short grace period if the state never does (a rejected zoom).
 */
@Composable
private fun PinchOverrideReset(view: TimelineViewState, dpPerSecond: Float) {
    LaunchedEffect(view, dpPerSecond) {
        snapshotFlow { view.pinching }.collectLatest { pinching ->
            val live = view.liveDpPerSecond
            if (pinching || live.isNaN()) return@collectLatest
            if (abs(live - dpPerSecond) >= 0.01f) delay(PINCH_SETTLE_MS)
            view.liveDpPerSecond = Float.NaN
        }
    }
}

@Composable
private fun rememberTimelineDrawer(): TimelineDrawer {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val base = MaterialTheme.typography.labelSmall
    val lock = rememberVectorPainter(Icons.Rounded.Lock)
    val muted = rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeOff)
    val warning = rememberVectorPainter(Icons.Rounded.Warning)
    return remember(measurer, density, base, lock, muted, warning) {
        // Canvas text follows the system font scale up to 1.3x, so the labels stay legible without outgrowing lanes.
        val fontScale = density.fontScale.coerceIn(1f, 1.3f)

        fun style(sizeDp: Float, weight: FontWeight) = base.copy(
            fontSize = with(density) { (sizeDp * fontScale).dp.toSp() },
            fontWeight = weight,
            lineHeight = TextUnit.Unspecified,
            color = Color.Unspecified,
        )
        TimelineDrawer(
            measurer = measurer,
            labelStyle = style(11f, FontWeight.SemiBold),
            smallStyle = style(10f, FontWeight.Medium),
            rulerStyle = style(10f, FontWeight.Medium),
            hintStyle = style(13f, FontWeight.SemiBold),
            lockIcon = lock,
            mutedIcon = muted,
            warningIcon = warning,
        )
    }
}

/**
 * Ruler, track headers and lanes. Layers, bottom to top: the playhead's accessibility node, the ruler and lanes with
 * their gestures, and the purely visual playhead line, which has neither semantics nor pointer input.
 */
@Composable
private fun TimelineSurface(
    env: TimelineEnv,
    envState: State<TimelineEnv>,
    headers: List<TrackHeaderModel>,
    playhead: PlayheadState,
    view: TimelineViewState,
    media: TimelineMedia,
    drawer: TimelineDrawer,
    feedback: TimelineFeedback,
    headerWidth: Dp,
    regular: Boolean,
    lanesWidthPx: Int,
    showTransitionMarkers: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    var viewportPx by remember { mutableIntStateOf(0) }
    val rulerHeight = TimelineDims.RULER_HEIGHT.dp
    // The lanes fill the viewport even when there are few tracks, so a tap below the last lane still reaches them.
    val contentHeightPx = max(ceil(env.lanes.totalHeight).toInt(), viewportPx)
    val contentHeight = with(density) { contentHeightPx.toDp() }

    Box(modifier.background(CortoInk).semantics { isTraversalGroup = true }) {
        Row(Modifier.fillMaxSize()) {
            Spacer(Modifier.width(headerWidth))
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                PlayheadSemantics(playhead, envState, Modifier.width(StudioDimens.minTarget).fillMaxHeight())
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(rulerHeight)) {
                Box(Modifier.width(headerWidth).fillMaxHeight().background(CortoInkRaised))
                Canvas(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds()
                        .testTag("timeline.ruler")
                        .timelineGestures(GestureRegion.RULER, envState, view, playhead, feedback),
                ) {
                    val e = envState.value
                    val dp = view.effectiveDp(e.dpPerSecond)
                    val scale = TimeScale(TimeScale.pxPerUs(dp, e.density), playhead.positionUs, size.width / 2f)
                    val frameRate = e.clipIndexes[Project.MAIN_TRACK_ID]?.clipAt(scale.playheadUs)?.media?.frameRate
                    drawer.drawRuler(this, scale, dp, RulerTicks.nominalFps(frameRate ?: 0f), e.density)
                }
            }
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportPx = it.height }
                    .verticalScroll(scroll),
            ) {
                TrackHeaderColumn(
                    headers = headers,
                    lanes = env.lanes,
                    width = headerWidth,
                    regular = regular,
                    onIntent = env.onIntent,
                    modifier = Modifier.height(contentHeight),
                )
                Box(Modifier.weight(1f).height(contentHeight)) {
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .testTag("timeline.lanes")
                            .timelineGestures(GestureRegion.LANES, envState, view, playhead, feedback),
                    ) {
                        val e = envState.value
                        val dp = view.effectiveDp(e.dpPerSecond)
                        val scale = TimeScale(TimeScale.pxPerUs(dp, e.density), playhead.positionUs, size.width / 2f)
                        val visibleHeight = if (viewportPx > 0) viewportPx.toFloat() else size.height
                        drawer.drawLanes(this, LaneFrame(e, scale, scroll.value.toFloat(), visibleHeight, view.drag, media))
                    }
                    ClipGhostLayer(env, envState, playhead, lanesWidthPx, Modifier.fillMaxSize())
                    if (showTransitionMarkers && view.drag == null) {
                        TransitionMarkers(env, view, playhead, lanesWidthPx, Modifier.fillMaxSize())
                    }
                }
            }
        }
        PlayheadLine(headerWidth, rulerHeight, Modifier.fillMaxSize())
    }
}

/** The fixed-centre playhead: a coral line with an ink outline for contrast, and a knob in the ruler. */
@Composable
private fun PlayheadLine(headerWidth: Dp, rulerHeight: Dp, modifier: Modifier = Modifier) {
    Row(modifier) {
        Spacer(Modifier.width(headerWidth))
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .drawBehind {
                    val x = size.width / 2f
                    val knobY = rulerHeight.toPx() / 2f
                    drawLine(StudioPalette.selectionEdge, Offset(x, 0f), Offset(x, size.height), strokeWidth = 4.dp.toPx())
                    drawLine(StudioPalette.playhead, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                    drawCircle(StudioPalette.selectionEdge, radius = 8.dp.toPx(), center = Offset(x, knobY))
                    drawCircle(StudioPalette.playhead, radius = 6.dp.toPx(), center = Offset(x, knobY))
                },
        )
    }
}
