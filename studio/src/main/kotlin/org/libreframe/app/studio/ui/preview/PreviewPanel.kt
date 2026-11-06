package org.libreframe.app.studio.ui.preview

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.min
import kotlin.math.roundToInt

/** How long a finished gesture's pose is held while its committed edit is on the way. */
private const val LATCH_TIMEOUT_MS = 450L
private const val TRIM_FRAME_MAX_HEIGHT_PX = 720
private const val TRIM_FRAME_HEIGHT_STEP_PX = 8
private const val EMPTY_CARD_ALPHA = 0.92f

/** Height of the empty-state card with its icon at the default font scale; a shorter canvas gets the icon-less card. */
private const val EMPTY_CARD_FULL_HEIGHT_DP = 204

/**
 * FROZEN signature. Owner: E-UI-Preview. Video surface at the project aspect ratio (letterboxed inside [modifier]),
 * the trim-frame overlay, and transform handles for the selected overlay/text clip.
 */
@Composable
fun PreviewPanel(
    state: EditorUiState,
    playhead: PlayheadState,
    player: Player?,
    thumbnails: ThumbnailProvider,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val project = state.project
    val trim = state.trimPreview
    val density = LocalDensity.current.density
    val haptics = LocalHapticFeedback.current
    val metrics = remember(density) { PreviewMetrics(density) }
    val session = remember { TransformSession() }
    val host = remember(session) { GestureHost(session) }
    val selected = remember(project, state.selection) { selectedClip(project, state.selection) }
    val natural = remember(selected, project.aspectRatio) { selected?.let { naturalBoxOf(it.clip, project.aspectRatio) } }
    val projectEndUs = remember(project) { project.totalDurationUs }
    // The playhead is read only inside this derivation, so playback recomposes the panel only when the answer flips.
    val onScreen by remember(selected, projectEndUs, playhead) {
        derivedStateOf { selected != null && isShownAt(selected, projectEndUs, playhead.positionUs) }
    }
    val idle by rememberPlayerIdle(player)
    val hasPicture = remember(project) { project.tracks.any { it.isVisual && it.clips.isNotEmpty() } }
    val canvasLabel = remember(project) { canvasDescription(project) }

    // A finished gesture's pose is held until the committed edit shows up, so nothing jumps back for a frame; if the
    // edit never arrives (rejected) the committed pose takes over after a short timeout.
    val committed = selected?.clip?.transform
    LaunchedEffect(selected?.clip?.id, committed) { if (!session.live) session.clear() }
    val pendingVersion = session.pendingVersion
    LaunchedEffect(pendingVersion) {
        if (pendingVersion > 0) {
            delay(LATCH_TIMEOUT_MS)
            if (!session.live) session.clear()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            // On the parent, so a child that consumes a touch (the empty-state button) keeps it.
            .pointerInput(host) { detectPreviewGestures(host) },
    ) {
        val stageWidth = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
        val stageHeight = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f
        val canvas = remember(stageWidth, stageHeight, project.aspectRatio, metrics) {
            TransformGeometry.pixelAligned(
                TransformGeometry.fitCanvas(stageWidth, stageHeight, project.aspectRatio.ratio, metrics.stagePadding),
            )
        }
        val handleBounds = remember(stageWidth, stageHeight, metrics) { metrics.handleBounds(stageWidth, stageHeight) }
        val hasSelection = state.selection.clipId != null
        val environment = remember(project, selected, canvas, handleBounds, metrics, trim != null, hasSelection) {
            GestureEnvironment(project, selected, canvas, handleBounds, metrics, trimActive = trim != null, hasSelection = hasSelection)
        }
        SideEffect {
            host.environment = environment
            host.playhead = playhead
            host.onIntent = onIntent
            host.haptic = { haptics.snapTick() }
        }
        if (canvas.isEmpty) return@BoxWithConstraints

        val canvasLeft = canvas.left.roundToInt()
        val canvasTop = canvas.top.roundToInt()
        val canvasWidth = canvas.width.roundToInt()
        val canvasHeight = canvas.height.roundToInt()
        val showCover = player == null || !hasPicture || idle
        val cover = Color(project.backgroundColorArgb).copy(alpha = 1f)

        // The picture. Nothing may be drawn before the SurfaceView inside this box: its hole would erase it.
        Box(
            Modifier
                .placedAt(canvasLeft, canvasTop, canvasWidth, canvasHeight)
                .semantics { contentDescription = canvasLabel },
        ) {
            PlayerSurface(player, project.aspectRatio, Modifier.fillMaxSize())
            if (showCover) Box(Modifier.fillMaxSize().background(cover))
            if (trim != null) {
                TrimFrameOverlay(trim, thumbnails, trimFrameHeight(canvasHeight), Modifier.fillMaxSize())
            }
        }

        val showSelection = onScreen && trim == null
        SelectionLayer(
            selected = selected,
            natural = natural,
            shown = showSelection,
            canvas = canvas,
            handleBounds = handleBounds,
            metrics = metrics,
            session = session,
            modifier = Modifier.fillMaxSize(),
        )
        if (showSelection && selected != null && natural != null) {
            SelectedElementNode(
                selected = selected,
                natural = natural,
                aspect = project.aspectRatio,
                stageSize = Size(stageWidth, stageHeight),
                canvas = canvas,
                metrics = metrics,
                onIntent = onIntent,
            )
        }
        if (project.isEmpty) {
            EmptyPreviewState(
                // A second tap on an already-open tool would close it, so the open tool is left alone.
                onAddMedia = {
                    if (state.expandedTool != PrimaryTool.ADD_MEDIA) onIntent(EditorIntent.ToggleTool(PrimaryTool.ADD_MEDIA))
                },
                modifier = Modifier.placedAt(canvasLeft, canvasTop, canvasWidth, canvasHeight),
            )
        }
    }
}

/** Whole-pixel frame height for the trim overlay: capped, and stepped so a resizing stage does not thrash the cache. */
internal fun trimFrameHeight(canvasHeightPx: Int): Int =
    (min(canvasHeightPx, TRIM_FRAME_MAX_HEIGHT_PX) / TRIM_FRAME_HEIGHT_STEP_PX * TRIM_FRAME_HEIGHT_STEP_PX)
        .coerceAtLeast(TRIM_FRAME_HEIGHT_STEP_PX)

/** Segment tick where the platform has it, the text-handle tick (the lightest one older devices offer) otherwise. */
private fun HapticFeedback.snapTick() = performHapticFeedback(
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HapticFeedbackType.SegmentTick else HapticFeedbackType.TextHandleMove,
)

/** Pins the content to a whole-pixel rectangle of the stage. */
private fun Modifier.placedAt(left: Int, top: Int, width: Int, height: Int): Modifier = this
    .absoluteOffset { IntOffset(left, top) }
    .layout { measurable, _ ->
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { placeable.place(0, 0) }
    }

/**
 * Shown over the canvas while the project has no clips, and kept inside it. A card keeps it readable on any canvas
 * background colour.
 */
@Composable
private fun EmptyPreviewState(onAddMedia: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.padding(8.dp), contentAlignment = Alignment.Center) {
        val compact = maxHeight < EMPTY_CARD_FULL_HEIGHT_DP.dp
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = EMPTY_CARD_ALPHA),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!compact) {
                    Icon(
                        Icons.Filled.VideoLibrary,
                        contentDescription = null,
                        tint = StudioPalette.selection,
                        modifier = Modifier.size(40.dp),
                    )
                }
                Text(
                    "Your canvas is empty",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    "Add a video to start editing.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onAddMedia, modifier = Modifier.heightIn(min = 56.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("Add media")
                }
            }
        }
    }
}
