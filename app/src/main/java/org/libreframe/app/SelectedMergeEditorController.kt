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

internal data class SelectedMergeDraft(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val rightClipId: String,
    val submitted: Boolean = false,
) {
    fun matches(review: SequenceMergeReview): Boolean = projectId == review.projectId &&
        expectedRevision == review.expectedRevision && operationId == review.operationId &&
        clipId == review.clipId && rightClipId == review.rightClipId

    fun isStale(edit: ProjectEditState): Boolean = projectId != edit.project.id ||
        expectedRevision != edit.revision || clipId != edit.selectedClipId
}

internal class SelectedMergeEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedMergeEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft: SelectedMergeDraft? = null
    private var summary = ""
    private var saved = false
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var review: SequenceMergeReview? = null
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
        if (restored?.getBoolean("selectedMergeEditorOpen") == true) restore(restored)
        else {
            try {
                val left = requireNotNull(edit.selectedClipId) { "Select a left segment before merging." }
                val index = edit.project.sequence.clips.indexOfFirst { it.id == left }
                val right = requireNotNull(edit.project.sequence.clips.getOrNull(index + 1)) { "There is no next segment to merge." }
                val candidate = mergeNextProject(edit.project, left, right.id)
                draft = SelectedMergeDraft(edit.project.id, edit.revision, UUID.randomUUID().toString(), left, right.id)
                summary = sequenceMergeSummary(candidate, left, right.id)
            } catch (error: IllegalArgumentException) { message = error.message }
        }
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onBack = ::leave
        bind()
    }

    fun start() { if (draft?.submitted == true && restoreFailure == null) reviewDraft() else bind() }
    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("selectedMergeEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        if (restoreFailure == null) {
            putBoolean("selectedMergeSaved", saved)
            putString("selectedMergeSummary", summary)
            draft?.let {
                putString("selectedMergeProjectId", it.projectId)
                putLong("selectedMergeExpectedRevision", it.expectedRevision)
                putString("selectedMergeOperationId", it.operationId)
                putString("selectedMergeClipId", it.clipId)
                putString("selectedMergeRightClipId", it.rightClipId)
                putBoolean("selectedMergeSubmitted", it.submitted)
            }
        }
    }

    fun diagnostics() = "merge revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${draft?.expectedRevision} left=${draft?.clipId} right=${draft?.rightClipId} " +
        "operation=${draft?.operationId} submitted=${draft?.submitted} busy=$working external=${externalBusy()} saved=$saved " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} generation=${generation.get()} " +
        "shown=$shownGeneration restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"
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
            .setMessage(R.string.selected_merge_leave_question)
            .setNegativeButton(R.string.selected_merge_keep, null)
            .setPositiveButton(R.string.selected_merge_discard) { _, _ ->
                work {
                    val accepted = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (active) { adopt(accepted); onBack(accepted) }
                }
            }.show()
    }

    private fun externalBusy() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.hasVideoAppendWork ||
        editor.session.renderApproval != null || editor.session.exportApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null

    private fun bind() {
        if (!active) return
        val proposed = draft
        val checked = review
        view.bind(SelectedMergeEditorUiState(
            summary = summary,
            busy = working, blocked = externalBusy(),
            canReview = proposed != null && restoreFailure == null,
            canApply = proposed != null && checked != null && proposed.matches(checked) && checked.canApply &&
                !checked.alreadyAccepted && shownGeneration == generation.get(),
            submitted = proposed?.submitted == true,
            message = when {
                restoreFailure != null -> activity.getString(R.string.selected_merge_restore_failed, restoreFailure)
                working -> activity.getString(R.string.selected_merge_working)
                saved -> activity.getString(R.string.selected_merge_saved)
                proposed?.isStale(edit) == true -> message ?: activity.getString(R.string.selected_merge_stale)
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
                    editor.reviewSelectedMergeNext(proposal.projectId, proposal.expectedRevision,
                        proposal.operationId, proposal.clipId, proposal.rightClipId,
                        isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The reviewed merge does not match the retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSelectedMergeNext(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) {
                summary = sequenceMergeSummary(requireNotNull(checked.candidate), proposal.clipId, proposal.rightClipId)
                captureCandidate(checked, proposal)
            }
        }
    }

    private suspend fun captureCandidate(checked: SequenceMergeReview, proposal: SelectedMergeDraft) {
        val plan = requireNotNull(checked.plan) { "Merge review has no complete-sequence render plan." }
        val index = requireNotNull(checked.frameIndex) { "Merge review has no selected merged frame." }
        val candidate = requireNotNull(checked.candidate)
        check(plan.project == candidate && plan.projectRevision == Math.addExact(proposal.expectedRevision, 1))
        val scheduled = plan.schedule.frame(index)
        val clip = candidate.sequence.clips.single { it.id == proposal.clipId }
        check(scheduled.clipId == proposal.clipId &&
            scheduled.projectTimeUs in clip.projectStartUs until clip.projectEndUs)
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
                activity.getString(R.string.selected_merge_stale)
            }
            check(review === checked && proposal.matches(checked) && captured.projectRevision == plan.projectRevision &&
                captured.frameIndex == index && kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(R.string.selected_merge_frame, index + 1,
                scheduled.projectTimeUs, scheduled.sourceTimeUs)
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
                nativeMutex.withLock { editor.commitSelectedMergeNext(checked) }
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
        summary = activity.getString(R.string.selected_merge_saved)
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
                    message = activity.getString(R.string.selected_merge_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoMerge", "Exact merge retained: ${diagnostics()}", error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(bundle: Bundle) {
        recoveryPayload = Bundle(bundle)
        try {
            require(bundle.getString("editorProjectId") == edit.project.id) { "Recovered merge belongs to another project." }
            summary = bundle.getString("selectedMergeSummary").orEmpty()
            saved = bundle.getBoolean("selectedMergeSaved")
            if (saved) {
                require(!bundle.containsKey("selectedMergeOperationId") &&
                    !bundle.getBoolean("selectedMergeSubmitted")) { "Saved merge also contains a pending proposal." }
                recoveryPayload = null
                return
            }
            val projectId = requireNotNull(bundle.getString("selectedMergeProjectId")).also {
                require(it == edit.project.id) { "Recovered merge belongs to another project." }
            }
            require(bundle.containsKey("selectedMergeExpectedRevision")) { "Recovered merge revision is missing." }
            val revision = bundle.getLong("selectedMergeExpectedRevision").also { require(it >= 0) }
            val operation = requireNotNull(bundle.getString("selectedMergeOperationId")).also { require(it.isNotBlank()) }
            val left = requireNotNull(bundle.getString("selectedMergeClipId")).also(::requireStableId)
            val right = requireNotNull(bundle.getString("selectedMergeRightClipId")).also(::requireStableId)
            require(left != right) { "Recovered merge needs two distinct segment identities." }
            draft = SelectedMergeDraft(projectId, revision, operation, left, right, bundle.getBoolean("selectedMergeSubmitted"))
            recoveryPayload = null
        } catch (error: Exception) { saved = false; restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
