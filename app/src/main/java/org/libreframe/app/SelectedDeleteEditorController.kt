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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class SelectedDeleteDraft(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val submitted: Boolean = false,
) {
    fun matches(review: SequenceDeleteReview): Boolean = projectId == review.projectId &&
        expectedRevision == review.expectedRevision && operationId == review.operationId && clipId == review.clipId

    fun isStale(edit: ProjectEditState): Boolean = projectId != edit.project.id ||
        expectedRevision != edit.revision || clipId != edit.selectedClipId
}

internal class SelectedDeleteEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedDeleteEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft: SelectedDeleteDraft? = null
    private var summary = ""
    private var saved = false
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var review: SequenceDeleteReview? = null
    private var shownGeneration: Long? = null
    private var frameReceipt: String? = null
    private var message: String? = null
    private var working = false
    private var active = true
    private var bitmap: Bitmap? = null
    private var workJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    val isBusy: Boolean get() = working

    init {
        if (restored?.getBoolean("selectedDeleteEditorOpen") == true) restore(restored)
        else {
            val clips = edit.project.sequence.clips
            val index = clips.indexOfFirst { it.id == edit.selectedClipId }
            if (clips.size > 1 && index >= 0) {
                draft = SelectedDeleteDraft(edit.project.id, edit.revision, UUID.randomUUID().toString(), clips[index].id)
                val nextIndex = if (index < clips.lastIndex) index else index - 1
                summary = activity.getString(R.string.selected_delete_summary, index + 1, clips.size,
                    seconds(clips.last().projectEndUs), seconds(clips.last().projectEndUs - clips[index].durationUs),
                    nextIndex + 1, clips.size - 1)
            } else message = activity.getString(R.string.selected_delete_final)
        }
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onBack = ::leave
        bind()
    }

    fun start() {
        if (draft?.submitted == true && restoreFailure == null) reviewDraft() else bind()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("selectedDeleteEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        if (restoreFailure == null) {
            putBoolean("selectedDeleteSaved", saved)
            putString("selectedDeleteSummary", summary)
            draft?.let {
                putString("selectedDeleteProjectId", it.projectId)
                putLong("selectedDeleteExpectedRevision", it.expectedRevision)
                putString("selectedDeleteOperationId", it.operationId)
                putString("selectedDeleteClipId", it.clipId)
                putBoolean("selectedDeleteSubmitted", it.submitted)
            }
        }
    }

    fun diagnostics(): String = "delete revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${draft?.expectedRevision} deleted=${draft?.clipId} operation=${draft?.operationId} " +
        "submitted=${draft?.submitted} busy=$working external=${externalBusy()} saved=$saved " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} " +
        "resultSelected=${review?.selectedClipId} generation=${generation.get()} shown=$shownGeneration " +
        "restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"

    fun updateEnabled() { if (externalBusy()) pause(); bind() }
    fun resume() { if (active && !working && !externalBusy()) start() }
    fun pause() {
        generation.incrementAndGet()
        shownGeneration = null
        frameReceipt = null
        clearImage()
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); workJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }

    fun leave() {
        if (!active || working || externalBusy()) return
        if (draft?.submitted != true && restoreFailure == null) { pause(); onBack(edit); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.selected_delete_leave_question)
            .setNegativeButton(R.string.selected_delete_keep, null)
            .setPositiveButton(R.string.selected_delete_discard) { _, _ ->
                work {
                    val accepted = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (active) { adopt(accepted); onBack(accepted) }
                }
            }.show()
    }

    private fun externalBusy() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.renderApproval != null || editor.session.exportApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null

    private fun bind() {
        if (!active) return
        val proposed = draft
        val checked = review
        view.bind(SelectedDeleteEditorUiState(
            summary = summary.ifBlank { activity.getString(R.string.selected_delete_target, proposed?.clipId.orEmpty()) },
            busy = working, blocked = externalBusy(),
            canReview = proposed != null && restoreFailure == null,
            canApply = proposed != null && checked != null && proposed.matches(checked) && checked.canApply &&
                !checked.alreadyAccepted && shownGeneration == generation.get(),
            submitted = proposed?.submitted == true,
            message = when {
                restoreFailure != null -> activity.getString(R.string.selected_delete_restore_failed, restoreFailure)
                working -> activity.getString(R.string.selected_delete_working)
                saved -> activity.getString(R.string.selected_delete_saved)
                proposed?.isStale(edit) == true -> message ?: activity.getString(R.string.selected_delete_stale)
                else -> message
            },
            frameReceipt = frameReceipt,
        ))
    }

    private fun reviewDraft() {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || restoreFailure != null) return
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSelectedDelete(proposal.projectId, proposal.expectedRevision,
                        proposal.operationId, proposal.clipId, isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The reviewed deletion does not match the retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                // Reconcile the exact durable receipt before touching any source or native preview.
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSelectedDelete(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) {
                captureCandidate(checked, proposal)
            }
        }
    }

    private suspend fun captureCandidate(checked: SequenceDeleteReview, proposal: SelectedDeleteDraft) {
        val plan = requireNotNull(checked.plan) { "Deletion review has no complete-sequence render plan." }
        val index = requireNotNull(checked.frameIndex) { "Deletion review has no surviving selected frame." }
        val candidate = requireNotNull(checked.candidate)
        val selected = requireNotNull(checked.selectedClipId) { "Deletion review has no surviving selection." }
        check(plan.project == candidate && plan.projectRevision == Math.addExact(proposal.expectedRevision, 1))
        val scheduled = plan.schedule.frame(index)
        val clip = candidate.sequence.clips.first { it.id == selected }
        check(scheduled.clipId == selected && scheduled.projectTimeUs in clip.projectStartUs until clip.projectEndUs)
        val request = generation.get()
        val transfer = AtomicReference<Bitmap?>()
        try {
            val captured = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                        isCancelled = { !active || generation.get() != request }).also { transfer.set(it.bitmap) }
                }
            }
            if (!active || generation.get() != request || draft != proposal || externalBusy() ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                activity.getString(R.string.selected_delete_stale)
            }
            check(review === checked && proposal.matches(checked) && captured.projectRevision == plan.projectRevision &&
                captured.frameIndex == index && kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(R.string.selected_delete_frame, index + 1,
                seconds(scheduled.projectTimeUs), seconds(scheduled.sourceTimeUs))
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || externalBusy() || !proposal.matches(checked) || !checked.canApply ||
            checked.alreadyAccepted || shownGeneration != generation.get()) return
        draft = proposal.copy(submitted = true)
        work {
            val accepted = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitSelectedDelete(checked) }
            }
            if (active) adopt(accepted)
        }
    }

    private fun adopt(accepted: ProjectEditState) {
        edit = accepted
        draft = null
        review = null
        recoveryPayload = null
        restoreFailure = null
        saved = true
        pause()
        onState(accepted)
    }

    private fun clearImage() {
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
    }

    private fun work(action: suspend () -> Unit) {
        pause()
        working = true
        bind()
        workJob = activity.lifecycleScope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    pause()
                    message = activity.getString(R.string.selected_delete_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoDelete", "Exact deletion retained: ${diagnostics()}", error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(bundle: Bundle) {
        recoveryPayload = Bundle(bundle)
        try {
            summary = bundle.getString("selectedDeleteSummary").orEmpty()
            saved = bundle.getBoolean("selectedDeleteSaved")
            if (saved) {
                require(!bundle.containsKey("selectedDeleteOperationId")) { "Saved deletion also contains a pending proposal." }
                recoveryPayload = null
                return
            }
            val projectId = requireNotNull(bundle.getString("selectedDeleteProjectId")).also {
                require(it == edit.project.id) { "Recovered deletion belongs to another project." }
            }
            require(bundle.containsKey("selectedDeleteExpectedRevision")) { "Recovered deletion revision is missing." }
            val revision = bundle.getLong("selectedDeleteExpectedRevision").also { require(it >= 0) }
            val operation = requireNotNull(bundle.getString("selectedDeleteOperationId")).also { require(it.isNotBlank()) }
            val clip = requireNotNull(bundle.getString("selectedDeleteClipId")).also(::requireStableId)
            draft = SelectedDeleteDraft(projectId, revision, operation, clip, bundle.getBoolean("selectedDeleteSubmitted"))
            recoveryPayload = null
        } catch (error: Exception) {
            saved = false
            restoreFailure = error.message ?: error.javaClass.simpleName
        }
    }

    private fun seconds(us: Long) = EditorTimeDisplay.tenths(us).toPlainString()
}
