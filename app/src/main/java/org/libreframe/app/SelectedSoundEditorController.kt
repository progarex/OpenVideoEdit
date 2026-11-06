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

internal data class SelectedSoundDraft(
    val token: EditorWidgetToken,
    val audio: ClipAudio,
    val operationId: String,
    val rawGain: String? = null,
    val submitted: Boolean = false,
) {
    val hasValidRawValue: Boolean get() = rawGain == null || selectedSoundGain(rawGain) == audio.gainMilliDb

    fun matches(review: AudioReview): Boolean = token.projectId == review.projectId &&
        token.revision == review.expectedRevision && operationId == review.operationId &&
        token.selectedClipId != null && review.change == AudioChange(mapOf(token.selectedClipId to audio))

    fun isStale(edit: ProjectEditState): Boolean = token.projectId != edit.project.id ||
        token.revision != edit.revision || token.selectedClipId != edit.selectedClipId
}

internal class SelectedSoundEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SelectedSoundEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var selectedId = requireNotNull(initial.selectedClipId)
    private var widgetGeneration = restored?.getLong("selectedSoundGeneration") ?: 0L
    private var draft: SelectedSoundDraft? = null
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var review: AudioReview? = null
    private var reviewedGeneration: Long? = null
    private var shownGeneration: Long? = null
    private var frameReceipt: String? = null
    private var message: String? = null
    private var working = false
    private var preparingAudio = false
    private var active = true
    private var bitmap: Bitmap? = null
    private var previewJob: Job? = null
    private var workJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    private val audioCollector: Job
    val isBusy: Boolean get() = working

    init {
        restore(restored)
        view.onAudioChanged = ::audioChanged
        view.onReset = {
            if (canEdit()) {
                draft = (draft ?: newDraft()).copy(audio = ClipAudio(), rawGain = null)
                changed()
            }
        }
        view.onRawGainChanged = ::rawChanged
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onDiscard = { afterDiscard { refresh() } }
        view.onHistory = ::history
        view.onListen = ::listen
        view.onStop = ::stopListening
        view.onBack = ::leave
        audioCollector = activity.lifecycleScope.launch { editor.audioAuditionState.collect { bind() } }
        bind()
        view.setExactExpanded(restored?.getBoolean("selectedSoundExact") == true || draft?.rawGain != null)
    }

    fun start() {
        if (restoreFailure != null || blocked()) { bind(); return }
        if (draft != null) {
            if (draft?.hasValidRawValue == true) reviewDraft() else bind()
        } else refresh()
    }

    fun capture(): Bundle = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("selectedSoundEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putLong("selectedSoundGeneration", widgetGeneration)
        putBoolean("selectedSoundExact", view.exactExpanded)
        if (restoreFailure == null) draft?.let { value ->
            putString("selectedSoundProjectId", value.token.projectId)
            putLong("selectedSoundExpectedRevision", value.token.revision)
            putString("selectedSoundClipId", value.token.selectedClipId)
            putString("selectedSoundOperationId", value.operationId)
            putBoolean("selectedSoundMuted", value.audio.muted)
            putInt("selectedSoundGainMilliDb", value.audio.gainMilliDb)
            value.rawGain?.let { putString("selectedSoundRawGain", it) }
            putBoolean("selectedSoundSubmitted", value.submitted)
        }
    }

    fun diagnostics(): String = "sound revision=${edit.revision} selected=${edit.selectedClipId} " +
        "draftRevision=${draft?.token?.revision} draftSelected=${draft?.token?.selectedClipId} " +
        "operation=${draft?.operationId} submitted=${draft?.submitted} busy=$working preparingAudio=$preparingAudio " +
        "review=${review?.canApply} audition=${review?.canAudition} clipping=${review?.analysis?.hasClipping} " +
        "alreadyAccepted=${review?.alreadyAccepted} generation=${generation.get()} reviewed=$reviewedGeneration " +
        "shown=$shownGeneration phase=${editor.audioAuditionState.value.phase} restore=$restoreFailure message=$message"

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
    suspend fun awaitPreviewStopped() {
        pause()
        previewJob?.cancelAndJoin()
        awaitAudioClosed()
    }
    fun close() {
        active = false
        pause()
        workJob?.cancel()
        audioCollector.cancel()
        dialog?.dismiss()
    }
    fun leave() = afterDiscard { pause(); onBack(edit) }

    private fun token() = EditorWidgetToken(edit.project.id, edit.revision, selectedId, widgetGeneration)
    private fun acceptedAudio() = edit.project.sequence.clips.first { it.id == selectedId }.audio
    private fun newDraft() = SelectedSoundDraft(token(), acceptedAudio(), UUID.randomUUID().toString())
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
            proposed.token == token() && reviewedGeneration == generation.get()
        val status = when {
            restoreFailure != null -> activity.getString(R.string.selected_sound_restore_failed, restoreFailure)
            working -> activity.getString(R.string.selected_sound_working)
            stale -> message ?: activity.getString(R.string.selected_sound_stale)
            proposed?.submitted == true && message == null -> activity.getString(R.string.selected_sound_pending)
            else -> message
        }
        val idle = !working && !blocked()
        val audition = editor.audioAuditionState.value
        view.bind(SelectedSoundEditorUiState(
            edit = edit, audio = proposed?.audio ?: acceptedAudio(), rawGain = proposed?.rawGain,
            hasDraft = hasDraft(), canEdit = idle && !stale && restoreFailure == null && proposed?.submitted != true,
            busy = working, blocked = blocked(), canReview = idle && restoreFailure == null &&
                (proposed == null || proposed.hasValidRawValue),
            canApply = idle && exact && checked?.canApply == true && shownGeneration == generation.get(),
            canListen = idle && exact && checked?.canAudition == true && shownGeneration == generation.get() &&
                audition.phase == AudioAuditionPhase.CLOSED,
            submitted = proposed?.submitted == true, message = status, frameReceipt = frameReceipt, audition = audition,
        ))
    }

    private fun canEdit() = active && !working && !blocked() && restoreFailure == null &&
        draft?.submitted != true && draft?.isStale(edit) != true

    private fun audioChanged(audio: ClipAudio) {
        if (!canEdit()) return
        val previous = draft ?: newDraft()
        draft = previous.copy(audio = audio,
            rawGain = previous.rawGain.takeIf { audio.gainMilliDb == previous.audio.gainMilliDb })
        changed()
    }

    private fun rawChanged(raw: String) {
        if (!canEdit()) return
        val previous = draft ?: newDraft()
        val gain = selectedSoundGain(raw)
        draft = previous.copy(audio = gain?.let { previous.audio.copy(gainMilliDb = it) } ?: previous.audio, rawGain = raw)
        changed()
    }

    private fun changed() {
        pause()
        review = null
        message = activity.getString(R.string.selected_sound_draft)
        view.post { if (active && !working) bind() }
    }

    private fun reviewDraft() {
        if (!active || working || blocked() || restoreFailure != null) return
        val proposal = draft ?: newDraft().also { draft = it }
        if (!proposal.hasValidRawValue) return
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSelectedSound(proposal.token.projectId, proposal.token.revision,
                        proposal.operationId, requireNotNull(proposal.token.selectedClipId), proposal.audio,
                        isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The sound review does not match the retained proposal." }
            review = checked
            message = listOf(checked.receiptText, checked.diagnostics.joinToString("\n")).filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                message = activity.getString(R.string.selected_sound_saved_receipt)
                // Reconcile the accepted receipt before any source access, even if acknowledgement previously failed.
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSelectedSound(checked) }
                }
                if (!active) return@work
                adopt(saved)
                message = activity.getString(R.string.selected_sound_saved)
            } else {
                check(proposal.token == token()) { activity.getString(R.string.selected_sound_stale) }
                reviewedGeneration = request
                val plan = checked.plan
                if (plan != null) {
                    if (checked.analysis?.outputChannels == 0) message += "\n" + activity.getString(R.string.selected_sound_no_audio)
                    try { capture(plan, proposal) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        message += "\n" + activity.getString(R.string.selected_sound_source_unavailable,
                            error.message ?: error.javaClass.simpleName)
                    }
                }
            }
        }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || blocked() || !proposal.hasValidRawValue || !proposal.matches(checked) ||
            proposal.token != token() || !checked.canApply || reviewedGeneration != generation.get() ||
            shownGeneration != generation.get()) return
        draft = proposal.copy(submitted = true)
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.commitSelectedSound(checked) }
            }
            if (!active) return@work
            adopt(saved)
            message = activity.getString(R.string.selected_sound_saved)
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
            message = activity.getString(R.string.selected_sound_saved)
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!active || working || blocked()) return
        if (!hasDraft()) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.selected_sound_discard_question)
            .setNegativeButton(R.string.selected_picture_keep, null)
            .setPositiveButton(R.string.selected_sound_discard) { _, _ ->
                work {
                    // Discard reloads the durable state; it never rolls back an Apply whose acknowledgement was lost.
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
        selectedId = requireNotNull(saved.selectedClipId)
        widgetGeneration++
        draft = null
        review = null
        recoveryPayload = null
        restoreFailure = null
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
                    message = activity.getString(R.string.selected_sound_source_unavailable,
                        error.message ?: error.javaClass.simpleName)
                    bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, proposal: SelectedSoundDraft?) {
        val request = generation.get()
        val chosen = proposal?.token?.selectedClipId ?: selectedId
        val index = requireSelectedPictureFrame(plan, requireNotNull(chosen))
        val scheduled = plan.schedule.frame(index)
        val planClip = plan.project.sequence.clips.first { it.id == chosen }
        check(scheduled.clipId == chosen && scheduled.projectTimeUs in planClip.projectStartUs until planClip.projectEndUs)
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
                activity.getString(R.string.selected_sound_stale)
            }
            check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            if (proposal != null) {
                val checked = requireNotNull(review)
                check(proposal.matches(checked) && checked.plan == plan && checked.candidate == plan.project &&
                    plan.projectRevision == proposal.token.revision + (if (checked.canApply) 1 else 0))
            } else check(plan.project == edit.project && plan.projectRevision == edit.revision)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(if (proposal == null) R.string.selected_sound_frame
                else R.string.selected_sound_candidate_frame, index + 1,
                EditorTimeDisplay.tenths(scheduled.projectTimeUs).toPlainString(),
                EditorTimeDisplay.tenths(scheduled.sourceTimeUs).toPlainString())
            bind()
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private fun listen() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || blocked() || !proposal.matches(checked) || proposal.token != token() ||
            !proposal.hasValidRawValue || !checked.canAudition || reviewedGeneration != generation.get() ||
            shownGeneration != generation.get() ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val request = generation.get()
        preparingAudio = true
        working = true
        bind()
        workJob = activity.lifecycleScope.launch {
            try {
                previewJob?.join()
                awaitAudioClosed()
                if (generation.get() != request || draft != proposal) return@launch
                withContext(Dispatchers.IO) {
                    nativeMutex.withLock {
                        check(editor.loadSegmentState(edit.project.id) == edit) {
                            activity.getString(R.string.selected_sound_stale)
                        }
                        if (!active || generation.get() != request) throw CancellationException("Sound preview cancelled.")
                        editor.listenAudio(checked, isCancelled = { !active || generation.get() != request })
                    }
                }
                if (generation.get() != request) editor.stopAudioAudition()
            } catch (cancelled: CancellationException) {
                editor.stopAudioAudition()
                throw cancelled
            } catch (error: Exception) {
                if (active) message = activity.getString(R.string.selected_sound_source_unavailable,
                    error.message ?: error.javaClass.simpleName)
            } finally { preparingAudio = false; working = false; bind() }
        }
    }

    private fun stopListening() {
        editor.stopAudioAudition()
        if (preparingAudio) {
            generation.incrementAndGet()
            reviewedGeneration = null
            shownGeneration = null
            frameReceipt = null
            clearImage()
            workJob?.cancel()
        }
        bind()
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
        bind()
        workJob = activity.lifecycleScope.launch {
            try {
                previous?.cancelAndJoin()
                awaitAudioClosed()
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    message = activity.getString(R.string.selected_sound_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoSound", "Sound proposal retained: ${diagnostics()}", error)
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
        if (saved == null || !saved.getBoolean("selectedSoundEditorOpen")) return
        if (!saved.containsKey("selectedSoundOperationId") && !saved.containsKey("selectedSoundGainMilliDb")) return
        recoveryPayload = Bundle(saved)
        try {
            for (field in listOf("selectedSoundProjectId", "selectedSoundClipId", "selectedSoundOperationId")) {
                require(saved.get(field) is String) { "Recovered sound identity is missing or malformed." }
            }
            require(saved.get("selectedSoundExpectedRevision") is Long &&
                saved.get("selectedSoundMuted") is Boolean && saved.get("selectedSoundGainMilliDb") is Int &&
                (!saved.containsKey("selectedSoundSubmitted") || saved.get("selectedSoundSubmitted") is Boolean) &&
                (!saved.containsKey("selectedSoundRawGain") || saved.get("selectedSoundRawGain") is String)) {
                "Recovered source sound values are missing or malformed."
            }
            val projectId = requireNotNull(saved.getString("selectedSoundProjectId"))
            require(projectId == edit.project.id) { "Recovered sound belongs to another project." }
            require(saved.containsKey("selectedSoundExpectedRevision")) { "Recovered sound revision is missing." }
            val revision = saved.getLong("selectedSoundExpectedRevision")
            require(revision >= 0)
            val clipId = requireNotNull(saved.getString("selectedSoundClipId")).also(::requireStableId)
            val operation = requireNotNull(saved.getString("selectedSoundOperationId")).also { require(it.isNotBlank()) }
            require(saved.containsKey("selectedSoundMuted") && saved.containsKey("selectedSoundGainMilliDb")) {
                "Recovered source sound values are missing."
            }
            draft = SelectedSoundDraft(EditorWidgetToken(projectId, revision, clipId, widgetGeneration),
                ClipAudio(saved.getBoolean("selectedSoundMuted"), saved.getInt("selectedSoundGainMilliDb")), operation,
                saved.getString("selectedSoundRawGain"), saved.getBoolean("selectedSoundSubmitted"))
            recoveryPayload = null
        } catch (error: Exception) {
            restoreFailure = error.message ?: error.javaClass.simpleName
        }
    }
}
