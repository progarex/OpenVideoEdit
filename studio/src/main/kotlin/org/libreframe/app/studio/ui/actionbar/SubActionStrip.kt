package org.libreframe.app.studio.ui.actionbar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.RecordingUiState
import org.libreframe.app.studio.presentation.SubAction
import org.libreframe.app.studio.presentation.SubActionState
import org.libreframe.app.studio.presentation.ToolState
import org.libreframe.app.studio.ui.common.ChipBody
import org.libreframe.app.studio.ui.theme.StudioMotion

/** What the strip last showed, so the exit animation keeps its content after the ViewModel clears `expandedTool`. */
private class LastShown {
    var tool: PrimaryTool? = null
    var states: List<ToolState> = emptyList()
    var recording: RecordingUiState? = null
}

/**
 * Chips of the expanded tool, directly above the bottom bar (or the recording bar while a recording runs).
 * [toolStates] is read inside this composable only, so the caller can back it with a derivedStateOf over the playhead.
 */
@Composable
fun SubActionStrip(
    expandedTool: PrimaryTool?,
    recording: RecordingUiState?,
    toolStates: () -> List<ToolState>,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val last = remember { LastShown() }
    val states = toolStates()
    if (expandedTool != null) {
        last.tool = expandedTool
        last.states = states
    }
    if (recording != null) last.recording = recording else if (expandedTool != null) last.recording = null
    val shownTool = expandedTool ?: last.tool
    val shownStates = if (expandedTool != null) states else last.states
    val shownRecording = recording ?: last.recording

    AnimatedVisibility(
        visible = expandedTool != null || recording != null,
        modifier = modifier,
        enter = expandVertically(tween(StudioMotion.ENTER_MS)) +
            slideInVertically(tween(StudioMotion.ENTER_MS)) { it / 2 } +
            fadeIn(tween(StudioMotion.ENTER_MS)),
        exit = shrinkVertically(tween(StudioMotion.EXIT_MS)) +
            slideOutVertically(tween(StudioMotion.EXIT_MS)) { it / 2 } +
            fadeOut(tween(StudioMotion.EXIT_MS)),
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface) {
            if (shownRecording != null) {
                RecordingBar(shownRecording, onIntent)
            } else {
                Crossfade(targetState = shownTool, animationSpec = tween(StudioMotion.CROSSFADE_MS), label = "sub-actions") { tool ->
                    if (tool != null) {
                        ChipRow(tool, shownStates.firstOrNull { it.tool == tool }?.subActions.orEmpty(), onIntent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChipRow(tool: PrimaryTool, chips: List<SubActionState>, onIntent: (EditorIntent) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { paneTitle = "${tool.label} options" }
            .horizontalScroll(rememberScrollState())
            .let { if (tool == PrimaryTool.SPEED) it.selectableGroup() else it }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            SubActionChip(state = chip, onClick = { onIntent(EditorIntent.RunSubAction(chip.action)) })
        }
    }
}

private enum class ChipKind { Button, Toggle, Radio }

private fun SubAction.kind(): ChipKind = when (this) {
    SubAction.AUDIO_MUTE, SubAction.ADJUST_FLIP_H, SubAction.ADJUST_FLIP_V -> ChipKind.Toggle
    SubAction.SPEED_HALF, SubAction.SPEED_NORMAL, SubAction.SPEED_DOUBLE, SubAction.SPEED_CUSTOM -> ChipKind.Radio
    else -> ChipKind.Button
}

/**
 * One sub-action. A disabled chip is dimmed and described as unavailable but stays clickable, so a tap (also with
 * TalkBack) reaches the ViewModel, which answers with the reason.
 */
@Composable
internal fun SubActionChip(state: SubActionState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val action = state.action
    val tap = {
        if (!state.enabled) haptic.performHapticFeedback(HapticFeedbackType.Reject)
        onClick()
    }
    val unavailable = if (state.enabled) {
        null
    } else {
        listOfNotNull("Unavailable.", state.disabledReason).joinToString(" ")
    }
    val interaction = when (action.kind()) {
        ChipKind.Toggle -> Modifier.toggleable(value = state.checked, role = Role.Switch, onValueChange = { tap() })
        ChipKind.Radio -> Modifier.selectable(selected = state.checked, role = Role.RadioButton, onClick = tap)
        ChipKind.Button -> Modifier.clickable(
            onClickLabel = if (state.enabled) null else "Show why unavailable",
            role = Role.Button,
            onClick = tap,
        )
    }.let { base ->
        if (unavailable == null) base else base.semantics { stateDescription = unavailable }
    }
    ChipBody(
        label = action.label,
        checked = state.checked,
        icon = action.icon(),
        dimmed = !state.enabled,
        interaction = interaction,
        modifier = modifier,
    )
}
