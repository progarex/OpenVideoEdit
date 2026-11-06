package org.libreframe.app.studio.ui.topbar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.ui.common.spokenDuration
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.minTouchTarget

enum class RemainingTone { Normal, Low, Empty }

/** Remaining project time: amber under 2:00, red at zero. Each tone also changes the icon, never colour alone. */
fun remainingTone(remainingUs: Long): RemainingTone = when {
    remainingUs <= 0L -> RemainingTone.Empty
    remainingUs < 2L * 60L * StudioLimits.US_PER_SECOND -> RemainingTone.Low
    else -> RemainingTone.Normal
}

private const val MAX_NAME_CHARS = 80

@Composable
fun TopBar(
    state: EditorUiState,
    snackbarHostState: SnackbarHostState,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val exportBlocked = state.missingSources.isNotEmpty()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = StudioDimens.topBarHeight)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(onClick = { onIntent(EditorIntent.NavigateBack) }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        ProjectTitle(
            name = state.project.name,
            remainingUs = state.remainingUs,
            onClick = { renaming = true },
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onIntent(EditorIntent.Undo) }, enabled = state.canUndo) {
            Icon(
                Icons.AutoMirrored.Filled.Undo,
                contentDescription = state.undoLabel?.let { "Undo $it" } ?: "Undo",
            )
        }
        IconButton(onClick = { onIntent(EditorIntent.Redo) }, enabled = state.canRedo) {
            Icon(
                Icons.AutoMirrored.Filled.Redo,
                contentDescription = state.redoLabel?.let { "Redo $it" } ?: "Redo",
            )
        }
        ExportButton(
            blocked = exportBlocked,
            onClick = {
                if (exportBlocked) {
                    val count = state.missingSources.size
                    val reason = "Can't export: ${if (count == 1) "1 media file is" else "$count media files are"} " +
                        "no longer accessible. Delete those clips or add the videos again."
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(reason)
                    }
                } else {
                    onIntent(EditorIntent.OpenExport)
                }
            },
        )
    }

    if (renaming) {
        RenameDialog(
            currentName = state.project.name,
            onDismiss = { renaming = false },
            onConfirm = { name ->
                renaming = false
                onIntent(EditorIntent.Rename(name))
            },
        )
    }
}

/** Name plus remaining time as one rename target: both stay readable beside Undo, Redo and Export on a narrow screen. */
@Composable
private fun ProjectTitle(name: String, remainingUs: Long, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .minTouchTarget()
            .clickable(onClickLabel = "Rename project", role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                Icons.Filled.Edit,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RemainingStatus(remainingUs)
    }
}

@Composable
private fun RemainingStatus(remainingUs: Long) {
    val scheme = MaterialTheme.colorScheme
    val tone = remainingTone(remainingUs)
    val (color, icon) = when (tone) {
        RemainingTone.Normal -> scheme.onSurfaceVariant to Icons.Filled.Timer
        RemainingTone.Low -> scheme.secondary to Icons.Filled.Warning
        RemainingTone.Empty -> scheme.error to Icons.Filled.ErrorOutline
    }
    val spoken = when (tone) {
        RemainingTone.Normal -> "${spokenDuration(remainingUs)} left in the project"
        RemainingTone.Low -> "Only ${spokenDuration(remainingUs)} left in the project"
        RemainingTone.Empty -> "No time left in the project. The limit is ${spokenDuration(StudioLimits.MAX_PROJECT_DURATION_US)}"
    }
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp), tint = color)
        Text("${Timecode.clock(remainingUs)} left", style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
private fun ExportButton(blocked: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier
            .padding(start = 4.dp, end = 4.dp)
            .minTouchTarget()
            .semantics { if (blocked) stateDescription = "Unavailable. Some media files can't be read" },
        shape = RoundedCornerShape(24.dp),
        contentPadding = ButtonDefaults.ContentPadding,
        colors = if (blocked) {
            ButtonDefaults.buttonColors(containerColor = scheme.surfaceContainerHighest, contentColor = scheme.onSurfaceVariant)
        } else {
            ButtonDefaults.buttonColors()
        },
    ) {
        Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("Export", modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun RenameDialog(currentName: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(currentName, TextRange(0, currentName.length)))
    }
    val focus = remember { FocusRequester() }
    val trimmed = field.text.trim()
    val canSave = trimmed.isNotEmpty()
    val submit = { if (canSave) onConfirm(trimmed) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename project") },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { if (it.text.length <= MAX_NAME_CHARS) field = it },
                singleLine = true,
                label = { Text("Project name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = canSave, modifier = Modifier.minTouchTarget()) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.minTouchTarget()) { Text("Cancel") }
        },
    )
}
