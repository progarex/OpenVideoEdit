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
import kotlinx.coroutines.delay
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
    private val onGraphics: (ProjectEditState) -> Unit = {},
    private val onPicture: (ProjectEditState) -> Unit = {},
    private val onSound: (ProjectEditState) -> Unit = {},
    private val onTitle: (ProjectEditState) -> Unit = {},
    private val onManualCaptions: (ProjectEditState) -> Unit = {},
    private val onMusic: (ProjectEditState) -> Unit = {},
    private val onDelete: (ProjectEditState) -> Unit = {},
    private val onMove: (ProjectEditState, Int) -> Unit = { _, _ -> },
    private val onDuplicate: (ProjectEditState) -> Unit = {},
    private val onTrim: (ProjectEditState) -> Unit = {},
    private val onAppendVideo: (ProjectEditState) -> Unit = {},
    private val onMergeNext: (ProjectEditState) -> Unit = {},
    private val onTransition: (ProjectEditState) -> Unit = {},
    private val onVideoOverlay: (ProjectEditState) -> Unit = {},
    restored: Bundle? = null,
) {
    private var edit = initial
    private var pending = editor.session.pendingSegmentSplit?.takeIf { it.projectId == initial.project.id }
    private var pendingSpeed = editor.session.pendingSegmentSpeed?.takeIf { it.projectId == initial.project.id }
    private var rawTime = pending?.rawProjectTimeUs.orEmpty()
    private var acceptedPlan: SequenceRenderPlan? = null
    private var presented: SelectedSegmentPresentation? = null
    private var frameIndex = restored?.getInt("segmentFrameIndex") ?: 0
    private var review: SequenceSplitReview? = null
    private var reviewedPending: PendingSegmentSplit? = null
    private var speedReview: SequenceSpeedReview? = null
    private var reviewedSpeed: PendingSegmentSpeed? = null
    private var reviewedFrameShown = false
    private var message: String? = when {
        pendingSpeed != null -> activity.getString(R.string.segment_speed_recovered)
        pending != null -> activity.getString(R.string.segment_pending_recovered)
        else -> null
    }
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
        "pendingSpeed=$pendingSpeed, speedApply=${speedReview?.canApply}, " +
        "plan=${acceptedPlan?.fingerprint}, layeredRoles=${acceptedPlan?.layeredVideoProof?.mapping?.decoderRoles?.size}, " +
        "message=$message, media=$mediaError, diagnostics=${review?.diagnostics}"

    init {
        view.setNumericExpanded(restored?.getBoolean("segmentNumericExpanded") == true || pending != null)
        if (restored?.containsKey("segmentTimelineSpanUs") == true) {
            view.timeline.restoreViewport(TimelineViewport(restored.getLong("segmentTimelineStartUs"),
                restored.getLong("segmentTimelineSpanUs")))
        }
        view.timelineTimeInput.setText(restored?.getString("segmentTimelineRawTime").orEmpty())
        view.onSelect = ::select
        view.onTimelineSeek = ::seekProjectFrame
        view.onStep = ::step
        view.onSplitShown = ::splitShown
        view.onSpeed = ::chooseSpeed
        view.onRawChanged = ::rawChanged
        view.onReviewNumeric = ::reviewNumeric
        view.onApply = ::apply
        view.onRetry = ::retry
        view.onDiscard = { afterDiscard {} }
        view.onHistory = ::history
        view.onGraphics = { afterDiscard { pause(); onGraphics(edit) } }
        view.onPicture = { afterDiscard { pause(); onPicture(edit) } }
        view.onSound = { afterDiscard { pause(); onSound(edit) } }
        view.onTitle = { afterDiscard { pause(); onTitle(edit) } }
        view.onManualCaptions = { afterDiscard { pause(); onManualCaptions(edit) } }
        view.onMusic = { afterDiscard { pause(); onMusic(edit) } }
        view.onAppendVideo = {
            if (uiState().canNavigate && pending == null && pendingSpeed == null &&
                edit.project.videoSources.size < 2 && edit.project.sequence.clips.size < 10) {
                pause()
                onAppendVideo(edit)
            }
        }
        view.onDelete = {
            if (uiState().canNavigate && pending == null && pendingSpeed == null &&
                edit.selectedClipId != null && edit.project.sequence.clips.size > 1) {
                pause()
                onDelete(edit)
            }
        }
        view.onDuplicate = {
            if (uiState().canNavigate && pending == null && pendingSpeed == null && edit.selectedClipId != null) {
                pause()
                onDuplicate(edit)
            }
        }
        view.onMergeNext = {
            val index = edit.project.sequence.clips.indexOfFirst { it.id == edit.selectedClipId }
            if (uiState().canNavigate && pending == null && pendingSpeed == null &&
                index >= 0 && index < edit.project.sequence.clips.lastIndex) {
                pause()
                onMergeNext(edit)
            }
        }
        view.onTransition = {
            if (uiState().canOpenTransition) {
                pause()
                onTransition(edit)
            }
        }
        view.onTrim = {
            if (uiState().canNavigate && pending == null && pendingSpeed == null && edit.selectedClipId != null) {
                pause()
                onTrim(edit)
            }
        }
        view.onVideoOverlay = {
            if (uiState().canOpenVideoOverlay) {
                pause()
                onVideoOverlay(edit)
            }
        }
        view.onMove = { direction ->
            val index = edit.project.sequence.clips.indexOfFirst { it.id == edit.selectedClipId }
            val target = index + direction
            if (uiState().canNavigate && pending == null && pendingSpeed == null &&
                direction in listOf(-1, 1) && index >= 0 && target in edit.project.sequence.clips.indices) {
                pause()
                onMove(edit, target)
            }
        }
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
        if (pending != null || pendingSpeed != null) retry() else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        putBoolean("segmentEditorOpen", true)
        putInt("segmentFrameIndex", frameIndex)
        putBoolean("segmentNumericExpanded", view.numericExpanded)
        view.timeline.viewport?.let {
            putLong("segmentTimelineStartUs", it.startUs)
            putLong("segmentTimelineSpanUs", it.spanUs)
        }
        putString("segmentTimelineRawTime", view.timelineTimeInput.text.toString())
    }

    fun updateEnabled() {
        if (externalBusy()) pause()
        bind()
    }

    fun resume() {
        if (active && !isBusy && !externalBusy()) {
            if (pending == null && pendingSpeed == null) refresh()
            else if (review?.alreadyAccepted != true && speedReview?.alreadyAccepted != true && !reviewedFrameShown) retry()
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
        editor.session.hasVideoAppendWork || editor.session.hasVideoOverlayWork || editor.session.hasGraphicWork ||
        editor.session.renderApproval != null || editor.session.exportApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null ||
        editor.recoveryError != null

    private fun uiState() = SelectedSegmentUiState(
        edit, acceptedPlan, frameIndex, presented, pending, rawTime, review, reviewedFrameShown,
        working, stagingCount != 0, externalBusy(), message, mediaError,
        pendingSpeed, speedReview,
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

    private fun chooseSpeed() {
        if (!uiState().canChooseSpeed || dialog?.isShowing == true) return
        val clip = requireNotNull(uiState().selectedClip)
        val choices = arrayOf(ClipSpeed.HALF, ClipSpeed.NORMAL, ClipSpeed.DOUBLE)
        val labels = arrayOf(
            activity.getString(R.string.segment_speed_half),
            activity.getString(R.string.segment_speed_normal),
            activity.getString(R.string.segment_speed_double),
        )
        var chosen = choices.indexOf(clip.speed)
        dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.segment_speed_title)
            .setView(activity.editorText(activity.getString(R.string.segment_speed_policy)))
            .setSingleChoiceItems(labels, chosen) { _, index -> chosen = index }
            .setNegativeButton(R.string.editor_ui_cancel_review, null)
            .setPositiveButton(R.string.segment_speed_review) { _, _ ->
                if (!uiState().canChooseSpeed) return@setPositiveButton
                val proposal = PendingSegmentSpeed(edit.project.id, edit.revision, clip.id,
                    UUID.randomUUID().toString(), choices[chosen])
                pendingSpeed = proposal
                reviewSpeedProposal(proposal)
            }.show()
    }

    private fun reviewNumeric() {
        if (!ready()) return
        val proposal = pending ?: newPending(rawTime).also { pending = it }
        reviewProposal(proposal)
    }

    private fun retry() {
        if (!ready()) return
        pendingSpeed?.let(::reviewSpeedProposal) ?: pending?.let(::reviewProposal)
    }

    private fun reviewSpeedProposal(proposal: PendingSegmentSpeed) {
        runWork {
            withContext(Dispatchers.IO + NonCancellable) {
                journalMutex.withLock { editor.stageSegmentSpeed(proposal) }
            }
            val request = generation.get()
            val result = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSegmentSpeed(proposal) { !active || generation.get() != request }
                }
            }
            if (!active || pendingSpeed != proposal) return@runWork
            speedReview = result
            reviewedSpeed = proposal
            mediaError = null
            reviewedFrameShown = false
            if (result.alreadyAccepted) {
                adopt(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) })
                clearImage()
                message = activity.getString(R.string.segment_speed_recovered)
            } else if (result.canApply && result.plan != null && result.frameIndex != null) {
                capture(result.plan, result.frameIndex, reviewPreview = true)
                val before = requireNotNull(uiState().selectedClip).durationUs
                val candidate = requireNotNull(result.candidate)
                val after = candidate.sequence.clips.single { it.id == proposal.selectedClipId }.durationUs
                message = activity.getString(R.string.segment_speed_result, seconds(before), seconds(after),
                    seconds(candidate.sequence.durationUs))
            }
        }
    }

    private fun seconds(timeUs: Long) = EditorTimeDisplay.tenths(timeUs).toPlainString()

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
        if (pendingSpeed != null) {
            applySpeed()
            return
        }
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

    private fun applySpeed() {
        val proposal = pendingSpeed ?: return
        val acceptedReview = speedReview ?: return
        if (!uiState().canApply || reviewedSpeed != proposal) {
            message = activity.getString(R.string.segment_speed_no_review_frame)
            bind()
            return
        }
        runWork {
            val state = withContext(Dispatchers.IO + NonCancellable) {
                journalMutex.withLock {
                    editor.stageSegmentSpeed(proposal)
                    editor.commitSegmentSpeed(acceptedReview)
                }
            }
            if (!active) return@runWork
            adopt(state)
            pendingSpeed = editor.session.pendingSegmentSpeed
            speedReview = null
            reviewedSpeed = null
            reviewedFrameShown = false
            frameIndex = 0
            clearImage()
            message = activity.getString(R.string.segment_speed_saved)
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
            }
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!ready()) return
        if (pending == null && pendingSpeed == null) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(if (pendingSpeed != null) R.string.segment_speed_discard_confirm else R.string.segment_discard_confirm)
            .setNegativeButton(if (pendingSpeed != null) R.string.segment_speed_keep else R.string.segment_keep_draft) { _, _ -> bind() }
            .setPositiveButton(if (pendingSpeed != null) R.string.segment_speed_discard else R.string.segment_discard) { _, _ ->
                runWork(refreshAfter = false) {
                    withContext(Dispatchers.IO + NonCancellable) {
                        journalMutex.withLock {
                            if (pendingSpeed != null) editor.discardSegmentSpeed() else editor.discardSegmentSplit()
                        }
                    }
                    if (!active) return@runWork
                    pending = null
                    pendingSpeed = null
                    speedReview = null
                    reviewedSpeed = null
                    rawTime = ""
                    review = null
                    reviewedPending = null
                    reviewedFrameShown = false
                    message = null
                }.invokeOnCompletion {
                    activity.runOnUiThread {
                        if (active && pending == null && pendingSpeed == null) {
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

    private fun seekProjectFrame(target: Int) {
        val plan = acceptedPlan ?: return
        if (!uiState().canStep || plan.project != edit.project || plan.projectRevision != edit.revision ||
            target !in 0 until plan.schedule.frameCount) return
        if (presented?.let { it.projectRevision == edit.revision && it.frameIndex == target } == true) return
        previewJob?.cancel()
        val request = generation.incrementAndGet()
        frameIndex = target
        clearImage()
        bind()
        previewJob = activity.lifecycleScope.launch {
            try {
                // Pointer moves only propose. Coalesce successive releases/accessibility requests as well.
                delay(120)
                if (!active || generation.get() != request || !uiState().canStep ||
                    acceptedPlan !== plan || externalBusy()) return@launch
                val clipId = plan.schedule.frame(target).clipId
                if (clipId != edit.selectedClipId) {
                    val projectId = edit.project.id
                    val revision = edit.revision
                    val operation = UUID.randomUUID().toString()
                    runWork {
                        val state = withContext(Dispatchers.IO + NonCancellable) {
                            editor.selectSegment(projectId, revision, operation, clipId)
                        }
                        if (active) {
                            adopt(state)
                            frameIndex = target
                            mediaError = null
                        }
                    }
                } else capture(plan, target, reviewPreview = false, request = request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (active && generation.get() == request) {
                    clearImage()
                    mediaError = activity.getString(R.string.segment_unavailable, error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private fun refresh() {
        if (!active || isBusy || externalBusy() || pending != null || pendingSpeed != null) { bind(); return }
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
                if (!active || generation.get() != request || edit != baseline || pending != null || pendingSpeed != null) return@launch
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
        val request = generation.incrementAndGet()
        frameIndex = target
        clearImage()
        bind()
        previewJob = activity.lifecycleScope.launch {
            try { capture(plan, target, reviewPreview = false, request = request) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active && generation.get() == request) {
                    clearImage()
                    mediaError = activity.getString(R.string.segment_unavailable, error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(
        plan: SequenceRenderPlan, target: Int, reviewPreview: Boolean,
        request: Long = generation.incrementAndGet(),
    ) {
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
            if (!active || generation.get() != request ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(current == edit) { "The saved sequence or selection changed during frame presentation. Reopen the saved draft." }
            val frame = plan.schedule.frame(target)
            if (!reviewPreview) check(plan.project == edit.project && plan.projectRevision == edit.revision &&
                frame.clipId == edit.selectedClipId) { "The requested frame no longer belongs to the saved selection." }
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
                if (active && refreshAfter && pending == null && pendingSpeed == null) refresh()
            }
        }.also { workJob = it }
    }
}
