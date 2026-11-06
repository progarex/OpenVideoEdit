package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.ui.theme.CortoCream
import org.libreframe.app.studio.ui.theme.CortoMutedOnInk
import org.libreframe.app.studio.ui.theme.CortoSun
import org.libreframe.app.studio.ui.theme.StudioDimens

private const val TENTH_US = 100_000L

/** Play/pause, position and remaining-time readout, zoom buttons (the accessible alternative to pinch) and add-track. */
@Composable
internal fun TransportRow(
    project: Project,
    isPlaying: Boolean,
    playhead: PlayheadState,
    dpPerSecond: Float,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = StudioDimens.minTarget)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        IconButton(onClick = { onIntent(EditorIntent.TogglePlay) }, modifier = Modifier.testTag("timeline.playPause")) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = CortoCream,
            )
        }
        TimeReadout(playhead, project.totalDurationUs, project.remainingUs, Modifier.weight(1f).padding(horizontal = 4.dp))
        IconButton(
            onClick = { onIntent(EditorIntent.SetZoom(TimelineZoom.zoomOut(dpPerSecond))) },
            enabled = TimelineZoom.canZoomOut(dpPerSecond),
            colors = transportColors(),
            modifier = Modifier.testTag("timeline.zoomOut"),
        ) {
            Icon(Icons.Rounded.ZoomOut, contentDescription = "Zoom out")
        }
        IconButton(
            onClick = { onIntent(EditorIntent.SetZoom(TimelineZoom.zoomIn(dpPerSecond))) },
            enabled = TimelineZoom.canZoomIn(dpPerSecond),
            colors = transportColors(),
            modifier = Modifier.testTag("timeline.zoomIn"),
        ) {
            Icon(Icons.Rounded.ZoomIn, contentDescription = "Zoom in")
        }
        AddTrackButton(project, onIntent)
    }
}

@Composable
private fun transportColors() = IconButtonDefaults.iconButtonColors(
    contentColor = CortoCream,
    disabledContentColor = CortoMutedOnInk.copy(alpha = 0.5f),
)

/**
 * The playhead is read through a tenths-of-a-second bucket, so only this small scope recomposes, at most ten
 * times a second during playback, instead of every frame.
 */
@Composable
private fun TimeReadout(playhead: PlayheadState, totalUs: Long, remainingUs: Long, modifier: Modifier = Modifier) {
    val tenths by remember(playhead) { derivedStateOf { playhead.positionUs / TENTH_US } }
    val positionUs = tenths * TENTH_US
    val description = TimelineText.readoutDescription(positionUs, totalUs, remainingUs)
    Column(modifier.testTag("timeline.readout").clearAndSetSemantics { contentDescription = description }) {
        Text(
            text = "${Timecode.clockWithTenths(positionUs)} / ${Timecode.clock(totalUs)}",
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
            color = CortoCream,
            overflow = TextOverflow.Clip,
        )
        Text(
            text = TimelineText.remainingLabel(remainingUs),
            style = MaterialTheme.typography.labelMedium,
            color = if (TimelineText.isRemainingLow(remainingUs)) CortoSun else CortoMutedOnInk,
        )
    }
}

@Composable
private fun AddTrackButton(project: Project, onIntent: (EditorIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val choices = remember(project) { AddTrackChoices.of(project) }
    Box {
        IconButton(
            onClick = { open = true },
            colors = transportColors(),
            modifier = Modifier.testTag("timeline.addTrack"),
        ) {
            Icon(Icons.Rounded.LibraryAdd, contentDescription = "Add track")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in choices) {
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    enabled = choice.enabled,
                    onClick = {
                        open = false
                        onIntent(EditorIntent.AddTrack(choice.type))
                    },
                )
            }
        }
    }
}
