package org.libreframe.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.MediaPlayer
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
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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

class MainActivity : ComponentActivity() {
    private val editor: EditorViewModel by viewModels()
    private val projects get() = editor.projects
    private var currentProject: EditProject? = null
    private var startInput: EditText? = null
    private var endInput: EditText? = null
    private var draftStatus: TextView? = null
    private var exportStatus: TextView? = null
    private var preview: VideoView? = null
    private var rangePreviewStatus: TextView? = null
    private var sourceStatus: TextView? = null
    private var exportButton: Button? = null
    private var relinkDialog: AlertDialog? = null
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
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        showMessage(if (allowed) "Export notifications allowed." else
            "Notifications denied. Export can still run; Android shows it in the foreground-task manager.")
    }

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = editor.session
        if (result.resultCode != Activity.RESULT_OK || result.data?.data == null) {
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
                        val project = pending.exportApproval?.project
                            ?: error("No approved export was recovered. Review bounds again and select a fresh destination.")
                        editor.runMediaOperation("Checking export source") { owner ->
                            owner.startExport(project, uri, data.flags)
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
                    null -> error("No pending document operation was recovered. No export was started.")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        restoreScreen(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) {
            if (editor.isMediaBusy) showMessage("Wait for the media operation to finish.")
            else if (showingAbout) showProjects()
            else if (currentProject != null) leaveEditor() else finish()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    editor.status.collect {
                        exportStatus?.text = it.ifBlank { getString(R.string.export_idle) }
                        updateExportMascot()
                        exportButton?.isEnabled = sourceAvailable && !editor.isExporting && !editor.isMediaBusy
                    }
                }
                launch {
                    editor.exportJobs.busy.collect {
                        exportButton?.isEnabled = sourceAvailable && !it && !editor.isMediaBusy
                    }
                }
                launch {
                    editor.mediaOperation.collect { operation ->
                        if (operation.label != null) {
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
                                restoreScreen()
                                if (!operation.failed && editor.session.relink != null) reviewPendingRelink()
                                if (!operation.failed && editor.session.exportApproval != null &&
                                    editor.session.picker == null) reviewPendingExport()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("editorProjectId", currentProject?.id)
        outState.putString("trimStartText", startInput?.text?.toString())
        outState.putString("trimEndText", endInput?.text?.toString())
        outState.putBoolean("aboutOpen", showingAbout)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!editor.isMediaBusy) {
            currentProject?.let(::refreshSource)
            if (editor.session.relink != null) reviewPendingRelink()
            if (editor.session.exportApproval != null && editor.session.picker == null) reviewPendingExport()
        }
    }

    override fun onStart() {
        editor.setForeground(true)
        super.onStart()
    }

    override fun onStop() {
        preview?.pause()
        stopRangePreview()
        editor.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        relinkDialog?.dismiss()
        exportReview?.dismiss()
        stopRangePreview()
        mediaProgress?.dismiss()
        licenseDialog?.dismiss()
        preview?.stopPlayback()
        sourceCheck?.cancel()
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
                )
            }.also { restored ->
                if (!restored) showProjects()
            }
        }
    }

    private fun showProjects() {
        showingAbout = false
        preview?.stopPlayback()
        preview = null
        rangePreviewStatus = null
        currentProject = null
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
                projectContent.addView(text(project.sourceDisplayName, 14f))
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
            check(!editor.isMediaBusy) { "Wait for the media operation to finish." }
            check(editor.session.relink == null) { "Confirm or cancel the pending source replacement first." }
            check(editor.session.picker == null) { "A document picker is already pending. Cancel it before opening another." }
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

    private fun showEditor(project: EditProject, startText: String? = null, endText: String? = null) {
        showingAbout = false
        preview?.stopPlayback()
        currentProject = project
        trimSaved = true
        val content = column()
        content.addView(brandHeader())
        content.addView(button("Back to projects") { leaveEditor() })
        content.addView(text(project.name, 24f))
        content.addView(text("Source: ${project.sourceDisplayName}", 14f))
        sourceStatus = text("", 14f).also { it.id = R.id.source_status; content.addView(it) }
        content.addView(button("Relink source video") {
            val savedProject = saveTrim() ?: return@button
            launchPicker(Picker.RELINK, Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, projectId = savedProject.id)
        })
        content.addView(button("Retry source access") { currentProject?.let(::refreshSource) })
        preview = VideoView(this).also { video ->
            video.id = R.id.source_preview
            video.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240))
            video.setOnErrorListener { _, _, _ ->
                if (video === preview) {
                    stopRangePreview()
                    rangePreviewStatus?.setText(R.string.source_preview_failed)
                    sourceStatus?.setText(R.string.source_preview_failed)
                    sourceAvailable = false
                    exportButton?.isEnabled = false
                }
                true
            }
            video.setMediaController(MediaController(this).also { it.setAnchorView(video) })
            content.addView(video)
        }
        rangePreviewStatus = text(getString(R.string.export_preview_precision), 14f).also {
            it.id = R.id.range_preview_status
            it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            content.addView(it)
        }
        content.addView(text("Trim range (milliseconds). Valid changes are saved automatically.", 18f))
        val start = numberInput(startText ?: (project.trimStartUs / 1_000L).toString(), R.id.trim_start, "Trim start in milliseconds")
        val end = numberInput(endText ?: (project.trimEndUs / 1_000L).toString(), R.id.trim_end, "Trim end in milliseconds")
        startInput = start
        endInput = end
        content.addView(trimField(start, getString(R.string.trim_start_label)))
        content.addView(trimField(end, getString(R.string.trim_end_label)))
        draftStatus = text(getString(R.string.draft_saved), 14f).also { it.id = R.id.draft_status; content.addView(it) }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { saveTrim() }
        }
        start.addTextChangedListener(watcher)
        end.addTextChangedListener(watcher)
        content.addView(text(getString(R.string.export_policy), 14f))
        content.addView(button("Save / retry trim") { saveTrim() })
        exportButton = button("Export trimmed MP4", primary = true) {
            val savedProject = saveTrim() ?: return@button
            attempt("Export review could not start") {
                editor.runMediaOperation("Planning effective export bounds") { owner ->
                    owner.prepareExport(savedProject)
                    "Export plan ready. Review effective bounds before selecting a destination."
                }
            }
        }.also { content.addView(it) }
        editor.session.exportApproval?.takeIf { it.project.id == project.id }?.let { approval ->
            content.addView(text(approval.boundsText, 16f).apply { id = R.id.export_bounds })
            content.addView(button("Review effective export range") { reviewPendingExport() })
            content.addView(button("Preview effective export range") { previewEffectiveRange(approval) })
        }
        addRelinkActions(content)
        content.addView(button("Delete this project") { currentProject?.let(::confirmDelete) }
            .apply { setTextColor(getColor(R.color.corto_error)) })
        addExportStatus(content)
        setContentView(scroll(content))
        if (startText != null || endText != null) saveTrim()
        refreshSource(project)
    }

    private fun refreshSource(project: EditProject) {
        stopRangePreview()
        sourceCheck?.cancel()
        sourceAvailable = false
        exportButton?.isEnabled = false
        sourceStatus?.setText(R.string.source_checking)
        sourceCheck = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { editor.media.access.preflight(project) } }
            if (currentProject?.id != project.id || currentProject?.sourceUri != project.sourceUri) return@launch
            result.fold(
                onSuccess = { source ->
                    sourceAvailable = true
                    sourceStatus?.text = getString(R.string.source_available, source.displayName, source.durationUs)
                    exportButton?.isEnabled = !editor.isExporting && !editor.isMediaBusy
                    preview?.setVideoURI(Uri.parse(source.uri))
                },
                onFailure = { error ->
                    sourceAvailable = false
                    preview?.stopPlayback()
                    exportButton?.isEnabled = false
                    sourceStatus?.text = getString(R.string.source_unavailable, error.message ?: error.javaClass.simpleName)
                },
            )
        }
    }

    private fun reviewPendingExport() {
        if (exportReview?.isShowing == true || isFinishing || editor.session.picker != null ||
            editor.session.relink != null || editor.session.exportApproval?.project?.id != currentProject?.id) return
        attempt("Could not review export") {
            val approval = editor.session.exportApproval ?: error("Plan export again.")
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
                        val saved = saveTrim() ?: error("Correct unsaved trim fields before confirming export.")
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

    private fun previewEffectiveRange(approval: ExportApproval) {
        attempt("Effective-range preview failed") {
            check(projects.get(approval.project.id) == approval.project && currentProject?.id == approval.project.id) {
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
        rangePreviewStatus?.setText(R.string.export_preview_precision)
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
        if (relinkDialog?.isShowing == true || isFinishing) return
        attempt("Could not review replacement; retry or cancel the pending source replacement") {
            val pending = editor.session.relink ?: error("No replacement is pending.")
            val project = projects.get(pending.projectId) ?: error("The project awaiting replacement is missing.")
            val source = pending.source
            val proposed = project.withSource(source.uri, source.displayName, source.durationUs)
            val policy = when {
                project.trimStartUs >= source.durationUs -> "The old start is beyond the new duration: reset to the full new range."
                project.trimEndUs > source.durationUs -> "The trim end will be clamped to the shorter source."
                else -> "The saved trim range will be preserved exactly."
            }
            relinkDialog = MaterialAlertDialogBuilder(this)
                .setTitle("Confirm source replacement")
                .setMessage(
                    "Project: ${project.name}\n\n" +
                        "Current: ${project.sourceDisplayName}\n${project.sourceUri}\nDuration: ${project.sourceDurationUs} us\n\n" +
                        "Selected: ${source.displayName}\n${source.uri}\nDuration: ${source.durationUs} us\n" +
                        "Size: ${source.sizeBytes?.let { "$it bytes" } ?: "not reported by provider"}\n\n" +
                        "Trim: ${project.trimStartUs} - ${project.trimEndUs} us\n" +
                        "Proposed: ${proposed.trimStartUs} - ${proposed.trimEndUs} us\n$policy\n\n" +
                        "Project identity/name stay the same. Original media is not changed.",
                )
                .setNegativeButton("Keep current source") { _, _ -> cancelPendingRelink() }
                .setPositiveButton("Replace source and save") { _, _ ->
                    attempt("Source replacement could not start") {
                        editor.runMediaOperation("Saving source replacement") { owner ->
                            val (_, cleanup) = owner.confirmRelink(project, pending)
                            "Source replacement saved. ${cleanup.message}"
                        }
                    }
                }
                .setOnCancelListener { cancelPendingRelink() }
                .show()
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
        MaterialAlertDialogBuilder(this).setTitle("Delete saved project?")
            .setMessage("Delete ${project.name} and its private migration copies? Unsaved input will be discarded. Original media is never deleted. Shared read access is kept.")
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
        val project = currentProject ?: return null
        return try {
            val updated = project.withTrimInput(
                requireNotNull(startInput).text.toString(), requireNotNull(endInput).text.toString(),
            )
            if (updated != project) projects.save(updated)
            currentProject = updated
            trimSaved = true
            draftStatus?.setText(R.string.draft_saved)
            updated
        } catch (error: Exception) {
            trimSaved = false
            draftStatus?.text = getString(R.string.draft_not_saved, error.message ?: error.javaClass.simpleName)
            null
        }
    }

    private fun leaveEditor() {
        fun leave() {
            attempt("Could not save editor navigation") {
                editor.updateSession(editor.session.copy(projectId = null))
                showProjects()
            }
        }
        if (trimSaved) {
            leave()
        } else {
            MaterialAlertDialogBuilder(this).setMessage("The current text is not saved. Keep editing or discard it and keep the last saved trim?")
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
        isFillViewport = true
        setBackgroundColor(getColor(R.color.corto_background))
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        addView(content)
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
        showMessage("$description: ${error.message ?: error.javaClass.simpleName}")
        false
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
