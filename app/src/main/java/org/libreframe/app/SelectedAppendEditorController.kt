package org.libreframe.app

import android.graphics.Bitmap
import android.net.Uri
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class SelectedAppendEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedAppendEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    private val onPick: (VideoAppendPickerContext) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var review: SequenceAppendReview? = null
    private var submitted = restored?.getBoolean("selectedAppendSubmitted") ?: false
    private var saved = restored?.getBoolean("selectedAppendSaved") ?: false
    private var message: String? = null
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var frameReceipt: String? = null
    private var shownGeneration: Long? = null
    private var working = false
    private var active = true
    private var bitmap: Bitmap? = null
    private var workJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    private val pending get() = editor.session.pendingVideoAppend
    val isBusy: Boolean get() = working

    init {
        if (restored?.getBoolean("selectedAppendEditorOpen") == true) {
            recoveryPayload = Bundle(restored)
            try {
                require(restored.getString("editorProjectId") == edit.project.id)
                val request = editor.session.videoAppendPicker ?: pending?.context
                val oldOperation = restored.getString("selectedAppendOperation")
                require(oldOperation == null || request?.operationId == oldOperation ||
                    saved && edit.lastOperation?.operationId == oldOperation) { "Recovered append request differs from the durable journal." }
                if (oldOperation != null && request != null) {
                    require(restored.getLong("selectedAppendExpectedRevision", -1) == request.expectedRevision &&
                        restored.getString("selectedAppendSourceId") == request.sourceId &&
                        restored.getString("selectedAppendClipId") == request.clipId &&
                        restored.getString("selectedAppendRequestId") == request.requestId) {
                        "Recovered append source, clip, revision or picker identity differs from the durable journal."
                    }
                }
                require(!saved || request == null) { "Saved append also contains a pending request." }
                recoveryPayload = null
            } catch (error: Exception) { restoreFailure = error.message ?: error.javaClass.simpleName }
        }
        view.onChoose = ::choose
        view.onCancel = ::cancelSelection
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onBack = ::leave
        bind()
    }

    fun start() {
        if (!active || working || externalBusy() || restoreFailure != null) { bind(); return }
        if (pending?.source != null && !saved) reviewDraft() else bind()
    }

    fun capture() = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("selectedAppendEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        if (restoreFailure == null) {
            putBoolean("selectedAppendSubmitted", submitted)
            putBoolean("selectedAppendSaved", saved)
            val request = editor.session.videoAppendPicker ?: pending?.context
            putString("selectedAppendOperation", request?.operationId)
            request?.let {
                putLong("selectedAppendExpectedRevision", it.expectedRevision)
                putString("selectedAppendSourceId", it.sourceId)
                putString("selectedAppendClipId", it.clipId)
                putString("selectedAppendRequestId", it.requestId)
            }
        }
    }

    fun diagnostics() = "append revision=${edit.revision} selected=${edit.selectedClipId} " +
        "request=${editor.session.videoAppendPicker} pending=$pending busy=$working submitted=$submitted saved=$saved " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} shown=$shownGeneration " +
        "generation=${generation.get()} restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"
    fun updateEnabled() { if (externalBusy()) pause(); bind() }
    fun resume() { if (active && !working && !externalBusy()) start() }
    fun pause() {
        generation.incrementAndGet()
        shownGeneration = null
        frameReceipt = null
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); workJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }

    private fun externalBusy() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null && editor.session.picker != Picker.APPEND_VIDEO ||
        editor.session.relink != null || editor.session.pendingMusic != null || editor.session.hasGraphicWork ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.exportApproval != null || editor.session.renderApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null

    private fun bind() {
        if (!active) return
        val selected = pending
        val source = selected?.source
        val summary = review?.candidate?.let { sequenceAppendSummary(it, review!!.source, review!!.clipId) } ?:
            if (source != null) "Incoming: ${source.displayName} · ${source.durationUs} us\n" +
                "Resulting total: ${runCatching { Math.addExact(edit.project.outputDurationUs, source.durationUs) }.getOrNull()} us"
            else "${edit.project.videoSources.size}/2 current video sources · ${edit.project.sequence.clips.size}/10 segments · " +
                "${edit.project.outputDurationUs}/10,000,000 us\nEach whole source must be at most ten seconds."
        view.bind(SelectedAppendEditorUiState(summary, working, externalBusy(),
            canChoose = !editor.session.hasVideoAppendWork && restoreFailure == null && !submitted &&
                edit.project.videoSources.size < 2 && edit.project.sequence.clips.size < 10,
            canCancel = editor.session.hasVideoAppendWork,
            canReview = selected != null && restoreFailure == null && editor.session.videoAppendPicker == null,
            canApply = review?.canApply == true && review?.alreadyAccepted == false &&
                shownGeneration == generation.get() && !submitted && restoreFailure == null,
            message = restoreFailure?.let { "Recovery blocked: $it. The journal and originals were not changed." } ?:
                if (editor.session.videoAppendPicker != null) "Video picker pending; return to its existing window, or cancel this request."
                else if (saved) activity.getString(R.string.selected_append_saved) else message,
            frameReceipt = frameReceipt))
    }

    private fun choose() {
        if (!active || working || externalBusy() || editor.session.hasVideoAppendWork || restoreFailure != null) return
        work {
            val request = withContext(Dispatchers.IO + NonCancellable) { editor.beginVideoAppendSelection(edit.project.id) }
            if (active) onPick(request)
        }
    }

    fun completePicker(requestId: String, uri: Uri?, flags: Int) {
        if (!active || working) return
        work {
            withContext(Dispatchers.IO + NonCancellable) { editor.completeVideoAppendSelection(requestId, uri, flags) }
            saved = false
            submitted = false
            review = null
            message = null
        }
    }

    private fun cancelSelection() {
        if (!active || working || externalBusy()) return
        work {
            val cleanup = withContext(Dispatchers.IO + NonCancellable) { editor.discardVideoAppendSelection() }
            edit = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
            review = null
            submitted = false
            saved = false
            restoreFailure = null
            recoveryPayload = null
            message = "Append cancelled. ${cleanup.message} Original media unchanged."
            onState(edit)
        }
    }

    fun leave() {
        if (!active || working || externalBusy()) return
        if (!editor.session.hasVideoAppendWork && restoreFailure == null) { pause(); onBack(edit); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity).setMessage(R.string.selected_append_leave_question)
            .setNegativeButton(R.string.selected_append_keep, null)
            .setPositiveButton(R.string.selected_append_cancel) { _, _ ->
                work {
                    val cleanup = withContext(Dispatchers.IO + NonCancellable) { editor.discardVideoAppendSelection() }
                    message = cleanup.message
                    val accepted = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (active) onBack(accepted)
                }
            }.show()
    }

    private fun reviewDraft() {
        if (!active || working || externalBusy() || editor.session.videoAppendPicker != null || restoreFailure != null) return
        work {
            if (pending?.source == null) withContext(Dispatchers.IO + NonCancellable) { editor.refreshVideoAppendSelection() }
            val selection = checkNotNull(pending)
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock { editor.reviewVideoAppend { !active || generation.get() != request } }
            }
            if (!active || generation.get() != request || pending != selection) return@work
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).joinToString("\n")
            if (checked.alreadyAccepted) {
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitVideoAppend(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) {
                val plan = requireNotNull(checked.plan)
                val index = requireNotNull(checked.frameIndex)
                val scheduled = plan.schedule.frame(index)
                check(scheduled.clipId == checked.clipId && plan.project == checked.candidate)
                val transfer = AtomicReference<Bitmap?>()
                try {
                    val captured = withContext(Dispatchers.IO) {
                        nativeMutex.withLock {
                            Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                                isCancelled = { !active || generation.get() != request }).also { transfer.set(it.bitmap) }
                        }
                    }
                    if (!active || generation.get() != request || pending != selection || externalBusy() ||
                        !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@work
                    check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                        "APPEND_STALE: Saved project changed during candidate preview."
                    }
                    check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                        kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
                    bitmap = captured.bitmap
                    transfer.set(null)
                    view.image.setImageBitmap(captured.bitmap)
                    shownGeneration = request
                    submitted = false
                    frameReceipt = plan.transitionFrameDescription(index) ?: "Native complete-graph frame ${index + 1}: project ${scheduled.projectTimeUs} us · " +
                        "incoming source ${scheduled.sourceTimeUs} us. Review this new segment before Apply."
                } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
            }
        }
    }

    private fun apply() {
        val checked = review ?: return
        if (!active || working || externalBusy() || !checked.canApply || checked.alreadyAccepted ||
            shownGeneration != generation.get() || submitted || restoreFailure != null) return
        submitted = true
        work {
            val accepted = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitVideoAppend(checked) }
            }
            if (active) adopt(accepted)
        }
    }

    private fun adopt(accepted: ProjectEditState) {
        edit = accepted
        review = null
        submitted = false
        saved = true
        pause()
        onState(accepted)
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
                    message = "Append was not acknowledged: ${error.message}. Exact pending selection retained."
                    Log.e("CortoAppend", diagnostics(), error)
                }
            } finally { working = false; bind() }
        }
    }
}
