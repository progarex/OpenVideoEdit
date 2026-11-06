package org.libreframe.app.studio.ui.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.libreframe.app.studio.domain.model.ExportCodec
import org.libreframe.app.studio.domain.model.ExportResolution
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.ExportUiState
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.SectionLabel
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.theme.StudioDimens

private val ExportSettingsSaver: Saver<ExportSettings, Any> = listSaver(
    save = { listOf(it.resolution.name, it.frameRate, it.codec.name) },
    restore = {
        ExportSettings(
            resolution = ExportResolution.valueOf(it[0] as String),
            frameRate = it[1] as Int,
            codec = ExportCodec.valueOf(it[2] as String),
        )
    },
)

/** True when the chosen settings are ones phones commonly cannot encode, so the sheet should warn up front. */
internal fun needsDeviceSupportNote(settings: ExportSettings): Boolean =
    settings.resolution == ExportResolution.P2160 || settings.frameRate >= 60 || settings.codec == ExportCodec.H265

internal fun outputSummary(project: Project, settings: ExportSettings): String {
    val (width, height) = project.aspectRatio.sizeForShortSide(settings.resolution.shortSide)
    return "Output: $width\u00D7$height, ${settings.frameRate} fps, ${settings.codec.label}"
}

internal fun elapsedLabel(elapsedMs: Long): String = Timecode.clock(elapsedMs * 1000L)

/**
 * Bottom sheet for the whole export flow. It stays on screen from the chooser until the user closes it; the view model
 * owns the job, so a running export can only be left through Cancel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportSheet(
    export: ExportUiState,
    project: Project,
    onIntent: (EditorIntent) -> Unit,
) {
    val running by rememberUpdatedState(export is ExportUiState.Running)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> target != SheetValue.Hidden || !running },
    )
    val scope = rememberCoroutineScope()
    val latestIntent by rememberUpdatedState(onIntent)
    val dismiss: () -> Unit = {
        scope.launch {
            sheetState.hide()
            latestIntent(EditorIntent.DismissExport)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!running) dismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .animateContentSize()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (export) {
                is ExportUiState.Configuring -> ConfigureContent(export, project, onIntent, dismiss)
                is ExportUiState.Running -> RunningContent(export, onIntent)
                is ExportUiState.Done -> DoneContent(export, onIntent, dismiss)
                is ExportUiState.Failed -> FailedContent(export, dismiss)
                ExportUiState.Idle -> Spacer(Modifier.height(1.dp))
            }
        }
    }
}

@Composable
private fun SheetTitle(text: String, announce: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics {
            heading()
            if (announce) liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun ConfigureContent(
    export: ExportUiState.Configuring,
    project: Project,
    onIntent: (EditorIntent) -> Unit,
    onClose: () -> Unit,
) {
    var settings by rememberSaveable(stateSaver = ExportSettingsSaver) { mutableStateOf(export.settings) }
    val blocked = export.blockedReason

    SheetTitle("Export video")
    SectionLabel("Resolution")
    ChipGroup {
        ExportResolution.entries.forEach { resolution ->
            ChoiceChip(
                label = resolution.label,
                selected = settings.resolution == resolution,
                onClick = { settings = settings.copy(resolution = resolution) },
            )
        }
    }
    SectionLabel("Frame rate")
    ChipGroup {
        ExportSettings.FRAME_RATES.forEach { fps ->
            ChoiceChip(
                label = "$fps fps",
                selected = settings.frameRate == fps,
                onClick = { settings = settings.copy(frameRate = fps) },
            )
        }
    }
    SectionLabel("Format")
    ChipGroup {
        ExportCodec.entries.forEach { codec ->
            ChoiceChip(
                label = codec.label,
                selected = settings.codec == codec,
                onClick = { settings = settings.copy(codec = codec) },
            )
        }
    }
    Text(outputSummary(project, settings), style = MaterialTheme.typography.bodyMedium)
    if (needsDeviceSupportNote(settings)) {
        SupportingText("4K, 60 fps and H.265 depend on your phone's encoder. If it can't produce them, the export may fail or use a lower setting.")
    }
    if (blocked != null) {
        SupportingText(blocked, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = StudioDimens.minTarget)) { Text("Cancel") }
        Button(
            onClick = { onIntent(EditorIntent.StartExport(settings)) },
            enabled = blocked == null,
            modifier = Modifier.heightIn(min = StudioDimens.minTarget),
        ) { Text("Start export") }
    }
}

@Composable
private fun RunningContent(export: ExportUiState.Running, onIntent: (EditorIntent) -> Unit) {
    val started = export.fraction > 0f
    SheetTitle("Exporting")
    if (started) {
        LinearProgressIndicator(progress = { export.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    val percent = if (started) "${(export.fraction.coerceIn(0f, 1f) * 100f).toInt()}% \u00B7 " else "Preparing \u00B7 "
    Text("$percent${elapsedLabel(export.elapsedMs)} elapsed", style = MaterialTheme.typography.bodyMedium)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(onClick = { onIntent(EditorIntent.CancelExport) }, modifier = Modifier.heightIn(min = StudioDimens.minTarget)) {
            Text("Cancel export")
        }
    }
}

@Composable
private fun DoneContent(export: ExportUiState.Done, onIntent: (EditorIntent) -> Unit, onClose: () -> Unit) {
    SheetTitle("Export saved", announce = true)
    Text("Saved as ${export.displayName}", style = MaterialTheme.typography.bodyMedium)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = StudioDimens.minTarget)) { Text("Close") }
        Button(onClick = { onIntent(EditorIntent.ShareExport) }, modifier = Modifier.heightIn(min = StudioDimens.minTarget)) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            Text("Share")
        }
    }
}

@Composable
private fun FailedContent(export: ExportUiState.Failed, onClose: () -> Unit) {
    var showTechnical by rememberSaveable { mutableStateOf(false) }
    SheetTitle("Export failed", announce = true)
    Text(export.message, style = MaterialTheme.typography.bodyMedium)
    val technical = export.technical
    if (technical != null) {
        TextButton(
            onClick = { showTechnical = !showTechnical },
            modifier = Modifier
                .heightIn(min = StudioDimens.minTarget)
                .semantics { stateDescription = if (showTechnical) "Expanded" else "Collapsed" },
        ) { Text(if (showTechnical) "Hide technical details" else "Show technical details") }
        AnimatedVisibility(visible = showTechnical) {
            SelectionContainer {
                Text(
                    text = technical,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Button(onClick = onClose, modifier = Modifier.heightIn(min = StudioDimens.minTarget)) { Text("Close") }
    }
}
