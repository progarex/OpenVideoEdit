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

internal data class SequenceTitleDraft(
    val raw: EditorTitleDraft,
    val operationId: String,
    val remove: Boolean = false,
    val adoptDefaultCanvas: Boolean = false,
    val submitted: Boolean = false,
) {
    fun change() = TitleChange(if (remove) null else raw.title(),
        CanvasVisual().takeIf { adoptDefaultCanvas && !remove })

    fun matches(review: TitleReview): Boolean = raw.token.projectId == review.projectId &&
        raw.token.revision == review.expectedRevision && operationId == review.operationId &&
        runCatching { change() == review.change }.getOrDefault(false)

    fun isStale(edit: ProjectEditState): Boolean = raw.token.projectId != edit.project.id ||
        raw.token.revision != edit.revision || raw.token.selectedClipId != edit.selectedClipId

    fun toBundle(): Bundle = Bundle().apply {
        putBundle("raw", raw.toBundle())
        putString("operation", operationId)
        putBoolean("remove", remove)
        putBoolean("adoptCanvas", adoptDefaultCanvas)
        putBoolean("submitted", submitted)
    }

    companion object {
        @Suppress("DEPRECATION")
        fun restore(saved: Bundle, current: EditorWidgetToken): SequenceTitleDraft {
            require(saved.get("raw") is Bundle && saved.get("operation") is String &&
                saved.get("remove") is Boolean && saved.get("adoptCanvas") is Boolean &&
                saved.get("submitted") is Boolean) { "Recovered project-title transaction is malformed." }
            val rawBundle = requireNotNull(saved.getBundle("raw"))
            require(rawBundle.get("revision") is Long && rawBundle.get("generation") is Long) {
                "Recovered project-title revision is malformed."
            }
            val raw = EditorTitleDraft.restore(rawBundle, current)
            require(raw.token.projectId == current.projectId && raw.token.revision >= 0)
            requireStableId(raw.titleId)
            val operation = requireNotNull(saved.getString("operation")).also { require(it.isNotBlank()) }
            return SequenceTitleDraft(raw, operation, saved.getBoolean("remove"),
                saved.getBoolean("adoptCanvas"), saved.getBoolean("submitted"))
        }
    }
}

internal class SequenceTitleEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SequenceTitleEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var widgetGeneration = restored?.getLong("sequenceTitleGeneration") ?: 0L
    private var draft: SequenceTitleDraft? = null
    private var review: TitleReview? = null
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
        view.titleEditor.onReviewRequested = { raw -> rawChanged(raw); reviewDraft() }
        view.titleEditor.onApplyRequested = ::apply
        view.titleEditor.onRetryRequested = ::reviewDraft
        view.titleEditor.onCancelRequested = { afterDiscard { refresh() } }
        view.titleEditor.onDeleteRequested = ::remove
        view.onDiscard = { afterDiscard { refresh() } }
        view.onHistory = ::history
        view.onBack = ::leave
        bind()
        view.titleEditor.restoreFocus()
    }

    fun start() {
        if (restoreFailure != null || blocked()) { bind(); return }
        if (draft != null) {
            if (draft?.raw?.isComposing != true && runCatching { draft!!.change() }.isSuccess) reviewDraft()
            else bind()
        } else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("sequenceTitleEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putLong("sequenceTitleGeneration", widgetGeneration)
        if (restoreFailure == null) {
            draft?.let { proposed ->
                val raw = view.titleEditor.captureRawDraft() ?: proposed.raw
                putBundle("sequenceTitleDraft", proposed.copy(raw = raw).toBundle())
            }
        }
    }

    fun diagnostics(): String = "projectTitle revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${draft?.raw?.token?.revision} operation=${draft?.operationId} submitted=${draft?.submitted} " +
        "remove=${draft?.remove} busy=$working review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} " +
        "generation=${generation.get()} reviewed=$reviewedGeneration shown=$shownGeneration restore=$restoreFailure message=$message"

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
    fun leave() = afterDiscard { pause(); onBack(edit) }

    private fun token() = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, widgetGeneration)
    private fun hasDraft() = draft != null || restoreFailure != null
    private fun blocked() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.renderApproval != null || editor.session.exportApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null

    private fun bind() {
        if (!active) return
        val proposed = draft
        val stale = proposed?.isStale(edit) == true
        val checked = review
        val exact = checked != null && proposed?.matches(checked) == true &&
            proposed.raw.token == token() && reviewedGeneration == generation.get()
        val idle = !working && !blocked()
        val status = when {
            restoreFailure != null -> activity.getString(R.string.sequence_title_restore_failed, restoreFailure)
            working -> activity.getString(R.string.sequence_title_working)
            stale -> activity.getString(R.string.sequence_title_stale)
            proposed?.submitted == true && message == null -> activity.getString(R.string.sequence_title_pending)
            else -> message
        }
        val saveState = when {
            working -> EditorWidgetSaveState.SAVING
            stale -> EditorWidgetSaveState.STALE
            failed || proposed?.submitted == true -> EditorWidgetSaveState.FAILED
            proposed != null -> EditorWidgetSaveState.DRAFT
            else -> EditorWidgetSaveState.SAVED
        }
        view.bind(TitleEditorUiState(token(), edit.project.sequence.staticTitle, edit.project.outputDurationUs,
            proposed?.raw, saveState, status, checked?.receiptText,
            canApplyReview = idle && exact && checked?.canApply == true && shownGeneration == generation.get(),
            enabled = idle && restoreFailure == null,
            readOnly = proposed?.submitted == true || proposed?.remove == true || stale),
            edit, hasDraft(), working, blocked(), status, frameReceipt, restoreFailure != null)
    }

    private fun rawChanged(raw: EditorTitleDraft) {
        if (!active || working || blocked() || restoreFailure != null || draft?.submitted == true ||
            draft?.remove == true || raw.token != token()) return
        val previous = draft
        if (previous != null && previous.raw.sameContent(raw)) {
            draft = previous.copy(raw = raw)
            return
        }
        if (previous == null && !raw.hasChangesFrom(edit.project.sequence.staticTitle)) return
        draft = SequenceTitleDraft(raw, UUID.randomUUID().toString(),
            adoptDefaultCanvas = previous?.adoptDefaultCanvas == true)
        pause()
        review = null
        failed = false
        message = activity.getString(R.string.sequence_title_draft)
        view.post { if (active && !working) bind() }
    }

    private fun remove() {
        if (!active || working || blocked() || draft?.submitted == true || restoreFailure != null) return
        val title = edit.project.sequence.staticTitle ?: return
        draft = SequenceTitleDraft(EditorTitleDraft.from(token(), title, edit.project.outputDurationUs),
            UUID.randomUUID().toString(), remove = true)
        message = activity.getString(R.string.sequence_title_remove)
        reviewDraft()
    }

    private fun reviewDraft() {
        if (!active || working || blocked() || restoreFailure != null) return
        val proposal = draft ?: return
        if (proposal.raw.isComposing) { bind(); return }
        val change = try { proposal.change() } catch (error: Exception) {
            failed = true
            message = activity.getString(R.string.sequence_title_failure, error.message)
            bind()
            return
        }
        if (!proposal.remove && edit.project.sequence.canvas == null && !proposal.adoptDefaultCanvas) {
            if (dialog?.isShowing == true) return
            dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.editor_title_canvas_title).setMessage(R.string.editor_title_canvas_notice)
                .setNegativeButton(R.string.editor_ui_keep_editing, null)
                .setPositiveButton(R.string.editor_title_adopt_canvas) { _, _ ->
                    if (draft == proposal && !working && !blocked()) {
                        draft = proposal.copy(adoptDefaultCanvas = true)
                        reviewDraft()
                    }
                }.show()
            return
        }
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSequenceTitle(proposal.raw.token.projectId, proposal.raw.token.revision,
                        proposal.operationId, change, isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The project-title review does not match the retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).joinToString("\n")
            if (checked.alreadyAccepted) {
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSequenceTitle(checked) }
                }
                if (!active) return@work
                adopt(saved)
                message = activity.getString(R.string.sequence_title_saved)
            } else {
                check(proposal.raw.token == token()) { activity.getString(R.string.sequence_title_stale) }
                reviewedGeneration = request
                checked.plan?.let { capture(it, proposal) }
            }
        }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || blocked() || proposal.raw.isComposing || !proposal.matches(checked) ||
            proposal.raw.token != token() || !checked.canApply || reviewedGeneration != generation.get() ||
            shownGeneration != generation.get()) return
        draft = proposal.copy(submitted = true)
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitSequenceTitle(checked) }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(R.string.sequence_title_saved)
        }
    }

    private fun history(redo: Boolean) = afterDiscard {
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock {
                    editor.applySegmentHistory(edit.project.id, edit.revision, UUID.randomUUID().toString(), redo)
                }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(R.string.sequence_title_saved)
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!active || working || blocked()) return
        if (!hasDraft()) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.sequence_title_discard_question)
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.editor_title_cancel) { _, _ ->
                work {
                    val saved = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (!active) return@work
                    adopt(saved)
                    message = null
                    action()
                }
            }.show()
    }

    private fun adopt(saved: ProjectEditState) {
        edit = saved
        widgetGeneration++
        draft = null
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
                capture(plan, null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active && generation.get() == request) {
                    message = activity.getString(R.string.sequence_title_unavailable, error.message)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, proposal: SequenceTitleDraft?) {
        val request = generation.get()
        val title = plan.project.sequence.staticTitle
        val index = if (title == null) 0 else (0 until plan.schedule.frameCount).first {
            title.visibleAt(plan.schedule.frame(it).projectTimeUs)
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
            if (!active || generation.get() != request || draft != proposal ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                activity.getString(R.string.sequence_title_stale)
            }
            check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            if (title != null) check(title.visibleAt(captured.actualPresentationTimeUs)) {
                "The presented native frame does not contain the project title."
            }
            if (proposal != null) {
                val checked = requireNotNull(review)
                check(proposal.matches(checked) && checked.plan == plan && checked.candidate == plan.project &&
                    plan.projectRevision == proposal.raw.token.revision + 1)
            } else check(plan.project == edit.project && plan.projectRevision == edit.revision)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            if (proposal != null) view.image.setTag(R.id.editor_title_presentation,
                TitleFramePresentation(proposal.raw.token, proposal.raw.generation, proposal.operationId,
                    captured.actualPresentationTimeUs))
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(if (proposal == null) R.string.sequence_title_frame
                else R.string.sequence_title_candidate_frame, index + 1,
                EditorTimeDisplay.tenths(scheduled.projectTimeUs).toPlainString(),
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
                    message = activity.getString(R.string.sequence_title_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoTitle", "Project-title proposal retained: ${diagnostics()}", error)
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
        if (saved == null || !saved.getBoolean("sequenceTitleEditorOpen") || !saved.containsKey("sequenceTitleDraft")) return
        recoveryPayload = Bundle(saved)
        try {
            require(saved.get("sequenceTitleDraft") is Bundle) { "Recovered project-title proposal is malformed." }
            draft = SequenceTitleDraft.restore(requireNotNull(saved.getBundle("sequenceTitleDraft")), token())
            recoveryPayload = null
        } catch (error: Exception) { restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
