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

internal class SelectedTrimEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedTrimEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft: SelectedTrimDraft? = null
    private var gestureBaseline: SelectedTrimDraft? = null
    private var summary = ""
    private var saved = false
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var gesturePlan: SequenceRenderPlan? = null
    private var review: SequenceTrimReview? = null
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
        if (restored?.getBoolean("selectedTrimEditorOpen") == true) restore(restored)
        else {
            try {
                val clip = edit.project.sequence.clips.single { it.id == edit.selectedClipId }
                draft = SelectedTrimDraft(edit.project.id, edit.revision, UUID.randomUUID().toString(),
                    clip.id, clip.sourceStartUs, clip.sourceEndUs)
                updateSummary()
            } catch (error: Exception) { message = error.message }
        }
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onBack = ::leave
        view.range.projectCandidate = { snap(it) }
        view.range.projectStepCandidate = { candidate, direction -> snap(candidate, direction) }
        view.range.onGestureBegin = { gestureBaseline = draft; pause() }
        view.range.onCandidateChanged = ::gestureChanged
        view.range.onCommitCandidate = { candidate -> gestureChanged(candidate); gestureBaseline = null; bind() }
        view.range.onGestureCancelled = {
            gestureBaseline?.let { draft = it }
            gestureBaseline = null
            updateSummary()
            bind()
        }
        view.range.onRawInputChanged = ::rawChanged
        view.range.onRetryRawInput = ::reviewDraft
        bind()
    }

    fun start() {
        if (!active || working || externalBusy() || restoreFailure != null || saved) { bind(); return }
        if (draft?.submitted == true) reviewDraft()
        else if (gesturePlan == null && draft?.isStale(edit) == false) {
            message = activity.getString(R.string.selected_trim_loading)
            work {
                val request = generation.get()
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(edit.project, edit.revision,
                            isCancelled = { !active || generation.get() != request })
                    }
                }
                if (!active || generation.get() != request) return@work
                check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                    activity.getString(R.string.selected_trim_stale)
                }
                gesturePlan = plan
                message = null
            }
        } else bind()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("selectedTrimEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putBoolean("selectedTrimExactExpanded", view.range.isExactInputExpanded)
        if (restoreFailure == null) {
            putBoolean("selectedTrimSaved", saved)
            putString("selectedTrimSummary", summary)
            draft?.let {
                putString("selectedTrimProjectId", it.projectId)
                putLong("selectedTrimExpectedRevision", it.expectedRevision)
                putString("selectedTrimOperationId", it.operationId)
                putString("selectedTrimClipId", it.clipId)
                putLong("selectedTrimSourceStartUs", it.sourceStartUs)
                putLong("selectedTrimSourceEndUs", it.sourceEndUs)
                putString("selectedTrimRawStart", it.rawStartText)
                putString("selectedTrimRawEnd", it.rawEndText)
                putBoolean("selectedTrimRawEdited", it.rawEdited)
                putBoolean("selectedTrimSubmitted", it.submitted)
            }
        }
    }

    fun diagnostics(): String = "trim revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draft=$draft busy=$working external=${externalBusy()} saved=$saved snapProof=${gesturePlan != null} " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} " +
        "generation=${generation.get()} shown=$shownGeneration restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"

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
        val proposal = draft
        val unchanged = proposal?.let {
            val clip = edit.project.sequence.clips.singleOrNull { clip -> clip.id == it.clipId }
            !it.submitted && !it.rawEdited && clip != null &&
                clip.sourceStartUs == it.sourceStartUs && clip.sourceEndUs == it.sourceEndUs
        } == true
        if (restoreFailure == null && (saved || unchanged)) { pause(); onBack(edit); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.selected_trim_leave_question)
            .setNegativeButton(R.string.selected_trim_keep, null)
            .setPositiveButton(R.string.selected_trim_discard) { _, _ ->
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
        val proposal = draft
        val checked = review
        val clip = edit.project.sequence.clips.singleOrNull { it.id == proposal?.clipId }
        val source = edit.project.sources.singleOrNull { it.id == clip?.sourceId }
        val stale = proposal?.isStale(edit) == true
        val range = if (proposal != null && source != null && proposal.sourceEndUs <= source.durationUs)
            TrimRangeUiState(EditorWidgetToken(proposal.projectId, proposal.expectedRevision, proposal.clipId),
                source.durationUs, proposal.sourceStartUs, proposal.sourceEndUs,
                saveState = if (stale) EditorWidgetSaveState.STALE else EditorWidgetSaveState.DRAFT,
                message = activity.getString(R.string.selected_trim_draft),
                rawStartText = proposal.rawStartText, rawEndText = proposal.rawEndText,
                hasUnacceptedRawInput = proposal.rawEdited, recoverRawInput = proposal.rawEdited,
                enabled = !stale && restoreFailure == null, gesturesEnabled = gesturePlan != null)
            else null
        view.bind(SelectedTrimEditorUiState(
            summary = summary.ifBlank { activity.getString(R.string.selected_trim_target, proposal?.clipId.orEmpty()) },
            range = range, busy = working, blocked = externalBusy(),
            canReview = proposal != null && restoreFailure == null,
            canApply = proposal != null && checked != null && proposal.matches(checked) && checked.canApply &&
                !checked.alreadyAccepted && shownGeneration == generation.get(),
            submitted = proposal?.submitted == true,
            message = when {
                restoreFailure != null -> activity.getString(R.string.selected_trim_restore_failed, restoreFailure)
                working -> activity.getString(R.string.selected_trim_working)
                saved -> activity.getString(R.string.selected_trim_saved)
                stale -> message ?: activity.getString(R.string.selected_trim_stale)
                else -> message
            },
            frameReceipt = frameReceipt,
        ))
    }

    private fun snap(candidate: TrimRangeCandidate, direction: Long = 0): TrimRangeCandidate {
        val proposal = draft ?: return candidate
        val plan = gesturePlan ?: return candidate.copy(startUs = proposal.sourceStartUs, endUs = proposal.sourceEndUs)
        return snapSelectedTrimCandidate(plan.project, plan.sources, proposal.clipId,
            proposal.sourceStartUs, proposal.sourceEndUs, candidate, direction, plan.outputAudioChannels)
    }

    private fun gestureChanged(candidate: TrimRangeCandidate) {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || proposal.submitted || proposal.isStale(edit) ||
            candidate.token != EditorWidgetToken(proposal.projectId, proposal.expectedRevision, proposal.clipId)) return
        draft = proposal.withGesture(candidate)
        review = null
        pause()
        message = null
        updateSummary()
    }

    private fun rawChanged(raw: TrimRawInput) {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || proposal.submitted || proposal.isStale(edit) ||
            raw.token != EditorWidgetToken(proposal.projectId, proposal.expectedRevision, proposal.clipId)) return
        draft = proposal.copy(rawStartText = raw.startText, rawEndText = raw.endText, rawEdited = true)
        review = null
        pause()
        message = null
        bind()
    }

    private fun updateSummary() {
        val proposal = draft ?: return
        summary = runCatching {
            val (start, end) = proposal.sourceRange()
            val clip = edit.project.sequence.clips.single { it.id == proposal.clipId }
            val candidate = if (start == clip.sourceStartUs && end == clip.sourceEndUs) edit.project
                else trimClipProject(edit.project, proposal.clipId, start, end)
            sequenceTrimSummary(edit.project, candidate, proposal.clipId)
        }.getOrElse { activity.getString(R.string.selected_trim_target, proposal.clipId) }
    }

    private fun reviewDraft() {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || restoreFailure != null) return
        work {
            val (start, end) = proposal.sourceRange()
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSelectedTrim(proposal.projectId, proposal.expectedRevision, proposal.operationId,
                        proposal.clipId, start, end, isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The reviewed trim does not match the retained raw proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSelectedTrim(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) {
                val reviewed = proposal.copy(sourceStartUs = start, sourceEndUs = end, rawEdited = false)
                draft = reviewed
                summary = sequenceTrimSummary(edit.project, requireNotNull(checked.candidate), proposal.clipId)
                captureCandidate(checked, reviewed)
            }
        }
    }

    private suspend fun captureCandidate(checked: SequenceTrimReview, proposal: SelectedTrimDraft) {
        val plan = requireNotNull(checked.plan) { "Trim review has no complete-sequence render plan." }
        val index = requireNotNull(checked.frameIndex) { "Trim review has no selected frame." }
        val candidate = requireNotNull(checked.candidate)
        check(plan.project == candidate && plan.projectRevision == Math.addExact(proposal.expectedRevision, 1))
        val scheduled = plan.schedule.frame(index)
        val clip = candidate.sequence.clips.single { it.id == proposal.clipId }
        check(scheduled.clipId == proposal.clipId && scheduled.projectTimeUs in clip.projectStartUs until clip.projectEndUs)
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
                activity.getString(R.string.selected_trim_stale)
            }
            check(review === checked && proposal.matches(checked) && captured.projectRevision == plan.projectRevision &&
                captured.frameIndex == index && kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(R.string.selected_trim_frame, index + 1,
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
                nativeMutex.withLock { editor.commitSelectedTrim(checked) }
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
        summary = activity.getString(R.string.selected_trim_saved)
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
                    message = activity.getString(R.string.selected_trim_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoTrim", "Exact trim retained: ${diagnostics()}", error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(bundle: Bundle) {
        recoveryPayload = Bundle(bundle)
        try {
            summary = bundle.getString("selectedTrimSummary").orEmpty()
            saved = bundle.getBoolean("selectedTrimSaved")
            if (saved) {
                require(!bundle.containsKey("selectedTrimOperationId") && !bundle.getBoolean("selectedTrimSubmitted")) {
                    "Saved trim also contains a pending proposal."
                }
                recoveryPayload = null
                return
            }
            val projectId = requireNotNull(bundle.getString("selectedTrimProjectId")).also {
                require(it == edit.project.id) { "Recovered trim belongs to another project." }
            }
            require(bundle.containsKey("selectedTrimExpectedRevision")) { "Recovered trim revision is missing." }
            val revision = bundle.getLong("selectedTrimExpectedRevision").also { require(it >= 0) }
            val operation = requireNotNull(bundle.getString("selectedTrimOperationId")).also { require(it.isNotBlank()) }
            val clip = requireNotNull(bundle.getString("selectedTrimClipId")).also(::requireStableId)
            require(bundle.containsKey("selectedTrimSourceStartUs") && bundle.containsKey("selectedTrimSourceEndUs")) {
                "Recovered source range is missing."
            }
            val start = bundle.getLong("selectedTrimSourceStartUs")
            val end = bundle.getLong("selectedTrimSourceEndUs")
            require(start >= 0 && end > start) { "Recovered exact source range is invalid." }
            val rawStart = requireNotNull(bundle.getString("selectedTrimRawStart"))
            val rawEnd = requireNotNull(bundle.getString("selectedTrimRawEnd"))
            draft = SelectedTrimDraft(projectId, revision, operation, clip, start, end, rawStart, rawEnd,
                bundle.getBoolean("selectedTrimRawEdited"), bundle.getBoolean("selectedTrimSubmitted"))
            view.range.setExactInputExpanded(bundle.getBoolean("selectedTrimExactExpanded"))
            recoveryPayload = null
        } catch (error: Exception) {
            saved = false
            restoreFailure = error.message ?: error.javaClass.simpleName
        }
    }
}
