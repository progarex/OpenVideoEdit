package org.libreframe.app.studio.ui.panels

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.edit.RemoveTransition
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.model.TransitionType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.displayLabel
import org.libreframe.app.studio.presentation.parseTransitionSeconds
import org.libreframe.app.studio.presentation.transitionDraftError
import org.libreframe.app.studio.presentation.transitionSeamFor
import org.libreframe.app.studio.presentation.transitionSeams
import org.libreframe.app.studio.presentation.transitionSeconds
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.theme.minTouchTarget

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun TransitionPanel(state: EditorUiState, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val project = state.project
    val seams = remember(project) { transitionSeams(project) }
    val seam = transitionSeamFor(project, state.selection.clipId)
    if (seam == null) {
        PanelMessage("Transition", "Add two videos to the main track, then select the join between them.", onDone)
        return
    }
    val current = seam.transition
    var type by remember(seam.left.id, seam.right.id, current) {
        mutableStateOf(current?.type ?: TransitionType.CROSS_DISSOLVE)
    }
    var seconds by remember(seam.left.id, seam.right.id, current) {
        mutableStateOf(transitionSeconds(current?.durationUs ?: 400_000L))
    }
    val durationUs = parseTransitionSeconds(seconds)
    val error = transitionDraftError(project, seam, type, durationUs)
    val locked = project.mainTrack.locked
    val canEdit = !locked && state.transitionPreviewUnavailableReason == null
    val maximum = TransitionRules.maxDurationUs(project, seam.left.id, seam.right.id)
    val index = seams.indexOf(seam)
    var confirmingHandles by remember(seam.left.id, seam.right.id) { mutableStateOf(false) }
    val preparation = durationUs?.takeIf {
        it in TransitionRules.MIN_DURATION_US..TransitionRules.MAX_DURATION_US && current == null
    }?.let {
        org.libreframe.app.studio.domain.edit.PrepareAndSetTransition(
            org.libreframe.app.studio.domain.model.Transition("handle-preview", seam.left.id, seam.right.id, type, it),
        ).apply(project)
    }
    val prepared = (preparation as? org.libreframe.app.studio.domain.edit.EditOutcome.Applied)?.project
    if (confirmingHandles && prepared != null) {
        AlertDialog(
            onDismissRequest = { confirmingHandles = false },
            title = { Text("Trim spare footage for this transition?") },
            text = {
                Text(
                    "This trims the end of the first clip and/or the start of the second to create missing source handles. " +
                        "Main video length changes from ${transitionSeconds(project.mainTrack.durationUs)} to " +
                        "${transitionSeconds(prepared.mainTrack.durationUs)} s. Later main clips move earlier. " +
                        "Text, graphics and music keep their project times. Originals are unchanged; Undo reverses the whole edit.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingHandles = false
                    onIntent(EditorIntent.PrepareTransition(seam.left.id, type, durationUs))
                }, modifier = Modifier.minTouchTarget().testTag("transition.confirm-handles")) { Text("Trim, apply & preview") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingHandles = false }, modifier = Modifier.minTouchTarget()) { Text("Cancel") }
            },
        )
    }
    PanelScaffold(
        title = "Transition",
        onDone = onDone,
        doneLabel = "Close",
        footer = {
            val applied = current?.let { "${it.type.displayLabel()} (${transitionSeconds(it.durationUs)} s)" } ?: "None"
            SupportingText("Applied: $applied. Selecting a style is a draft until you apply it.")
            if (error != null) SupportingText(error)
            state.transitionPreviewUnavailableReason?.let { SupportingText(it) }
            if (locked) SupportingText("Unlock the main track to edit transitions.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { durationUs?.let { onIntent(EditorIntent.ApplyTransition(seam.left.id, type, it)) } },
                    enabled = canEdit && error == null,
                    modifier = Modifier.minTouchTarget().testTag("transition.apply"),
                ) { Text("Apply & preview") }
                if (current == null && error != null && prepared != null) {
                    TextButton(
                        onClick = { confirmingHandles = true },
                        enabled = canEdit,
                        modifier = Modifier.minTouchTarget().testTag("transition.prepare-handles"),
                    ) { Text("Trim handles...") }
                }
                if (current != null) {
                    TextButton(
                        onClick = { onIntent(EditorIntent.PreviewTransition(seam.left.id)) },
                        enabled = state.transitionPreviewUnavailableReason == null,
                        modifier = Modifier.minTouchTarget().testTag("transition.preview"),
                    ) { Text("Preview applied") }
                    TextButton(
                        onClick = { onIntent(EditorIntent.Edit(RemoveTransition(current.id))) },
                        enabled = !locked,
                        modifier = Modifier.minTouchTarget().testTag("transition.remove"),
                    ) { Text("Remove") }
                }
            }
        },
    ) {
        SupportingText("${index + 1} of ${seams.size}: ${seam.label} at ${Timecode.clockWithTenths(seam.timeUs)}")
        SupportingText("Duration range: 0.1 to 2 s. Maximum here: ${transitionSeconds(maximum)} s.")
        if (maximum < TransitionRules.MIN_DURATION_US) {
            SupportingText("This join has no usable spare footage. Trim the end of the first video and the start of the second, or choose another join.")
        }
        ChipGroup {
            ChoiceChip("Previous join", false, {
                onIntent(EditorIntent.OpenTransition(seams[index - 1].left.id))
            }, enabled = index > 0)
            ChoiceChip("Next join", false, {
                onIntent(EditorIntent.OpenTransition(seams[index + 1].left.id))
            }, enabled = index < seams.lastIndex)
        }
        ChipGroup {
            TransitionType.entries.forEach { option ->
                ChoiceChip(option.displayLabel(), type == option, { type = option }, enabled = canEdit)
            }
        }
        OutlinedTextField(
            value = seconds,
            onValueChange = { seconds = it },
            label = { Text("Duration (seconds)") },
            singleLine = true,
            enabled = canEdit,
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("transition.duration"),
        )
        SupportingText("Maximum at this join: ${transitionSeconds(maximum)} s. Range: 0.1 to 2 s.")
        if (maximum >= 100_000L && durationUs != maximum) {
            TextButton(
                onClick = { seconds = transitionSeconds(maximum) },
                enabled = canEdit,
                modifier = Modifier.minTouchTarget(),
            ) { Text("Use maximum duration") }
        }
        if (maximum < 100_000L) {
            SupportingText("Trim the end of the first video and the start of the second to leave extra source frames.")
        }
        SupportingText("Timeline length stays unchanged. Uses extra trimmed source frames; audio keeps its cut at the join.")
        SupportingText("Apply & preview commits the chosen style and plays from just before this join. Close does not apply pending changes.")
    }
}
