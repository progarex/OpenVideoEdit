package org.libreframe.app.studio

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.libreframe.app.studio.presentation.EditorEffect
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorViewModel
import org.libreframe.app.studio.presentation.ExportUiState
import org.libreframe.app.studio.presentation.HapticKind
import org.libreframe.app.studio.presentation.PickerKind
import org.libreframe.app.studio.presentation.SubAction
import org.libreframe.app.studio.ui.EditorScreen

private const val MAX_PICKED_VIDEOS = 20
private const val LONG_MESSAGE_CHARS = 70

/**
 * The Android side of the editor: it owns everything that needs an Activity or a Context (system pickers, the
 * microphone permission, the share sheet, haptics, snackbars, back handling, keeping the screen awake) and forwards
 * results to the ViewModel as intents. The screen itself stays stateless. With [pickMediaOnStart] (a project just
 * created on the projects home) the video picker opens once, as if Add videos had been tapped.
 */
@Composable
fun StudioHost(
    viewModel: EditorViewModel,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    pickMediaOnStart: Boolean = false,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val previewPlayer by viewModel.previewPlayer.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val onIntent: (EditorIntent) -> Unit = remember(viewModel) { { intent -> viewModel.onIntent(intent) } }
    val latestState by rememberUpdatedState(state)
    val latestOnFinish by rememberUpdatedState(onFinish)

    // The kind survives process death while the system picker is in front, so the result can still be routed.
    var pendingPicker by rememberSaveable { mutableStateOf<String?>(null) }
    var showMicRationale by rememberSaveable { mutableStateOf(false) }

    fun showMessage(message: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel != null || message.length > LONG_MESSAGE_CHARS) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) onAction()
        }
    }

    fun deliverPicked(uris: List<Uri>) {
        val kind = pendingPicker?.let { name -> PickerKind.entries.firstOrNull { it.name == name } }
        pendingPicker = null
        if (kind != null && uris.isNotEmpty()) onIntent(EditorIntent.MediaPicked(kind, uris.map { it.toString() }))
    }

    val multiVideoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKED_VIDEOS),
    ) { uris -> deliverPicked(uris) }
    val singleMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        deliverPicked(listOfNotNull(uri))
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        deliverPicked(listOfNotNull(uri))
    }

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            granted -> onIntent(EditorIntent.RecordPermissionResult(true))
            // "Don't ask again": the system will not show its dialog any more, so point the user at Settings.
            isMicrophonePermanentlyDenied(context) -> showMessage(
                message = "Microphone access is turned off for Corto. Allow it in Settings to record your voice.",
                actionLabel = "Settings",
                onAction = { openAppSettings(context) },
            )
            else -> onIntent(EditorIntent.RecordPermissionResult(false))
        }
    }

    val handleEffect by rememberUpdatedState<(EditorEffect) -> Unit> { effect ->
        when (effect) {
            is EditorEffect.Snackbar -> showMessage(
                message = effect.message,
                actionLabel = effect.actionLabel,
                onAction = { effect.action?.let(onIntent) },
            )

            is EditorEffect.Haptic -> haptics.performHapticFeedback(effect.kind.toFeedbackType())

            is EditorEffect.LaunchPicker -> {
                pendingPicker = effect.kind.name
                try {
                    when (effect.kind) {
                        PickerKind.VIDEOS_APPEND, PickerKind.VIDEOS_AT_PLAYHEAD ->
                            multiVideoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        PickerKind.OVERLAY_VIDEO ->
                            singleMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        PickerKind.AUDIO_FILE -> documentPicker.launch(arrayOf("audio/*"))
                        // Files rather than the photo picker: transparent PNG/WebP stickers usually live in Downloads.
                        PickerKind.STICKER_FILE -> documentPicker.launch(arrayOf("image/png", "image/webp", "image/*"))
                        PickerKind.PICTURE ->
                            singleMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                } catch (e: ActivityNotFoundException) {
                    pendingPicker = null
                    showMessage("This device has no app that can pick files.")
                }
            }

            EditorEffect.RequestRecordPermission -> {
                if (hasMicrophonePermission(context)) {
                    onIntent(EditorIntent.RecordPermissionResult(true))
                } else {
                    showMicRationale = true
                }
            }

            is EditorEffect.Share -> if (!share(context, effect.uri)) showMessage("There is no app to share this video with.")

            EditorEffect.NavigateBack -> latestOnFinish()
        }
    }

    // Effects wait while the screen is stopped, so a result that finishes in the background is shown on return.
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect -> handleEffect(effect) }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onHostStopped() }

    // Saved, so returning from the picker or a configuration change does not open it again.
    var startPickDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        if (pickMediaOnStart && !startPickDone) {
            startPickDone = true
            onIntent(EditorIntent.RunSubAction(SubAction.MEDIA_APPEND))
        }
    }

    val keepScreenOn = state.isPlaying || state.export is ExportUiState.Running || state.recording != null
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    // Always enabled so every back press reaches the ViewModel, which refuses it while exporting or recording.
    BackHandler {
        val current = latestState
        val expanded = current.expandedTool
        when {
            current.panel != null -> onIntent(EditorIntent.ClosePanel)
            expanded != null -> onIntent(EditorIntent.ToggleTool(expanded))
            current.export is ExportUiState.Configuring || current.export is ExportUiState.Done ||
                current.export is ExportUiState.Failed -> onIntent(EditorIntent.DismissExport)
            else -> onIntent(EditorIntent.NavigateBack)
        }
    }

    EditorScreen(
        state = state,
        playhead = viewModel.playhead,
        player = previewPlayer,
        thumbnails = viewModel.thumbnails,
        waveforms = viewModel.waveforms,
        snackbarHostState = snackbarHostState,
        onIntent = onIntent,
        modifier = modifier,
    )

    if (showMicRationale) {
        AlertDialog(
            onDismissRequest = { showMicRationale = false },
            title = { Text("Record your voice?") },
            text = {
                Text(
                    "Corto records with your microphone only on this device, and only after you tap Record voice. " +
                        "The recording stays in the app until you add it to your project.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMicRationale = false
                        microphone.launch(Manifest.permission.RECORD_AUDIO)
                    },
                ) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { showMicRationale = false }) { Text("Not now") } },
        )
    }
}

private fun HapticKind.toFeedbackType(): HapticFeedbackType = when (this) {
    HapticKind.SPLIT -> HapticFeedbackType.LongPress
    HapticKind.SNAP -> HapticFeedbackType.TextHandleMove
    HapticKind.LIMIT_REACHED ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackType.Reject else HapticFeedbackType.LongPress
    HapticKind.CONFIRM ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackType.Confirm else HapticFeedbackType.TextHandleMove
}

private fun hasMicrophonePermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun isMicrophonePermanentlyDenied(context: Context): Boolean {
    val activity = context.findActivity() ?: return false
    return !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        // No settings screen to open; the snackbar text already explains what to do.
    }
}

/** Opens the system share sheet for the exported video. Returns false when no app can handle it. */
private fun share(context: Context, uri: String): Boolean {
    val video = Uri.parse(uri)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, video)
        clipData = ClipData.newRawUri(null, video)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, "Share video").apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(chooser)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
