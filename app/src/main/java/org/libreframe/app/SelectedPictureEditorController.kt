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
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class SelectedPictureDraft(
    val candidate: VisualInspectorCandidate,
    val operationId: String,
    val rawValues: Map<VisualNumericField, String> = emptyMap(),
    val submitted: Boolean = false,
    val adoptDefaultCanvas: Boolean = false,
) {
    val hasValidRawValues: Boolean get() = rawValues.all { (field, text) ->
        val value = text.trim().toDoubleOrNull()
        val expected = with(candidate.clip) {
            when (field) {
                VisualNumericField.CROP_LEFT -> crop.left
                VisualNumericField.CROP_TOP -> crop.top
                VisualNumericField.CROP_RIGHT -> crop.right
                VisualNumericField.CROP_BOTTOM -> crop.bottom
                VisualNumericField.SCALE -> scale
                VisualNumericField.POSITION_X -> positionX
                VisualNumericField.POSITION_Y -> positionY
                VisualNumericField.EXPOSURE -> exposureEv
                VisualNumericField.CONTRAST -> contrast
                VisualNumericField.SATURATION -> saturation
            }
        }
        value != null && value.isFinite() && value == expected
    }

    fun matches(review: SelectedPictureReview): Boolean =
        candidate.token.projectId == review.projectId && candidate.token.revision == review.expectedRevision &&
            candidate.token.selectedClipId == review.clipId && operationId == review.operationId &&
            candidate.clip.canonical() == review.visual && adoptDefaultCanvas == review.adoptDefaultCanvas

    fun isStale(edit: ProjectEditState): Boolean = candidate.token.projectId != edit.project.id ||
        candidate.token.revision != edit.revision || candidate.token.selectedClipId != edit.selectedClipId
}

internal class SelectedPictureEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedPictureEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var selectedId = requireNotNull(initial.selectedClipId)
    private var widgetGeneration = restored?.getLong("selectedPictureGeneration") ?: 0L
    private var draft: SelectedPictureDraft? = null
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var review: SelectedPictureReview? = null
    private var shownGeneration: Long? = null
    private var frameReceipt: String? = null
    private var message: String? = null
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var nativeSourceUnavailable = false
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
        view.inspector.onCandidateChanged = ::candidateChanged
        view.inspector.onRawDraftChanged = ::rawChanged
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onDiscard = { afterDiscard { refresh() } }
        view.onHistory = ::history
        view.onBack = ::leave
        bind()
        restored?.getString("selectedPictureSection")?.let { name ->
            VisualInspectorSection.entries.firstOrNull { it.name == name }?.let(view.inspector::selectSection)
        }
    }

    fun start() {
        if (restoreFailure != null || blocked()) { bind(); return }
        if (draft != null) {
            if (sourceWidth <= 0 || sourceHeight <= 0) refreshDraftGeometry(reviewWhenReady = true)
            else if (draft?.hasValidRawValues == true) reviewDraft() else bind()
        } else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        // A malformed payload stays byte-for-byte in its original string fields until explicit Discard.
        recoveryPayload?.let(::putAll)
        putBoolean("selectedPictureEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putLong("selectedPictureGeneration", widgetGeneration)
        putString("selectedPictureSection", view.inspector.currentSection.name)
        if (restoreFailure == null) {
            draft?.let { value ->
                putString("selectedPictureProjectId", value.candidate.token.projectId)
                putLong("selectedPictureExpectedRevision", value.candidate.token.revision)
                putString("selectedPictureClipId", value.candidate.token.selectedClipId)
                putString("selectedPictureOperationId", value.operationId)
                putString("selectedPictureVisual", VisualProjectJson.visual(value.candidate.clip).toString())
                putBoolean("selectedPictureSubmitted", value.submitted)
                putBoolean("selectedPictureAdoptDefaultCanvas", value.adoptDefaultCanvas)
                putBoolean("selectedPictureExplicitCanvas", value.candidate.explicitCanvas)
                putString("selectedPictureCanvas", VisualProjectJson.canvas(value.candidate.canvas).toString())
                putBundle("selectedPictureRaw", Bundle().apply {
                    value.rawValues.forEach { (field, text) -> putString(field.name, text) }
                })
            }
        }
    }

    fun diagnostics(): String = "picture revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${draft?.candidate?.token?.revision} draftSelected=${draft?.candidate?.token?.selectedClipId} " +
        "operation=${draft?.operationId} submitted=${draft?.submitted} canvasConsent=${draft?.adoptDefaultCanvas} busy=$working " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} generation=${generation.get()} " +
        "shown=$shownGeneration nativeSourceUnavailable=${nativeSourceUnavailable || review?.nativeSourceUnavailable == true} " +
        "restore=$restoreFailure message=$message"

    fun updateEnabled() { if (blocked()) pause(); bind() }
    fun resume() { if (active && !working && !blocked()) start() }
    fun pause() {
        generation.incrementAndGet()
        previewJob?.cancel()
        shownGeneration = null
        frameReceipt = null
        clearImage()
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); previewJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }
    fun leave() = afterDiscard { pause(); onBack(edit) }

    private fun token() = EditorWidgetToken(edit.project.id, edit.revision, selectedId, widgetGeneration)
    private fun clip() = edit.project.sequence.clips.first { it.id == selectedId }
    private fun acceptedCandidate() = VisualInspectorCandidate(token(),
        edit.project.sequence.canvas ?: CanvasVisual(), clip().visual, edit.project.sequence.canvas != null)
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
        val canvasMissing = edit.project.sequence.canvas == null
        val accepted = acceptedCandidate()
        val receipt = review
        val candidateFrame = shownGeneration != null && shownGeneration == generation.get()
        val exactReview = receipt != null && proposed?.matches(receipt) == true
        val status = when {
            restoreFailure != null -> activity.getString(R.string.selected_picture_restore_failed, restoreFailure)
            working -> activity.getString(R.string.selected_picture_working)
            stale -> message ?: activity.getString(R.string.selected_picture_stale)
            canvasMissing && proposed?.adoptDefaultCanvas != true ->
                message ?: activity.getString(R.string.selected_picture_canvas_consent)
            else -> message
        }
        view.bind(SelectedPictureEditorUiState(
            edit = edit,
            inspector = VisualInspectorUiState(
                token = proposed?.candidate?.token ?: accepted.token,
                canvas = accepted.canvas,
                clip = accepted.clip,
                orientedSourceWidth = sourceWidth,
                orientedSourceHeight = sourceHeight,
                canEditVisuals = restoreFailure == null,
                saveState = when {
                    working || blocked() -> EditorWidgetSaveState.SAVING
                    stale -> EditorWidgetSaveState.STALE
                    proposed?.submitted == true -> EditorWidgetSaveState.FAILED
                    proposed != null -> EditorWidgetSaveState.DRAFT
                    else -> EditorWidgetSaveState.SAVED
                },
                candidate = proposed?.candidate ?: accepted,
                rawValues = proposed?.rawValues.orEmpty(),
                explicitCanvas = accepted.explicitCanvas,
                canChangeValues = proposed?.submitted != true,
                message = if (proposed?.submitted == true) activity.getString(R.string.selected_picture_pending) else null,
            ),
            hasDraft = hasDraft(), busy = working, blocked = blocked(),
            canReview = !working && !blocked() && proposed?.hasValidRawValues == true && restoreFailure == null,
            canApply = !working && !blocked() && exactReview && receipt?.canApply == true &&
                (receipt.alreadyAccepted || candidateFrame),
            submitted = proposed?.submitted == true, message = status, frameReceipt = frameReceipt,
        ))
    }

    private fun canEdit(incoming: EditorWidgetToken) = active && !working && !blocked() &&
        restoreFailure == null && draft?.submitted != true && incoming == token()

    private fun candidateChanged(value: VisualInspectorCandidate) {
        if (!canEdit(value.token)) return
        val base = acceptedCandidate()
        check(value.canvas == base.canvas && value.explicitCanvas == base.explicitCanvas) {
            "Selected picture editing cannot change the global canvas."
        }
        val previous = draft
        draft = SelectedPictureDraft(value, previous?.operationId ?: UUID.randomUUID().toString(),
            previous?.rawValues.orEmpty(), adoptDefaultCanvas = previous?.adoptDefaultCanvas == true)
        changed()
    }

    private fun rawChanged(incoming: EditorWidgetToken, raw: Map<VisualNumericField, String>) {
        if (!canEdit(incoming)) return
        val previous = draft
        draft = SelectedPictureDraft(previous?.candidate ?: acceptedCandidate(),
            previous?.operationId ?: UUID.randomUUID().toString(), raw.toMap(),
            adoptDefaultCanvas = previous?.adoptDefaultCanvas == true)
        changed()
    }

    private fun changed() {
        pause()
        review = null
        nativeSourceUnavailable = false
        message = activity.getString(R.string.selected_picture_draft)
        // Numeric callbacks precede the inspector's own validation; rebind after that pass, not inside it.
        view.post {
            if (active && !working) {
                bind()
                if (sourceWidth <= 0 || sourceHeight <= 0) refreshDraftGeometry()
            }
        }
    }

    private fun refreshDraftGeometry(reviewWhenReady: Boolean = false) {
        if (!active || working || blocked()) return
        val previous = previewJob
        previous?.cancel()
        val baseline = edit
        val request = generation.get()
        previewJob = activity.lifecycleScope.launch {
            try {
                previous?.cancelAndJoin()
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(baseline.project, baseline.revision,
                            isCancelled = { !active || generation.get() != request })
                    }
                }
                if (!active || generation.get() != request || edit != baseline || draft == null) return@launch
                val source = plan.sources.first { it.sourceId == clip().sourceId }
                val sideways = source.rotationDegrees in setOf(90, 270)
                sourceWidth = if (sideways) source.height else source.width
                sourceHeight = if (sideways) source.width else source.height
                bind()
                val proposed = draft
                val parsed = view.inspector.currentCandidate
                if (proposed != null && !proposed.isStale(edit) && view.inspector.hasValidCandidate && parsed != null) {
                    draft = proposed.copy(candidate = parsed)
                    bind()
                }
                if (reviewWhenReady && draft?.hasValidRawValues == true) reviewDraft()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (active && generation.get() == request) {
                    message = activity.getString(R.string.selected_picture_source_unavailable,
                        error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private fun reviewDraft() {
        val proposal = draft ?: return
        if (!active || working || blocked() || restoreFailure != null || !proposal.hasValidRawValues) return
        if (edit.project.sequence.canvas == null && !proposal.adoptDefaultCanvas) {
            if (dialog?.isShowing == true) return
            dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.editor_ui_review_canvas)
                .setMessage(R.string.editor_ui_default_visual_canvas)
                .setNegativeButton(R.string.editor_ui_keep_editing, null)
                .setPositiveButton(R.string.editor_ui_apply_visuals) { _, _ ->
                    if (active && !working && !blocked() && draft == proposal) {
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
                    editor.reviewSelectedPicture(proposal.candidate.token.projectId,
                        proposal.candidate.token.revision, proposal.operationId,
                        requireNotNull(proposal.candidate.token.selectedClipId), proposal.candidate.clip,
                        adoptDefaultCanvas = proposal.adoptDefaultCanvas,
                        isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            review = checked
            nativeSourceUnavailable = checked.nativeSourceUnavailable
            message = if (checked.nativeSourceUnavailable)
                activity.getString(R.string.selected_picture_source_unavailable, checked.receiptText)
            else checked.receiptText
            if (checked.alreadyAccepted) {
                message = activity.getString(R.string.selected_picture_saved_receipt)
                // Receipt reconciliation must finish before any source/native preview, even after a lost acknowledgement.
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSelectedPicture(checked) }
                }
                if (!active) return@work
                adopt(saved)
                message = activity.getString(if (proposal.adoptDefaultCanvas) R.string.selected_picture_saved_canvas
                    else R.string.selected_picture_saved)
            } else if (checked.canApply && checked.plan != null && checked.frameIndex != null) {
                capture(checked.plan, checked.frameIndex, proposal)
            }
        }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || blocked() || !proposal.matches(checked) || !checked.canApply ||
            (!checked.alreadyAccepted && shownGeneration != generation.get()) || !view.inspector.hasValidCandidate) return
        draft = proposal.copy(submitted = true)
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitSelectedPicture(checked) }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(if (proposal.adoptDefaultCanvas) R.string.selected_picture_saved_canvas
                else R.string.selected_picture_saved)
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
            message = activity.getString(R.string.selected_picture_saved)
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!active || working || blocked()) return
        if (!hasDraft()) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.selected_picture_discard_question)
            .setNegativeButton(R.string.selected_picture_keep, null)
            .setPositiveButton(R.string.selected_picture_discard) { _, _ ->
                pause()
                working = true
                bind()
                workJob = activity.lifecycleScope.launch {
                    var discarded = false
                    try {
                        // Apply may have reached disk before acknowledgement failed; Discard never rolls that saved edit back.
                        val saved = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                        if (!active) return@launch
                        adopt(saved)
                        message = null
                        discarded = true
                    } catch (error: Exception) {
                        message = activity.getString(R.string.selected_picture_failure, error.message ?: error.javaClass.simpleName)
                    } finally {
                        working = false
                        bind()
                    }
                    if (active && discarded) action()
                }
            }.show()
    }

    private fun adopt(saved: ProjectEditState) {
        edit = saved
        selectedId = requireNotNull(saved.selectedClipId)
        widgetGeneration++
        draft = null
        review = null
        recoveryPayload = null
        restoreFailure = null
        nativeSourceUnavailable = false
        shownGeneration = null
        frameReceipt = null
        onState(saved)
    }

    private fun refresh() {
        if (!active || working || blocked() || hasDraft()) { bind(); return }
        pause()
        val baseline = edit
        val request = generation.get()
        previewJob = activity.lifecycleScope.launch {
            try {
                val plan = withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        SequenceRenderPlanner(activity).plan(baseline.project, baseline.revision,
                            isCancelled = { !active || generation.get() != request })
                    }
                }
                if (!active || generation.get() != request || edit != baseline || hasDraft()) return@launch
                capture(plan, requireSelectedPictureFrame(plan, selectedId), proposal = null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active && generation.get() == request) {
                    message = activity.getString(R.string.selected_picture_source_unavailable,
                        error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, index: Int, proposal: SelectedPictureDraft?) {
        val request = generation.get()
        val chosen = proposal?.candidate?.token?.selectedClipId ?: selectedId
        val scheduled = plan.schedule.frame(index)
        val planClip = plan.project.sequence.clips.first { it.id == chosen }
        check(scheduled.clipId == chosen && scheduled.projectTimeUs in planClip.projectStartUs until planClip.projectEndUs)
        val source = plan.sources.first { it.sourceId == planClip.sourceId }
        val sideways = source.rotationDegrees in setOf(90, 270)
        sourceWidth = if (sideways) source.height else source.width
        sourceHeight = if (sideways) source.width else source.height
        val transfer = AtomicReference<Bitmap?>()
        try {
            val captured = try {
                withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                            isCancelled = { !active || generation.get() != request }).also { transfer.set(it.bitmap) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                nativeSourceUnavailable = true
                throw error
            }
            if (!active || generation.get() != request || draft != proposal ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                activity.getString(R.string.selected_picture_stale)
            }
            check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            if (proposal != null) {
                val checked = requireNotNull(review)
                check(proposal.matches(checked) && checked.plan == plan &&
                    plan.projectRevision == Math.addExact(proposal.candidate.token.revision, 1))
            } else check(plan.project == edit.project && plan.projectRevision == edit.revision)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(if (proposal == null) R.string.selected_picture_frame
                else R.string.selected_picture_candidate_frame, index + 1,
                EditorTimeDisplay.tenths(scheduled.projectTimeUs).toPlainString(),
                EditorTimeDisplay.tenths(scheduled.sourceTimeUs).toPlainString())
            bind()
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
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
                    shownGeneration = null
                    frameReceipt = null
                    message = activity.getString(if (nativeSourceUnavailable) R.string.selected_picture_source_unavailable
                        else R.string.selected_picture_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoPicture", "Picture proposal retained: ${diagnostics()}", error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(saved: Bundle?) {
        if (saved == null || !saved.getBoolean("selectedPictureEditorOpen")) return
        if (!saved.containsKey("selectedPictureVisual") && !saved.containsKey("selectedPictureOperationId")) return
        recoveryPayload = Bundle(saved)
        try {
            val projectId = requireNotNull(saved.getString("selectedPictureProjectId"))
            require(projectId == edit.project.id) { "Recovered picture belongs to another project." }
            require(saved.containsKey("selectedPictureExpectedRevision")) { "Recovered picture revision is missing." }
            val revision = saved.getLong("selectedPictureExpectedRevision")
            require(revision >= 0)
            val clipId = requireNotNull(saved.getString("selectedPictureClipId"))
            requireStableId(clipId)
            val operation = requireNotNull(saved.getString("selectedPictureOperationId"))
            require(operation.isNotBlank())
            val raw = saved.getBundle("selectedPictureRaw") ?: Bundle()
            val values = raw.keySet().associate { VisualNumericField.valueOf(it) to requireNotNull(raw.getString(it)) }
            val canvas = VisualProjectJson.decodeCanvas(JSONObject(requireNotNull(saved.getString("selectedPictureCanvas"))))
            val visual = VisualProjectJson.decodeVisual(JSONObject(requireNotNull(saved.getString("selectedPictureVisual"))))
            draft = SelectedPictureDraft(
                VisualInspectorCandidate(EditorWidgetToken(projectId, revision, clipId, widgetGeneration), canvas, visual,
                    saved.getBoolean("selectedPictureExplicitCanvas")),
                operation, values, saved.getBoolean("selectedPictureSubmitted"),
                saved.getBoolean("selectedPictureAdoptDefaultCanvas"),
            )
            message = activity.getString(if (draft?.isStale(edit) == true) R.string.selected_picture_stale
                else R.string.selected_picture_draft)
        } catch (error: Exception) {
            restoreFailure = error.message ?: error.javaClass.simpleName
        }
    }
}
