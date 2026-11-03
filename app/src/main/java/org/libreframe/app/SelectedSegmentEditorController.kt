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

internal class SelectedSegmentEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedSegmentEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onReturnEditor: (ProjectEditState) -> Unit,
    private val onBack: () -> Unit,
    private val onExport: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var pending = editor.session.pendingSegmentSplit?.takeIf { it.projectId == initial.project.id }
    private var rawTime = pending?.rawProjectTimeUs.orEmpty()
    private var acceptedPlan: SequenceRenderPlan? = null
    private var presented: SelectedSegmentPresentation? = null
    private var frameIndex = restored?.getInt("segmentFrameIndex") ?: 0
    private var review: SequenceSplitReview? = null
    private var reviewedPending: PendingSegmentSplit? = null
    private var reviewedFrameShown = false
    private var message: String? = if (pending != null) activity.getString(R.string.segment_pending_recovered) else null
    private var mediaError: String? = null
    private var ownedBitmap: Bitmap? = null
    private var previewJob: Job? = null
    private var workJob: Job? = null
    private val generation = AtomicLong()
    private val journalMutex = Mutex()
    private var stagingCount = 0
    private var working = false
    private var active = true
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    val isBusy: Boolean get() = working || stagingCount != 0

    fun diagnostics(): String = "revision=${edit.revision}, selected=${edit.selectedClipId}, " +
        "pendingRevision=${pending?.expectedRevision}, busy=$working, staging=$stagingCount, " +
        "external=${externalBusy()}, frame=$presented, reviewApply=${review?.canApply}, " +
        "alreadyAccepted=${review?.alreadyAccepted}, reviewedFrame=$reviewedFrameShown, " +
        "message=$message, media=$mediaError, diagnostics=${review?.diagnostics}"

    init {
        view.setNumericExpanded(restored?.getBoolean("segmentNumericExpanded") == true || pending != null)
        view.onSelect = ::select
        view.onStep = ::step
        view.onSplitShown = ::splitShown
        view.onRawChanged = ::rawChanged
        view.onReviewNumeric = ::reviewNumeric
        view.onApply = ::apply
        view.onRetry = ::retry
        view.onDiscard = { afterDiscard {} }
        view.onHistory = ::history
        view.onRetryMedia = ::refresh
        view.onReturnEditor = { afterDiscard { onReturnEditor(edit) } }
        view.onBack = ::leave
        view.onExport = {
            if (uiState().canExport) {
                pause()
                onExport(edit)
            }
        }
        bind()
    }

    fun start() {
        if (pending != null) retry() else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        putBoolean("segmentEditorOpen", true)
        putInt("segmentFrameIndex", frameIndex)
        putBoolean("segmentNumericExpanded", view.numericExpanded)
    }

    fun updateEnabled() {
        if (externalBusy()) pause()
        bind()
    }

    fun resume() {
        if (active && !isBusy && !externalBusy()) {
            if (pending == null) refresh()
            else if (review?.alreadyAccepted != true && !reviewedFrameShown) retry()
        }
    }

    fun pause() {
        generation.incrementAndGet()
        previewJob?.cancel()
        presented = null
        reviewedFrameShown = false
        clearImage()
    }

    suspend fun awaitPreviewStopped() {
        pause()
        previewJob?.cancelAndJoin()
    }

    fun close() {
        active = false
        pause()
        workJob?.cancel()
        dialog?.dismiss()
        view.image.setImageDrawable(null)
        ownedBitmap?.takeIf { !it.isRecycled }?.recycle()
        ownedBitmap = null
    }

    fun leave() = afterDiscard(onBack)

    private fun externalBusy(): Boolean = editor.isExporting || editor.isMediaBusy ||
        editor.session.picker != null || editor.session.relink != null || editor.session.pendingMusic != null ||
        editor.recoveryError != null

    private fun uiState() = SelectedSegmentUiState(
        edit, acceptedPlan, frameIndex, presented, pending, rawTime, review, reviewedFrameShown,
        working, stagingCount != 0, externalBusy(), message, mediaError,
    )

    private fun bind() {
        if (active) view.bind(uiState())
    }

    private fun ready(): Boolean {
        if (!active || isBusy || externalBusy()) {
            message = activity.getString(R.string.segment_wait)
            bind()
            return false
        }
        return true
    }

    private fun adopt(state: ProjectEditState) {
        edit = state
        acceptedPlan = null
        presented = null
        onState(state)
    }

    private fun newPending(raw: String): PendingSegmentSplit {
        val clipId = requireNotNull(edit.selectedClipId) { "Select a segment first." }
        return PendingSegmentSplit(edit.project.id, edit.revision, clipId,
            UUID.randomUUID().toString(), UUID.randomUUID().toString(), raw)
    }

    private fun rawChanged(raw: String) {
        if (!active || !uiState().canEditRaw) return
        if (raw == rawTime) return
        rawTime = raw
        review = null
        reviewedPending = null
        reviewedFrameShown = false
        pause()
        val proposal = pending?.copy(rawProjectTimeUs = raw) ?: newPending(raw)
        pending = proposal
        stagingCount++
        bind()
        activity.lifecycleScope.launch {
            try {
                journalMutex.withLock {
                    withContext(Dispatchers.IO + NonCancellable) { editor.stageSegmentSplit(proposal) }
                }
                if (active && pending == proposal) message = activity.getString(R.string.segment_draft_saved)
            } catch (error: Exception) {
                if (active) message = failure(error)
            } finally {
                stagingCount--
                bind()
            }
        }
    }

    private fun splitShown() {
        if (!uiState().canSplitShownFrame) {
            Log.w("CortoSegments", "split.shown.refused ${diagnostics()}")
            return
        }
        val frame = requireNotNull(presented)
        val proposal = newPending(frame.projectTimeUs.toString())
        pending = proposal
        rawTime = proposal.rawProjectTimeUs
        reviewProposal(proposal)
    }

    private fun reviewNumeric() {
        if (!ready()) return
        val proposal = pending ?: newPending(rawTime).also { pending = it }
        reviewProposal(proposal)
    }

    private fun retry() {
        if (!ready()) return
        pending?.let(::reviewProposal)
    }

    private fun reviewProposal(proposal: PendingSegmentSplit) {
        runWork {
            Log.d("CortoSegments", "split.stage revision=${proposal.expectedRevision} operation=${proposal.operationId}")
            withContext(Dispatchers.IO + NonCancellable) {
                journalMutex.withLock { editor.stageSegmentSplit(proposal) }
            }
            val request = generation.incrementAndGet()
            val result = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSegmentSplit(proposal) { !active || generation.get() != request }
                }
            }
            if (!active || pending != proposal) return@runWork
            review = result
            Log.d("CortoSegments", "split.review canApply=${result.canApply} alreadyAccepted=${result.alreadyAccepted} " +
                "frame=${result.frameIndex} diagnostics=${result.diagnostics}")
            reviewedPending = proposal
            mediaError = null
            reviewedFrameShown = false
            if (result.alreadyAccepted) {
                val state = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                adopt(state)
                clearImage()
                message = activity.getString(R.string.segment_pending_recovered)
            } else if (result.canApply && result.plan != null && result.frameIndex != null) {
                capture(result.plan, result.frameIndex, reviewPreview = true)
            }
        }
    }

    private fun apply() {
        val acceptedReview = review ?: return
        val proposal = pending ?: return
        if (!uiState().canApply || reviewedPending != proposal) {
            message = activity.getString(R.string.segment_no_review_frame)
            bind()
            return
        }
        runWork {
            val state = withContext(Dispatchers.IO + NonCancellable) {
                journalMutex.withLock {
                    editor.stageSegmentSplit(proposal)
                    editor.commitSegmentSplit(acceptedReview)
                }
            }
            if (!active) return@runWork
            adopt(state)
            pending = editor.session.pendingSegmentSplit
            rawTime = pending?.rawProjectTimeUs.orEmpty()
            review = null
            reviewedPending = null
            reviewedFrameShown = false
            clearImage()
            message = activity.getString(R.string.segment_saved)
        }
    }

    private fun select(clipId: String) {
        if (clipId == edit.selectedClipId) { bind(); return }
        afterDiscard {
            val revision = edit.revision
            val projectId = edit.project.id
            val operation = UUID.randomUUID().toString()
            runWork {
                val state = withContext(Dispatchers.IO + NonCancellable) {
                    editor.selectSegment(projectId, revision, operation, clipId)
                }
                if (active) {
                    adopt(state)
                    frameIndex = 0
                    mediaError = null
                    clearImage()
                }
            }
        }
    }

    private fun history(redo: Boolean) = afterDiscard {
        val projectId = edit.project.id
        val revision = edit.revision
        val operation = UUID.randomUUID().toString()
        runWork {
            val state = withContext(Dispatchers.IO + NonCancellable) {
                editor.applySegmentHistory(projectId, revision, operation, redo)
            }
            if (active) {
                adopt(state)
                mediaError = null
                frameIndex = 0
                clearImage()
                if (state.project.supportsSingleClipWorkflow) onReturnEditor(state)
            }
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!ready()) return
        if (pending == null) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.segment_discard_confirm)
            .setNegativeButton(R.string.segment_keep_draft) { _, _ -> bind() }
            .setPositiveButton(R.string.segment_discard) { _, _ ->
                runWork(refreshAfter = false) {
                    withContext(Dispatchers.IO + NonCancellable) {
                        journalMutex.withLock { editor.discardSegmentSplit() }
                    }
                    if (!active) return@runWork
                    pending = null
                    rawTime = ""
                    review = null
                    reviewedPending = null
                    reviewedFrameShown = false
                    message = null
                }.invokeOnCompletion {
                    activity.runOnUiThread {
                        if (active && pending == null) {
                            action()
                            if (!isBusy && active) refresh()
                        }
                    }
                }
            }.show()
    }

    private fun step(direction: Int) {
        val state = uiState()
        val plan = acceptedPlan ?: return
        if (!state.canStep) return
        val target = frameIndex + direction
        if (target !in 0 until plan.schedule.frameCount ||
            plan.schedule.frame(target).clipId != edit.selectedClipId) return
        requestPreview(plan, target)
    }

    private fun refresh() {
        if (!active || isBusy || externalBusy() || pending != null) { bind(); return }
        previewJob?.cancel()
        val baseline = edit
        val request = generation.incrementAndGet()
        previewJob = activity.lifecycleScope.launch {
            try {
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(baseline.project, baseline.revision,
                            isCancelled = { !active || generation.get() != request })
                    }
                }
                if (!active || generation.get() != request || edit != baseline || pending != null) return@launch
                acceptedPlan = plan
                val selectedFrames = (0 until plan.schedule.frameCount).filter {
                    plan.schedule.frame(it).clipId == edit.selectedClipId
                }
                require(selectedFrames.isNotEmpty()) { "Selected segment has no sampled frame." }
                val target = frameIndex.takeIf { it in selectedFrames } ?: selectedFrames.first()
                frameIndex = target
                mediaError = null
                requestPreview(plan, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (active && generation.get() == request) {
                    acceptedPlan = null
                    clearImage()
                    mediaError = activity.getString(R.string.segment_unavailable, error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private fun requestPreview(plan: SequenceRenderPlan, target: Int) {
        previewJob?.cancel()
        frameIndex = target
        previewJob = activity.lifecycleScope.launch {
            try { capture(plan, target, reviewPreview = false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    clearImage()
                    mediaError = activity.getString(R.string.segment_unavailable, error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, target: Int, reviewPreview: Boolean) {
        val request = generation.incrementAndGet()
        presented = null
        bind()
        val transfer = AtomicReference<Bitmap?>(null)
        try {
            val captured = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    Media3HeadlessSequencePreview(activity).captureFrame(plan, target,
                        isCancelled = { !active || generation.get() != request },
                    ).also { transfer.set(it.bitmap) }
                }
            }
            if (!active || generation.get() != request ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            val current = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
            check(current == edit) { "The saved sequence or selection changed during frame presentation. Reopen the saved draft." }
            val frame = plan.schedule.frame(target)
            check(captured.frameIndex == target && captured.projectRevision == plan.projectRevision &&
                kotlin.math.abs(captured.actualPresentationTimeUs - frame.projectTimeUs) <= 1)
            val old = ownedBitmap
            view.image.setImageBitmap(captured.bitmap)
            ownedBitmap = captured.bitmap
            transfer.set(null)
            old?.takeIf { !it.isRecycled }?.recycle()
            presented = SelectedSegmentPresentation(plan.projectRevision, target, frame.projectTimeUs, frame.clipId, frame.sourceTimeUs)
            if (!reviewPreview) frameIndex = target
            reviewedFrameShown = reviewPreview
            mediaError = null
            bind()
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private fun clearImage() {
        view.image.setImageDrawable(null)
        ownedBitmap?.takeIf { !it.isRecycled }?.recycle()
        ownedBitmap = null
        presented = null
    }

    private fun failure(error: Exception) =
        activity.getString(R.string.segment_failure, error.message ?: error.javaClass.simpleName)

    private fun runWork(refreshAfter: Boolean = true, action: suspend () -> Unit): Job {
        working = true
        pause()
        message = activity.getString(R.string.segment_working)
        bind()
        return activity.lifecycleScope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    // A project write can succeed while journal acknowledgement fails.
                    try {
                        adopt(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) })
                    } catch (_: Exception) { }
                    message = failure(error)
                    Log.e("CortoSegments", "operation.failed ${diagnostics()}", error)
                }
            } finally {
                working = false
                if (message == activity.getString(R.string.segment_working)) message = null
                bind()
                if (active && refreshAfter && pending == null) refresh()
            }
        }.also { workJob = it }
    }
}
