package org.libreframe.app

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class ManualCaptionEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: ManualCaptionEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    private val onPickSubtitle: (SubtitlePickerContext) -> Unit,
    private val onPickSubtitleDestination: (SubtitleApproval) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var widgetGeneration = restored?.getLong("manualCaptionGeneration") ?: 0L
    private var raw = ManualCaptionDraft.from(token(), initial.project.sequence.captionTrack)
    private var dirty = false
    private var review: CaptionReview? = null
    private var reviewedGeneration: Long? = null
    private var shownGeneration: Long? = null
    private var recoveryPayload: Bundle? = null
    private var restoreFailure: String? = null
    private var message: String? = null
    private var failed = false
    private var frameReceipt: String? = null
    private var working = false
    private var active = true
    private var bitmap: Bitmap? = null
    private var previewJob: Job? = null
    private var workJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    val isBusy: Boolean get() = working

    init {
        restore(restored)
        view.titleEditor.onDraftChanged = ::rawChanged
        view.onSelect = ::select
        view.onAdd = ::add
        view.onDelete = ::delete
        view.onReview = { synchronizeRaw(); reviewDraft() }
        view.onApply = ::apply
        view.onRetry = ::reviewDraft
        view.onDiscard = { afterDiscard { refresh() } }
        view.onHistory = ::history
        view.onBack = ::leave
        view.onProjectTime = { value -> raw = raw.copy(projectTime = value); bind() }
        view.onBoundary = ::setBoundary
        view.onSplit = { cueOperation(split = true) }
        view.onMerge = { cueOperation(split = false) }
        view.onImport = ::beginImport
        view.onExport = ::beginSidecar
        view.onReviewImport = ::confirmImport
        view.onRetryImport = ::retryImport
        view.onDiscardImport = ::discardImport
        view.onResumeSidecar = ::reviewSidecar
        view.onDiscardSidecar = {
            if (!working && !editor.isExporting) work {
                withContext(Dispatchers.IO) {
                    editor.updateSession(editor.session.copy(picker = null, pendingProjectId = null,
                        subtitleExportRequestId = null, subtitleApproval = null))
                }
                message = null
            }
        }
        bind()
        if (raw.projectTimeFocused) view.projectTime.requestFocus() else view.titleEditor.restoreFocus()
    }

    fun start() {
        if (editor.session.subtitleApproval != null) { bind(); reviewSidecar(); return }
        editor.session.pendingSubtitleImport?.let { pending ->
            if (pending.reviewConfirmed) {
                if (!dirty || raw.operationId != pending.context.operationId) adoptImport(pending)
            } else {
                bind()
                if (pending.result == null && pending.error == null) retryImport()
                return
            }
        }
        if (restoreFailure != null || blocked()) { bind(); return }
        if (dirty) {
            if (!raw.isComposing && runCatching { raw.change() }.isSuccess) reviewDraft() else bind()
        } else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("manualCaptionEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putLong("manualCaptionGeneration", widgetGeneration)
        if (restoreFailure == null) {
            synchronizeRaw()
            putBundle("manualCaptionDraft", raw.toBundle())
            putBoolean("manualCaptionDirty", dirty)
        }
    }

    fun diagnostics(): String = "manualCaptions revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${raw.token.revision} operation=${raw.operationId} submitted=${raw.submitted} " +
        "cueCount=${raw.cues.size} selectedCue=${raw.selectedCueId} dirty=$dirty busy=$working " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} generation=${generation.get()} " +
        "reviewed=$reviewedGeneration shown=$shownGeneration restore=$restoreFailure message=$message"

    fun updateEnabled() { if (blocked()) pause(); bind() }
    fun resume() { if (active && !working && !blocked()) start() }
    fun pause() {
        generation.incrementAndGet()
        previewJob?.cancel()
        editor.stopAudioAudition()
        reviewedGeneration = null
        shownGeneration = null
        frameReceipt = null
        clearImage()
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); previewJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }
    fun leave() { synchronizeRaw(); afterDiscard { pause(); onBack(edit) } }

    fun completeSubtitlePicker(requestId: String, uri: android.net.Uri?, flags: Int) {
        if (!active || working) return
        work {
            val pending = withContext(Dispatchers.IO) { editor.completeSubtitleImport(requestId, uri, flags) }
            if (!active) return@work
            message = pending?.receipt()
        }
    }

    fun completeSubtitleDestination(requestId: String, uri: android.net.Uri?, flags: Int) {
        if (!active || working) return
        work {
            withContext(Dispatchers.IO) { editor.startSubtitleExport(requestId, uri, flags) }
            if (active) message = if (uri == null) "Subtitle destination cancelled; the immutable review is retained."
                else "Separate subtitle file queued. Follow export status; saved captions and video are unchanged."
        }
    }

    private fun beginImport(format: SubtitleFormat) {
        synchronizeRaw()
        afterDiscard {
            if (blocked()) return@afterDiscard
            synchronizeRaw()
            if (hasDraft() || raw.isComposing) { bind(); return@afterDiscard }
            work {
                val request = withContext(Dispatchers.IO) { editor.beginSubtitleImport(edit.project.id, format) }
                if (active) onPickSubtitle(request)
            }
        }
    }

    private fun retryImport() {
        if (!active || working || editor.session.pendingSubtitleImport?.reviewConfirmed == true) return
        work {
            val pending = withContext(Dispatchers.IO) { editor.retrySubtitleImport() }
            if (active) message = pending.receipt()
        }
    }

    private fun confirmImport() {
        val pending = editor.session.pendingSubtitleImport ?: return
        if (!active || working || pending.result?.canImport != true || pending.error != null || dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.caption_import_replace_review)
            .setMessage(pending.receipt() + "\n\n" + activity.getString(R.string.caption_import_replace_question))
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.caption_import_replace_review) { _, _ ->
                work {
                    val confirmed = withContext(Dispatchers.IO) { editor.confirmSubtitleImport(pending.context.requestId) }
                    if (!active) return@work
                    adoptImport(confirmed)
                    view.post { if (active && !working) reviewDraft() }
                }
            }.show()
    }

    private fun adoptImport(pending: PendingSubtitleImport) {
        check(pending.reviewConfirmed && pending.context.projectId == edit.project.id)
        val track = pending.track(edit.project.sequence.captionTrack)
        raw = ManualCaptionDraft.from(token().copy(revision = pending.context.expectedRevision), track)
            .copy(operationId = pending.context.operationId)
        dirty = true
        review = null
        recoveryPayload = null
        restoreFailure = null
        message = pending.receipt()
    }

    private fun discardImport() {
        if (!active || working || dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.caption_import_discard_question)
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.caption_import_discard) { _, _ ->
                work {
                    val cleanup = withContext(Dispatchers.IO) { editor.discardSubtitleImport() }
                    val saved = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (!active) return@work
                    adopt(saved)
                    message = "Subtitle import discarded. ${cleanup.message}"
                }
            }.show()
    }

    private fun beginSidecar(format: SubtitleFormat) {
        synchronizeRaw()
        afterDiscard {
            synchronizeRaw()
            if (hasDraft() || raw.isComposing) { bind(); return@afterDiscard }
            work {
                withContext(Dispatchers.IO) { editor.prepareSubtitleExport(edit.project, format) }
                view.post { if (active && !working) reviewSidecar() }
            }
        }
    }

    private fun reviewSidecar() {
        val approval = editor.session.subtitleApproval ?: return
        if (!active || working || editor.isExporting || editor.session.picker != null || dialog?.isShowing == true) return
        val receipt = approval.serialization
        dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.caption_sidecar_review)
            .setMessage(activity.getString(R.string.caption_sidecar_notice) + "\n\n" + receipt.styleLossText + "\n" +
                activity.getString(R.string.caption_sidecar_rounding, receipt.roundedCueCount, receipt.maxRoundingUs) +
                "\n\n${approval.format.name} · SHA-256 ${approval.sha256}\n\n${approval.text}")
            .setNegativeButton(R.string.caption_sidecar_cancel) { _, _ ->
                work { withContext(Dispatchers.IO) { editor.updateSession(editor.session.copy(subtitleApproval = null)) } }
            }
            .setPositiveButton(R.string.caption_sidecar_choose) { _, _ ->
                work {
                    withContext(Dispatchers.IO) {
                        editor.confirmSubtitleExport(approval)
                        editor.beginSubtitleExportDestination(checkNotNull(editor.session.subtitleApproval))
                    }
                    if (active) onPickSubtitleDestination(checkNotNull(editor.session.subtitleApproval))
                }
            }.show()
    }

    private fun token() = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, widgetGeneration)
    private fun hasDraft() = dirty || restoreFailure != null
    private fun blocked() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.hasVideoAppendWork ||
        editor.session.renderApproval != null || editor.session.exportApproval != null || editor.session.subtitleApproval != null
    private fun editable() = active && !working && !blocked() && restoreFailure == null &&
        !raw.submitted && !raw.isStale(edit)

    private fun bind() {
        if (!active) return
        val checked = review
        val exact = checked != null && raw.matches(checked) && raw.token == token() &&
            reviewedGeneration == generation.get()
        val status = when {
            restoreFailure != null -> activity.getString(R.string.caption_restore_failed, restoreFailure)
            working -> activity.getString(R.string.caption_working)
            raw.isStale(edit) -> activity.getString(R.string.caption_stale)
            raw.isComposing -> activity.getString(R.string.caption_composing)
            raw.submitted && message == null -> activity.getString(R.string.caption_pending)
            editor.isExporting -> editor.status.value
            else -> message ?: activity.getString(if (dirty) R.string.caption_draft else R.string.caption_saved)
        }
        val importing = editor.session.pendingSubtitleImport
        view.bind(raw, edit, hasDraft(), working, blocked() || importing?.reviewConfirmed == false, status, frameReceipt,
            canApply = !working && !blocked() && exact && checked?.canApply == true && shownGeneration == generation.get(),
            failed = failed, recoveryFailure = restoreFailure != null, imported = importing != null)
        view.bindExchange(importing, editor.session.subtitlePicker != null, working || editor.isMediaBusy || editor.isExporting,
            blocked(), edit.project.sequence.captionTrack != null, editor.session.subtitleApproval != null,
            editor.session.picker == Picker.SUBTITLE_EXPORT)
    }

    private fun synchronizeRaw() {
        if (restoreFailure != null) return
        val captured = view.capture(raw)
        if (captured.operationId != raw.operationId) {
            dirty = true
            pause()
            review = null
        }
        raw = captured
    }

    private fun rawChanged(value: EditorTitleDraft) {
        if (editor.session.hasSubtitleWork) return
        if (!editable() || value.token != token() || raw.cues.none { it.titleId == value.titleId }) return
        val wasComposing = raw.isComposing
        val next = raw.withCue(value)
        val changed = next.operationId != raw.operationId
        raw = next
        if (!changed) {
            if (wasComposing != raw.isComposing) view.post { if (active && !working) bind() }
            return
        }
        dirty = true
        pause()
        review = null
        failed = false
        message = activity.getString(R.string.caption_draft)
        view.post { if (active && !working) bind() }
    }

    private fun select(id: String) {
        if (!active || working || blocked() || restoreFailure != null || raw.cues.none { it.titleId == id }) return
        synchronizeRaw()
        raw = raw.copy(selectedCueId = id)
        bind()
        view.titleEditor.restoreFocus()
    }

    private fun add() {
        if (editor.session.hasSubtitleWork) return
        if (!editable()) return
        synchronizeRaw()
        val clip = edit.project.sequence.clips.firstOrNull { it.id == edit.selectedClipId }
        raw = raw.add(clip?.projectStartUs, clip?.projectEndUs)
        dirty = true
        invalidate(activity.getString(R.string.caption_new_interval))
        bind()
        view.titleEditor.textInput.requestFocus()
    }

    private fun delete() {
        if (editor.session.hasSubtitleWork) return
        if (!editable() || raw.selected == null) return
        synchronizeRaw()
        raw = raw.deleteSelected()
        dirty = true
        invalidate(activity.getString(R.string.caption_draft))
        bind()
    }

    private fun setBoundary(field: TitleNumber) {
        if (editor.session.hasSubtitleWork) return
        if (!editable()) return
        synchronizeRaw()
        val time = raw.projectTime.text.toLongOrNull()
        if (time == null || raw.projectTime.isComposing) {
            message = activity.getString(R.string.caption_time_error)
            bind()
            return
        }
        val selected = raw.selected ?: return
        rawChanged(selected.copy(numbers = selected.numbers + (field to time.toString()),
            numberSelections = selected.numberSelections - field))
        bind()
    }

    private fun invalidate(status: String) {
        pause()
        review = null
        failed = false
        message = status
    }

    private fun cueOperation(split: Boolean) {
        if (editor.session.hasSubtitleWork || !editable()) return
        synchronizeRaw()
        val proposal = try {
            if (split) raw.splitAtProjectTime(edit.project.outputDurationUs, CaptionGraphemeBoundary::isBoundary)
            else raw.mergeWithNext(edit.project.outputDurationUs)
        } catch (error: Exception) {
            message = activity.getString(R.string.caption_failure, error.message ?: error.javaClass.simpleName)
            bind()
            return
        }
        raw = proposal
        dirty = true
        invalidate(activity.getString(if (split) R.string.caption_split_staged else R.string.caption_merge_staged))
        bind()
        view.titleEditor.restoreFocus()
    }

    private fun reviewDraft() {
        if (!active || working || blocked() || restoreFailure != null || !dirty) return
        synchronizeRaw()
        val proposal = raw
        if (proposal.isComposing) { bind(); return }
        val change = try {
            proposal.change().also { it.track?.let { track -> requireCaptionIntervals(track, edit.project.outputDurationUs) } }
        } catch (error: Exception) {
            failed = true
            message = activity.getString(R.string.caption_failure, error.message)
            bind()
            return
        }
        if (change.track != null && edit.project.sequence.canvas == null && !proposal.adoptDefaultCanvas) {
            if (dialog?.isShowing == true) return
            dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.caption_canvas_title).setMessage(R.string.caption_canvas_notice)
                .setNegativeButton(R.string.editor_ui_keep_editing, null)
                .setPositiveButton(R.string.editor_title_adopt_canvas) { _, _ ->
                    if (raw == proposal && !working && !blocked()) {
                        raw = proposal.copy(adoptDefaultCanvas = true)
                        reviewDraft()
                    }
                }.show()
            return
        }
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewCaptions(proposal.token.projectId, proposal.token.revision,
                        proposal.operationId, change, isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || raw != proposal) return@work
            check(proposal.matches(checked)) { "Manual caption review does not match the retained whole-track proposal." }
            review = checked
            message = (listOf(activity.getString(R.string.caption_operations_review),
                wholeTrackReview(checked), checked.receiptText) +
                checked.diagnostics).joinToString("\n")
            if (checked.alreadyAccepted) {
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitCaptions(checked) }
                }
                if (!active) return@work
                adopt(saved)
                message = activity.getString(R.string.caption_saved)
            } else {
                check(proposal.token == token()) { activity.getString(R.string.caption_stale) }
                reviewedGeneration = request
                checked.plan?.let { capture(it, proposal, checked.frameIndex) }
            }
        }
    }

    private fun apply() {
        synchronizeRaw()
        val proposal = raw
        val checked = review ?: return
        if (!editable() || proposal.isComposing || !proposal.matches(checked) || proposal.token != token() ||
            !checked.canApply || reviewedGeneration != generation.get() || shownGeneration != generation.get()) return
        raw = proposal.copy(submitted = true)
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitCaptions(checked) }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(R.string.caption_saved)
        }
    }

    private fun wholeTrackReview(checked: CaptionReview): String {
        fun ledger(track: CaptionTrack?): String = if (track == null) activity.getString(R.string.caption_empty) else
            (listOf(activity.getString(R.string.caption_review_style, track.style.toString())) +
                track.cues.mapIndexed { index, cue -> activity.getString(R.string.caption_review_cue,
                    index + 1, cue.id, cue.startUs, cue.endUs, cue.text) }).joinToString("\n")
        return activity.getString(R.string.caption_accepted_ledger) + "\n" +
            ledger(edit.project.sequence.captionTrack) + "\n\n" +
            activity.getString(R.string.caption_proposed_ledger) + "\n" + ledger(checked.change.track)
    }

    private fun history(redo: Boolean) { synchronizeRaw(); afterDiscard {
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock {
                    editor.applySegmentHistory(edit.project.id, edit.revision, UUID.randomUUID().toString(), redo)
                }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(R.string.caption_saved)
        }
    } }

    private fun afterDiscard(action: () -> Unit) {
        if (!active || working || blocked()) return
        if (editor.session.hasSubtitleWork) { discardImport(); return }
        if (!hasDraft()) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.caption_discard_question)
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.caption_discard) { _, _ ->
                work {
                    val saved = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (!active) return@work
                    adopt(saved)
                    message = null
                    view.post { if (active && !working) action() }
                }
            }.show()
    }

    private fun adopt(saved: ProjectEditState) {
        val previous = raw
        val selectedCue = raw.selectedCueId
        edit = saved
        widgetGeneration++
        raw = previous.reconcileAccepted(token(), saved.project.sequence.captionTrack) ?:
            ManualCaptionDraft.from(token(), saved.project.sequence.captionTrack).let {
            if (it.cues.any { cue -> cue.titleId == selectedCue }) it.copy(selectedCueId = selectedCue) else it
        }
        dirty = false
        review = null
        recoveryPayload = null
        restoreFailure = null
        failed = false
        reviewedGeneration = null
        shownGeneration = null
        frameReceipt = null
        onState(saved)
    }

    private fun refresh() {
        if (!active || working || blocked() || hasDraft()) { bind(); return }
        val previous = previewJob
        pause()
        val baseline = edit
        val request = generation.get()
        previewJob = activity.lifecycleScope.launch {
            try {
                previous?.cancelAndJoin()
                awaitAudioClosed()
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(baseline.project, baseline.revision,
                            isCancelled = { !active || generation.get() != request })
                    }
                }
                if (!active || generation.get() != request || edit != baseline || hasDraft()) return@launch
                capture(plan, null, null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active && generation.get() == request) {
                    message = activity.getString(R.string.caption_unavailable, error.message)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, proposal: ManualCaptionDraft?, reviewedIndex: Int?) {
        val request = generation.get()
        val track = plan.project.sequence.captionTrack
        val index = reviewedIndex ?: if (track == null) 0 else (0 until plan.schedule.frameCount).first {
            track.activeAt(renderFrameTimeUs(it)) != null
        }
        val scheduled = plan.schedule.frame(index)
        val transfer = AtomicReference<Bitmap?>()
        try {
            val captured = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                        isCancelled = { !active || generation.get() != request }).also { transfer.set(it.bitmap) }
                }
            }
            if (!active || generation.get() != request || proposal != null && raw != proposal ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                activity.getString(R.string.caption_stale)
            }
            check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            if (track != null) check(track.activeAt(renderFrameTimeUs(index)) != null) {
                "The presented native frame does not contain a manual caption."
            }
            if (proposal != null) {
                val checked = requireNotNull(review)
                check(proposal.matches(checked) && checked.plan == plan && checked.candidate == plan.project &&
                    plan.projectRevision == proposal.token.revision + 1)
            } else check(plan.project == edit.project && plan.projectRevision == edit.revision)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            if (proposal != null) view.image.setTag(R.id.caption_presentation,
                TitleFramePresentation(proposal.token, proposal.cues.maxOfOrNull { it.generation } ?: 0,
                    proposal.operationId, captured.actualPresentationTimeUs))
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(if (proposal == null) R.string.caption_frame else R.string.caption_candidate_frame,
                index + 1, EditorTimeDisplay.tenths(scheduled.projectTimeUs).toPlainString(),
                EditorTimeDisplay.tenths(scheduled.sourceTimeUs).toPlainString())
            bind()
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private suspend fun awaitAudioClosed() {
        val released = editor.audioAuditionState.first {
            it.phase == AudioAuditionPhase.CLOSED || it.phase == AudioAuditionPhase.FAILED
        }
        check(released.phase == AudioAuditionPhase.CLOSED) {
            released.message ?: "Audio cleanup is incomplete. Native resources were not reused."
        }
    }

    private fun clearImage() {
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
    }

    private fun work(action: suspend () -> Unit) {
        val previous = previewJob
        pause()
        working = true
        failed = false
        bind()
        workJob = activity.lifecycleScope.launch {
            try {
                previous?.cancelAndJoin()
                awaitAudioClosed()
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    failed = true
                    message = activity.getString(R.string.caption_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoCaptions", "Manual caption proposal retained: revision=${raw.token.revision}", error)
                }
            } finally {
                working = false
                bind()
                if (active && !hasDraft() && !blocked()) refresh()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun restore(saved: Bundle?) {
        if (saved == null || !saved.getBoolean("manualCaptionEditorOpen") || !saved.containsKey("manualCaptionDraft")) return
        recoveryPayload = Bundle(saved)
        try {
            require(saved.get("manualCaptionDraft") is Bundle && saved.get("manualCaptionDirty") is Boolean) {
                "Recovered manual caption proposal is malformed."
            }
            raw = ManualCaptionDraft.restore(requireNotNull(saved.getBundle("manualCaptionDraft")), token())
            dirty = saved.getBoolean("manualCaptionDirty")
            require(!raw.submitted || dirty) { "A submitted caption operation must retain its pending draft." }
            recoveryPayload = null
        } catch (error: Exception) { restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
