package org.libreframe.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.MediaPlayer
import android.graphics.Bitmap
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.net.toUri
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private val editorNativePreviewMutex = Mutex()

class MainActivity : ComponentActivity() {
    private val editor: EditorViewModel by viewModels()
    private val projects get() = editor.projects
    private var currentProject: EditProject? = null
    private var currentEditRevision: Long? = null
    private var segmentContextProjectId: String? = null
    private var segmentController: SelectedSegmentEditorController? = null
    private var graphicsController: GraphicsEditorController? = null
    private var pictureController: SelectedPictureEditorController? = null
    private var soundController: SelectedSoundEditorController? = null
    private var deleteController: SelectedDeleteEditorController? = null
    private var moveController: SelectedMoveEditorController? = null
    private var duplicateController: SelectedDuplicateEditorController? = null
    private var mergeController: SelectedMergeEditorController? = null
    private var transitionController: TransitionEditorController? = null
    private var videoOverlayController: VideoOverlayEditorController? = null
    private val videoOverlayLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private var trimClipController: SelectedTrimEditorController? = null
    private var appendController: SelectedAppendEditorController? = null
    private val videoAppendLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private val subtitleImportLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private val subtitleExportLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private var sequenceTitleController: SequenceTitleEditorController? = null
    private var manualCaptionController: ManualCaptionEditorController? = null
    private var sequenceMusicController: SequenceMusicEditorController? = null
    private val graphicLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private var pendingTrim: PendingTrim? = null

    private data class PendingTrim(
        val expectedRevision: Long,
        val operationId: String,
        val action: EditAction.ReplaceProject,
    )
    private data class PendingVisual(
        val expectedRevision: Long,
        val operationId: String,
        val change: VisualChange,
    )
    private data class PendingTitle(
        val expectedRevision: Long,
        val operationId: String,
        val change: TitleChange,
    )
    private data class PendingAudio(val expectedRevision: Long, val operationId: String, val change: AudioChange)
    private data class SourceInspection(
        val uri: String,
        val displayName: String,
        val durationUs: Long,
        val snapshot: VisualSnapshot,
        val plan: SequenceRenderPlan?,
        val controlPlan: SequenceRenderPlan?,
        val renderError: String?,
    )
    private var previewFrame: EditorPreviewFrame? = null
    private var trimControls: TrimRangeView? = null
    private var visualInspector: VisualInspectorView? = null
    private var titleEditor: TitleEditorView? = null
    private var audioEditor: AudioEditorView? = null
    private var audioDraft: EditorAudioDraft? = null
    private var pendingAudio: PendingAudio? = null
    private var recoveredAcceptedAudio: PendingAudio? = null
    private var audioReview: AudioReview? = null
    private var audioReviewGeneration = 0L
    private var audioReviewJob: Job? = null
    private var audioSaveState = EditorWidgetSaveState.SAVED
    private var audioSaveMessage: String? = null
    private var audioSelectionRequestId: String? = null
    private var audioMusicSlot = 0
    private var audioAuditionPlaying = false
    private var audioAuditionMessage: String? = null
    private var audioListenGeneration = 0L
    private var audioListenJob: Job? = null
    private val musicLaunchers = mutableMapOf<String, ActivityResultLauncher<Intent>>()
    private var titleDraft: EditorTitleDraft? = null
    private var titleReview: TitleReview? = null
    private var pendingTitle: PendingTitle? = null
    private var titleSaveState = EditorWidgetSaveState.SAVED
    private var titleSaveMessage: String? = null
    private var titleReceipt: String? = null
    private var titleFrameReviewed = false
    private var titleReviewGeneration = 0L
    private var titleReviewJob: Job? = null
    private var titleCanvasConsent = false
    private var titleCanvasDialog: AlertDialog? = null
    private var acceptedVisualUi: VisualInspectorUiState? = null
    private var currentRenderPlan: SequenceRenderPlan? = null
    private var pendingVisual: PendingVisual? = null
    private var pendingTrimCandidate: TrimRangeCandidate? = null
    private var visualDraft: VisualInspectorCandidate? = null
    private var visualRaw = emptyMap<VisualNumericField, String>()
    private var visualSaveState = EditorWidgetSaveState.SAVED
    private var visualSaveMessage: String? = null
    private var trimSaveState = EditorWidgetSaveState.SAVED
    private var trimSaveMessage: String? = null
    private var rawTrimDirty = false
    private var editorGeneration = 0L
    private val previewGeneration = AtomicLong()
    private val sourceGeneration = AtomicLong()
    private var nativePreviewJob: Job? = null
    private var mutationJob: Job? = null
    private var mutationBusy = false
    private var composedImage: ImageView? = null
    private var ownedPreviewBitmap: Bitmap? = null
    private var rawController: MediaController? = null
    private var compareOriginal = false
    private var desiredSourceTimeUs = 0L
    private var previewFrameIndex = 0
    private var visualEligible = false
    private var visualEligibilityMessage: String? = null
    private var undoButton: MaterialButton? = null
    private var redoButton: MaterialButton? = null
    private var earlierFrameButton: MaterialButton? = null
    private var laterFrameButton: MaterialButton? = null
    private var renderedExportButton: MaterialButton? = null
    private var historyCursor = 0
    private var historySize = 0
    private var startInput: EditText? = null
    private var endInput: EditText? = null
    private var draftStatus: TextView? = null
    private var exportStatus: TextView? = null
    private var deliveryTray: OutputDeliveryTrayView? = null
    private var preview: VideoView? = null
    private var rangePreviewStatus: TextView? = null
    private var sourceStatus: TextView? = null
    private var exportButton: Button? = null
    private var relinkDialog: AlertDialog? = null
    private var relinkReviewJob: Job? = null
    private val relinkReviewGeneration = AtomicLong()
    private var mediaProgress: AlertDialog? = null
    private var sourceCheck: Job? = null
    private var exportReview: AlertDialog? = null
    private var rangePreviewTick: Runnable? = null
    private var rangePreviewGeneration = 0L
    private var sourceAvailable = false
    private var trimSaved = true
    private var showingAbout = false
    private var licenseDialog: AlertDialog? = null
    private var exportMascot: ImageView? = null
    private var lastMediaLabel: String? = null
    private var lastEditorUiFailure: String? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        showMessage(if (allowed) "Export notifications allowed." else
            "Notifications denied. Export can still run; Android shows it in the foreground-task manager.")
    }

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = editor.session
        if (pending.picker == Picker.MUSIC || pending.picker == Picker.GRAPHIC || pending.picker == Picker.APPEND_VIDEO ||
            pending.picker == Picker.VIDEO_OVERLAY ||
            pending.picker == Picker.SUBTITLE_IMPORT || pending.picker == Picker.SUBTITLE_EXPORT) {
            showMessage("Music results require their original request identity. The pending selection is kept.")
        } else if (result.resultCode != Activity.RESULT_OK || result.data?.data == null) {
            attempt("Could not clear the cancelled picker") {
                editor.updateSession(pending.copy(picker = null, pendingProjectId = null, recoveryFile = null))
            }
        } else {
            val data = requireNotNull(result.data)
            val uri = requireNotNull(data.data)
            attempt("Document operation failed") {
                editor.updateSession(pending.copy(picker = null, pendingProjectId = null, recoveryFile = null))
                when (pending.picker) {
                    Picker.IMPORT -> importVideo(uri, data.flags)
                    Picker.RELINK -> {
                        val projectId = requireNotNull(pending.pendingProjectId)
                        editor.runMediaOperation("Reading replacement source") { owner ->
                            owner.prepareRelink(projectId, uri, data.flags)
                            "Replacement ready for confirmation. The saved source is unchanged."
                        }
                    }
                    Picker.EXPORT -> {
                        check((pending.exportApproval != null) != (pending.renderApproval != null)) {
                            "No unique typed export approval was recovered. Review again and select a fresh destination."
                        }
                        editor.runMediaOperation("Checking export source") { owner ->
                            if (pending.renderApproval != null) {
                                owner.startRenderExport(uri, data.flags)
                            } else {
                                val approval = requireNotNull(pending.exportApproval)
                                check(approval.project.supportsSingleClipWorkflow && !approval.project.requiresRenderedExport) {
                                    "Sample-copy cannot export titles or visual settings. Review a rendered MP4 instead."
                                }
                                owner.startExport(approval.project, uri, data.flags)
                            }
                            "Export queued in a foreground service. It can continue while the editor is backgrounded."
                        }
                    }
                    Picker.RECOVERY -> {
                        val original = projects.original(requireNotNull(pending.recoveryFile))
                        val output = contentResolver.openOutputStream(uri, "wt")
                            ?: error("The recovery destination cannot be opened.")
                        output.use { it.write(original) }
                        showMessage("Original project copied. The private file was not changed.")
                    }
                    Picker.MUSIC -> error("Music results require the dedicated request-bound launcher.")
                    Picker.GRAPHIC -> error("Graphic results require the dedicated request-bound launcher.")
                    Picker.APPEND_VIDEO -> error("Append video results require the dedicated request-bound launcher.")
                    Picker.VIDEO_OVERLAY -> error("Video overlay results require the dedicated request-bound launcher.")
                    Picker.SUBTITLE_IMPORT, Picker.SUBTITLE_EXPORT ->
                        error("Subtitle results require their dedicated request-bound launcher.")
                    null -> error("No pending document operation was recovered. No export was started.")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        segmentContextProjectId = savedInstanceState?.getString("segmentContextProjectId")
        editor.outputDelivery.restore(savedInstanceState?.getBundle("outputDeliveryUi"))
        editor.galleryDelivery.restore(savedInstanceState?.getBundle("galleryDeliveryUi"))
        editor.session.musicPicker?.let { registerMusicPicker(it.requestId) }
        editor.session.graphicPicker?.let { registerGraphicPicker(it.operationId) }
        editor.session.videoAppendPicker?.let { registerVideoAppendPicker(it.requestId) }
        editor.session.videoOverlayPicker?.let { registerVideoOverlayPicker(it.requestId) }
        editor.session.subtitlePicker?.let { registerSubtitleImportPicker(it.requestId) }
        editor.session.subtitleExportRequestId?.let { registerSubtitleExportPicker(it) }
        restoreScreen(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) {
            if (videoOverlayController != null) videoOverlayController?.leave()
            else if (appendController != null) appendController?.leave()
            else if (transitionController != null) transitionController?.leave()
            else if (mergeController != null) mergeController?.leave()
            else if (sequenceMusicController != null) sequenceMusicController?.leave()
            else if (sequenceTitleController != null) sequenceTitleController?.leave()
            else if (manualCaptionController != null) manualCaptionController?.leave()
            else if (deleteController != null) deleteController?.leave()
            else if (moveController != null) moveController?.leave()
            else if (duplicateController != null) duplicateController?.leave()
            else if (trimClipController != null) trimClipController?.leave()
            else if (soundController != null) soundController?.leave()
            else if (pictureController != null) pictureController?.leave()
            else if (graphicsController != null) graphicsController?.leave()
            else if (segmentController != null) segmentController?.leave()
            else if (editor.isMediaBusy || mutationBusy) showMessage("Wait for the current save or media operation to finish.")
            else if (showingAbout) showProjects()
            else if (currentProject != null) leaveEditor() else finish()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    editor.status.collect {
                        exportStatus?.text = it.ifBlank { getString(R.string.export_idle) }
                        updateExportMascot()
                        updateEditorEnabled()
                    }
                }
                launch {
                    editor.outputDelivery.state.collect { bindOutputDelivery() }
                }
                launch {
                    editor.galleryDelivery.state.collect { state ->
                        if (state.working) {
                            cancelNativePreview()
                            preview?.pause()
                        }
                        updateEditorEnabled()
                    }
                }
                launch {
                    editor.exportJobs.busy.collect {
                        if (it) {
                            cancelNativePreview()
                            preview?.pause()
                        }
                        updateEditorEnabled()
                    }
                }
                launch {
                    editor.audioAuditionState.collect { state ->
                        val wasActive = audioAuditionPlaying
                        audioAuditionPlaying = state.phase != AudioAuditionPhase.CLOSED
                        audioAuditionMessage = "${state.phase.name.lowercase().replaceFirstChar { it.uppercase() }} · " +
                            EditorTimeDisplay.tenths(state.projectPositionUs.coerceAtLeast(0)).toPlainString() + " s" +
                            state.message?.let { "\n$it" }.orEmpty()
                        if (sequenceMusicController != null) sequenceMusicController?.updateEnabled()
                        else if (wasActive != audioAuditionPlaying) updateEditorEnabled() else bindAudioEditor()
                    }
                }
                launch {
                    editor.mediaOperation.collect { operation ->
                        if (operation.label != null) {
                            lastMediaLabel = operation.label
                            updateEditorEnabled()
                            if (mediaProgress?.isShowing != true) {
                                mediaProgress = MaterialAlertDialogBuilder(this@MainActivity)
                                    .setTitle("Working with media").setMessage(operation.label)
                                    .setCancelable(false).show()
                            }
                        } else {
                            mediaProgress?.dismiss()
                            mediaProgress = null
                            if (operation.message != null) {
                                editor.consumeMediaOutcome()
                                showMessage(operation.message)
                                val label = lastMediaLabel.orEmpty()
                                if (operation.failed && label == "Planning graphic-layer export") {
                                    android.util.Log.e("CortoGraphics", "Export planning failed: ${operation.message}")
                                }
                                val preserve = operation.failed || label.startsWith("Planning") || label.startsWith("Checking") ||
                                    label.contains("music", true) || label.startsWith("Preparing audio") || audioDraft != null
                                if (!operation.failed && label == "Discarding music selection") {
                                    val sequenceMusic = sequenceMusicController
                                    if (sequenceMusic != null) {
                                        sequenceMusic.selectionDiscarded()
                                        restoreScreen(sequenceMusic.capture())
                                    } else {
                                        audioEditor = null
                                        audioDraft = null
                                        pendingAudio = null
                                        audioReview = null
                                        audioSelectionRequestId = null
                                        restoreScreen()
                                    }
                                } else if (label.startsWith("Preparing audio")) {
                                    if (operation.failed) audioAuditionMessage = operation.message
                                    bindAudioEditor()
                                    updateEditorEnabled()
                                } else restoreScreen(if (preserve) captureEditorBundle() else null)
                                if (operation.failed && editor.session.pendingMusic != null) {
                                    audioSaveMessage = operation.message
                                    audioSaveState = EditorWidgetSaveState.FAILED
                                    bindAudioEditor()
                                }
                                lastMediaLabel = null
                                if (!operation.failed && label == "Opening music picker") launchPreparedMusicPicker()
                                if (!operation.failed && editor.session.relink != null) reviewPendingRelink()
                                if (!operation.failed && (editor.session.exportApproval != null || editor.session.renderApproval != null) &&
                                    editor.session.picker == null) reviewPendingExport()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        TitleImeTrace.record("activity#${System.identityHashCode(this)} save.beforeCapture", titleEditor?.textInput?.snapshot())
        outState.putAll(captureEditorBundle())
        super.onSaveInstanceState(outState)
        TitleImeTrace.record("activity#${System.identityHashCode(this)} save.afterSuper", titleEditor?.textInput?.snapshot())
    }

    override fun onPause() {
        videoOverlayController?.pause()
        transitionController?.pause()
        mergeController?.pause()
        appendController?.pause()
        trimClipController?.pause()
        duplicateController?.pause()
        moveController?.pause()
        deleteController?.pause()
        sequenceMusicController?.pause()
        sequenceTitleController?.pause()
        manualCaptionController?.pause()
        soundController?.pause()
        pictureController?.pause()
        graphicsController?.pause()
        segmentController?.pause()
        stopAudio()
        TitleImeTrace.record("activity#${System.identityHashCode(this)} pause.beforeSuper", titleEditor?.textInput?.snapshot())
        super.onPause()
        TitleImeTrace.record("activity#${System.identityHashCode(this)} pause.afterSuper", titleEditor?.textInput?.snapshot())
    }

    override fun onResume() {
        super.onResume()
        if (!editor.isMediaBusy && !mutationBusy) {
            if (videoOverlayController != null) videoOverlayController?.resume()
            else if (appendController != null) appendController?.resume()
            else if (transitionController != null) transitionController?.resume()
            else if (mergeController != null) mergeController?.resume()
            else if (sequenceMusicController != null) sequenceMusicController?.resume()
            else if (sequenceTitleController != null) sequenceTitleController?.resume()
            else if (manualCaptionController != null) manualCaptionController?.resume()
            else if (deleteController != null) deleteController?.resume()
            else if (moveController != null) moveController?.resume()
            else if (duplicateController != null) duplicateController?.resume()
            else if (trimClipController != null) trimClipController?.resume()
            else if (soundController != null) soundController?.resume()
            else if (pictureController != null) pictureController?.resume()
            else if (graphicsController != null) graphicsController?.resume()
            else if (segmentController != null) segmentController?.resume() else currentProject?.let(::refreshSource)
            if (editor.session.relink != null) reviewPendingRelink()
            if ((editor.session.exportApproval != null || editor.session.renderApproval != null) &&
                editor.session.picker == null) reviewPendingExport()
        }
    }

    override fun onStart() {
        editor.setForeground(true)
        super.onStart()
    }

    override fun onStop() {
        editor.outputDelivery.cancelPreparation()
        videoOverlayController?.pause()
        transitionController?.pause()
        mergeController?.pause()
        appendController?.pause()
        trimClipController?.pause()
        duplicateController?.pause()
        moveController?.pause()
        deleteController?.pause()
        sequenceMusicController?.pause()
        sequenceTitleController?.pause()
        manualCaptionController?.pause()
        soundController?.pause()
        pictureController?.pause()
        graphicsController?.pause()
        segmentController?.pause()
        TitleImeTrace.record("activity#${System.identityHashCode(this)} stop.beforeCapture", titleEditor?.textInput?.snapshot())
        titleDraft = titleEditor?.captureRawDraft() ?: titleDraft
        if (audioDraft != null) audioDraft = audioEditor?.captureRawDraft() ?: audioDraft
        stopAudio()
        cancelAudioReview()
        cancelTitleReview()
        relinkReviewGeneration.incrementAndGet()
        relinkReviewJob?.cancel()
        sourceGeneration.incrementAndGet()
        sourceCheck?.cancel()
        trimControls?.cancelPendingGesture()
        cancelNativePreview()
        preview?.pause()
        stopRangePreview()
        editor.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        videoOverlayController?.close()
        videoOverlayController = null
        transitionController?.close()
        transitionController = null
        appendController?.close()
        appendController = null
        mergeController?.close()
        mergeController = null
        videoAppendLaunchers.values.forEach { it.unregister() }
        videoAppendLaunchers.clear()
        subtitleImportLaunchers.values.forEach { it.unregister() }
        subtitleImportLaunchers.clear()
        subtitleExportLaunchers.values.forEach { it.unregister() }
        subtitleExportLaunchers.clear()
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        titleCanvasDialog?.dismiss()
        relinkDialog?.dismiss()
        exportReview?.dismiss()
        stopRangePreview()
        mediaProgress?.dismiss()
        licenseDialog?.dismiss()
        stopAudio()
        musicLaunchers.values.forEach { it.unregister() }
        musicLaunchers.clear()
        preview?.stopPlayback()
        sourceCheck?.cancel()
        cancelNativePreview()
        releasePreviewBitmap()
        super.onDestroy()
    }

    private fun restoreScreen(saved: Bundle? = null) {
        val error = editor.recoveryError
        if (error != null) {
            val content = column()
            content.addView(brandHeader())
            content.addView(mascot(R.drawable.corto_error_mascot, 200))
            content.addView(text(error, 18f))
            content.addView(button("Retry editor recovery") {
                editor.restore()
                restoreScreen()
            })
            content.addView(button("Reset editor state (keep projects)") {
                MaterialAlertDialogBuilder(this)
                    .setMessage("Keep a recovery copy of the editor journal and reset only editor/picker/job state? Saved projects and source media are not deleted.")
                    .setNegativeButton("Keep unchanged", null)
                    .setPositiveButton("Reset editor state") { _, _ ->
                        attempt("Reset failed") { editor.resetSession(); restoreScreen() }
                    }.show()
            })
            setContentView(scroll(content))
            return
        }
        val id = editor.session.projectId
        if (id == null) {
            if (saved?.getBoolean("aboutOpen") == true) showAbout() else showProjects()
        } else {
            attempt("Could not reopen the saved editor") {
                val project = projects.get(id) ?: error("The last project is missing. Saved files have not been changed.")
                val sameProject = saved?.getString("editorProjectId") == id
                showEditor(
                    project,
                    if (sameProject) saved?.getString("trimStartText") else null,
                    if (sameProject) saved?.getString("trimEndText") else null,
                    if (sameProject && saved?.containsKey("editorRevision") == true) saved.getLong("editorRevision") else null,
                    if (sameProject) saved else null,
                )
            }.also { restored ->
                if (!restored) showProjects()
            }
        }
    }

    private fun showProjects() {
        transitionController?.close()
        transitionController = null
        appendController?.close()
        appendController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        showingAbout = false
        preview?.stopPlayback()
        preview = null
        rangePreviewStatus = null
        currentProject = null
        currentEditRevision = null
        pendingTrim = null
        pendingVisual = null
        pendingTrimCandidate = null
        trimControls = null
        visualInspector = null
        titleEditor = null
        audioEditor = null
        audioDraft = null
        audioReview = null
        pendingAudio = null
        recoveredAcceptedAudio = null
        audioSelectionRequestId = null
        titleDraft = null
        audioSaveState = EditorWidgetSaveState.SAVED
        audioSaveMessage = null
        titleReview = null
        pendingTitle = null
        titleReceipt = null
        titleCanvasConsent = false
        acceptedVisualUi = null
        visualDraft = null
        visualRaw = emptyMap()
        currentRenderPlan = null
        startInput = null
        endInput = null
        sourceStatus = null
        exportButton = null
        sourceAvailable = false
        val content = column()
        content.addView(brandHeader())
        content.addView(text(getString(R.string.projects_title), 28f))
        content.addView(text(getString(R.string.projects_intro), 16f))
        content.addView(button("Create video project", primary = true) {
            launchPicker(Picker.IMPORT, Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            })
        }.apply { id = R.id.create_project })
        content.addView(button("Open Corto Studio") {
            // Back to the Studio projects home (normally right below this screen) instead of stacking another one.
            startActivity(
                Intent(this, org.libreframe.app.studio.StudioHomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        })
        try {
            val listing = projects.list()
            if (listing.projects.isEmpty() && listing.failures.isEmpty()) {
                if (editor.exportJobs.record.value == null) content.addView(mascot(R.drawable.corto_empty_mascot, 200))
                content.addView(text(getString(R.string.projects_empty), 24f))
                content.addView(text(getString(R.string.projects_empty_detail), 16f))
            }
            listing.projects.forEach { project ->
                val projectContent = column().apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
                projectContent.addView(button(project.name) {
                    attempt("Could not open project") {
                        val fresh = projects.get(project.id) ?: error("The project is missing.")
                        editor.updateSession(editor.session.copy(projectId = fresh.id))
                        showEditor(fresh)
                    }
                })
                projectContent.addView(text(project.sources.joinToString { it.displayName }, 14f))
                projectContent.addView(button("Delete ${project.name}") { confirmDelete(project) }
                    .apply { setTextColor(getColor(R.color.corto_error)) })
                content.addView(card(projectContent))
            }
            listing.failures.forEach { failure ->
                content.addView(text("Unreadable project: ${failure.fileName}\n${failure.reason}\nOriginal kept unchanged.", 16f))
                content.addView(button("Copy original file for recovery") {
                    launchPicker(
                        Picker.RECOVERY,
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/json"
                            putExtra(Intent.EXTRA_TITLE, failure.fileName)
                        },
                        recoveryFile = failure.fileName,
                    )
                })
            }
        } catch (error: Exception) {
            content.addView(text("Project storage could not be read: ${error.message}", 18f))
        }
        content.addView(button("Refresh / retry reading projects") { showProjects() })
        if (editor.session.picker != null) {
            content.addView(text("A document selection is pending. Return to the picker or cancel its saved state to start again.", 16f))
            content.addView(button("Cancel pending document selection") {
                if (editor.session.picker == Picker.GRAPHIC) {
                    editor.runMediaOperation("Discarding graphic selection") { owner ->
                        owner.discardGraphicWork()
                        "Graphic selection discarded; saved layers are kept."
                    }
                    return@button
                }
                if (editor.session.picker == Picker.MUSIC) {
                    discardMusicSelection()
                    return@button
                }
                attempt("Could not clear picker state") {
                    editor.updateSession(editor.session.copy(picker = null, pendingProjectId = null, recoveryFile = null))
                    showProjects()
                }
            })
        }
        addRelinkActions(content)
        addExportStatus(content)
        content.addView(button(getString(R.string.about_corto)) { showAbout() }.apply { id = R.id.about_corto })
        setContentView(scroll(content))
    }

    private fun launchPicker(kind: Picker, intent: Intent, projectId: String? = null, recoveryFile: String? = null) {
        attempt("Could not open document picker") {
            check(!editor.isExporting) { "Wait for the current export or cancel it first." }
            check(!mutationBusy) { "Wait for the current edit to finish saving." }
            check(!editor.isMediaBusy) { "Wait for the media operation to finish." }
            check(editor.session.relink == null) { "Confirm or cancel the pending source replacement first." }
            check(editor.session.picker == null) { "A document picker is already pending. Cancel it before opening another." }
            check(!editor.session.hasSubtitleWork && editor.session.subtitleApproval == null) {
                "Finish or discard the subtitle import or separate subtitle export review first."
            }
            val previous = editor.session
            editor.updateSession(previous.copy(picker = kind, pendingProjectId = projectId, recoveryFile = recoveryFile))
            try {
                picker.launch(intent)
            } catch (error: Exception) {
                editor.updateSession(previous)
                throw error
            }
        }
    }

    private fun importVideo(uri: Uri, intentFlags: Int) {
        editor.runMediaOperation("Importing source video") { owner ->
            owner.importSource(uri, intentFlags)
            "Video imported and project saved."
        }
    }

    private fun showEditor(
        project: EditProject,
        startText: String? = null,
        endText: String? = null,
        inputRevision: Long? = null,
        recovered: Bundle? = null,
    ) {
        lastEditorUiFailure = null
        if (editor.session.hasVideoOverlayWork || recovered?.getBoolean("videoOverlayEditorOpen") == true) {
            showVideoOverlayEditor(project, recovered)
            return
        }
        if (editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) {
            showManualCaptionEditor(project, recovered)
            return
        }
        if (editor.session.hasVideoAppendWork || recovered?.getBoolean("selectedAppendEditorOpen") == true) {
            showSelectedAppendEditor(project, recovered)
            return
        }
        appendController?.close()
        appendController = null
        if (recovered?.getBoolean("selectedTrimEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedTrimEditor(project, restored = recovered)
            return
        }
        if (recovered?.getBoolean("transitionEditorOpen") == true && !editor.session.hasGraphicWork) {
            showTransitionEditor(project, restored = recovered)
            return
        }
        transitionController?.close()
        transitionController = null
        if (recovered?.getBoolean("selectedMergeEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedMergeEditor(project, restored = recovered)
            return
        }
        mergeController?.close()
        mergeController = null
        if (recovered?.getBoolean("selectedDuplicateEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedDuplicateEditor(project, restored = recovered)
            return
        }
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        if (recovered?.getBoolean("selectedMoveEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedMoveEditor(project, restored = recovered)
            return
        }
        moveController?.close()
        moveController = null
        if (recovered?.getBoolean("selectedDeleteEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedDeleteEditor(project, recovered)
            return
        }
        deleteController?.close()
        deleteController = null
        if (!editor.session.hasGraphicWork && (recovered?.getBoolean("sequenceMusicEditorOpen") == true ||
                !project.supportsSingleClipWorkflow &&
                (editor.session.musicPicker?.projectId == project.id || editor.session.pendingMusic?.context?.projectId == project.id))) {
            showSequenceMusicEditor(project, recovered)
            return
        }
        sequenceMusicController?.close()
        sequenceMusicController = null
        if (recovered?.getBoolean("manualCaptionEditorOpen") == true && !editor.session.hasGraphicWork) {
            showManualCaptionEditor(project, recovered)
            return
        }
        manualCaptionController?.close()
        manualCaptionController = null
        if (recovered?.getBoolean("sequenceTitleEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSequenceTitleEditor(project, recovered)
            return
        }
        sequenceTitleController?.close()
        sequenceTitleController = null
        if (recovered?.getBoolean("selectedSoundEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedSoundEditor(project, recovered)
            return
        }
        soundController?.close()
        soundController = null
        if (recovered?.getBoolean("selectedPictureEditorOpen") == true && !editor.session.hasGraphicWork) {
            showSelectedPictureEditor(project, recovered)
            return
        }
        pictureController?.close()
        pictureController = null
        if (editor.session.hasGraphicWork || recovered?.getBoolean("graphicsEditorOpen") == true) {
            showGraphicsEditor(project, recovered)
            return
        }
        graphicsController?.close()
        graphicsController = null
        if (project.keepsSegmentEditorContext(segmentContextProjectId) ||
            editor.session.pendingSegmentSplit?.projectId == project.id ||
            editor.session.pendingSegmentSpeed?.projectId == project.id ||
            recovered?.getBoolean("segmentEditorOpen") == true) {
            showSegmentEditor(project, recovered)
            return
        }
        segmentController?.close()
        segmentController = null
        showingAbout = false
        clearEditorPreview()
        val state = checkNotNull(projects.readEditState(project.id)) { "The project is missing." }
        check(state.project == project) { "The project changed while opening. Reopen it before editing." }
        currentProject = project
        currentEditRevision = inputRevision ?: state.revision
        editorGeneration++
        pendingTrim = null
        pendingVisual = null
        pendingTrimCandidate = null
        visualDraft = null
        visualRaw = emptyMap()
        titleDraft = null
        audioEditor = null
        audioDraft = null
        pendingAudio = null
        recoveredAcceptedAudio = null
        audioReview = null
        audioSelectionRequestId = null
        audioSaveState = EditorWidgetSaveState.SAVED
        audioSaveMessage = null
        pendingTitle = null
        titleReview = null
        titleReceipt = null
        titleFrameReviewed = false
        titleCanvasConsent = false
        titleSaveState = EditorWidgetSaveState.SAVED
        titleSaveMessage = null
        acceptedVisualUi = null
        currentRenderPlan = null
        visualEligible = false
        visualEligibilityMessage = getString(R.string.editor_ui_visual_checking)
        visualSaveState = EditorWidgetSaveState.SAVED
        trimSaveState = EditorWidgetSaveState.SAVED
        trimSaveMessage = null
        visualSaveMessage = null
        rawTrimDirty = false
        trimSaved = true
        compareOriginal = recovered?.getBoolean("visualCompare") ?: false
        desiredSourceTimeUs = recovered?.getLong("previewSourceTimeUs", project.trimStartUs) ?: project.trimStartUs
        historyCursor = state.cursor
        historySize = state.history.size
        restorePendingEdits(recovered, state)
        restoreTitleDraft(recovered, state)
        restoreAudioDraft(recovered, state)
        mergePendingMusic()
        val acceptedTrimReceipt = pendingTrim == null && recovered?.containsKey("pendingTrimProject") == true && trimSaved
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        if (TitleImeTrace.enabled) content.viewTreeObserver.addOnGlobalFocusChangeListener { previous, next ->
            TitleImeTrace.record("focus.transfer ${TitleImeTrace.viewName(previous)} -> ${TitleImeTrace.viewName(next)}",
                titleEditor?.textInput?.snapshot(), stack = true)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(editorButton(getString(R.string.editor_ui_back_symbol)).apply {
            contentDescription = getString(R.string.editor_ui_back_projects)
            layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { leaveEditor() }
        })
        header.addView(text(project.name, 22f).apply {
            setTextAppearance(R.style.TextAppearance_Corto_TitleLarge)
            contentDescription = project.name
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(12), 0, 0, 0)
            }
        })
        content.addView(header)
        previewFrame = EditorPreviewFrame(this).also { frame ->
            // Native preview views may reset their own focus flags; the passive stage owns this boundary.
            frame.previewStage.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            frame.previewStage.isFocusable = false
            frame.previewStage.isFocusableInTouchMode = false
            frame.previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                dp(if (resources.configuration.fontScale >= 1.5f || resources.configuration.screenHeightDp < 500) 128 else 240))
            frame.onPreviewAction = { previewAction() }
            frame.bind(EditorPreviewUiState(description = getString(R.string.editor_ui_preview_description),
                precisionText = getString(R.string.editor_ui_source_approximate), loading = true))
            content.addView(frame)
        }
        val frameSteps = EditorActionGrid(this)
        earlierFrameButton = editorButton(getString(R.string.editor_ui_earlier_frame)).apply {
            id = R.id.editor_earlier_frame
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { stepComposedFrame(-1) }
        }
        laterFrameButton = editorButton(getString(R.string.editor_ui_later_frame)).apply {
            id = R.id.editor_later_frame
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { stepComposedFrame(1) }
        }
        frameSteps.addView(earlierFrameButton)
        frameSteps.addView(laterFrameButton)
        content.addView(frameSteps)
        content.addView(editorButton(getString(R.string.segment_entry)).apply {
            id = R.id.segment_entry
            setOnClickListener { openSegmentEditor() }
        })
        content.addView(editorButton(getString(R.string.graphics_entry)).apply {
            id = R.id.graphics_entry
            setOnClickListener {
                val saved = requireSavedEditor() ?: return@setOnClickListener
                showGraphicsEditor(saved)
            }
        })
        content.addView(editorButton(getString(R.string.video_overlay_heading)).apply {
            id = R.id.sequence_video_overlay
            setOnClickListener {
                val saved = requireSavedEditor() ?: return@setOnClickListener
                lifecycleScope.launch {
                    cancelNativePreview()
                    nativePreviewJob?.cancelAndJoin()
                    showVideoOverlayEditor(saved)
                }
            }
        })
        trimControls = TrimRangeView(this).also { controls ->
            startInput = controls.startInput
            endInput = controls.endInput
            draftStatus = controls.findViewById(R.id.draft_status)
            controls.onGestureBegin = { stopRangePreview(); cancelNativePreview() }
            controls.onCandidateChanged = { candidate ->
                desiredSourceTimeUs = if (candidate.endpoint == TrimEndpoint.START) candidate.startUs else candidate.endUs - 1
                preview?.seekTo((desiredSourceTimeUs / 1_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            controls.onGestureCancelled = { currentProject?.takeIf { it.requiresRenderedExport }?.let { requestComposedFrame() } }
            controls.onCommitCandidate = { commitTrimCandidate(it) }
            controls.onRawInputChanged = { saveTrim() }
            controls.onRetryRawInput = { saveTrim() }
            content.addView(controls)
        }
        bindTrim(
            rawStart = if (acceptedTrimReceipt) (project.trimStartUs / 1_000).toString()
                else startText ?: (project.trimStartUs / 1_000).toString(),
            rawEnd = if (acceptedTrimReceipt) (project.trimEndUs / 1_000).toString()
                else endText ?: (project.trimEndUs / 1_000).toString(),
            recoverRaw = !acceptedTrimReceipt && (startText != null || endText != null),
        )
        if (recovered?.getBoolean("trimExactExpanded") == true) trimControls?.setExactInputExpanded(true)
        rangePreviewStatus = text(getString(R.string.editor_ui_source_approximate), 14f).also {
            it.id = R.id.range_preview_status
            it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            content.addView(it)
        }
        val history = EditorActionGrid(this)
        undoButton = editorButton(getString(R.string.editor_ui_undo)).apply {
            id = R.id.editor_undo
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { applyHistory(EditAction.Undo) }
        }
        redoButton = editorButton(getString(R.string.editor_ui_redo)).apply {
            id = R.id.editor_redo
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { applyHistory(EditAction.Redo) }
        }
        history.addView(undoButton)
        history.addView(redoButton)
        content.addView(history)
        visualInspector = VisualInspectorView(this).also { inspector ->
            inspector.onCandidateChanged = { visualDraft = it; visualSaveState = EditorWidgetSaveState.DRAFT; updateEditorEnabled() }
            inspector.onRawDraftChanged = { _, raw -> visualRaw = raw; updateEditorEnabled() }
            inspector.onApplyCandidate = { applyVisualCandidate(it) }
            inspector.onCancelChanges = {
                visualDraft = null
                visualRaw = emptyMap()
                pendingVisual = null
                visualSaveState = EditorWidgetSaveState.SAVED
                visualSaveMessage = null
                bindVisualInspector()
                updateEditorEnabled()
            }
            inspector.onCompareChanged = { compareOriginal = it; requestComposedFrame() }
            content.addView(inspector)
        }
        recovered?.getString("visualSection")?.let { name ->
            runCatching { VisualInspectorSection.valueOf(name) }.getOrNull()?.let { visualInspector?.selectSection(it) }
        }
        titleEditor = TitleEditorView(this).also { widget ->
            widget.onDraftChanged = { raw -> titleDraftChanged(raw) }
            widget.onReviewRequested = { raw -> reviewTitleCandidate(raw) }
            widget.onApplyRequested = { applyReviewedTitle() }
            widget.onCancelRequested = { discardTitleDraft() }
            widget.onDeleteRequested = { deleteTitle() }
            widget.onRetryRequested = { retryTitleOperation() }
            content.addView(widget)
        }
        bindTitleEditor()
        if (recovered?.containsKey("titleRaw") == true &&
            recovered.getString("editorFocusedSection") != "audio") titleEditor?.restoreFocus()
        audioEditor = AudioEditorView(this).also { widget ->
            widget.onDraftChanged = { audioDraftChanged(it) }
            widget.onPickerRequested = { beginMusicPicker(it) }
            widget.onLaneRequested = ::selectAudioLane
            widget.onRetryAccessRequested = {
                editor.runMediaOperation("Checking music access") { owner ->
                    owner.refreshMusicSelection()
                    "Music checked. Review the mix before applying."
                }
            }
            widget.onDiscardSelectionRequested = { discardMusicSelection() }
            widget.onReviewRequested = { reviewAudioCandidate(it) }
            widget.onApplyRequested = { applyReviewedAudio() }
            widget.onCancelRequested = { discardAudioDraft() }
            widget.onListenRequested = { listenReviewedAudio() }
            widget.onStopRequested = { stopAudio() }
            content.addView(widget)
        }
        bindAudioEditor()
        if (recovered?.getString("editorFocusedSection") == "audio") audioEditor?.restoreFocus()
        val exportDetails = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        exportButton = button("Export trimmed MP4", primary = true) {
            beginExportReview(render = currentProject?.requiresRenderedExport == true)
        }.also { content.addView(it) }
        renderedExportButton = editorButton(getString(R.string.editor_ui_review_render)).apply {
            id = R.id.editor_review_render
            setOnClickListener { beginExportReview(render = true) }
        }
        exportDetails.addView(renderedExportButton)
        exportDetails.addView(text(getString(R.string.export_policy), 14f))
        editor.session.exportApproval?.takeIf { it.project.id == project.id }?.let { approval ->
            exportDetails.addView(text(approval.boundsText, 16f).apply { id = R.id.export_bounds })
            exportDetails.addView(button("Review effective export range") { reviewPendingExport() })
            exportDetails.addView(button("Preview effective export range") { previewEffectiveRange(approval) })
        }
        editor.session.renderApproval?.takeIf { it.project.id == project.id }?.let { approval ->
            exportDetails.addView(text(approval.boundsText, 16f).apply { id = R.id.export_bounds })
            exportDetails.addView(button(getString(R.string.editor_ui_review_render)) { reviewPendingExport() })
        }
        content.addView(collapsible(getString(R.string.editor_ui_export_details), exportDetails))
        val sourceDetails = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sourceDetails.addView(text("Source: ${project.sourceDisplayName}", 14f))
        sourceStatus = text("", 14f).also { it.id = R.id.source_status; sourceDetails.addView(it) }
        val sourceActions = EditorActionGrid(this, minimumCellDp = 148)
        sourceActions.addView(button("Relink source video") {
            val savedProject = requireSavedEditor(allowAudioDraft = true) ?: return@button
            launchPicker(Picker.RELINK, Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, projectId = savedProject.id)
        })
        sourceActions.addView(button("Retry source access") { currentProject?.let(::refreshSource) })
        sourceActions.addView(button("Save / retry trim") {
            pendingTrimCandidate?.let(::commitTrimCandidate) ?: saveTrim()
        })
        sourceActions.addView(button(getString(R.string.editor_ui_reload_saved)) { reopenAcceptedDraft() })
        sourceActions.addView(button(getString(R.string.editor_ui_discard_visual_draft)) { discardVisualDraft() })
        sourceActions.addView(button(getString(R.string.editor_title_cancel)) { discardTitleDraft() })
        sourceActions.addView(button("Back to projects") { leaveEditor() })
        sourceDetails.addView(sourceActions)
        addRelinkActions(sourceDetails)
        sourceDetails.addView(button("Delete this project") { currentProject?.let(::confirmDelete) }
            .apply { setTextColor(getColor(R.color.corto_error)) })
        content.addView(collapsible(getString(R.string.editor_ui_source_details), sourceDetails))
        addExportStatus(content)
        setContentView(scroll(content))
        if (!acceptedTrimReceipt && pendingTrim == null && !hasTitleDraft() && !hasAudioDraft() &&
            (startText != null || endText != null)) saveTrim()
        updateEditorEnabled()
        refreshSource(requireNotNull(currentProject))
    }

    private fun openSegmentEditor() {
        if (editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
            editor.session.exportApproval != null || editor.session.renderApproval != null ||
            editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) {
            showMessage(getString(R.string.segment_finish_other))
            return
        }
        val saved = requireSavedEditor() ?: return
        showSegmentEditor(saved)
    }

    private fun showSegmentEditor(project: EditProject, recovered: Bundle? = null) {
        segmentContextProjectId = project.id
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        trimControls = null
        visualInspector = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val widget = SelectedSegmentEditorView(this)
        content.addView(widget)
        addExportStatus(content)
        val controller = SelectedSegmentEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onReturnEditor = {
                segmentController?.close()
                segmentController = null
                segmentContextProjectId = null
                showEditor(it.project)
            },
            onBack = {
                attempt("Could not save editor navigation") {
                    editor.updateSession(editor.session.copy(projectId = null))
                    showProjects()
                }
            },
            onExport = ::beginSegmentExportReview,
            onGraphics = { showGraphicsEditor(it.project) },
            onPicture = { showSelectedPictureEditor(it.project) },
            onSound = { showSelectedSoundEditor(it.project) },
            onTitle = { showSequenceTitleEditor(it.project) },
            onManualCaptions = { showManualCaptionEditor(it.project) },
            onMusic = { showSequenceMusicEditor(it.project) },
            onDelete = { showSelectedDeleteEditor(it.project) },
            onMove = { state, targetIndex -> showSelectedMoveEditor(state.project, targetIndex) },
            onDuplicate = { showSelectedDuplicateEditor(it.project) },
            onTrim = { showSelectedTrimEditor(it.project) },
            onAppendVideo = { showSelectedAppendEditor(it.project) },
            onMergeNext = { showSelectedMergeEditor(it.project) },
            onTransition = { state ->
                val owner = segmentController
                lifecycleScope.launch {
                    owner?.awaitPreviewStopped()
                    if (owner != null && segmentController === owner && currentProject?.id == state.project.id)
                        showTransitionEditor(state.project)
                }
            },
            onVideoOverlay = { state ->
                val owner = segmentController
                lifecycleScope.launch {
                    owner?.awaitPreviewStopped()
                    if (owner != null && segmentController === owner && currentProject?.id == state.project.id)
                        showVideoOverlayEditor(state.project)
                }
            },
            restored = recovered,
        )
        segmentController = controller
        setContentView(scroll(content))
        controller.start()
    }

    private fun showSelectedAppendEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedAppendEditorView(this).apply { configureEditorScroll(this) }
        appendController = SelectedAppendEditorController(this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            onPick = { request ->
                registerVideoAppendPicker(request.requestId).launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                })
            },
            restored = restored)
        setContentView(widget)
        appendController?.start()
    }

    private fun registerVideoAppendPicker(requestId: String): ActivityResultLauncher<Intent> =
        videoAppendLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("append-video-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                val uri = result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }
                val flags = result.data?.flags ?: 0
                videoAppendLaunchers.remove(requestId)?.unregister()
                val request = editor.session.videoAppendPicker
                if (request?.requestId != requestId) {
                    showMessage("APPEND_OLD_RESULT: This video belongs to an older picker request. No read access acquired.")
                } else {
                    attempt("Video append selection could not resume") {
                        if (appendController == null) showSelectedAppendEditor(editor.loadSegmentState(request.projectId).project)
                        appendController?.completePicker(requestId, uri, flags)
                    }
                }
            }
        }

    private fun showSelectedTrimEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedTrimEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedTrimEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        trimClipController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showVideoOverlayEditor(project: EditProject, restored: Bundle? = null) {
        segmentContextProjectId = project.id
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = VideoOverlayEditorView(this).apply { configureEditorScroll(this) }
        val controller = VideoOverlayEditorController(this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            onPick = { request ->
                registerVideoOverlayPicker(request.requestId).launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                })
            }, restored = restored)
        videoOverlayController = controller
        setContentView(widget)
        controller.start()
    }

    private fun registerVideoOverlayPicker(requestId: String): ActivityResultLauncher<Intent> =
        videoOverlayLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("video-overlay-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                val uri = result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }
                val flags = result.data?.flags ?: 0
                videoOverlayLaunchers.remove(requestId)?.unregister()
                val request = editor.session.videoOverlayPicker
                if (request?.requestId != requestId || editor.session.picker != Picker.VIDEO_OVERLAY) {
                    showMessage("This video belongs to an older overlay request. No read access acquired.")
                } else attempt("Video overlay selection could not resume") {
                    if (videoOverlayController == null) showVideoOverlayEditor(editor.loadSegmentState(request.projectId).project)
                    videoOverlayController?.completePicker(requestId, uri, flags)
                }
            }
        }

    private fun showTransitionEditor(project: EditProject, restored: Bundle? = null) {
        segmentContextProjectId = project.id
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = TransitionEditorView(this).apply { configureEditorScroll(this) }
        val controller = TransitionEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        transitionController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedMergeEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedMergeEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedMergeEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        mergeController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedDuplicateEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        trimClipController?.close()
        trimClipController = null
        duplicateController?.close()
        duplicateController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedDuplicateEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedDuplicateEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        duplicateController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedMoveEditor(project: EditProject, targetIndex: Int = -1, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedMoveEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedMoveEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            targetIndex = targetIndex,
            restored = restored,
        )
        moveController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedDeleteEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedDeleteEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedDeleteEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        deleteController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedPictureEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedPictureEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedPictureEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        pictureController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSelectedSoundEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SelectedSoundEditorView(this).apply { configureEditorScroll(this) }
        val controller = SelectedSoundEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        soundController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showManualCaptionEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        appendController?.close()
        appendController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = ManualCaptionEditorView(this).apply { configureEditorScroll(this) }
        val controller = ManualCaptionEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            onPickSubtitle = { request ->
                registerSubtitleImportPicker(request.requestId).launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = subtitleMime(request.format)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                })
            },
            onPickSubtitleDestination = { approval ->
                val requestId = checkNotNull(editor.session.subtitleExportRequestId)
                registerSubtitleExportPicker(requestId).launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = subtitleMime(approval.format)
                    putExtra(Intent.EXTRA_TITLE, "${approval.project.name}.${if (approval.format == SubtitleFormat.SRT) "srt" else "vtt"}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                })
            },
            restored = restored,
        )
        manualCaptionController = controller
        setContentView(widget)
        controller.start()
    }

    private fun subtitleMime(format: SubtitleFormat): String =
        if (format == SubtitleFormat.SRT) "application/x-subrip" else "text/vtt"

    private fun registerSubtitleImportPicker(requestId: String): ActivityResultLauncher<Intent> =
        subtitleImportLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("subtitle-import-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                subtitleImportLaunchers.remove(requestId)?.unregister()
                val request = editor.session.subtitlePicker
                if (request?.requestId != requestId || editor.session.picker != Picker.SUBTITLE_IMPORT) {
                    showMessage("An older subtitle picker result was ignored. No read access acquired; pending work is retained.")
                } else {
                    attempt("Subtitle import could not resume") {
                        if (manualCaptionController == null) showManualCaptionEditor(editor.loadSegmentState(request.projectId).project)
                        manualCaptionController?.completeSubtitlePicker(requestId,
                            result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }, result.data?.flags ?: 0)
                    }
                }
            }
        }

    private fun registerSubtitleExportPicker(requestId: String): ActivityResultLauncher<Intent> =
        subtitleExportLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("subtitle-export-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                subtitleExportLaunchers.remove(requestId)?.unregister()
                if (editor.session.subtitleExportRequestId != requestId || editor.session.picker != Picker.SUBTITLE_EXPORT) {
                    showMessage("An older subtitle destination was ignored. No export was queued; pending approval is retained.")
                } else {
                    attempt("Subtitle export could not resume") {
                        val approval = checkNotNull(editor.session.subtitleApproval)
                        if (manualCaptionController == null) showManualCaptionEditor(approval.project)
                        manualCaptionController?.completeSubtitleDestination(requestId,
                            result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }, result.data?.flags ?: 0)
                    }
                }
            }
        }

    private fun showSequenceTitleEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SequenceTitleEditorView(this).apply { configureEditorScroll(this) }
        val controller = SequenceTitleEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            restored = restored,
        )
        sequenceTitleController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showSequenceMusicEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        visualInspector = null
        trimControls = null
        titleEditor = null
        audioEditor = null
        startInput = null
        endInput = null
        exportButton = null
        renderedExportButton = null
        undoButton = null
        redoButton = null
        earlierFrameButton = null
        laterFrameButton = null
        sourceStatus = null
        draftStatus = null
        rangePreviewStatus = null
        showingAbout = false
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val widget = SequenceMusicEditorView(this).apply { configureEditorScroll(this) }
        val controller = SequenceMusicEditorController(
            this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onBack = { showSegmentEditor(it.project) },
            onPicker = ::beginSequenceMusicPicker,
            onRetryAccess = {
                if (editor.session.musicPicker != null) launchPreparedMusicPicker()
                else {
                    editor.runMediaOperation("Checking music access") { owner ->
                        owner.refreshMusicSelection()
                        "Music access checked. Review the complete graph before saving."
                    }
                }
            },
            onDiscardSelection = ::discardMusicSelection,
            restored = restored,
        )
        sequenceMusicController = controller
        setContentView(widget)
        controller.start()
    }

    private fun showGraphicsEditor(project: EditProject, restored: Bundle? = null) {
        transitionController?.close()
        transitionController = null
        mergeController?.close()
        mergeController = null
        duplicateController?.close()
        duplicateController = null
        trimClipController?.close()
        trimClipController = null
        moveController?.close()
        moveController = null
        deleteController?.close()
        deleteController = null
        sequenceMusicController?.close()
        sequenceMusicController = null
        sequenceTitleController?.close()
        sequenceTitleController = null
        manualCaptionController?.close()
        manualCaptionController = null
        soundController?.close()
        soundController = null
        pictureController?.close()
        pictureController = null
        graphicsController?.close()
        graphicsController = null
        segmentController?.close()
        segmentController = null
        clearEditorPreview()
        audioEditor = null
        audioDraft = null
        titleEditor = null
        titleDraft = null
        visualInspector = null
        trimControls = null
        val state = editor.loadSegmentState(project.id)
        currentProject = state.project
        currentEditRevision = state.revision
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val widget = GraphicsEditorView(this)
        content.addView(widget)
        addExportStatus(content)
        val controller = GraphicsEditorController(this, editor, widget, state, editorNativePreviewMutex,
            onState = {
                currentProject = it.project
                currentEditRevision = it.revision
                historyCursor = it.cursor
                historySize = it.history.size
            },
            onPick = { request ->
                registerGraphicPicker(request.operationId).launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/png"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                })
            },
            onBack = {
                graphicsController?.close()
                graphicsController = null
                showEditor(it.project)
            },
            onExport = { accepted ->
                lifecycleScope.launch {
                    graphicsController?.awaitPreviewStopped()
                    editor.runMediaOperation("Planning graphic-layer export") { owner ->
                        check(owner.loadSegmentState(accepted.project.id) == accepted) { "The saved layers changed. Review again." }
                        owner.prepareRenderExport(accepted.project, visualRenderProfile(accepted.project))
                        getString(R.string.editor_ui_render_review_ready)
                    }
                }
            },
            restored = restored,
        )
        graphicsController = controller
        setContentView(scroll(content))
        controller.start()
    }

    private fun registerGraphicPicker(requestId: String): ActivityResultLauncher<Intent> =
        graphicLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("graphic-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                val uri = result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }
                val flags = result.data?.flags ?: 0
                graphicLaunchers.remove(requestId)?.unregister()
                val projectId = editor.session.graphicPicker?.projectId
                if (projectId == null) {
                    showMessage("The graphic request is no longer pending. No source was changed.")
                } else {
                    attempt("Graphic selection could not resume") {
                        if (graphicsController == null) showGraphicsEditor(editor.loadSegmentState(projectId).project)
                        graphicsController?.completePicker(requestId, uri, flags)
                    }
                }
            }
        }

    private fun beginSegmentExportReview(state: ProjectEditState) {
        val controller = segmentController ?: return
        if (controller.isBusy || editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null) {
            showMessage(getString(R.string.segment_finish_other))
            return
        }
        lifecycleScope.launch {
            controller.awaitPreviewStopped()
            attempt("Sequence export review could not start") {
                editor.runMediaOperation("Planning whole-sequence rendered export") { owner ->
                    val saved = owner.loadSegmentState(state.project.id)
                    check(saved == state) { "The saved sequence changed. Reopen and review again." }
                    owner.prepareRenderExport(saved.project, visualRenderProfile(saved.project))
                    getString(R.string.editor_ui_render_review_ready)
                }
            }
        }
    }

    private fun refreshSource(project: EditProject) {
        if (videoOverlayController != null) {
            videoOverlayController?.resume()
            return
        }
        if (transitionController != null) {
            transitionController?.resume()
            return
        }
        if (mergeController != null) {
            mergeController?.resume()
            return
        }
        if (appendController != null) {
            appendController?.resume()
            return
        }
        if (trimClipController != null) {
            trimClipController?.resume()
            return
        }
        if (duplicateController != null) {
            duplicateController?.resume()
            return
        }
        if (moveController != null) {
            moveController?.resume()
            return
        }
        if (deleteController != null) {
            deleteController?.resume()
            return
        }
        if (sequenceMusicController != null) {
            sequenceMusicController?.resume()
            return
        }
        if (sequenceTitleController != null) {
            sequenceTitleController?.resume()
            return
        }
        if (manualCaptionController != null) {
            manualCaptionController?.resume()
            return
        }
        if (soundController != null) {
            soundController?.resume()
            return
        }
        if (pictureController != null) {
            pictureController?.resume()
            return
        }
        if (graphicsController != null) {
            graphicsController?.resume()
            return
        }
        if (segmentController != null) {
            segmentController?.resume()
            return
        }
        stopAudio()
        cancelTitleReview()
        stopRangePreview()
        cancelNativePreview()
        sourceCheck?.cancel()
        val generation = sourceGeneration.incrementAndGet()
        val expectedRevision = currentEditRevision ?: return
        val expectedEditorGeneration = editorGeneration
        sourceAvailable = false
        visualEligible = false
        currentRenderPlan = null
        visualEligibilityMessage = getString(R.string.editor_ui_visual_checking)
        updateEditorEnabled()
        bindVisualInspector()
        sourceStatus?.setText(R.string.source_checking)
        bindPreview(loading = true)
        sourceCheck = lifecycleScope.launch {
            val cancelled = { sourceGeneration.get() != generation || isDestroyed }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    editorNativePreviewMutex.withLock {
                        val stored = requireNotNull(projects.readEditState(project.id))
                        check(stored.project == project && stored.revision == expectedRevision) {
                            "The saved revision changed. Reopen before saving or previewing this draft."
                        }
                        val snapshot = requireNotNull(projects.readVisualState(project.id))
                        val source = editor.media.access.preflight(project)
                        val planned = runCatching { SequenceRenderPlanner(this@MainActivity).plan(
                            project, expectedRevision, isCancelled = cancelled) }
                        val actualPlan = planned.getOrNull()
                        val controlPlan = actualPlan ?: runCatching {
                            val selected = snapshot.selectedClip ?: project.sequence.clips.single().id
                            SequenceRenderPlanner(this@MainActivity).plan(
                                project.withVisuals(VisualChange(clips = mapOf(selected to ClipVisual()))),
                                expectedRevision, isCancelled = cancelled,
                            )
                        }.getOrNull()
                        SourceInspection(source.uri, source.displayName, source.durationUs, snapshot,
                            actualPlan, controlPlan, planned.exceptionOrNull()?.message)
                    }
                }
            }
            if (cancelled() || currentProject != project || currentEditRevision != expectedRevision ||
                editorGeneration != expectedEditorGeneration) return@launch
            result.fold(
                onSuccess = { source ->
                    sourceAvailable = true
                    sourceStatus?.text = getString(R.string.source_available, source.displayName, source.durationUs)
                    currentRenderPlan = source.plan
                    if (project.hasAudioEdits && source.renderError != null) {
                        audioReview = null
                        audioSaveMessage = source.renderError
                    }
                    if (!hasTitleDraft()) titleReceipt = source.plan?.titleProof?.let { proof ->
                        proof.receiptText + if (proof.inkLeft < proof.width * .05 || proof.inkTop < proof.height * .05 ||
                            proof.inkRight > proof.width * .95 || proof.inkBottom > proof.height * .95)
                            "\n" + getString(R.string.editor_title_safe_warning) else ""
                    }
                    visualEligible = source.controlPlan != null
                    visualEligibilityMessage = source.renderError
                    val clipId = source.snapshot.selectedClip ?: project.sequence.clips.single().id
                    val clip = project.sequence.clips.single { it.id == clipId }
                    val proof = source.controlPlan?.sources?.single { it.sourceId == clip.sourceId }
                    val swapped = proof?.rotationDegrees == 90 || proof?.rotationDegrees == 270
                    acceptedVisualUi = VisualInspectorUiState(
                        editorToken(), source.snapshot.canvas, source.snapshot.clips.getValue(clipId),
                        orientedSourceWidth = if (swapped) proof?.height ?: 0 else proof?.width ?: 0,
                        orientedSourceHeight = if (swapped) proof?.width ?: 0 else proof?.height ?: 0,
                        canEditVisuals = visualEligible, message = source.renderError,
                        explicitCanvas = source.snapshot.explicitCanvas,
                    )
                    bindVisualInspector()
                    if (project.requiresRenderedExport) {
                        ensureComposedImage()
                        if (source.plan != null) requestComposedFrame()
                        else bindPreview(error = source.renderError ?: getString(R.string.editor_ui_visual_unavailable))
                    } else {
                        prepareRawPreview(project, source.uri)
                    }
                    updateEditorEnabled()
                },
                onFailure = { error ->
                    sourceAvailable = false
                    preview?.stopPlayback()
                    visualEligible = false
                    visualEligibilityMessage = error.message ?: error.javaClass.simpleName
                    audioReview = null
                    if (project.hasAudioEdits || audioDraft != null) audioSaveMessage =
                        "Preview/export unavailable: ${error.message ?: error.javaClass.simpleName}. Saved sound and raw inputs are kept."
                    sourceStatus?.text = getString(R.string.source_unavailable, error.message ?: error.javaClass.simpleName)
                    bindPreview(error = getString(R.string.source_unavailable, error.message ?: error.javaClass.simpleName))
                    bindVisualInspector()
                    updateEditorEnabled()
                },
            )
        }
    }

    private fun editorToken(): EditorWidgetToken {
        val project = requireNotNull(currentProject)
        return EditorWidgetToken(project.id, requireNotNull(currentEditRevision),
            project.sequence.clips.single().id, editorGeneration)
    }

    private fun hasTitleDraft(): Boolean = pendingTitle != null ||
        titleDraft?.hasChangesFrom(currentProject?.sequence?.staticTitle) == true

    private fun bindTitleEditor() {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        val project = currentProject ?: return
        titleEditor?.bind(TitleEditorUiState(
            editorToken(), project.sequence.staticTitle, project.sequence.durationUs, titleDraft,
            saveState = titleSaveState, message = titleSaveMessage, receipt = titleReceipt,
            canApplyReview = titleFrameReviewed && titleReview?.canApply == true &&
                titleDraft?.token == editorToken(),
            enabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting &&
                editor.session.picker == null && editor.session.relink == null && trimSaved && !hasVisualDraft() && !hasAudioDraft(),
        ))
    }

    private fun titleDraftChanged(raw: EditorTitleDraft) {
        val previous = titleDraft
        titleDraft = raw
        if (previous?.isComposing == true && !raw.isComposing) titleSaveMessage = null
        if (previous == null || !previous.sameContent(raw)) {
            cancelTitleReview()
            pendingTitle = null
            titleReceipt = null
            titleSaveMessage = null
            titleSaveState = if (raw.token.revision == currentEditRevision) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.STALE
        }
        bindVisualInspector()
        updateEditorEnabled()
    }

    private fun cancelTitleReview() {
        if (titleReviewJob?.isActive == true && titleSaveMessage == getString(R.string.editor_title_reviewing)) {
            titleSaveMessage = getString(R.string.editor_title_review_needed)
        }
        titleReviewGeneration++
        titleReviewJob?.cancel()
        titleFrameReviewed = false
    }

    private fun titleOperationMatches(state: ProjectEditState, pending: PendingTitle): Boolean =
        state.lastOperation?.let {
            it.operationId == pending.operationId && it.expectedRevision == pending.expectedRevision &&
                it.action == EditAction.SetTitle(pending.change)
        } == true

    private data class TitleInspection(
        val review: TitleReview? = null,
        val frame: VisualPreviewFrame? = null,
        val alreadyAccepted: ProjectEditState? = null,
    )

    private fun reviewTitleCandidate(raw: EditorTitleDraft, applyAfterReview: Boolean = false) {
        stopAudio()
        val baseline = currentProject ?: return
        titleDraft = raw
        if (mutationBusy || editor.isMediaBusy || editor.isExporting || !trimSaved || hasVisualDraft() || hasAudioDraft() ||
            editor.session.picker != null || editor.session.relink != null || raw.isComposing) {
            titleSaveMessage = getString(if (raw.isComposing) R.string.editor_title_composing else R.string.editor_title_finish_changes)
            bindTitleEditor()
            return
        }
        if (raw.token != editorToken()) {
            titleSaveState = EditorWidgetSaveState.STALE
            titleSaveMessage = getString(R.string.editor_title_stale)
            bindTitleEditor()
            return
        }
        val title = try { raw.title() } catch (error: Exception) {
            titleSaveState = EditorWidgetSaveState.FAILED
            titleSaveMessage = getString(R.string.editor_title_not_saved, error.message ?: error.javaClass.simpleName)
            bindTitleEditor()
            return
        }
        if (baseline.sequence.canvas == null && !titleCanvasConsent) {
            titleCanvasDialog?.dismiss()
            titleCanvasDialog = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.editor_title_canvas_title))
                .setMessage(getString(R.string.editor_title_canvas_notice))
                .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
                .setPositiveButton(getString(R.string.editor_title_adopt_canvas)) { _, _ ->
                    if (currentProject == baseline && titleDraft?.sameContent(raw) == true) {
                        titleCanvasConsent = true
                        reviewTitleCandidate(raw, applyAfterReview)
                    }
                }.show()
            return
        }
        val change = TitleChange(title, if (baseline.sequence.canvas == null) CanvasVisual() else null)
        val pending = pendingTitle?.takeIf { it.expectedRevision == raw.token.revision && it.change == change }
            ?: PendingTitle(raw.token.revision, UUID.randomUUID().toString(), change).also { pendingTitle = it }
        // Candidate review owns the stage; a late source inspection must not install a raw preview.
        sourceGeneration.incrementAndGet()
        sourceCheck?.cancel()
        cancelNativePreview()
        cancelTitleReview()
        val generation = titleReviewGeneration
        val previewRequest = previewGeneration.incrementAndGet()
        val presentationToken = editorToken().copy(generation = previewRequest)
        titleReview = null
        titleReceipt = null
        titleSaveState = EditorWidgetSaveState.DRAFT
        titleSaveMessage = getString(R.string.editor_title_reviewing)
        bindTitleEditor()
        updateEditorEnabled()
        titleReviewJob = lifecycleScope.launch {
            val transfer = AtomicReference<Bitmap?>(null)
            val cancelled = { titleReviewGeneration != generation || previewGeneration.get() != previewRequest || isDestroyed }
            try {
                val inspected = withContext(Dispatchers.IO) {
                    editorNativePreviewMutex.withLock {
                        val saved = requireNotNull(projects.readEditState(baseline.id))
                        if (titleOperationMatches(saved, pending)) {
                            TitleInspection(alreadyAccepted = saved)
                        } else {
                            check(saved.revision == raw.token.revision && saved.project == baseline) {
                                "The project revision changed. The raw title is kept; reload explicitly."
                            }
                            val reviewed = projects.reviewTitle(baseline.id, pending.expectedRevision, pending.operationId, change, cancelled)
                            val plan = reviewed.plan
                            val frame = if (reviewed.canApply && plan != null) {
                                val index = (0 until plan.schedule.frameCount).first { index ->
                                    val time = plan.schedule.frame(index).projectTimeUs
                                    time >= title.startUs && time < title.endUs
                                }
                                Media3HeadlessSequencePreview(this@MainActivity).captureFrame(
                                    plan, index, cancelled, if (compareOriginal) baseline.sequence.clips.single().id else null,
                                ).also { transfer.set(it.bitmap) }
                            } else null
                            check(projects.readEditState(baseline.id) == saved) {
                                "The project revision changed during title review. The raw title is kept."
                            }
                            TitleInspection(reviewed, frame)
                        }
                    }
                }
                if (cancelled() || currentProject != baseline || currentEditRevision != raw.token.revision ||
                    titleDraft?.sameContent(raw) != true) return@launch
                inspected.alreadyAccepted?.let {
                    acceptEditedState(it, null, null)
                    return@launch
                }
                val reviewed = requireNotNull(inspected.review)
                titleReview = reviewed
                titleReceipt = reviewed.receiptText
                if (reviewed.plan != null) {
                    sourceAvailable = true
                    sourceStatus?.text = getString(R.string.editor_title_review_source_checked)
                }
                titleSaveMessage = reviewed.diagnostics.takeIf { it.isNotEmpty() }?.joinToString("\n")
                val frame = inspected.frame
                if (frame != null) {
                    val plan = requireNotNull(reviewed.plan)
                    val projectTime = frame.actualPresentationTimeUs
                    check(projectTime >= title.startUs && projectTime < title.endUs) {
                        "The presented review frame does not contain this title interval."
                    }
                    val image = ensureComposedImage()
                    image.setTag(R.id.editor_title_presentation, TitleFramePresentation(
                        presentationToken, raw.generation, pending.operationId, projectTime,
                    ))
                    val old = ownedPreviewBitmap
                    image.setImageBitmap(frame.bitmap)
                    ownedPreviewBitmap = frame.bitmap
                    transfer.set(null)
                    old?.takeIf { it !== frame.bitmap && !it.isRecycled }?.recycle()
                    val sourceTime = baseline.sequence.clips.single().sourceTimeUs(projectTime)
                    previewFrame?.bind(EditorPreviewUiState(
                        aspectRatio = plan.profile.width.toDouble() / plan.profile.height,
                        description = getString(R.string.editor_ui_composed_description),
                        precisionText = getString(R.string.editor_title_review_frame, projectTime),
                        actionLabel = getString(R.string.editor_title_review), actionEnabled = true,
                        token = presentationToken,
                    ))
                    previewFrame?.recordPresentedFrame(EditorPresentedFrame(
                        presentationToken, sourceTime, frame.bitmap.width, frame.bitmap.height,
                    ))
                    titleFrameReviewed = true
                } else if (reviewed.canApply) {
                    titleSaveMessage = getString(R.string.editor_title_frame_required)
                }
                bindTitleEditor()
                if (applyAfterReview && titleFrameReviewed && reviewed.canApply) applyReviewedTitle()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!cancelled()) {
                    titleSaveState = if (error.message.orEmpty().contains("revision", true)) EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
                    titleSaveMessage = getString(R.string.editor_title_not_saved, error.message ?: error.javaClass.simpleName)
                    bindTitleEditor()
                }
            } finally {
                transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle()
            }
        }
    }

    private fun applyReviewedTitle() {
        val raw = titleEditor?.captureRawDraft() ?: titleDraft ?: return
        val reviewed = titleReview ?: return
        val pending = pendingTitle ?: return
        val presented = composedImage?.getTag(R.id.editor_title_presentation) as? TitleFramePresentation
        if (!titleFrameReviewed || !reviewed.canApply || raw.isComposing || raw.token != editorToken() ||
            titleDraft?.sameContent(raw) != true || presented?.operationId != pending.operationId ||
            presented?.draftGeneration != raw.generation ||
            runCatching { raw.title() != pending.change.title }.getOrDefault(true)) return
        titleDraft = raw
        commitTitleOperation(pending, reviewed)
    }

    private fun commitTitleOperation(pending: PendingTitle, reviewed: TitleReview? = null) {
        if (mutationBusy || editor.isMediaBusy || editor.isExporting) return
        val id = currentProject?.id ?: return
        pendingTitle = pending
        titleSaveState = EditorWidgetSaveState.SAVING
        titleSaveMessage = getString(R.string.editor_ui_saving)
        startMutation(id, {
            val proof = reviewed ?: projects.reviewTitle(id, pending.expectedRevision, pending.operationId, pending.change)
            check(proof.canApply) { proof.receiptText }
            projects.commitTitle(proof)
        }, onSuccess = { accepted ->
            val removed = pending.change.title == null
            acceptEditedState(accepted, null, null)
            titleSaveMessage = getString(if (removed) R.string.editor_title_removed else R.string.editor_title_saved)
            bindTitleEditor()
            showMessage(requireNotNull(titleSaveMessage))
        }, onFailure = { error ->
            titleSaveState = if (error.message.orEmpty().contains("revision", true)) EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
            titleSaveMessage = getString(R.string.editor_title_not_saved, error.message ?: error.javaClass.simpleName)
            bindTitleEditor()
        })
    }

    private fun retryTitleOperation() {
        val pending = pendingTitle
        if (pending?.change?.title == null && pending != null) {
            commitTitleOperation(pending)
        } else {
            (titleEditor?.captureRawDraft() ?: titleDraft)?.let { reviewTitleCandidate(it, applyAfterReview = true) }
        }
    }

    private fun deleteTitle() {
        val project = currentProject ?: return
        if (project.sequence.staticTitle == null || mutationBusy) return
        MaterialAlertDialogBuilder(this).setMessage(getString(R.string.editor_title_delete_review))
            .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
            .setPositiveButton(getString(R.string.editor_title_delete)) { _, _ ->
                titleDraft = titleEditor?.captureRawDraft() ?: titleDraft
                val change = TitleChange(null)
                val pending = pendingTitle?.takeIf { it.expectedRevision == currentEditRevision && it.change == change }
                    ?: PendingTitle(requireNotNull(currentEditRevision), UUID.randomUUID().toString(), change)
                commitTitleOperation(pending)
            }.show()
    }

    private fun discardTitleDraft() {
        if (mutationBusy) return
        MaterialAlertDialogBuilder(this).setMessage(getString(R.string.editor_title_discard_review))
            .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
            .setPositiveButton(getString(R.string.editor_title_cancel)) { _, _ ->
                cancelTitleReview()
                titleDraft = null
                pendingTitle = null
                titleReview = null
                titleReceipt = null
                titleCanvasConsent = false
                titleSaveState = EditorWidgetSaveState.SAVED
                titleSaveMessage = null
                bindTitleEditor()
                bindVisualInspector()
                currentProject?.let(::refreshSource)
            }.show()
    }

    private fun restoreTitleDraft(saved: Bundle?, accepted: ProjectEditState) {
        val raw = saved?.getBundle("titleRaw") ?: return
        currentEditRevision = accepted.revision
        runCatching {
            titleDraft = EditorTitleDraft.restore(raw, editorToken())
            TitleImeTrace.record("activity#${System.identityHashCode(this)} bundle.restore", titleDraft?.text)
            titleCanvasConsent = saved.getBoolean("titleCanvasConsent") &&
                titleDraft?.token?.revision == accepted.revision
            val operation = saved.getString("titleOperation")
            if (operation != null) {
                val change = TitleChange(if (saved.getBoolean("titleRemoval")) null else requireNotNull(titleDraft).title(),
                    if (saved.getBoolean("titleAdoptCanvas")) CanvasVisual() else null)
                val pending = PendingTitle(saved.getLong("titleExpectedRevision"), operation, change)
                if (titleOperationMatches(accepted, pending)) {
                    currentEditRevision = accepted.revision
                    titleDraft = titleDraft?.takeIf { change.title != null }?.copy(token = editorToken())
                    titleSaveState = EditorWidgetSaveState.SAVED
                } else {
                    pendingTitle = pending
                    titleSaveState = if (accepted.revision == pending.expectedRevision) EditorWidgetSaveState.FAILED else EditorWidgetSaveState.STALE
                    titleSaveMessage = getString(R.string.editor_title_not_saved, getString(R.string.editor_ui_recovered_pending))
                }
            } else if (titleDraft?.hasChangesFrom(accepted.project.sequence.staticTitle) == true) {
                titleSaveState = if (titleDraft?.token?.revision == accepted.revision) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.STALE
            }
        }.onFailure {
            titleSaveState = EditorWidgetSaveState.FAILED
            titleSaveMessage = getString(R.string.editor_title_restore_failed, it.message ?: it.javaClass.simpleName)
        }
    }

    private fun registerMusicPicker(requestId: String): ActivityResultLauncher<Intent> =
        musicLaunchers.getOrPut(requestId) {
            activityResultRegistry.register("music-$requestId", ActivityResultContracts.StartActivityForResult()) { result ->
                val uri = result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK }
                val flags = result.data?.flags ?: 0
                musicLaunchers.remove(requestId)?.unregister()
                attempt("The music result could not be processed") {
                    editor.runMediaOperation("Reading selected music") { owner ->
                        owner.completeMusicSelection(requestId, uri, flags)
                        if (uri == null) "Music selection cancelled. Saved sound is unchanged."
                        else "Music selection retained. Review and Apply to save it."
                    }
                }
            }
        }

    private fun beginSequenceMusicPicker(purpose: MusicPickerPurpose, slot: Int) {
        val project = currentProject ?: return
        val controller = sequenceMusicController ?: return
        if (controller.isBusy || mutationBusy || editor.isMediaBusy || editor.isExporting ||
            editor.session.renderApproval != null || editor.session.exportApproval != null ||
            editor.session.hasSubtitleWork || editor.session.subtitleApproval != null) return
        editor.runMediaOperation("Opening music picker") { owner ->
            owner.beginSequenceMusicSelection(project.id, purpose, slot)
            "Music picker prepared."
        }
    }

    private fun beginMusicPicker(purpose: MusicPickerPurpose) {
        val project = currentProject ?: return
        if (mutationBusy || editor.isMediaBusy || editor.isExporting || !trimSaved ||
            hasTitleDraft() || hasVisualDraft()) {
            showMessage(getString(R.string.editor_audio_finish))
            return
        }
        stopAudio()
        audioDraft = audioEditor?.captureRawDraft() ?: audioDraft
        val slot = audioDraft?.musicSlot ?: audioMusicSlot
        editor.runMediaOperation("Opening music picker") { owner ->
            owner.beginMusicSelection(project.id, purpose, slot)
            "Music picker prepared."
        }
    }

    private fun launchPreparedMusicPicker() {
        val pending = editor.session.musicPicker ?: return
        if (pending.projectId != currentProject?.id || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val launcher = registerMusicPicker(pending.requestId)
        try {
            launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            })
        } catch (error: Exception) {
            editor.runMediaOperation("Cancelling music picker") { owner ->
                owner.completeMusicSelection(pending.requestId, null, 0)
                "The music picker could not open: ${error.message}"
            }
        }
    }

    private fun mergePendingMusic() {
        val selected = editor.session.pendingMusic ?: return
        val project = currentProject ?: return
        if (selected.context.projectId != project.id || audioSelectionRequestId == selected.context.requestId) return
        val source = selected.source ?: return
        if (audioDraft != null && audioDraft?.musicSlot != selected.context.slot) {
            audioSaveMessage = "The pending audio belongs to another lane. The raw proposal was retained without retargeting it."
            return
        }
        audioMusicSlot = selected.context.slot
        val raw = audioDraft ?: EditorAudioDraft.from(editorToken(), project, audioMusicSlot)
        audioDraft = raw.withMusic(ProjectSource(selected.sourceId, source.uri, source.displayName, source.durationUs),
            selected.trackId, project.sequence.durationUs)
        audioSelectionRequestId = selected.context.requestId
        pendingAudio = null
        audioReview = null
        audioSaveState = if (raw.token.revision == currentEditRevision) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.STALE
    }

    private fun hasAudioDraft(): Boolean {
        val project = currentProject ?: return false
        if (editor.session.pendingMusic?.context?.projectId == project.id) return true
        val raw = audioDraft ?: return false
        return raw.token.revision != currentEditRevision || raw.isComposing || runCatching {
            project.withAudio(raw.change()).sequence != project.sequence
        }.getOrDefault(true)
    }

    private fun audioReviewMatches(): Boolean {
        val raw = audioDraft ?: return false
        val pending = pendingAudio ?: return false
        val review = audioReview ?: return false
        return raw.token == editorToken() && !raw.isComposing && review.operationId == pending.operationId &&
            review.expectedRevision == raw.token.revision && runCatching { audioChange(raw) == pending.change }.getOrDefault(false)
    }

    private fun audioChange(raw: EditorAudioDraft): AudioChange {
        val full = raw.change()
        val project = requireNotNull(currentProject)
        return AudioChange(full.clips.filter { (id, value) ->
            project.sequence.clips.single { it.id == id }.audio != value
        }, full.music, full.overlayAudio, full.secondMusic)
    }

    private fun selectAudioLane(slot: Int) {
        if (slot !in 0..1 || slot == audioMusicSlot || mutationBusy || editor.isMediaBusy || editor.isExporting ||
            editor.session.pendingMusic != null || editor.session.musicPicker != null) return
        fun switchLane() {
            stopAudio()
            cancelAudioReview()
            audioDraft = null
            pendingAudio = null
            audioReview = null
            audioSaveState = EditorWidgetSaveState.SAVED
            audioSaveMessage = null
            audioSelectionRequestId = null
            audioMusicSlot = slot
            bindAudioEditor()
            updateEditorEnabled()
        }
        if (!hasAudioDraft()) switchLane()
        else MaterialAlertDialogBuilder(this).setMessage(R.string.editor_audio_lane_discard)
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.editor_audio_cancel) { _, _ -> switchLane() }.show()
    }

    private fun bindAudioEditor() {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        val project = currentProject ?: return
        val pending = editor.session.pendingMusic?.takeIf { it.context.projectId == project.id }
        val picker = editor.session.musicPicker?.takeIf { it.projectId == project.id }
        val acceptedProof = currentRenderPlan?.audioMixProof?.takeIf { !hasAudioDraft() }
        val analysis = audioReview?.analysis ?: acceptedProof?.analysis
        val peakText = analysis?.channelPeaks?.joinToString("\n", transform = EditorAudioPeakDisplay::summary)
        val detailedReceipt = listOfNotNull(audioReview?.receiptText ?: acceptedProof?.receiptText,
            analysis?.channelPeaks?.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "Exact sample peaks:\n",
                transform = EditorAudioPeakDisplay::exact)).joinToString("\n")
        audioEditor?.bind(AudioEditorUiState(
            editorToken(), project, audioDraft, audioSaveState,
            enabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting && trimSaved &&
                !hasVisualDraft() && !hasTitleDraft() && editor.session.relink == null &&
                (editor.session.picker == null || editor.session.picker == Picker.MUSIC),
            message = audioSaveMessage, receipt = detailedReceipt.takeIf { it.isNotBlank() },
            analysisSummary = if (audioReview?.change?.let {
                    it.music == MusicEdit.Remove || it.secondMusic == MusicEdit.Remove
                } == true)
                "Selected imported audio lane removal only. The other sound lanes, canvas and text stay unchanged."
                else analysis?.let {
                (if (it.hasClipping) "Clipping detected. Saving is allowed; Listen and Export are blocked.\n" else "") +
                    (peakText?.takeIf { text -> text.isNotBlank() } ?: "No active audio · the mix is silent.")
            }, canApply = audioReviewMatches() && audioReview?.canApply == true,
            canListen = audioReviewMatches() && audioReview?.canAudition == true,
            auditionPlaying = audioAuditionPlaying, auditionMessage = audioAuditionMessage,
            pendingMusic = pending != null || picker != null,
            pendingMusicMessage = when {
                pending != null && pending.source == null ->
                    audioSaveMessage ?: getString(R.string.editor_audio_checking)
                picker != null && pending == null -> "A music document selection is pending. Return to it or discard the selection."
                else -> null
            },
            musicSlot = audioMusicSlot,
            sourceDescription = project.sourceDisplayName + when {
                !sourceAvailable -> "\nSource access/format is checking or unavailable. Saved settings are kept."
                currentRenderPlan?.sources?.firstOrNull { it.sourceId == project.sequence.clips.single().sourceId }?.audioChannels == 0 ->
                    "\nThis video has no audio track. Sound settings are retained as metadata."
                else -> "\nSource audio is part of the reviewed mix."
            },
            reconciliationOnly = recoveredAcceptedAudio != null,
        ))
    }

    private fun stopAudio() {
        audioListenGeneration++
        audioListenJob?.cancel()
        editor.stopAudioAudition()
        preview?.pause()
        rawController?.hide()
        audioAuditionPlaying = editor.audioAuditionState.value.phase != AudioAuditionPhase.CLOSED
    }

    private fun cancelAudioReview() {
        audioReviewGeneration++
        audioReviewJob?.cancel()
    }

    private fun audioDraftChanged(raw: EditorAudioDraft) {
        stopAudio()
        val previous = audioDraft
        audioDraft = raw
        if (previous == null || !previous.sameContent(raw)) {
            cancelAudioReview()
            pendingAudio = null
            recoveredAcceptedAudio = null
            audioReview = null
            audioSaveMessage = null
            audioSaveState = if (raw.token == editorToken()) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.STALE
        }
        bindVisualInspector()
        updateEditorEnabled()
    }

    private fun reviewAudioCandidate(raw: EditorAudioDraft) {
        val project = currentProject ?: return
        stopAudio()
        audioDraft = raw
        recoveredAcceptedAudio?.let {
            reconcileAcceptedAudio(it)
            return
        }
        if (mutationBusy || editor.isMediaBusy || editor.isExporting || !trimSaved || hasVisualDraft() || hasTitleDraft() ||
            editor.session.picker != null || editor.session.relink != null || raw.isComposing) {
            audioSaveMessage = getString(if (raw.isComposing) R.string.editor_audio_composing else R.string.editor_audio_finish)
            bindAudioEditor()
            return
        }
        if (raw.token != editorToken()) {
            audioSaveState = EditorWidgetSaveState.STALE
            bindAudioEditor()
            return
        }
        val change = try { audioChange(raw) } catch (error: Exception) {
            audioSaveState = EditorWidgetSaveState.FAILED
            audioSaveMessage = getString(R.string.editor_audio_failed, error.message ?: error.javaClass.simpleName)
            bindAudioEditor()
            return
        }
        val pending = pendingAudio?.takeIf { it.expectedRevision == raw.token.revision && it.change == change }
            ?: PendingAudio(raw.token.revision, UUID.randomUUID().toString(), change).also { pendingAudio = it }
        cancelAudioReview()
        val generation = audioReviewGeneration
        audioReview = null
        audioSaveMessage = getString(R.string.editor_audio_reviewing)
        audioSaveState = EditorWidgetSaveState.DRAFT
        bindAudioEditor()
        audioReviewJob = lifecycleScope.launch {
            val cancelled = { audioReviewGeneration != generation || isDestroyed }
            try {
                val reviewed = withContext(Dispatchers.IO) {
                    editorNativePreviewMutex.withLock {
                        editor.reviewAudio(project.id, pending.expectedRevision, pending.operationId, change, cancelled)
                    }
                }
                if (cancelled() || currentProject != project || audioDraft?.sameContent(raw) != true) return@launch
                if (reviewed.alreadyAccepted) {
                    audioReview = reviewed
                    applyReviewedAudio()
                } else {
                    audioReview = reviewed
                    audioSaveMessage = reviewed.diagnostics.takeIf { it.isNotEmpty() }?.joinToString("\n")
                    audioSaveState = EditorWidgetSaveState.DRAFT
                }
                bindAudioEditor()
            } catch (cancelledError: CancellationException) {
                throw cancelledError
            } catch (error: Exception) {
                if (!cancelled()) {
                    audioSaveState = if (error.message.orEmpty().contains("revision", true) ||
                        error.message.orEmpty().contains("stale", true))
                        EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
                    audioSaveMessage = getString(R.string.editor_audio_failed, error.message ?: error.javaClass.simpleName)
                    bindAudioEditor()
                }
            }
        }
    }

    private fun applyReviewedAudio() {
        stopAudio()
        audioDraft = audioEditor?.captureRawDraft() ?: audioDraft
        val reviewed = audioReview ?: return
        if (!audioReviewMatches() || !reviewed.canApply) return
        val project = currentProject ?: return
        val rawBeforeApply = audioDraft
        audioSaveState = EditorWidgetSaveState.SAVING
        startMutation(project.id, { editor.commitAudio(reviewed) }, onSuccess = {
            acceptEditedState(it, null, null)
            audioReview = reviewed
            audioSaveMessage = getString(R.string.editor_audio_saved) +
                reviewed.diagnostics.takeIf { warnings -> warnings.isNotEmpty() }?.joinToString("\n", prefix = "\n").orEmpty()
            if (reviewed.change.music == MusicEdit.Remove && rawBeforeApply != null) {
                val base = EditorAudioDraft.from(editorToken(), it.project)
                val retained = base.copy(muted = rawBeforeApply.muted,
                    numbers = base.numbers + (AudioNumber.SOURCE_GAIN to rawBeforeApply.numbers.getValue(AudioNumber.SOURCE_GAIN)),
                    selections = rawBeforeApply.selections.filterKeys { field -> field == AudioNumber.SOURCE_GAIN },
                    exactExpanded = rawBeforeApply.exactExpanded, focusedField = rawBeforeApply.focusedField)
                if (!retained.sameContent(base)) {
                    audioDraft = retained
                    audioSaveState = EditorWidgetSaveState.DRAFT
                    audioSaveMessage = "Music removed. Other sound inputs are kept and are not saved."
                }
            }
            bindAudioEditor()
        }, onFailure = {
            audioSaveState = if (it.message.orEmpty().contains("revision", true) || it.message.orEmpty().contains("stale", true))
                EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
            audioSaveMessage = getString(R.string.editor_audio_failed, it.message ?: it.javaClass.simpleName)
            bindAudioEditor()
        })
    }

    private fun reconcileAcceptedAudio(pending: PendingAudio) {
        val project = currentProject ?: return
        if (mutationBusy || editor.isMediaBusy || editor.isExporting) return
        audioSaveState = EditorWidgetSaveState.SAVING
        startMutation(project.id, {
            val review = editor.reviewAudio(project.id, pending.expectedRevision, pending.operationId, pending.change)
            check(review.alreadyAccepted) { "The saved operation receipt changed. Pending sound inputs are kept." }
            editor.commitAudio(review)
        }, onSuccess = {
            acceptEditedState(it, null, null)
            audioSaveMessage = getString(R.string.editor_audio_saved)
            bindAudioEditor()
        }, onFailure = {
            audioSaveState = EditorWidgetSaveState.FAILED
            audioSaveMessage = getString(R.string.editor_audio_failed, it.message ?: it.javaClass.simpleName)
            bindAudioEditor()
        })
    }

    private fun listenReviewedAudio() {
        val reviewed = audioReview ?: return
        if (!audioReviewMatches() || !reviewed.canAudition || editor.isMediaBusy || editor.isExporting || mutationBusy) return
        stopAudio()
        val request = audioListenGeneration
        val baseline = editorToken()
        val previousPreview = nativePreviewJob
        val previousSourceCheck = sourceCheck
        stopRangePreview()
        preview?.pause()
        preview?.stopPlayback()
        sourceGeneration.incrementAndGet()
        sourceCheck?.cancel()
        cancelNativePreview()
        ensureComposedImage()
        fun current(): Boolean = audioListenGeneration == request && editorToken() == baseline &&
            audioReview === reviewed && audioReviewMatches() && !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        audioListenJob = lifecycleScope.launch {
            try {
                // Still capture and PCM audition share the single native render-session lease.
                previousPreview?.cancelAndJoin()
                previousSourceCheck?.cancelAndJoin()
                if (!current()) return@launch
                if (ownedPreviewBitmap?.isRecycled != false) {
                    val released = editor.audioAuditionState.first {
                        it.phase == AudioAuditionPhase.CLOSED || it.phase == AudioAuditionPhase.FAILED
                    }
                    check(released.phase == AudioAuditionPhase.CLOSED) {
                        released.message ?: "Stop the previous audio owner before refreshing the still."
                    }
                    if (!current()) return@launch
                    requestComposedFrame(audioStillPlan = reviewed.plan)
                    nativePreviewJob?.join()
                    if (!current()) return@launch
                    check(ownedPreviewBitmap?.isRecycled == false) {
                        "A rendered still is not available. Retry the frame before listening; original source playback was not substituted."
                    }
                }
                if (!current() || editor.isMediaBusy || editor.isExporting) return@launch
                editor.runMediaOperation("Preparing audio…") { owner ->
                    owner.listenAudio(reviewed)
                    "Listening to the reviewed mix over a still image."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current()) {
                    audioAuditionMessage = error.message ?: error.javaClass.simpleName
                    bindAudioEditor()
                }
            }
        }
    }

    private fun discardMusicSelection() {
        stopAudio()
        audioDraft = audioEditor?.captureRawDraft() ?: audioDraft
        editor.runMediaOperation("Discarding music selection") { owner ->
            val request = owner.session.musicPicker
            if (request != null && owner.session.pendingMusic == null) {
                owner.completeMusicSelection(request.requestId, null, 0)
                "Music selection cancelled."
            } else owner.discardMusicSelection().message
        }
    }

    private fun discardAudioDraft() {
        stopAudio()
        if (mutationBusy) return
        MaterialAlertDialogBuilder(this).setMessage(getString(R.string.editor_audio_discard_review))
            .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
            .setPositiveButton(getString(R.string.editor_audio_cancel)) { _, _ ->
                cancelAudioReview()
                if (editor.session.pendingMusic != null || editor.session.musicPicker != null) {
                    discardMusicSelection()
                    return@setPositiveButton
                }
                audioDraft = null
                pendingAudio = null
                audioReview = null
                audioSaveState = EditorWidgetSaveState.SAVED
                audioSaveMessage = null
                bindVisualInspector()
                updateEditorEnabled()
            }.show()
    }

    private fun restoreAudioDraft(saved: Bundle?, accepted: ProjectEditState) {
        audioMusicSlot = saved?.getInt("audioMusicSlot", 0)
            ?: editor.session.pendingMusic?.context?.slot ?: editor.session.musicPicker?.slot ?: 0
        audioSaveMessage = saved?.getString("audioMessage")
        saved?.getBundle("audioRaw")?.let { raw ->
            currentEditRevision = accepted.revision
            runCatching {
                audioDraft = EditorAudioDraft.restore(raw, editorToken())
                require(audioDraft?.musicSlot == audioMusicSlot) { "Recovered raw audio belongs to another lane." }
                audioSelectionRequestId = saved.getString("audioSelectionRequest")
                saved.getString("audioOperation")?.let { operationId ->
                    val json = JSONObject(requireNotNull(saved.getString("audioChange")))
                    val change = if (json.has("base")) FourLaneAudioProjectJson.decodeChange(json)
                        else AudioProjectJson.decodeChange(json)
                    val pending = PendingAudio(saved.getLong("audioExpectedRevision"), operationId, change)
                    if (accepted.lastOperation?.let {
                        it.operationId == pending.operationId && it.expectedRevision == pending.expectedRevision &&
                            it.action == EditAction.SetAudio(change)
                    } == true) {
                        if (editor.session.pendingMusic != null) {
                            pendingAudio = pending
                            recoveredAcceptedAudio = pending
                            audioDraft = audioDraft?.copy(token = editorToken())
                            audioSaveState = EditorWidgetSaveState.FAILED
                            audioSaveMessage = "The exact sound operation is saved. Retry to finish pending music cleanup."
                        } else {
                            audioDraft = null
                            audioSaveState = EditorWidgetSaveState.SAVED
                        }
                    } else {
                        pendingAudio = pending
                        audioSaveState = if (accepted.revision == pending.expectedRevision)
                            EditorWidgetSaveState.FAILED else EditorWidgetSaveState.STALE
                        audioSaveMessage = getString(R.string.editor_ui_recovered_pending)
                    }
                }
                if (pendingAudio == null && hasAudioDraft()) audioSaveState =
                    if (audioDraft?.token == editorToken()) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.STALE
            }.onFailure {
                audioSaveState = EditorWidgetSaveState.FAILED
                audioSaveMessage = getString(R.string.editor_audio_failed, it.message ?: it.javaClass.simpleName)
            }
        }
    }

    private fun bindTrim(rawStart: String? = null, rawEnd: String? = null, recoverRaw: Boolean = false) {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        val project = currentProject ?: return
        val candidate = pendingTrimCandidate?.takeIf {
            it.startUs >= 0 && it.startUs < it.endUs && it.endUs <= project.sourceDurationUs
        }?.copy(token = editorToken())
        trimControls?.bind(TrimRangeUiState(
            editorToken(), project.sourceDurationUs, project.trimStartUs, project.trimEndUs,
            saveState = if (mutationBusy && pendingTrim != null) EditorWidgetSaveState.SAVING else trimSaveState,
            message = trimSaveMessage, candidate = candidate,
            rawStartText = rawStart ?: startInput?.text?.toString() ?: (project.trimStartUs / 1_000).toString(),
            rawEndText = rawEnd ?: endInput?.text?.toString() ?: (project.trimEndUs / 1_000).toString(),
            recoverRawInput = recoverRaw, hasUnacceptedRawInput = rawTrimDirty,
            enabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting &&
                editor.session.picker == null && !hasVisualDraft() && !hasTitleDraft() && !hasAudioDraft(),
        ))
    }

    private fun bindVisualInspector(recoverRaw: Boolean = false) {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        val project = currentProject ?: return
        val base = acceptedVisualUi ?: VisualInspectorUiState(
            editorToken(), project.sequence.canvas ?: CanvasVisual(), project.sequence.clips.single().visual,
            0, 0, canEditVisuals = false, explicitCanvas = project.sequence.canvas != null,
        )
        val draft = visualDraft?.takeIf { it.token.projectId == project.id && it.token.revision == currentEditRevision }
            ?.copy(token = editorToken())
        visualInspector?.bind(base.copy(
            token = editorToken(), canEditVisuals = visualEligible && !mutationBusy && !hasTitleDraft() && !hasAudioDraft() &&
                !editor.isMediaBusy && !editor.isExporting && editor.session.picker == null,
            saveState = if (mutationBusy && pendingVisual != null) EditorWidgetSaveState.SAVING else visualSaveState,
            message = visualSaveMessage ?: visualEligibilityMessage,
            candidate = draft, rawValues = visualRaw, recoverRawInput = recoverRaw,
            compareOriginal = compareOriginal,
        ))
    }

    private fun hasVisualDraft(): Boolean {
        if (videoOverlayController != null) return false
        if (transitionController != null) return false
        if (mergeController != null) return false
        if (sequenceMusicController != null) return false
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return false
        val draft = visualDraft
        val project = currentProject ?: return false
        return visualRaw.isNotEmpty() || pendingVisual != null ||
            (draft != null && (draft.clip != project.sequence.clips.single().visual ||
                draft.explicitCanvas != (project.sequence.canvas != null) ||
                (draft.explicitCanvas && draft.canvas != (project.sequence.canvas ?: CanvasVisual()))))
    }

    private fun updateEditorEnabled() {
        bindOutputDelivery()
        videoOverlayController?.let { it.updateEnabled(); return }
        transitionController?.let { it.updateEnabled(); return }
        mergeController?.let { it.updateEnabled(); return }
        appendController?.let { it.updateEnabled(); return }
        sequenceMusicController?.let { it.updateEnabled(); return }
        sequenceTitleController?.let { it.updateEnabled(); return }
        manualCaptionController?.let { it.updateEnabled(); return }
        moveController?.let { it.updateEnabled(); return }
        trimClipController?.let { it.updateEnabled(); return }
        duplicateController?.let { it.updateEnabled(); return }
        deleteController?.let { it.updateEnabled(); return }
        soundController?.let { it.updateEnabled(); return }
        pictureController?.let { it.updateEnabled(); return }
        graphicsController?.let { it.updateEnabled(); return }
        segmentController?.let { it.updateEnabled(); return }
        val project = currentProject ?: return
        val available = sourceAvailable && trimSaved && !hasVisualDraft() && !hasTitleDraft() && !hasAudioDraft() && !mutationBusy &&
            !editor.isExporting && !editor.isMediaBusy && editor.session.picker == null
        val clipping = currentRenderPlan?.audioMixProof?.analysis?.hasClipping == true
        exportButton?.isEnabled = available && !clipping && (!project.requiresRenderedExport || currentRenderPlan != null)
        exportButton?.text = when {
            project.hasAudioEdits -> getString(R.string.editor_audio_export)
            project.sequence.staticTitle != null -> getString(R.string.editor_title_export)
            project.hasVisualEdits -> getString(R.string.editor_ui_export_visual)
            else -> "Export trimmed MP4"
        }
        renderedExportButton?.editorVisible(!project.requiresRenderedExport && visualEligible)
        renderedExportButton?.isEnabled = available && !clipping && currentRenderPlan != null
        undoButton?.isEnabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting &&
            trimSaved && !hasVisualDraft() && !hasTitleDraft() && !hasAudioDraft() && historyCursor > 0 && editor.session.picker == null
        redoButton?.isEnabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting &&
            trimSaved && !hasVisualDraft() && !hasTitleDraft() && !hasAudioDraft() && historyCursor < historySize && editor.session.picker == null
        val steps = project.requiresRenderedExport && currentRenderPlan != null && !hasTitleDraft()
        earlierFrameButton?.editorVisible(steps)
        laterFrameButton?.editorVisible(steps)
        earlierFrameButton?.isEnabled = steps && !mutationBusy && !editor.isExporting && !editor.isMediaBusy &&
            !audioAuditionPlaying && previewFrameIndex > 0
        laterFrameButton?.isEnabled = steps && !mutationBusy && !editor.isExporting && !editor.isMediaBusy && !audioAuditionPlaying &&
            previewFrameIndex + 1 < (currentRenderPlan?.schedule?.frameCount ?: 0)
        bindTrim()
        bindTitleEditor()
        bindAudioEditor()
    }

    private fun bindPreview(
        loading: Boolean = false,
        error: String? = null,
        actualSourceTimeUs: Long? = null,
    ) {
        val project = currentProject ?: return
        val composed = project.requiresRenderedExport
        previewFrame?.bind(EditorPreviewUiState(
            aspectRatio = if (composed) currentRenderPlan?.profile?.let { it.width.toDouble() / it.height } else null,
            description = getString(if (composed) R.string.editor_ui_composed_description else R.string.editor_ui_preview_description),
            precisionText = getString(if (composed) R.string.editor_ui_composed_precision else R.string.editor_ui_source_approximate),
            loading = loading, error = error,
            actionLabel = getString(when {
                project.hasAudioEdits || hasAudioDraft() -> if (audioReviewMatches() && audioReview?.canAudition == true)
                    R.string.editor_audio_listen else R.string.editor_audio_review
                error != null -> R.string.editor_ui_retry_preview
                composed -> R.string.editor_ui_refresh_frame
                preview?.isPlaying == true -> R.string.editor_ui_pause_source
                else -> R.string.editor_ui_play_source
            }),
            actionEnabled = !mutationBusy && !editor.isMediaBusy && !editor.isExporting,
            positionText = actualSourceTimeUs?.let {
                getString(R.string.editor_ui_presented_source_time, it, previewFrameIndex + 1)
            },
            token = editorToken().copy(generation = previewGeneration.get()),
        ))
    }

    private fun prepareRawPreview(project: EditProject, uri: String) {
        check(!project.requiresRenderedExport) { "Titles and visual edits must never use a display-only raw preview." }
        TitleImeTrace.record("preview.raw.attach.before focus=${TitleImeTrace.viewName(currentFocus)}", titleEditor?.textInput?.snapshot(), stack = true)
        releasePreviewBitmap()
        composedImage = null
        val video = preview ?: VideoView(this).also {
            it.id = R.id.source_preview
            TitleImeTrace.record("preview.raw.constructed focusable=${it.isFocusable} focused=${it.hasFocus()} focus=${TitleImeTrace.viewName(currentFocus)}",
                titleEditor?.textInput?.snapshot())
            // Metadata/player preparation must not take editor focus or implicitly finish an IME draft.
            it.isFocusable = false
            it.isFocusableInTouchMode = false
            it.clearFocus()
            preview = it
            TitleImeTrace.record("preview.raw.controller.create focus=${TitleImeTrace.viewName(currentFocus)}", titleEditor?.textInput?.snapshot(), stack = true)
            rawController = MediaController(this).also { controller ->
                controller.setAnchorView(it)
                TitleImeTrace.record("preview.raw.controller.anchored focus=${TitleImeTrace.viewName(currentFocus)}",
                    titleEditor?.textInput?.snapshot())
            }
            it.clearFocus()
            TitleImeTrace.record("preview.raw.stage.attach focusable=${it.isFocusable} focused=${it.hasFocus()} stagePolicy=${previewFrame?.previewStage?.descendantFocusability}",
                titleEditor?.textInput?.snapshot(), stack = true)
            previewFrame?.setPreviewContent(it)
        }
        TitleImeTrace.record("preview.raw.controller.detach focus=${TitleImeTrace.viewName(currentFocus)}", titleEditor?.textInput?.snapshot(), stack = true)
        rawController?.hide()
        video.setMediaController(null)
        TitleImeTrace.record("preview.raw.attach.after focus=${TitleImeTrace.viewName(currentFocus)} focusable=${video.isFocusable} focused=${video.hasFocus()}",
            titleEditor?.textInput?.snapshot())
        val generation = previewGeneration.incrementAndGet()
        video.setOnErrorListener { _, _, _ ->
            if (video === preview && generation == previewGeneration.get()) {
                sourceAvailable = false
                sourceStatus?.setText(R.string.source_preview_failed)
                bindPreview(error = getString(R.string.source_preview_failed))
                updateEditorEnabled()
            }
            true
        }
        video.setOnPreparedListener { player ->
            if (video === preview && generation == previewGeneration.get()) {
                player.seekTo((project.trimStartUs / 1_000).coerceAtLeast(1), MediaPlayer.SEEK_CLOSEST)
                bindPreview()
                TitleImeTrace.record("preview.raw.prepared focus=${TitleImeTrace.viewName(currentFocus)} focusable=${video.isFocusable} focused=${video.hasFocus()}",
                    titleEditor?.textInput?.snapshot())
            }
        }
        video.setOnCompletionListener { if (video === preview) bindPreview() }
        bindPreview(loading = true)
        TitleImeTrace.record("preview.raw.uri.before focus=${TitleImeTrace.viewName(currentFocus)}", titleEditor?.textInput?.snapshot(), stack = true)
        video.setVideoURI(uri.toUri())
        TitleImeTrace.record("preview.raw.uri.after focus=${TitleImeTrace.viewName(currentFocus)} focusable=${video.isFocusable} focused=${video.hasFocus()}",
            titleEditor?.textInput?.snapshot())
    }

    private fun ensureComposedImage(): ImageView {
        preview?.stopPlayback()
        preview = null
        rawController = null
        return composedImage ?: ImageView(this).also {
            it.id = R.id.source_preview
            it.scaleType = ImageView.ScaleType.FIT_CENTER
            composedImage = it
            previewFrame?.setPreviewContent(it)
        }
    }

    private fun previewAction() {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        if (hasAudioDraft() || currentProject?.hasAudioEdits == true) {
            audioDraft = audioEditor?.captureRawDraft() ?: audioDraft
            if (audioReviewMatches() && audioReview?.canAudition == true) listenReviewedAudio()
            else audioDraft?.let(::reviewAudioCandidate)
            return
        }
        if (hasTitleDraft()) {
            titleEditor?.captureRawDraft()?.let(::reviewTitleCandidate)
            return
        }
        val project = currentProject ?: return
        if (!sourceAvailable || (project.requiresRenderedExport && currentRenderPlan == null)) {
            refreshSource(project)
        } else if (project.requiresRenderedExport) {
            requestComposedFrame()
        } else {
            val video = preview ?: return
            TitleImeTrace.record("preview.raw.controller.explicitTransport focus=${TitleImeTrace.viewName(currentFocus)}",
                titleEditor?.textInput?.snapshot(), stack = true)
            video.setMediaController(rawController)
            if (video.isPlaying) video.pause() else {
                video.seekTo((project.trimStartUs / 1_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                video.start()
            }
            bindPreview()
        }
    }

    private fun requestComposedFrame(frameIndex: Int? = null, audioStillPlan: SequenceRenderPlan? = null) {
        if (videoOverlayController != null) return
        if (transitionController != null) return
        if (mergeController != null) return
        if (sequenceMusicController != null) return
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return
        val project = currentProject ?: return
        val plan = audioStillPlan ?: currentRenderPlan ?: return
        if (audioStillPlan != null &&
            (audioReview?.plan != audioStillPlan || !audioReviewMatches() || audioReview?.canAudition != true)) return
        if (hasTitleDraft() || mutationBusy || editor.isExporting || editor.isMediaBusy || audioAuditionPlaying ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        cancelNativePreview()
        val request = previewGeneration.incrementAndGet()
        val token = editorToken().copy(generation = request)
        val clip = project.sequence.clips.single()
        val sourceTime = desiredSourceTimeUs.coerceIn(project.trimStartUs, project.trimEndUs - 1)
        val projectTime = clip.projectStartUs + (sourceTime - clip.sourceStartUs)
        val index = frameIndex ?: (0 until plan.schedule.frameCount).minByOrNull {
            abs(plan.schedule.frame(it).projectTimeUs - projectTime)
        } ?: return
        previewFrameIndex = index.coerceIn(0, plan.schedule.frameCount - 1)
        val target = previewFrameIndex
        val compareClip = if (compareOriginal) clip.id else null
        ensureComposedImage()
        bindPreview(loading = true)
        updateEditorEnabled()
        nativePreviewJob = lifecycleScope.launch {
            val transfer = AtomicReference<Bitmap?>(null)
            try {
                val captured = withContext(Dispatchers.IO) {
                    editorNativePreviewMutex.withLock {
                        val cancelled = { previewGeneration.get() != request || isDestroyed }
                        val frame = Media3HeadlessSequencePreview(this@MainActivity).captureFrame(plan, target, cancelled, compareClip)
                        transfer.set(frame.bitmap)
                        val saved = projects.readEditState(project.id)
                        check(saved != null && saved.revision == token.revision && saved.project == project) {
                            "The saved revision changed during preview. Reopen the draft."
                        }
                        frame
                    }
                }
                if (previewGeneration.get() != request || currentProject != project ||
                    currentEditRevision != token.revision || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                check(captured.projectRevision == plan.projectRevision && captured.frameIndex == target)
                val actualProjectTime = captured.actualPresentationTimeUs
                check(actualProjectTime >= clip.projectStartUs &&
                    actualProjectTime < clip.projectStartUs + (project.trimEndUs - project.trimStartUs))
                val actualSourceTime = clip.sourceStartUs + (actualProjectTime - clip.projectStartUs)
                val image = ensureComposedImage()
                image.setTag(R.id.editor_title_presentation, null)
                val old = ownedPreviewBitmap
                image.setImageBitmap(captured.bitmap)
                ownedPreviewBitmap = captured.bitmap
                transfer.set(null)
                old?.takeIf { it !== captured.bitmap && !it.isRecycled }?.recycle()
                desiredSourceTimeUs = actualSourceTime
                bindPreview(actualSourceTimeUs = actualSourceTime)
                previewFrame?.recordPresentedFrame(EditorPresentedFrame(
                    token, actualSourceTime, captured.bitmap.width, captured.bitmap.height,
                ))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (previewGeneration.get() == request && currentProject?.id == project.id) {
                    bindPreview(error = getString(R.string.editor_ui_composed_failed, error.message ?: error.javaClass.simpleName))
                }
            } finally {
                transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle()
            }
        }
    }

    private fun stepComposedFrame(direction: Int) {
        val plan = currentRenderPlan ?: return
        requestComposedFrame((previewFrameIndex + direction).coerceIn(0, plan.schedule.frameCount - 1))
    }

    private fun cancelNativePreview() {
        previewGeneration.incrementAndGet()
        nativePreviewJob?.cancel()
    }

    private fun releasePreviewBitmap() {
        composedImage?.setTag(R.id.editor_title_presentation, null)
        composedImage?.setImageDrawable(null)
        ownedPreviewBitmap?.takeIf { !it.isRecycled }?.recycle()
        ownedPreviewBitmap = null
    }

    private fun clearEditorPreview() {
        videoOverlayController?.close()
        videoOverlayController = null
        stopAudio()
        cancelAudioReview()
        cancelTitleReview()
        sourceGeneration.incrementAndGet()
        sourceCheck?.cancel()
        cancelNativePreview()
        releasePreviewBitmap()
        preview?.stopPlayback()
        preview = null
        composedImage = null
        rawController = null
        previewFrame = null
    }

    private fun collapsible(label: String, body: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        body.editorVisible(false)
        addView(editorButton(label).apply {
            isCheckable = true
            setOnClickListener { body.editorVisible(isChecked) }
        })
        addView(body)
    }

    private fun commitTrimCandidate(candidate: TrimRangeCandidate) {
        val project = currentProject ?: return
        if (mutationBusy || hasVisualDraft() || hasTitleDraft() || hasAudioDraft() || rawTrimDirty || editor.isMediaBusy || editor.isExporting) {
            trimSaveMessage = getString(R.string.editor_title_finish_changes)
            bindTrim()
            return
        }
        if (candidate.token != editorToken()) {
            trimSaved = false
            trimSaveState = EditorWidgetSaveState.STALE
            trimSaveMessage = getString(R.string.draft_not_saved, "The editor revision or selection changed. Reopen the saved draft.")
            bindTrim(recoverRaw = true)
            return
        }
        try {
            val proposed = project.withTrim(candidate.startUs, candidate.endUs)
            if (proposed == project && pendingTrim == null) {
                bindTrim()
                return
            }
            val pending = pendingTrim?.takeIf { it.expectedRevision == candidate.token.revision &&
                it.action.project.sequence == proposed.sequence } ?: PendingTrim(
                candidate.token.revision, UUID.randomUUID().toString(), EditAction.ReplaceProject(proposed, EditKind.TRIM),
            ).also { pendingTrim = it }
            pendingTrimCandidate = candidate
            trimSaved = false
            trimSaveState = EditorWidgetSaveState.SAVING
            trimSaveMessage = getString(R.string.editor_ui_saving)
            startMutation(project.id, {
                projects.commit(project.id, pending.expectedRevision, pending.operationId, pending.action)
            }, onSuccess = { accepted ->
                acceptEditedState(accepted, numericRawStart = null, numericRawEnd = null)
            }, onFailure = { error ->
                trimSaveState = if (error.message.orEmpty().contains("revision", true)) EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
                trimSaveMessage = getString(R.string.draft_not_saved, error.message ?: error.javaClass.simpleName)
                bindTrim()
            })
        } catch (error: Exception) {
            trimSaved = false
            trimSaveState = EditorWidgetSaveState.FAILED
            trimSaveMessage = getString(R.string.draft_not_saved, error.message ?: error.javaClass.simpleName)
            bindTrim()
        }
    }

    private fun applyVisualCandidate(candidate: VisualInspectorCandidate) {
        val project = currentProject ?: return
        val base = acceptedVisualUi ?: return
        visualDraft = candidate
        if (!trimSaved || hasTitleDraft() || hasAudioDraft() || mutationBusy || editor.isMediaBusy || editor.isExporting ||
            candidate.token != editorToken()) {
            visualSaveState = if (candidate.token != editorToken()) EditorWidgetSaveState.STALE else EditorWidgetSaveState.DRAFT
            visualSaveMessage = getString(R.string.editor_ui_finish_changes)
            bindVisualInspector()
            return
        }
        if (!visualEligible) {
            visualSaveState = EditorWidgetSaveState.FAILED
            visualSaveMessage = visualEligibilityMessage ?: getString(R.string.editor_ui_visual_unavailable)
            bindVisualInspector()
            return
        }
        fun apply() {
            val change = candidate.changesFrom(base.copy(token = editorToken()))
            val pending = pendingVisual?.takeIf {
                it.expectedRevision == candidate.token.revision && it.change == change
            } ?: PendingVisual(candidate.token.revision, UUID.randomUUID().toString(), change).also { pendingVisual = it }
            visualSaveState = EditorWidgetSaveState.SAVING
            visualSaveMessage = getString(R.string.editor_ui_saving)
            startMutation(project.id, {
                projects.commitVisuals(project.id, pending.expectedRevision, pending.operationId, pending.change)
            }, onSuccess = { accepted -> acceptEditedState(accepted, null, null) }, onFailure = { error ->
                visualSaveState = if (error.message.orEmpty().contains("revision", true)) EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
                visualSaveMessage = getString(R.string.editor_ui_visual_save_failed, error.message ?: error.javaClass.simpleName)
                bindVisualInspector(recoverRaw = visualRaw.isNotEmpty())
            })
        }
        if (!base.explicitCanvas && !candidate.explicitCanvas && candidate.clip != ClipVisual() && pendingVisual == null) {
            visualSaveState = EditorWidgetSaveState.DRAFT
            bindVisualInspector()
            MaterialAlertDialogBuilder(this).setTitle(getString(R.string.editor_ui_review_canvas))
                .setMessage(getString(R.string.editor_ui_default_visual_canvas))
                .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
                .setNeutralButton(getString(R.string.editor_ui_choose_canvas)) { _, _ ->
                    visualInspector?.selectSection(VisualInspectorSection.CANVAS)
                }
                .setPositiveButton(getString(R.string.editor_ui_apply_visuals)) { _, _ -> apply() }.show()
        } else apply()
    }

    private fun applyHistory(action: EditAction) {
        val project = requireSavedEditor() ?: return
        val revision = requireNotNull(currentEditRevision)
        val operationId = UUID.randomUUID().toString()
        startMutation(project.id, { projects.commit(project.id, revision, operationId, action) },
            onSuccess = { acceptEditedState(it, null, null) },
            onFailure = { error -> showMessage(error.message ?: error.javaClass.simpleName) })
    }

    private fun startMutation(
        projectId: String,
        operation: () -> ProjectEditState,
        onSuccess: (ProjectEditState) -> Unit,
        onFailure: (Exception) -> Unit,
    ) {
        if (mutationBusy) return
        stopAudio()
        cancelAudioReview()
        mutationBusy = true
        cancelTitleReview()
        val previousPreview = nativePreviewJob
        cancelNativePreview()
        stopRangePreview()
        bindTrim()
        bindVisualInspector()
        bindTitleEditor()
        bindPreview(loading = true)
        updateEditorEnabled()
        mutationJob = lifecycleScope.launch {
            try {
                previousPreview?.cancelAndJoin()
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    editorNativePreviewMutex.withLock { operation() }
                }
                mutationBusy = false
                if (currentProject?.id == projectId && !isDestroyed) onSuccess(accepted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutationBusy = false
                if (currentProject?.id == projectId && !isDestroyed) {
                    onFailure(error)
                    currentProject?.let(::refreshSource)
                }
            } finally {
                mutationBusy = false
                if (!isDestroyed) updateEditorEnabled()
            }
        }
    }

    private fun acceptEditedState(accepted: ProjectEditState, numericRawStart: String?, numericRawEnd: String?) {
        if (accepted.project.keepsSegmentEditorContext(segmentContextProjectId) ||
            editor.session.pendingSegmentSplit?.projectId == accepted.project.id ||
            editor.session.pendingSegmentSpeed?.projectId == accepted.project.id) {
            exportReview?.dismiss()
            exportReview = null
            showSegmentEditor(accepted.project)
            return
        }
        currentProject = accepted.project
        currentEditRevision = accepted.revision
        editorGeneration++
        historyCursor = accepted.cursor
        historySize = accepted.history.size
        pendingTrim = null
        pendingTrimCandidate = null
        pendingVisual = null
        visualDraft = null
        visualRaw = emptyMap()
        titleReview = null
        pendingTitle = null
        titleCanvasConsent = false
        titleFrameReviewed = false
        titleReceipt = null
        titleSaveState = EditorWidgetSaveState.SAVED
        titleSaveMessage = null
        audioDraft = null
        pendingAudio = null
        recoveredAcceptedAudio = null
        audioReview = null
        audioSelectionRequestId = null
        audioSaveState = EditorWidgetSaveState.SAVED
        audioSaveMessage = null
        titleDraft = titleDraft?.takeIf { it.text.text == accepted.project.sequence.staticTitle?.text &&
            !it.hasChangesFrom(accepted.project.sequence.staticTitle) }?.copy(token = editorToken())
        visualSaveState = EditorWidgetSaveState.SAVED
        visualSaveMessage = null
        trimSaved = true
        rawTrimDirty = false
        trimSaveState = EditorWidgetSaveState.SAVED
        trimSaveMessage = null
        acceptedVisualUi = null
        currentRenderPlan = null
        visualEligible = false
        desiredSourceTimeUs = accepted.project.trimStartUs
        exportReview?.dismiss()
        exportReview = null
        if (!accepted.project.supportsSingleClipWorkflow) {
            showProjects()
            showMessage(getString(R.string.editor_ui_sequence_kept))
            return
        }
        bindTrim(rawStart = numericRawStart ?: (accepted.project.trimStartUs / 1_000).toString(),
            rawEnd = numericRawEnd ?: (accepted.project.trimEndUs / 1_000).toString())
        bindVisualInspector()
        bindTitleEditor()
        bindAudioEditor()
        refreshSource(accepted.project)
    }

    private fun requireSavedEditor(allowAudioDraft: Boolean = false): EditProject? {
        if (videoOverlayController != null || editor.session.hasVideoOverlayWork) return null
        if (transitionController != null) return null
        if (mergeController != null) return null
        if (sequenceMusicController != null) return null
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return null
        if (mutationBusy || editor.isMediaBusy || editor.isExporting || hasVisualDraft() || hasTitleDraft() ||
            (!allowAudioDraft && hasAudioDraft())) {
            showMessage(getString(R.string.editor_title_finish_changes))
            return null
        }
        if (pendingTrimCandidate != null) {
            showMessage(getString(R.string.editor_ui_finish_changes))
            return null
        }
        return saveTrim()
    }

    private fun reopenAcceptedDraft() {
        val id = currentProject?.id ?: return
        fun reopen() {
            attempt(getString(R.string.editor_ui_reload_saved)) {
                val saved = requireNotNull(projects.get(id))
                showEditor(saved)
            }
        }
        if (mutationBusy) {
            showMessage(getString(R.string.editor_ui_finish_changes))
        } else if (!trimSaved || hasVisualDraft() || hasTitleDraft() || hasAudioDraft()) {
            MaterialAlertDialogBuilder(this).setMessage(getString(R.string.editor_ui_discard_review))
                .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
                .setPositiveButton(getString(R.string.editor_ui_reload_saved)) { _, _ -> reopen() }.show()
        } else reopen()
    }

    private fun discardVisualDraft() {
        if (mutationBusy) return
        MaterialAlertDialogBuilder(this).setMessage(getString(R.string.editor_ui_discard_visual_review))
            .setNegativeButton(getString(R.string.editor_ui_keep_editing), null)
            .setPositiveButton(getString(R.string.editor_ui_discard_visual_draft)) { _, _ ->
                visualDraft = null
                visualRaw = emptyMap()
                pendingVisual = null
                visualSaveState = EditorWidgetSaveState.SAVED
                visualSaveMessage = null
                bindVisualInspector()
                updateEditorEnabled()
            }.show()
    }

    private fun captureEditorBundle(): Bundle = captureEditorContentBundle().apply {
        segmentContextProjectId?.let { putString("segmentContextProjectId", it) }
        putBundle("outputDeliveryUi", editor.outputDelivery.capture())
        putBundle("galleryDeliveryUi", editor.galleryDelivery.capture())
    }

    private fun captureEditorContentBundle(): Bundle {
        videoOverlayController?.let { return it.capture() }
        transitionController?.let { return it.capture() }
        mergeController?.let { return it.capture() }
        appendController?.let { return it.capture() }
        moveController?.let { return it.capture() }
        trimClipController?.let { return it.capture() }
        duplicateController?.let { return it.capture() }
        deleteController?.let { return it.capture() }
        sequenceMusicController?.let { return it.capture() }
        sequenceTitleController?.let { return it.capture() }
        manualCaptionController?.let { return it.capture() }
        soundController?.let { return it.capture() }
        pictureController?.let { return it.capture() }
        graphicsController?.let { return it.capture() }
        segmentController?.let { controller ->
            return controller.capture().apply {
                putString("editorProjectId", currentProject?.id)
                currentEditRevision?.let { putLong("editorRevision", it) }
            }
        }
        return Bundle().apply {
        putString("editorProjectId", currentProject?.id)
        putString("editorFocusedSection", when {
            audioEditor?.hasFocus() == true -> "audio"
            titleEditor?.hasFocus() == true -> "title"
            else -> null
        })
        currentEditRevision?.let { putLong("editorRevision", it) }
        putString("trimStartText", startInput?.text?.toString())
        putString("trimEndText", endInput?.text?.toString())
        putBoolean("aboutOpen", showingAbout)
        putBoolean("trimExactExpanded", trimControls?.isExactInputExpanded == true)
        putBoolean("visualCompare", compareOriginal)
        putLong("previewSourceTimeUs", desiredSourceTimeUs)
        putString("visualSection", visualInspector?.currentSection?.name)
        val raw = visualInspector?.captureRawValues() ?: visualRaw
        putBundle("visualRaw", Bundle().apply { raw.forEach { (field, text) -> putString(field.name, text) } })
        val draft = visualInspector?.currentCandidate ?: visualDraft
        draft?.takeIf { hasVisualDraft() }?.let {
            val clipId = it.token.selectedClipId
            if (clipId != null) {
                putString("visualDraft", VisualProjectJson.change(VisualChange(
                    canvas = it.canvas.takeIf { _ -> it.explicitCanvas }, clips = mapOf(clipId to it.clip),
                )).toString())
                putBoolean("visualDraftExplicitCanvas", it.explicitCanvas)
            }
        }
        pendingTrim?.let {
            putLong("pendingTrimRevision", it.expectedRevision)
            putString("pendingTrimOperation", it.operationId)
            putString("pendingTrimProject", FourLaneAudioProjectJson.encodeObject(it.action.project).toString())
            putString("pendingTrimEndpoint", pendingTrimCandidate?.endpoint?.name ?: TrimEndpoint.START.name)
        }
        pendingVisual?.let {
            putLong("pendingVisualRevision", it.expectedRevision)
            putString("pendingVisualOperation", it.operationId)
            putString("pendingVisualChange", VisualProjectJson.change(it.change).toString())
        }
        val titleRaw = titleEditor?.captureRawDraft() ?: titleDraft
        titleRaw?.let {
            TitleImeTrace.record("activity#${System.identityHashCode(this@MainActivity)} bundle.capture", it.text)
            val bundle = it.toBundle()
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(bundle)
                check(parcel.dataSize() < TitleRawLimit.PARCEL_BYTES) { "Title raw recovery exceeds its bounded Parcel budget." }
            } finally {
                parcel.recycle()
            }
            putBundle("titleRaw", bundle)
        }
        putBoolean("titleCanvasConsent", titleCanvasConsent)
        pendingTitle?.let {
            putLong("titleExpectedRevision", it.expectedRevision)
            putString("titleOperation", it.operationId)
            putBoolean("titleRemoval", it.change.title == null)
            putBoolean("titleAdoptCanvas", it.change.adoptCanvas != null)
        }
        (audioEditor?.captureRawDraft() ?: audioDraft)?.takeIf {
            audioDraft != null || pendingAudio != null || audioSelectionRequestId != null
        }?.let {
            val bundle = it.toBundle()
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(bundle)
                check(parcel.dataSize() < EditorAudioDraft.PARCEL_BYTES) { "Sound raw recovery exceeds its bounded Parcel budget." }
            } finally { parcel.recycle() }
            putBundle("audioRaw", bundle)
        }
        putString("audioSelectionRequest", audioSelectionRequestId)
        putInt("audioMusicSlot", audioMusicSlot)
        putString("audioMessage", audioSaveMessage)
        pendingAudio?.let {
            putLong("audioExpectedRevision", it.expectedRevision)
            putString("audioOperation", it.operationId)
            putString("audioChange", FourLaneAudioProjectJson.change(it.change).toString())
        }
        }
    }

    private fun restorePendingEdits(saved: Bundle?, accepted: ProjectEditState) {
        if (saved == null) return
        val clipId = accepted.project.sequence.clips.single().id
        saved.getBundle("visualRaw")?.let { raw ->
            visualRaw = VisualNumericField.values().mapNotNull { field ->
                raw.getString(field.name)?.let { field to it }
            }.toMap()
        }
        saved.getString("visualDraft")?.let { json ->
            runCatching {
                val change = VisualProjectJson.decodeChange(JSONObject(json))
                visualDraft = VisualInspectorCandidate(editorToken(),
                    change.canvas ?: accepted.project.sequence.canvas ?: CanvasVisual(),
                    change.clips[clipId] ?: accepted.project.sequence.clips.single().visual,
                    saved.getBoolean("visualDraftExplicitCanvas", accepted.project.hasVisualEdits))
            }.onFailure { visualSaveMessage = getString(R.string.editor_ui_visual_save_failed, it.message ?: it.javaClass.simpleName) }
        }
        saved.getString("pendingTrimProject")?.let { json ->
            runCatching {
                val replacement = FourLaneAudioProjectJson.decode(JSONObject(json))
                val pending = PendingTrim(saved.getLong("pendingTrimRevision"),
                    requireNotNull(saved.getString("pendingTrimOperation")), EditAction.ReplaceProject(replacement, EditKind.TRIM))
                val receipt = accepted.lastOperation
                if (receipt?.operationId == pending.operationId && receipt.expectedRevision == pending.expectedRevision &&
                    receipt.action == pending.action) {
                    currentEditRevision = accepted.revision
                    trimSaved = true
                } else {
                    pendingTrim = pending
                    currentEditRevision = pending.expectedRevision
                    pendingTrimCandidate = TrimRangeCandidate(editorToken(), replacement.trimStartUs, replacement.trimEndUs,
                        runCatching { TrimEndpoint.valueOf(saved.getString("pendingTrimEndpoint").orEmpty()) }.getOrDefault(TrimEndpoint.START))
                    trimSaved = false
                    trimSaveState = if (accepted.revision == pending.expectedRevision) EditorWidgetSaveState.FAILED else EditorWidgetSaveState.STALE
                    trimSaveMessage = getString(R.string.draft_not_saved, getString(R.string.editor_ui_recovered_pending))
                }
            }.onFailure {
                trimSaved = false
                rawTrimDirty = true
                trimSaveState = EditorWidgetSaveState.FAILED
                trimSaveMessage = getString(R.string.draft_not_saved, it.message ?: it.javaClass.simpleName)
            }
        }
        saved.getString("pendingVisualChange")?.let { json ->
            runCatching {
                val pending = PendingVisual(saved.getLong("pendingVisualRevision"),
                    requireNotNull(saved.getString("pendingVisualOperation")), VisualProjectJson.decodeChange(JSONObject(json)))
                val action = EditAction.SetVisuals(pending.change)
                val receipt = accepted.lastOperation
                if (receipt?.operationId == pending.operationId && receipt.expectedRevision == pending.expectedRevision && receipt.action == action) {
                    currentEditRevision = accepted.revision
                    visualDraft = null
                    visualRaw = emptyMap()
                } else {
                    pendingVisual = pending
                    currentEditRevision = pending.expectedRevision
                    visualSaveState = if (accepted.revision == pending.expectedRevision) EditorWidgetSaveState.FAILED else EditorWidgetSaveState.STALE
                    visualSaveMessage = getString(R.string.editor_ui_visual_save_failed, getString(R.string.editor_ui_recovered_pending))
                }
            }.onFailure {
                visualSaveState = EditorWidgetSaveState.FAILED
                visualSaveMessage = getString(R.string.editor_ui_visual_save_failed, it.message ?: it.javaClass.simpleName)
            }
        }
        if (visualDraft != null || visualRaw.isNotEmpty()) {
            if (visualSaveState == EditorWidgetSaveState.SAVED) visualSaveState = EditorWidgetSaveState.DRAFT
            visualDraft = visualDraft?.copy(token = editorToken())
        }
    }

    private fun reviewPendingExport() {
        if (videoOverlayController != null || editor.session.hasVideoOverlayWork) return
        if (transitionController != null) return
        if (editor.session.subtitleApproval != null) {
            if (manualCaptionController == null) showManualCaptionEditor(editor.session.subtitleApproval!!.project)
            return
        }
        if (manualCaptionController != null) return
        if (mergeController != null) return
        if (appendController != null || editor.session.hasVideoAppendWork) return
        if (editor.session.renderApproval != null && editor.session.exportApproval == null) {
            reviewPendingRenderExport()
            return
        }
        if (exportReview?.isShowing == true || isFinishing || editor.isExporting || editor.session.picker != null ||
            editor.session.relink != null || editor.session.exportApproval?.project?.id != currentProject?.id) return
        attempt("Could not review export") {
            val approval = editor.session.exportApproval ?: error("Plan export again.")
            check(!approval.project.requiresRenderedExport) { "This approval is not eligible for sample-copy. Review a rendered export." }
            check(currentProject?.id == approval.project.id) { "Open the project awaiting export review first." }
            exportReview = MaterialAlertDialogBuilder(this)
                .setTitle("Confirm effective export range")
                .setMessage("${approval.boundsText}\n\n${getString(R.string.export_review)}")
                .setNegativeButton("Cancel review") { _, _ ->
                    attempt("Could not clear export review") {
                        editor.updateSession(editor.session.copy(exportApproval = null))
                        restoreScreen()
                    }
                }
                .setNeutralButton("Preview range") { _, _ -> previewEffectiveRange(approval) }
                .setPositiveButton("Confirm and choose destination") { _, _ ->
                    attempt("Could not confirm export") {
                        val saved = requireSavedEditor() ?: error("Correct unsaved changes before confirming export.")
                        check(saved == approval.project) { "Trim fields changed. Plan export again." }
                        editor.confirmExport(approval)
                        launchPicker(Picker.EXPORT, Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "video/mp4"
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            putExtra(Intent.EXTRA_TITLE, "${approval.project.name}.mp4")
                        }, projectId = approval.project.id)
                    }
                }.show()
        }
    }

    private fun beginExportReview(render: Boolean) {
        if (videoOverlayController != null || editor.session.hasVideoOverlayWork) {
            showMessage(getString(R.string.segment_finish_other)); return
        }
        if (transitionController != null) { showMessage(getString(R.string.segment_finish_other)); return }
        if (mergeController != null) { showMessage(getString(R.string.segment_finish_other)); return }
        if (sequenceMusicController != null) { showMessage(getString(R.string.segment_finish_other)); return }
        if (appendController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) { showMessage(getString(R.string.segment_finish_other)); return }
        if (graphicsController != null) { showMessage(getString(R.string.segment_finish_other)); return }
        segmentController?.let {
            showMessage(getString(R.string.segment_finish_other))
            return
        }
        val saved = requireSavedEditor() ?: return
        if (!render && saved.requiresRenderedExport) {
            showMessage(getString(R.string.editor_title_copy_rejected))
            return
        }
        if (render && currentRenderPlan == null) {
            showMessage(visualEligibilityMessage ?: getString(R.string.editor_ui_visual_unavailable))
            return
        }
        val previous = nativePreviewJob
        cancelNativePreview()
        lifecycleScope.launch {
            previous?.cancelAndJoin()
            attempt("Export review could not start") {
                editor.runMediaOperation(if (render) "Planning rendered export" else "Planning effective export bounds") { owner ->
                    if (render) {
                        owner.prepareRenderExport(saved, visualRenderProfile(saved))
                        getString(R.string.editor_ui_render_review_ready)
                    } else {
                        owner.prepareExport(saved)
                        "Export plan ready. Review effective bounds before selecting a destination."
                    }
                }
            }
        }
    }

    private fun reviewPendingRenderExport() {
        if (videoOverlayController != null || editor.session.hasVideoOverlayWork) return
        if (transitionController != null) return
        if (manualCaptionController != null) return
        if (mergeController != null) return
        if (appendController != null || editor.session.hasVideoAppendWork) return
        val approval = editor.session.renderApproval ?: return
        if (exportReview?.isShowing == true || isFinishing || editor.isExporting || editor.session.picker != null ||
            editor.session.relink != null || currentProject?.id != approval.project.id) return
        exportReview = MaterialAlertDialogBuilder(this).setTitle(getString(R.string.editor_ui_confirm_render))
            .setMessage(approval.boundsText + "\n\n" + getString(R.string.editor_ui_render_review_notice,
                approval.plan.profile.width, approval.plan.profile.height, approval.plan.schedule.frameCount) +
                if (approval.project.sequence.staticTitle != null) "\n\n" + getString(R.string.editor_title_export_notice) else "")
            .setNegativeButton(getString(R.string.editor_ui_cancel_review)) { _, _ ->
                attempt("Could not clear render review") {
                    editor.updateSession(editor.session.copy(renderApproval = null))
                    restoreScreen(captureEditorBundle())
                }
            }
            .setPositiveButton("Confirm and choose destination") { _, _ ->
                attempt("Could not confirm rendered export") {
                    val saved = if (graphicsController != null) {
                        check(!graphicsController!!.isBusy && !editor.session.hasGraphicWork) {
                            "Finish the graphic proposal before confirming export."
                        }
                        editor.loadSegmentState(approval.project.id).project
                    } else if (segmentController != null) {
                        check(!segmentController!!.isBusy && editor.session.pendingSegmentSplit == null &&
                            editor.session.pendingSegmentSpeed == null) {
                            "Finish the pending segment edit before confirming rendered export."
                        }
                        editor.loadSegmentState(approval.project.id).project
                    } else requireSavedEditor() ?: error("Correct unsaved changes before confirming export.")
                    check(saved == approval.project && currentEditRevision == approval.projectRevision) {
                        "The saved project changed. Review the rendered export again."
                    }
                    editor.confirmRenderExport(approval)
                    launchPicker(Picker.EXPORT, Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/mp4"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        putExtra(Intent.EXTRA_TITLE, "${approval.project.name}.mp4")
                    }, projectId = approval.project.id)
                }
            }.show()
    }

    private fun previewEffectiveRange(approval: ExportApproval) {
        stopAudio()
        check(!approval.project.hasAudioEdits) { "Edited sound requires reviewed audio-over-still audition, not original source playback." }
        attempt("Effective-range preview failed") {
            editor.requireCurrentApproval(approval)
            check(currentProject?.id == approval.project.id && currentEditRevision == approval.projectRevision) {
                "The project changed. Plan export again before preview."
            }
            val video = preview ?: error("Open the project editor first.")
            sourceCheck?.cancel()
            stopRangePreview()
            val generation = rangePreviewGeneration
            video.setMediaController(null)
            rangePreviewStatus?.setText(R.string.range_preview_loading)
            fun finished() {
                rangePreviewTick?.let(video::removeCallbacks)
                rangePreviewTick = null
                rangePreviewStatus?.setText(R.string.range_preview_complete)
            }
            video.setOnCompletionListener {
                if (video === preview && generation == rangePreviewGeneration) {
                    if (approval.effectiveEndUs == approval.project.sourceDurationUs) {
                        finished()
                    } else {
                        rangePreviewTick?.let(video::removeCallbacks)
                        rangePreviewTick = null
                        rangePreviewStatus?.setText(R.string.range_preview_unconfirmed)
                        showMessage(getString(R.string.range_preview_unconfirmed))
                    }
                }
            }
            video.setOnPreparedListener { player ->
                player.setOnSeekCompleteListener {
                    if (video === preview && generation == rangePreviewGeneration &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        video.start()
                        rangePreviewStatus?.setText(R.string.range_preview_playing)
                        val tick = object : Runnable {
                            override fun run() {
                                if (video !== preview || rangePreviewTick !== this) return
                                if (video.currentPosition.toLong() * 1_000 >= approval.effectiveEndUs) {
                                    video.pause()
                                    finished()
                                } else video.postDelayed(this, 16)
                            }
                        }
                        rangePreviewTick = tick
                        video.post(tick)
                    }
                }
                player.seekTo(approval.effectiveStartUs / 1_000, MediaPlayer.SEEK_CLOSEST)
            }
            video.setVideoURI(Uri.parse(approval.project.sourceUri))
            showMessage(getString(R.string.export_preview_precision))
        }
    }

    private fun stopRangePreview() {
        rangePreviewGeneration++
        rangePreviewTick?.let { preview?.removeCallbacks(it) }
        rangePreviewTick = null
        preview?.pause()
        preview?.setOnPreparedListener(null)
        preview?.setOnCompletionListener(null)
        rangePreviewStatus?.setText(if (currentProject?.requiresRenderedExport == true) R.string.editor_ui_composed_precision
            else R.string.editor_ui_source_approximate)
    }

    private fun addRelinkActions(content: LinearLayout) {
        if (editor.session.relink == null) return
        content.addView(text("A source replacement is awaiting confirmation. The saved source has not been changed.", 16f))
        content.addView(button("Review pending source replacement") {
            attempt("Could not check the replacement") {
                editor.runMediaOperation("Reading replacement source") { owner ->
                    owner.refreshRelink()
                    "Replacement ready for review."
                }
            }
        })
        content.addView(button("Cancel source replacement") { cancelPendingRelink() })
    }

    private fun reviewPendingRelink() {
        if (relinkDialog?.isShowing == true || relinkReviewJob?.isActive == true || isFinishing || mutationBusy) return
        val pendingContext = editor.session.relink ?: return
        val generation = relinkReviewGeneration.incrementAndGet()
        relinkReviewJob = lifecycleScope.launch {
          try {
            val (pending, state, visualReview) = withContext(Dispatchers.IO) {
                editorNativePreviewMutex.withLock {
                    val fresh = editor.refreshRelink()
                    check(fresh.projectId == pendingContext.projectId && fresh.source.uri == pendingContext.source.uri) {
                        "The pending source changed. Review it again."
                    }
                    val saved = projects.readEditState(fresh.projectId) ?: error("The project awaiting replacement is missing.")
                    val review = editor.reviewRelinkVisuals(saved.project, fresh, saved.revision)
                    check(!saved.project.requiresRenderedExport || review != null) { "Rendered replacement requires a qualified source/geometry/title review." }
                    Triple(fresh, saved, review)
                }
            }
            if (generation != relinkReviewGeneration.get() || editor.session.relink != pending ||
                currentProject?.id != pending.projectId || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            val project = state.project
            val source = pending.source
            val proposed = visualReview?.project ?: project.withSource(source.uri, source.displayName, source.durationUs)
            val policy = when {
                project.trimStartUs >= source.durationUs -> "The old start is beyond the new duration: reset to the full new range."
                project.trimEndUs > source.durationUs -> "The trim end will be clamped to the shorter source."
                else -> "The saved trim range will be preserved exactly."
            }
            val geometry = visualReview?.let { review ->
                val selected = review.plan.project.sequence.clips.single()
                val proof = review.plan.sources.single { it.sourceId == selected.sourceId }
                val quarter = proof.rotationDegrees == 90 || proof.rotationDegrees == 270
                val visual = selected.visual
                getString(R.string.editor_ui_relink_visual_geometry, proof.width, proof.height, proof.rotationDegrees,
                    if (quarter) proof.height else proof.width, if (quarter) proof.width else proof.height,
                    review.plan.profile.width, review.plan.profile.height) + "\n" +
                    getString(if (visual.fitMode == VisualFitMode.FIT) R.string.editor_ui_relink_fit else R.string.editor_ui_relink_fill) + "\n" +
                    getString(R.string.editor_ui_relink_retained_pose, visual.crop.left, visual.crop.top, visual.crop.right, visual.crop.bottom,
                        visual.rotationDegrees, visual.mirrorX.toString(), visual.mirrorY.toString(), visual.scale, visual.positionX, visual.positionY)
            }.orEmpty()
            relinkDialog = MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("Confirm source replacement")
                .setMessage(
                    "Project: ${project.name}\n\n" +
                        "Current: ${project.sourceDisplayName}\n${project.sourceUri}\nDuration: ${project.sourceDurationUs} us\n\n" +
                        "Selected: ${source.displayName}\n${source.uri}\nDuration: ${source.durationUs} us\n" +
                        "Size: ${source.sizeBytes?.let { "$it bytes" } ?: "not reported by provider"}\n\n" +
                        "Trim: ${project.trimStartUs} - ${project.trimEndUs} us\n" +
                        "Proposed: ${proposed.trimStartUs} - ${proposed.trimEndUs} us\n$policy\n\n" +
                        geometry + (if (project.sequence.staticTitle != null) "\n" + getString(R.string.editor_title_relink_notice) else "") +
                        "\n\nProject identity/name stay the same. Original media is not changed.",
                )
                .setNegativeButton("Keep current source") { _, _ -> cancelPendingRelink() }
                .setPositiveButton("Replace source and save") { _, _ ->
                    attempt("Source replacement could not start") {
                        editor.runMediaOperation("Saving source replacement") { owner ->
                            val (_, cleanup) = owner.confirmRelink(project, pending, state.revision, visualReview)
                            "Source replacement saved. ${cleanup.message}"
                        }
                    }
                }
                .setOnCancelListener { cancelPendingRelink() }
                .show()
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (error: Exception) {
            if (generation == relinkReviewGeneration.get() && !isDestroyed) {
                lastEditorUiFailure = getString(R.string.editor_ui_relink_review_failed, error.message ?: error.javaClass.simpleName)
                sourceStatus?.text = lastEditorUiFailure
                showMessage(requireNotNull(lastEditorUiFailure))
            }
          }
        }
    }

    private fun cancelPendingRelink() {
        attempt("Source replacement cancellation could not start") {
            editor.runMediaOperation("Cancelling source replacement") { owner ->
                val cleanup = owner.cancelRelink()
                "Saved source kept. ${cleanup.message}"
            }
        }
    }

    private fun confirmDelete(project: EditProject) {
        if (mutationBusy) {
            showMessage(getString(R.string.editor_ui_finish_changes))
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("Delete saved project?")
            .setMessage("Delete ${project.name}, its edit history and private migration copies? Unsaved input will be discarded. Original media is never deleted. Shared read access is kept.")
            .setNegativeButton("Keep project", null)
            .setPositiveButton("Delete project") { _, _ ->
                attempt("Project deletion could not start") {
                    editor.runMediaOperation("Deleting project metadata") { owner ->
                        val cleanup = owner.deleteProject(project.id)
                        "Project deleted; original media kept. $cleanup"
                    }
                }
            }.show()
    }

    private fun saveTrim(): EditProject? {
        if (videoOverlayController != null || editor.session.hasVideoOverlayWork) return null
        if (transitionController != null) return null
        if (mergeController != null) return null
        if (sequenceMusicController != null) return null
        if (appendController != null || segmentController != null || graphicsController != null || trimClipController != null || duplicateController != null || moveController != null || deleteController != null || pictureController != null || soundController != null || sequenceTitleController != null || manualCaptionController != null) return null
        val project = currentProject ?: return null
        return try {
            check(!mutationBusy && !hasVisualDraft() && !hasTitleDraft()) { getString(R.string.editor_title_finish_changes) }
            val rawStart = requireNotNull(startInput).text.toString()
            val rawEnd = requireNotNull(endInput).text.toString()
            val proposed = project.withTrimInput(
                rawStart, rawEnd,
            )
            val revision = checkNotNull(currentEditRevision) { "Reopen the project before editing." }
            val updated = if (proposed != project) {
                val pending = pendingTrim?.takeIf {
                    it.expectedRevision == revision && it.action.project.id == project.id &&
                        it.action.project.sequence == proposed.sequence
                } ?: PendingTrim(
                    revision, java.util.UUID.randomUUID().toString(),
                    EditAction.ReplaceProject(proposed, EditKind.TRIM),
                ).also { pendingTrim = it }
                val accepted = projects.commit(project.id, revision, pending.operationId, pending.action)
                acceptEditedState(accepted, rawStart, rawEnd)
                accepted.project
            } else {
                val state = projects.readEditState(project.id)
                check(state != null && state.project == project && state.revision == revision) {
                    "The project revision changed. Reopen it before saving these fields."
                }
                project
            }
            currentProject = updated
            pendingTrim = null
            pendingTrimCandidate = null
            trimSaved = true
            rawTrimDirty = false
            trimSaveState = EditorWidgetSaveState.SAVED
            trimSaveMessage = null
            draftStatus?.setText(R.string.draft_saved)
            bindTrim(rawStart = rawStart, rawEnd = rawEnd)
            updateEditorEnabled()
            updated
        } catch (error: Exception) {
            trimSaved = false
            rawTrimDirty = true
            trimSaveState = if (error.message.orEmpty().contains("revision", true)) EditorWidgetSaveState.STALE else EditorWidgetSaveState.FAILED
            trimSaveMessage = getString(R.string.draft_not_saved, error.message ?: error.javaClass.simpleName)
            draftStatus?.text = trimSaveMessage
            bindTrim(recoverRaw = true)
            updateEditorEnabled()
            null
        }
    }

    private fun leaveEditor() {
        videoOverlayController?.let { it.leave(); return }
        transitionController?.let { it.leave(); return }
        mergeController?.let { it.leave(); return }
        appendController?.let { it.leave(); return }
        sequenceMusicController?.let { it.leave(); return }
        sequenceTitleController?.let { it.leave(); return }
        manualCaptionController?.let { it.leave(); return }
        moveController?.let { it.leave(); return }
        trimClipController?.let { it.leave(); return }
        duplicateController?.let { it.leave(); return }
        deleteController?.let { it.leave(); return }
        soundController?.let { it.leave(); return }
        pictureController?.let { it.leave(); return }
        graphicsController?.let { it.leave(); return }
        segmentController?.let { it.leave(); return }
        stopAudio()
        if (mutationBusy || editor.isMediaBusy) {
            showMessage(getString(R.string.editor_ui_finish_changes))
            return
        }
        fun leave() {
            if (editor.session.pendingMusic != null || editor.session.musicPicker != null) {
                editor.runMediaOperation("Leaving music editor") { owner ->
                    val cleanup = owner.discardMusicSelection()
                    owner.updateSession(owner.session.copy(projectId = null))
                    "Unaccepted music discarded. ${cleanup.message}"
                }
                return
            }
            attempt("Could not save editor navigation") {
                editor.updateSession(editor.session.copy(projectId = null))
                showProjects()
            }
        }
        if (trimSaved && !hasVisualDraft() && !hasTitleDraft() && !hasAudioDraft()) {
            leave()
        } else {
            MaterialAlertDialogBuilder(this).setMessage(if (hasVisualDraft() || hasTitleDraft() || hasAudioDraft()) getString(R.string.editor_ui_discard_review)
                else "The current text is not saved. Keep editing or discard it and keep the last saved trim?")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard unsaved text") { _, _ -> leave() }.show()
        }
    }

    private fun addExportStatus(content: LinearLayout) {
        val statusContent = column().apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
        statusContent.addView(text(getString(R.string.export_section), 18f))
        exportMascot = if (editor.exportJobs.record.value != null) {
            mascot(R.drawable.sticker_corto_loading, 80).also { statusContent.addView(it) }
        } else null
        updateExportMascot()
        exportStatus = text(editor.status.value.ifBlank { getString(R.string.export_idle) }, 14f)
            .also { it.id = R.id.export_status; statusContent.addView(it) }
        val tray = OutputDeliveryTrayView(this).apply {
            onShare = {
                editor.outputDelivery.share(
                    canLaunch = {
                        canShareOutput() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                            isAttachedToWindow && !isDestroyed
                    },
                    launchChooser = { intent -> startActivity(intent) },
                )
            }
            onCancel = { editor.outputDelivery.cancelPreparation() }
            onRetry = { editor.outputDelivery.retryReading() }
            onGallerySave = {
                editor.galleryDelivery.save {
                    canSaveGallery() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        isAttachedToWindow && !isDestroyed
                }
            }
            onGalleryCancel = { editor.galleryDelivery.cancel() }
            onGalleryRetry = {
                editor.galleryDelivery.retry {
                    canSaveGallery() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        isAttachedToWindow && !isDestroyed
                }
            }
        }
        deliveryTray = tray
        statusContent.addView(tray)
        tray.viewTreeObserver.addOnPreDrawListener {
            if (tray.isAttachedToWindow) bindOutputDelivery()
            true
        }
        bindOutputDelivery()
        statusContent.addView(button("Cancel export") {
            attempt("Could not request cancellation") {
                if (!editor.cancelExport()) showMessage("No active export to cancel.")
            }
        })
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            statusContent.addView(text(getString(R.string.export_notifications), 14f))
            statusContent.addView(button("Allow export notifications") {
                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        content.addView(card(statusContent))
    }

    private fun canShareOutput(): Boolean {
        return !editor.galleryDelivery.isBusy && canDeliverCompletedOutput()
    }

    private fun canSaveGallery(): Boolean {
        return !editor.outputDelivery.state.value.working && canDeliverCompletedOutput()
    }

    private fun canDeliverCompletedOutput(): Boolean {
        val session = editor.session
        return !editor.exportJobs.isBusy && !editor.isMediaBusy && !mutationBusy &&
            !editorNativePreviewMutex.isLocked && nativePreviewJob?.isActive != true &&
            segmentController?.isBusy != true && !audioAuditionPlaying &&
            session.picker == null && session.relink == null && session.musicPicker == null && session.pendingMusic == null &&
            session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null &&
            !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork &&
            !session.hasSubtitleWork && session.exportApproval == null && session.renderApproval == null &&
            session.subtitleApproval == null
    }

    private fun bindOutputDelivery() {
        deliveryTray?.bind(
            editor.outputDelivery.state.value, !canShareOutput(),
            editor.galleryDelivery.state.value, !canSaveGallery(),
        )
    }

    private fun updateExportMascot() {
        val drawable = when (editor.exportJobs.record.value?.state) {
            ExportJobState.COMPLETE -> R.drawable.sticker_corto_done
            ExportJobState.FAILED, ExportJobState.INTERRUPTED -> R.drawable.sticker_corto_oops
            ExportJobState.CANCELLED -> R.drawable.sticker_corto_sleep
            else -> R.drawable.sticker_corto_loading
        }
        exportMascot?.setImageResource(drawable)
    }

    private fun showAbout() {
        showingAbout = true
        exportStatus = null
        exportMascot = null
        val content = column()
        content.addView(brandHeader())
        content.addView(button("Back to projects") { showProjects() })
        content.addView(text(getString(R.string.about_corto), 28f))
        content.addView(text(getString(R.string.about_description), 16f))
        content.addView(text(getString(R.string.font_licenses), 24f))
        content.addView(text(getString(R.string.font_credits), 16f))
        content.addView(button(getString(R.string.nunito_license)) {
            showFontLicense(getString(R.string.nunito_license), "licenses/OFL-Nunito.txt")
        })
        content.addView(button(getString(R.string.nunito_sans_license)) {
            showFontLicense(getString(R.string.nunito_sans_license), "licenses/OFL-NunitoSans.txt")
        })
        content.addView(button(getString(R.string.dependency_notices)) {
            showFontLicense(getString(R.string.dependency_notices), "licenses/dependencies.txt")
        })
        setContentView(scroll(content))
    }

    private fun showFontLicense(title: String, asset: String) {
        attempt("Could not read the bundled license notice") {
            val notice = assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val body = text(notice, 14f).apply {
                id = R.id.font_license_text
                setPadding(dp(24), dp(12), dp(24), dp(12))
                setTextIsSelectable(true)
            }
            licenseDialog = MaterialAlertDialogBuilder(this).setTitle(title)
                .setView(ScrollView(this).apply { addView(body) })
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun brandHeader() = ImageView(this).apply {
        id = R.id.brand_logo
        setImageResource(R.drawable.corto_brand_logo)
        contentDescription = getString(R.string.app_name)
        isAccessibilityHeading = true
        layoutParams = LinearLayout.LayoutParams(dp(208), dp(92))
        setPadding(dp(24), dp(24), dp(24), dp(24))
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun mascot(drawable: Int, size: Int) = ImageView(this).apply {
        id = R.id.brand_mascot
        setImageResource(drawable)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun card(content: LinearLayout) = MaterialCardView(this).apply {
        radius = dp(20).toFloat()
        strokeWidth = dp(1)
        strokeColor = getColor(R.color.corto_outline_variant)
        setCardBackgroundColor(getColor(R.color.corto_surface_container))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(8), 0, dp(8)) }
        addView(content)
    }

    private fun trimField(input: EditText, label: String) = TextInputLayout(this).apply {
        hint = label
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        setBoxCornerRadii(dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat())
        defaultHintTextColor = ColorStateList.valueOf(getColor(R.color.corto_on_surface_variant))
        hintTextColor = defaultHintTextColor
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(8), 0, dp(8)) }
        addView(input)
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(12), dp(24), dp(24))
    }

    private fun scroll(content: LinearLayout) = ScrollView(this).apply {
        configureEditorScroll(this)
        addView(content)
    }

    private fun configureEditorScroll(scroll: ScrollView) {
        scroll.isFillViewport = true
        scroll.setBackgroundColor(getColor(R.color.corto_background))
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
    }
    private fun text(value: String, sizeSp: Float) = MaterialTextView(this).apply {
        text = value
        val appearance = when {
            sizeSp >= 28 -> R.style.TextAppearance_Corto_HeadlineMedium
            sizeSp >= 24 -> R.style.TextAppearance_Corto_HeadlineSmall
            sizeSp >= 18 -> R.style.TextAppearance_Corto_TitleLarge
            sizeSp >= 16 -> R.style.TextAppearance_Corto_BodyLarge
            else -> R.style.TextAppearance_Corto_BodyMedium
        }
        setTextAppearance(appearance)
        setTextColor(getColor(if (sizeSp < 16) R.color.corto_on_surface_variant else R.color.corto_on_surface))
        if (sizeSp >= 18) isAccessibilityHeading = true
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = MaterialButton(
        this, null,
        if (primary) com.google.android.material.R.attr.materialButtonStyle else com.google.android.material.R.attr.materialButtonOutlinedStyle,
    ).apply {
        text = label
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        minHeight = dp(56)
        setOnClickListener { action() }
    }

    private fun numberInput(value: String, viewId: Int, label: String) = TextInputEditText(this).apply {
        setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
        setTextColor(getColor(R.color.corto_on_surface))
        id = viewId
        isSaveEnabled = false
        setText(value)
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        minHeight = dp(48)
        contentDescription = label
        setSelectAllOnFocus(true)
    }

    private fun attempt(description: String, action: () -> Unit): Boolean = try {
        action()
        true
    } catch (error: Exception) {
        lastEditorUiFailure = "$description: ${error.javaClass.simpleName}: ${error.message}"
        showMessage("$description: ${error.message ?: error.javaClass.simpleName}")
        false
    }

    internal fun editorUiDiagnostics(): String = videoOverlayController?.diagnostics() ?: transitionController?.diagnostics() ?: manualCaptionController?.diagnostics() ?: mergeController?.diagnostics() ?: appendController?.diagnostics() ?: trimClipController?.diagnostics() ?: duplicateController?.diagnostics() ?: moveController?.diagnostics() ?: deleteController?.diagnostics() ?: sequenceMusicController?.diagnostics() ?: sequenceTitleController?.diagnostics() ?: soundController?.diagnostics() ?: pictureController?.diagnostics() ?: graphicsController?.diagnostics() ?: segmentController?.diagnostics() ?: listOfNotNull(
        lastEditorUiFailure,
        editor.recoveryError,
        sourceStatus?.text?.toString()?.takeIf { it.isNotBlank() },
        visualInspector?.findViewById<TextView>(R.id.editor_visual_status)?.text?.toString()?.takeIf { it.isNotBlank() },
        titleEditor?.findViewById<TextView>(R.id.editor_title_status)?.text?.toString()?.takeIf { it.isNotBlank() },
        previewFrame?.findViewById<TextView>(R.id.editor_preview_message)?.text?.toString()?.takeIf { it.isNotBlank() },
        "editorOpen=${currentProject != null}, sourceAvailable=$sourceAvailable, visualEligible=$visualEligible, mutationBusy=$mutationBusy",
        "titleReviewActive=${titleReviewJob?.isActive == true}, titleFrameReviewed=$titleFrameReviewed, titleDraftRevision=${titleDraft?.token?.revision}, acceptedRevision=$currentEditRevision",
    ).joinToString(" | ")

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
