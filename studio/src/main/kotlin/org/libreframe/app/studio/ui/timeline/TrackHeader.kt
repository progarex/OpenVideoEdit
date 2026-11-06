package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.edit.SetTrackVolume
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.theme.CortoCream
import org.libreframe.app.studio.ui.theme.CortoInkHigh
import org.libreframe.app.studio.ui.theme.CortoInkRaised
import org.libreframe.app.studio.ui.theme.CortoSun
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The fixed column left of the lanes. Each header is laid out at exactly its lane's pixel box (not a dp
 * approximation), so it stays aligned with the lanes canvas drawn next to it at every density.
 */
@Composable
internal fun TrackHeaderColumn(
    headers: List<TrackHeaderModel>,
    lanes: LaneLayout,
    width: Dp,
    regular: Boolean,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            for (header in headers) key(header.trackId) { TrackHeader(header, regular, onIntent) }
        },
        modifier = modifier.width(width),
    ) { measurables, constraints ->
        val widthPx = constraints.maxWidth
        val heightPx = if (constraints.hasBoundedHeight) constraints.maxHeight else ceil(lanes.totalHeight).toInt()
        val placed = ArrayList<Pair<Placeable, Int>>(measurables.size)
        measurables.forEachIndexed { i, measurable ->
            val lane = headers.getOrNull(i)?.let { lanes.lane(it.trackId) } ?: return@forEachIndexed
            val placeable = measurable.measure(Constraints.fixed(widthPx, lane.height.roundToInt().coerceAtLeast(1)))
            placed += placeable to lane.top.roundToInt()
        }
        layout(widthPx, heightPx) {
            for ((placeable, top) in placed) placeable.placeRelative(0, top)
        }
    }
}

@Composable
private fun TrackHeader(model: TrackHeaderModel, regular: Boolean, onIntent: (EditorIntent) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (model.selected) CortoInkHigh else CortoInkRaised)
            .clickable(onClickLabel = "Track options", role = Role.Button) {
                onIntent(EditorIntent.SelectTrack(model.trackId))
                menuOpen = true
            }
            .semantics(mergeDescendants = true) {
                contentDescription = model.description
                selected = model.selected
                customActions = model.actions.filter { it.enabled }.map { action ->
                    CustomAccessibilityAction(action.label) {
                        onIntent(action.intent)
                        true
                    }
                }
            },
    ) {
        if (model.selected) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(StudioPalette.selection),
            )
        }
        HeaderContent(model, regular)
        TrackMenu(model, expanded = menuOpen, onDismiss = { menuOpen = false }, onIntent = onIntent)
    }
}

@Composable
private fun BoxScope.HeaderContent(model: TrackHeaderModel, regular: Boolean) {
    val badges = headerBadges(model)
    if (regular) {
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(typeIcon(model.type), contentDescription = null, modifier = Modifier.size(20.dp), tint = CortoCream)
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = CortoCream,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BadgeRow(badges)
            }
        }
    } else {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(typeIcon(model.type), contentDescription = null, modifier = Modifier.size(22.dp), tint = CortoCream)
            BadgeRow(badges)
        }
    }
}

@Composable
private fun BadgeRow(badges: List<ImageVector>) {
    if (badges.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (badge in badges) Icon(badge, contentDescription = null, modifier = Modifier.size(12.dp), tint = CortoSun)
    }
}

@Composable
private fun TrackMenu(
    model: TrackHeaderModel,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onIntent: (EditorIntent) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (model.type == TrackType.AUDIO) VolumeRow(model, onIntent)
        for (action in model.actions) {
            DropdownMenuItem(
                text = { Text(action.label) },
                leadingIcon = { Icon(actionIcon(action.kind, model), contentDescription = null) },
                enabled = action.enabled,
                onClick = {
                    onDismiss()
                    onIntent(action.intent)
                },
            )
        }
    }
}

@Composable
private fun VolumeRow(model: TrackHeaderModel, onIntent: (EditorIntent) -> Unit) {
    var value by remember(model.volume) { mutableFloatStateOf(model.volume) }
    // A new merge key per drag keeps one continuous slider drag a single undo step, and the next drag a new one.
    var drag by remember { mutableIntStateOf(0) }
    val percent = (value * 100f).roundToInt()
    Column(Modifier.widthIn(min = 220.dp).padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text("Volume $percent%", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = value,
            onValueChange = { next ->
                value = next
                onIntent(EditorIntent.Edit(SetTrackVolume(model.trackId, next, mergeKey = "trackVolume:${model.trackId}:$drag")))
            },
            onValueChangeFinished = { drag++ },
            enabled = !model.locked,
            valueRange = 0f..StudioLimits.MAX_VOLUME,
            modifier = Modifier.semantics {
                contentDescription = "${model.name} volume"
                stateDescription = "$percent percent"
            },
        )
    }
}

private fun typeIcon(type: TrackType): ImageVector = when (type) {
    TrackType.VIDEO -> Icons.Rounded.Movie
    TrackType.OVERLAY_VIDEO -> Icons.Rounded.Layers
    TrackType.TEXT -> Icons.Rounded.TextFields
    TrackType.GRAPHIC -> Icons.Rounded.EmojiEmotions
    TrackType.AUDIO -> Icons.Rounded.GraphicEq
}

private fun headerBadges(model: TrackHeaderModel): List<ImageVector> = buildList {
    if (model.locked) add(Icons.Rounded.Lock)
    if (model.muted && model.type.carriesSound()) add(Icons.AutoMirrored.Rounded.VolumeOff)
    if (model.hidden && model.type != TrackType.AUDIO) add(Icons.Rounded.VisibilityOff)
    if (model.solo) add(Icons.Rounded.Headphones)
}.take(3)

private fun actionIcon(kind: TrackActionKind, model: TrackHeaderModel): ImageVector = when (kind) {
    TrackActionKind.MUTE -> if (model.muted) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff
    TrackActionKind.SOLO -> Icons.Rounded.Headphones
    TrackActionKind.HIDE -> if (model.hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff
    TrackActionKind.LOCK -> if (model.locked) Icons.Rounded.LockOpen else Icons.Rounded.Lock
    TrackActionKind.MOVE_UP -> Icons.Rounded.KeyboardArrowUp
    TrackActionKind.MOVE_DOWN -> Icons.Rounded.KeyboardArrowDown
    TrackActionKind.DELETE -> Icons.Rounded.Delete
}
