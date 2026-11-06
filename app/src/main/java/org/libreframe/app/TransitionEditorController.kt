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

internal fun SequenceRenderPlan.transitionFrameDescription(index: Int): String? {
    return mixedFrameDescription(index)
}

internal fun SequenceRenderPlan.mixedFrameDescription(index: Int): String? {
    layeredVideoProof?.let { return "Layered video frame · " + it.frameDescription(index) }
    videoOverlayProof?.let { return "Video PiP frame · " + it.frameDescription(index) }
    val proof = transitionProof ?: return null
    return if (index in proof.mapping.windowStartFrame until proof.mapping.windowEndFrameExclusive)
        "Mixed transition frame · " + proof.frameDescription(index) else null
}

internal data class TransitionDraft(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val transitionId: String,
    val outgoingClipId: String,
    val incomingClipId: String,
    val removal: Boolean = false,
    val submitted: Boolean = false,
) {
    val change: TransitionChange get() = TransitionChange(if (removal) null else
        CrossDissolveTransition(transitionId, outgoingClipId, incomingClipId))

    fun matches(review: TransitionReview): Boolean = projectId == review.projectId &&
        expectedRevision == review.expectedRevision && operationId == review.operationId && change == review.change

    fun isStale(edit: ProjectEditState): Boolean = projectId != edit.project.id ||
        expectedRevision != edit.revision ||
        edit.project.sequence.clips.indexOfFirst { it.id == outgoingClipId }.let {
            it < 0 || edit.project.sequence.clips.getOrNull(it + 1)?.id != incomingClipId
        } || removal && !matchesRemovedTransition(edit.project.sequence.crossDissolve)

    fun matchesRemovedTransition(transition: CrossDissolveTransition?): Boolean =
        transition != null && transition.id == transitionId && transition.outgoingClipId == outgoingClipId &&
            transition.incomingClipId == incomingClipId
}

internal class TransitionEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: TransitionEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft: TransitionDraft? = null
    private var saved = false
    private var summary = ""
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var review: TransitionReview? = null
    private var attempted = false
    private var shownGeneration: Long? = null
    private var shownPlanFingerprint: String? = null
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
        if (restored?.getBoolean("transitionEditorOpen") == true) restore(restored)
        else {
            try {
                val existing = edit.project.sequence.crossDissolve
                if (existing != null) {
                    summary = seamSummary(existing.outgoingClipId, existing.incomingClipId, existing.id,
                        removal = false, savedTransition = true)
                    message = activity.getString(R.string.transition_existing)
                } else {
                    val outgoing = requireNotNull(edit.selectedClipId) { "Select an outgoing segment first." }
                    val index = edit.project.sequence.clips.indexOfFirst { it.id == outgoing }
                    require(index >= 0) { "The selected outgoing segment is no longer in this project." }
                    val incoming = requireNotNull(edit.project.sequence.clips.getOrNull(index + 1)) {
                        "Select an outgoing segment with a following neighbor."
                    }
                    draft = TransitionDraft(edit.project.id, edit.revision, UUID.randomUUID().toString(),
                        UUID.randomUUID().toString(), outgoing, incoming.id)
                    summary = seamSummary(outgoing, incoming.id, requireNotNull(draft).transitionId, removal = false)
                }
            } catch (error: IllegalArgumentException) { message = error.message }
        }
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onRemove = ::remove
        view.onBack = ::leave
        bind()
    }

    fun start() {
        if (restoreFailure == null && (draft?.submitted == true || attempted)) reviewDraft() else bind()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("transitionEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        if (restoreFailure == null) {
            putBoolean("transitionSaved", saved)
            putString("transitionSummary", summary)
            putBoolean("transitionAttempted", attempted)
            draft?.let {
                putString("transitionProjectId", it.projectId)
                putLong("transitionExpectedRevision", it.expectedRevision)
                putString("transitionOperationId", it.operationId)
                putString("transitionId", it.transitionId)
                putString("transitionOutgoingClipId", it.outgoingClipId)
                putString("transitionIncomingClipId", it.incomingClipId)
                putBoolean("transitionRemoval", it.removal)
                putBoolean("transitionSubmitted", it.submitted)
            }
        }
    }

    fun diagnostics() = "transition revision=${edit.revision} selected=${edit.selectedClipId} draft=$draft " +
        "busy=$working external=${externalBusy()} saved=$saved review=${review?.canApply} " +
        "alreadyAccepted=${review?.alreadyAccepted} generation=${generation.get()} shown=$shownGeneration " +
        "shownPlan=$shownPlanFingerprint layeredRoles=${review?.plan?.layeredVideoProof?.mapping?.decoderRoles?.size} " +
        "restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"
    fun updateEnabled() { if (externalBusy()) pause(); bind() }
    fun resume() { if (active && !working && !externalBusy()) start() }
    fun pause() {
        generation.incrementAndGet()
        shownGeneration = null
        shownPlanFingerprint = null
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
            .setMessage(R.string.transition_leave_question)
            .setNegativeButton(R.string.transition_keep, null)
            .setPositiveButton(R.string.transition_discard) { _, _ ->
                work {
                    val retained = draft
                    val accepted = withContext(Dispatchers.IO + NonCancellable) {
                        nativeMutex.withLock {
                            val current = editor.loadSegmentState(edit.project.id)
                            val receipt = current.lastOperation
                            if (retained?.submitted == true && receipt?.operationId == retained.operationId &&
                                receipt.expectedRevision == retained.expectedRevision &&
                                receipt.action == EditAction.SetTransition(retained.change)) {
                                val checked = editor.reviewTransition(retained.projectId, retained.expectedRevision,
                                    retained.operationId, retained.change)
                                check(checked.alreadyAccepted && retained.matches(checked))
                                editor.commitTransition(checked)
                            } else current
                        }
                    }
                    if (active) { onState(accepted); onBack(accepted) }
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
        view.bind(TransitionEditorUiState(
            summary = summary,
            busy = working, blocked = externalBusy(),
            canReview = proposed != null && !saved && restoreFailure == null,
            canApply = proposed != null && checked != null && proposed.matches(checked) && checked.canApply &&
                !checked.alreadyAccepted && shownGeneration == generation.get() &&
                shownPlanFingerprint != null && shownPlanFingerprint == checked.plan?.fingerprint,
            canRemove = !saved && proposed == null && edit.project.sequence.crossDissolve != null && restoreFailure == null,
            removal = proposed?.removal == true,
            retry = attempted || proposed?.submitted == true,
            message = when {
                restoreFailure != null -> activity.getString(R.string.transition_restore_failed, restoreFailure)
                working -> activity.getString(R.string.transition_working)
                saved -> activity.getString(R.string.transition_saved)
                proposed?.isStale(edit) == true -> message ?: activity.getString(R.string.transition_stale)
                else -> message
            },
            frameReceipt = frameReceipt,
        ))
    }

    private fun seamSummary(outgoing: String, incoming: String, id: String, removal: Boolean, savedTransition: Boolean = false): String =
        activity.getString(R.string.transition_summary,
            edit.project.sequence.clips.indexOfFirst { it.id == outgoing } + 1,
            edit.project.sequence.clips.indexOfFirst { it.id == incoming } + 1,
            EditorTimeDisplay.tenths(edit.project.sequence.durationUs).toPlainString(), id,
            activity.getString(when {
                savedTransition -> R.string.transition_existing
                removal -> R.string.transition_remove_summary
                else -> R.string.transition_add_summary
            })) +
            "\n" + activity.getString(R.string.transition_profile) +
            if (edit.project.sequence.videoOverlay != null)
                "\n" + activity.getString(R.string.transition_layered_profile) else ""

    private fun remove() {
        if (!active || working || externalBusy() || saved || draft != null || restoreFailure != null) return
        val existing = edit.project.sequence.crossDissolve ?: return
        draft = TransitionDraft(edit.project.id, edit.revision, UUID.randomUUID().toString(), existing.id,
            existing.outgoingClipId, existing.incomingClipId, removal = true)
        summary = seamSummary(existing.outgoingClipId, existing.incomingClipId, existing.id, removal = true)
        reviewDraft()
    }

    private fun reviewDraft() {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || restoreFailure != null || saved) return
        attempted = true
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    if (proposal.removal) {
                        val current = editor.loadSegmentState(proposal.projectId)
                        val receipt = current.lastOperation
                        val accepted = receipt?.operationId == proposal.operationId &&
                            receipt.expectedRevision == proposal.expectedRevision &&
                            receipt.action == EditAction.SetTransition(proposal.change)
                        val original = if (accepted)
                            current.history.getOrNull(current.cursor - 1)?.before?.sequence?.crossDissolve
                        else current.project.sequence.crossDissolve
                        check(proposal.matchesRemovedTransition(original)) {
                            "The exact transition identity or its neighbors changed; removal was not retargeted."
                        }
                    }
                    editor.reviewTransition(proposal.projectId, proposal.expectedRevision, proposal.operationId,
                        proposal.change, isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The reviewed transition does not match the retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics +
                if (!checked.canApply) listOf(activity.getString(R.string.transition_guidance)) else emptyList())
                .filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitTransition(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) captureCandidate(checked, proposal)
        }
    }

    private suspend fun captureCandidate(checked: TransitionReview, proposal: TransitionDraft) {
        val plan = requireNotNull(checked.plan) { "Transition review has no complete-sequence render plan." }
        val index = requireNotNull(checked.frameIndex) { "Transition review has no seam frame." }
        val candidate = requireNotNull(checked.candidate)
        check(plan.project == candidate && plan.projectRevision == Math.addExact(proposal.expectedRevision, 1))
        check(candidate.sequence.crossDissolve == proposal.change.transition)
        val scheduled = plan.schedule.frame(index)
        if (!proposal.removal) {
            val mapping = requireNotNull(plan.layeredVideoProof?.mapping?.transitionMapping ?: plan.transitionProof?.mapping) {
                "Cross-dissolve review has no native transition proof."
            }
            check(index == mapping.seamFrame && mapping.frame(index).inputs.count { it.weight > 0.0 } == 2) {
                "The candidate must present the current mid-seam mixed transition frame."
            }
        } else check(plan.transitionProof == null && plan.layeredVideoProof?.mapping?.transitionMapping == null) {
            "Removal candidate still contains a transition."
        }
        check(candidate.sequence.videoOverlay == edit.project.sequence.videoOverlay) {
            "Transition review changed the independent PiP layer."
        }
        check(!candidate.requiresLayeredVideoRender || plan.layeredVideoProof != null) {
            "The complete multi-clip PiP candidate requires its three-role native profile; no fallback is allowed."
        }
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
                activity.getString(R.string.transition_stale)
            }
            check(review === checked && proposal.matches(checked) && captured.projectRevision == plan.projectRevision &&
                captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            shownPlanFingerprint = plan.fingerprint
            frameReceipt = activity.getString(R.string.transition_frame_receipt, index + 1, scheduled.projectTimeUs,
                plan.transitionFrameDescription(index) ?: activity.getString(R.string.transition_hard_cut_frame))
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || externalBusy() || !proposal.matches(checked) || !checked.canApply ||
            checked.alreadyAccepted || shownGeneration != generation.get() ||
            shownPlanFingerprint == null || shownPlanFingerprint != checked.plan?.fingerprint) return
        draft = proposal.copy(submitted = true)
        work {
            val accepted = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitTransition(checked) }
            }
            if (active) adopt(accepted)
        }
    }

    private fun adopt(accepted: ProjectEditState) {
        edit = accepted
        draft = null
        review = null
        attempted = false
        recoveryPayload = null
        restoreFailure = null
        saved = true
        summary = activity.getString(R.string.transition_saved)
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
                    message = activity.getString(R.string.transition_failure, error.message ?: error.javaClass.simpleName) +
                        "\n" + activity.getString(R.string.transition_guidance)
                    Log.e("CortoTransition", "Exact transition retained: ${diagnostics()}", error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(bundle: Bundle) {
        recoveryPayload = Bundle(bundle)
        try {
            require(bundle.getString("editorProjectId") == edit.project.id) { "Recovered transition belongs to another project." }
            summary = bundle.getString("transitionSummary").orEmpty()
            saved = bundle.getBoolean("transitionSaved")
            if (saved) {
                require(!bundle.containsKey("transitionOperationId") && !bundle.getBoolean("transitionSubmitted")) {
                    "Saved transition also contains a pending proposal."
                }
                recoveryPayload = null
                return
            }
            if (!bundle.containsKey("transitionOperationId")) {
                require(edit.project.sequence.crossDissolve != null && !bundle.getBoolean("transitionSubmitted")) {
                    "Recovered transition identity is missing."
                }
                message = activity.getString(R.string.transition_existing)
                recoveryPayload = null
                return
            }
            val projectId = requireNotNull(bundle.getString("transitionProjectId")).also {
                require(it == edit.project.id) { "Recovered transition belongs to another project." }
            }
            require(bundle.containsKey("transitionExpectedRevision")) { "Recovered transition revision is missing." }
            val revision = bundle.getLong("transitionExpectedRevision").also { require(it >= 0) }
            val operation = requireNotNull(bundle.getString("transitionOperationId")).also(::requireStableId)
            val id = requireNotNull(bundle.getString("transitionId")).also(::requireStableId)
            val outgoing = requireNotNull(bundle.getString("transitionOutgoingClipId")).also(::requireStableId)
            val incoming = requireNotNull(bundle.getString("transitionIncomingClipId")).also(::requireStableId)
            require(outgoing != incoming) { "Recovered transition needs two distinct segment identities." }
            draft = TransitionDraft(projectId, revision, operation, id, outgoing, incoming,
                bundle.getBoolean("transitionRemoval"), bundle.getBoolean("transitionSubmitted"))
            attempted = bundle.getBoolean("transitionAttempted")
            recoveryPayload = null
        } catch (error: Exception) { saved = false; restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
