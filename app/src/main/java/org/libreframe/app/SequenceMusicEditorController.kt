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

internal data class SequenceMusicDraft(
    val raw: EditorAudioDraft,
    val operationId: String,
    val submitted: Boolean = false,
) {
    fun change() = raw.change(musicOnly = true)
    fun matches(review: AudioReview): Boolean = raw.token.projectId == review.projectId &&
        raw.token.revision == review.expectedRevision && operationId == review.operationId &&
        runCatching { change() == review.change }.getOrDefault(false)
    fun isStale(edit: ProjectEditState): Boolean = raw.token.projectId != edit.project.id ||
        raw.token.revision != edit.revision || raw.token.selectedClipId != edit.selectedClipId
    fun toBundle() = Bundle().apply {
        putBundle("raw", raw.toBundle())
        putString("operation", operationId)
        putBoolean("submitted", submitted)
    }

    companion object {
        @Suppress("DEPRECATION")
        fun restore(saved: Bundle, current: EditorWidgetToken): SequenceMusicDraft {
            require(saved.get("raw") is Bundle && saved.get("operation") is String &&
                saved.get("submitted") is Boolean) { "Recovered project-music transaction is malformed." }
            val bundle = requireNotNull(saved.getBundle("raw"))
            require(bundle.get("revision") is Long && bundle.get("generation") is Long &&
                bundle.get("muted") is Boolean && bundle.get("remove") is Boolean &&
                bundle.get("exact") is Boolean) { "Recovered project-music fields are malformed." }
            val raw = EditorAudioDraft.restore(bundle, current)
            require(raw.token.projectId == current.projectId && raw.token.revision >= 0)
            raw.token.selectedClipId?.let(::requireStableId)
            val operation = requireNotNull(saved.getString("operation")).also { require(it.isNotBlank()) }
            return SequenceMusicDraft(raw, operation, saved.getBoolean("submitted"))
        }
    }
}

internal data class MusicFramePresentation(
    val token: EditorWidgetToken, val operationId: String?, val actualProjectTimeUs: Long,
)

internal class SequenceMusicEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: SequenceMusicEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    private val onPicker: (MusicPickerPurpose, Int) -> Unit,
    private val onRetryAccess: () -> Unit,
    private val onDiscardSelection: () -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var musicSlot = restored?.getInt("sequenceMusicSlot", 0)
        ?: editor.session.pendingMusic?.context?.slot ?: editor.session.musicPicker?.slot ?: 0
    private var widgetGeneration = restored?.getLong("sequenceMusicGeneration") ?: 0L
    private var draft: SequenceMusicDraft? = null
    private var review: AudioReview? = null
    private var reviewedGeneration: Long? = null
    private var shownGeneration: Long? = null
    private var selectionRequest: String? = restored?.getString("sequenceMusicSelection")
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
    private var listenJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    val isBusy: Boolean get() = working

    init {
        restore(restored)
        mergeSelection()
        view.audioEditor.onDraftChanged = ::rawChanged
        view.audioEditor.onReviewRequested = { raw -> rawChanged(raw); reviewDraft() }
        view.audioEditor.onApplyRequested = ::apply
        view.audioEditor.onCancelRequested = { afterDiscard { refresh() } }
        view.audioEditor.onPickerRequested = { purpose ->
            if (!working && !blocked() && draft?.submitted != true) {
                retainRaw()
                pause()
                onPicker(purpose, musicSlot)
            }
        }
        view.audioEditor.onLaneRequested = { slot ->
            if (slot != musicSlot && editor.session.pendingMusic == null && editor.session.musicPicker == null)
                afterDiscard {
                    pause()
                    musicSlot = slot
                    message = null
                    bind()
                    refresh()
                }
        }
        view.audioEditor.onRetryAccessRequested = { if (!working && !blocked(allowMusicPicker = true)) { pause(); onRetryAccess() } }
        view.audioEditor.onDiscardSelectionRequested = {
            if (!working && !blocked(allowMusicPicker = true)) {
                if (editor.session.musicPicker != null) { pause(); onDiscardSelection() }
                else afterDiscard { refresh() }
            }
        }
        view.audioEditor.onListenRequested = ::listen
        view.audioEditor.onStopRequested = { pause(); bind() }
        view.onHistory = ::history
        view.onBack = ::leave
        view.onDiscard = { afterDiscard { refresh() } }
        bind()
        view.audioEditor.restoreFocus()
    }

    fun start() {
        if (restoreFailure != null || blocked() ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { bind(); return }
        mergeSelection()
        val proposal = draft
        if (proposal != null && !proposal.raw.isComposing && runCatching { proposal.change() }.isSuccess &&
            (proposal.submitted || !proposal.isStale(edit)) && (proposal.submitted || pendingMessage() == null)) reviewDraft()
        else if (proposal == null) refresh() else bind()
    }

    fun capture() = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("sequenceMusicEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putLong("sequenceMusicGeneration", widgetGeneration)
        putInt("sequenceMusicSlot", musicSlot)
        putString("sequenceMusicSelection", selectionRequest)
        if (restoreFailure == null) {
            retainRaw()
            draft?.let { putBundle("sequenceMusicDraft", it.toBundle()) }
        }
    }

    fun diagnostics() = "projectMusic revision=${edit.revision} selected=${edit.selectedClipId} musicSlot=$musicSlot " +
        "draftRevision=${draft?.raw?.token?.revision} operation=${draft?.operationId} submitted=${draft?.submitted} " +
        "busy=$working review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} " +
        "generation=${generation.get()} reviewed=$reviewedGeneration shown=$shownGeneration restore=$restoreFailure message=$message"
    fun updateEnabled() { if (blocked()) pause(); bind() }
    fun selectionDiscarded() { adopt(edit); message = null }
    fun resume() { if (active && !working && !blocked()) start() }
    fun pause() {
        generation.incrementAndGet()
        previewJob?.cancel()
        listenJob?.cancel()
        editor.stopAudioAudition()
        reviewedGeneration = null
        shownGeneration = null
        frameReceipt = null
        clearImage()
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); previewJob?.cancelAndJoin(); listenJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }
    fun leave() = afterDiscard { pause(); onBack(edit) }

    private fun token() = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, widgetGeneration)
    private fun hasDraft() = draft != null || restoreFailure != null || editor.session.pendingMusic != null
    private fun blocked(allowMusicPicker: Boolean = false) = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null && !(allowMusicPicker && editor.session.picker == Picker.MUSIC) || editor.session.relink != null ||
        editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.renderApproval != null || editor.session.exportApproval != null ||
        editor.session.hasSubtitleWork || editor.session.subtitleApproval != null
    private fun pendingMessage(): String? {
        val pending = editor.session.pendingMusic
        return when {
            editor.session.musicPicker != null -> activity.getString(R.string.sequence_music_picker_pending)
            pending != null && (pending.context.projectId != edit.project.id ||
                pending.context.expectedRevision != edit.revision || pending.source == null) ->
                activity.getString(R.string.sequence_music_access)
            else -> null
        }
    }

    private fun bind() {
        if (!active) return
        val proposal = draft
        val stale = proposal?.isStale(edit) == true
        val checked = review
        val exact = checked != null && proposal?.matches(checked) == true &&
            proposal.raw.token == token() && reviewedGeneration == generation.get()
        val idle = !working && !blocked()
        val status = when {
            restoreFailure != null -> activity.getString(R.string.sequence_music_restore_failed, restoreFailure)
            working -> activity.getString(R.string.sequence_music_working)
            stale -> activity.getString(R.string.sequence_music_stale)
            proposal?.submitted == true && message == null -> activity.getString(R.string.sequence_music_pending)
            else -> message
        }
        val saveState = when {
            working -> EditorWidgetSaveState.SAVING
            proposal?.submitted == true || failed || restoreFailure != null -> EditorWidgetSaveState.FAILED
            stale -> EditorWidgetSaveState.STALE
            proposal != null -> EditorWidgetSaveState.DRAFT
            else -> EditorWidgetSaveState.SAVED
        }
        val audition = editor.audioAuditionState.value
        view.bind(AudioEditorUiState(token(), edit.project, proposal?.raw, saveState,
            enabled = !working && !blocked(allowMusicPicker = true) && restoreFailure == null, message = status, receipt = checked?.receiptText,
            analysisSummary = checked?.analysis?.let { analysis ->
                (if (analysis.hasClipping) "Whole-mix clipping detected. Saving is allowed; Listen and Export are blocked.\n"
                else "Whole mix · base, PiP and both imported audio lanes\n") +
                    analysis.channelPeaks.joinToString("\n") { EditorAudioPeakDisplay.summary(it) }
            } ?: checked?.diagnostics?.joinToString("\n"),
            canApply = idle && exact && checked?.canApply == true && shownGeneration == generation.get(),
            canListen = idle && exact && checked?.canAudition == true,
            auditionPlaying = audition.phase != AudioAuditionPhase.CLOSED,
            auditionMessage = "${audition.phase.name.lowercase()} · " +
                EditorTimeDisplay.tenths(audition.projectPositionUs.coerceAtLeast(0)).toPlainString() + " s" +
                audition.message?.let { "\n$it" }.orEmpty(),
            pendingMusic = editor.session.pendingMusic != null || editor.session.musicPicker != null,
            pendingMusicMessage = pendingMessage().takeUnless { proposal?.submitted == true },
            reconciliationOnly = proposal?.submitted == true || stale,
            musicSlot = musicSlot.takeIf { it in 0..1 } ?: 0),
            edit, hasDraft(), working, blocked(), status, frameReceipt, restoreFailure != null)
    }

    private fun retainRaw() {
        val proposal = draft ?: return
        val raw = view.audioEditor.captureRawDraft() ?: return
        if (proposal.raw.sameContent(raw)) draft = proposal.copy(raw = raw)
    }

    private fun rawChanged(raw: EditorAudioDraft) {
        if (!active || working || blocked() || restoreFailure != null || draft?.submitted == true ||
            raw.token != token() || raw.musicSlot != musicSlot) return
        val previous = draft
        if (previous != null && previous.raw.sameContent(raw)) { draft = previous.copy(raw = raw); return }
        draft = SequenceMusicDraft(raw, UUID.randomUUID().toString())
        pause()
        review = null
        failed = false
        message = activity.getString(R.string.sequence_music_draft)
        view.post { if (active && !working) bind() }
    }

    private fun mergeSelection() {
        val pending = editor.session.pendingMusic ?: return
        val source = pending.source ?: return
        if (pending.context.projectId != edit.project.id || pending.context.expectedRevision != edit.revision ||
            selectionRequest == pending.context.requestId || draft?.submitted == true || restoreFailure != null) return
        if (draft != null && draft?.raw?.musicSlot != pending.context.slot) {
            message = "The pending audio belongs to another lane. The raw proposal was retained without retargeting it."
            return
        }
        musicSlot = pending.context.slot
        val raw = draft?.raw ?: EditorAudioDraft.from(token(), edit.project, musicSlot)
        draft = SequenceMusicDraft(raw.withMusic(
            ProjectSource(pending.sourceId, source.uri, source.displayName, source.durationUs),
            pending.trackId, edit.project.outputDurationUs), UUID.randomUUID().toString())
        selectionRequest = pending.context.requestId
    }

    private fun reviewDraft() {
        if (!active || working || blocked() || restoreFailure != null ||
            pendingMessage() != null && draft?.submitted != true) return
        val proposal = draft ?: EditorAudioDraft.from(token(), edit.project, musicSlot).takeIf { it.hasMusic }?.let {
            SequenceMusicDraft(it, UUID.randomUUID().toString()).also { draft = it }
        } ?: return
        if (proposal.raw.isComposing || proposal.isStale(edit) && !proposal.submitted) { bind(); return }
        val change = try { proposal.change() } catch (error: Exception) {
            failed = true; message = activity.getString(R.string.sequence_music_failure, error.message); bind(); return
        }
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewSequenceMusic(proposal.raw.token.projectId, proposal.raw.token.revision,
                        proposal.operationId, change) { !active || generation.get() != request }
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked)) { "The music review does not match the retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).joinToString("\n")
            if (checked.alreadyAccepted) {
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitSequenceMusic(checked) }
                }
                if (active) { adopt(saved); message = activity.getString(R.string.sequence_music_saved) }
            } else {
                check(proposal.raw.token == token()) { activity.getString(R.string.sequence_music_stale) }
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
                nativeMutex.withLock { editor.commitSequenceMusic(checked) }
            }
            if (active) {
                adopt(saved)
                message = (listOf(activity.getString(R.string.sequence_music_saved)) + checked.diagnostics).joinToString("\n")
            }
        }
    }

    private fun listen() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || blocked() || !proposal.matches(checked) || proposal.raw.token != token() ||
            !checked.canAudition || reviewedGeneration != generation.get()) return
        val previous = previewJob
        val request = generation.get()
        listenJob?.cancel()
        editor.stopAudioAudition()
        listenJob = activity.lifecycleScope.launch {
            fun current() = active && generation.get() == request && draft == proposal &&
                !blocked() && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            try {
                previous?.cancelAndJoin()
                awaitAudioClosed()
                if (!current()) return@launch
                if (shownGeneration != request) capture(requireNotNull(checked.plan), proposal)
                if (!current() || shownGeneration != request) return@launch
                withContext(Dispatchers.IO) {
                    nativeMutex.withLock { editor.listenAudio(checked, isCancelled = { !current() }) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (current()) { message = activity.getString(R.string.sequence_music_failure, error.message); bind() }
            }
        }
    }

    private fun history(redo: Boolean) = afterDiscard {
        work {
            val saved = withContext(Dispatchers.IO + NonCancellable) {
                nativeMutex.withLock { editor.applySegmentHistory(edit.project.id, edit.revision, UUID.randomUUID().toString(), redo) }
            }
            if (active) adopt(saved)
        }
    }

    private fun afterDiscard(action: () -> Unit) {
        if (!active || working || blocked()) return
        if (!hasDraft()) { action(); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.sequence_music_discard_question)
            .setNegativeButton(R.string.editor_ui_keep_editing, null)
            .setPositiveButton(R.string.editor_audio_cancel) { _, _ ->
                if (editor.session.pendingMusic != null) { pause(); onDiscardSelection(); return@setPositiveButton }
                work {
                    val saved = withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) }
                    if (active) { adopt(saved); message = null; action() }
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
        selectionRequest = null
        failed = false
        reviewedGeneration = null
        shownGeneration = null
        frameReceipt = null
        onState(saved)
    }

    private fun refresh() {
        if (!active || working || blocked() || hasDraft() ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { bind(); return }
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
                    message = activity.getString(R.string.sequence_music_failure, error.message); bind()
                }
            }
        }
    }

    private suspend fun capture(plan: SequenceRenderPlan, proposal: SequenceMusicDraft?) {
        val request = generation.get()
        val musicStart = (if (musicSlot == 0) plan.project.sequence.musicTrack else plan.project.sequence.secondMusicTrack)
            ?.projectStartUs ?: 0
        val index = (0 until plan.schedule.frameCount).firstOrNull {
            plan.schedule.frame(it).projectTimeUs >= musicStart
        } ?: 0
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
                activity.getString(R.string.sequence_music_stale)
            }
            check(captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - scheduled.projectTimeUs) <= 1)
            if (proposal != null) {
                val checked = requireNotNull(review)
                check(proposal.matches(checked) && checked.plan == plan && checked.candidate == plan.project)
            } else check(plan.project == edit.project && plan.projectRevision == edit.revision)
            clearImage()
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            view.image.setTag(R.id.sequence_music_presentation,
                MusicFramePresentation(token(), proposal?.operationId, captured.actualPresentationTimeUs))
            shownGeneration = request
            frameReceipt = plan.transitionFrameDescription(index) ?: activity.getString(R.string.sequence_music_frame, index + 1,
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
            released.message ?: "Stop the previous audio owner before refreshing the still."
        }
    }
    private fun clearImage() {
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
    }
    private fun work(action: suspend () -> Unit) {
        val previous = previewJob
        val previousListen = listenJob
        pause()
        working = true
        failed = false
        bind()
        workJob = activity.lifecycleScope.launch {
            try {
                previous?.cancelAndJoin()
                previousListen?.cancelAndJoin()
                awaitAudioClosed()
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (active) {
                    failed = true
                    message = activity.getString(R.string.sequence_music_failure, error.message ?: error.javaClass.simpleName)
                    Log.e("CortoMusic", "Project-music proposal retained: ${diagnostics()}", error)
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
        if (saved == null || !saved.getBoolean("sequenceMusicEditorOpen")) return
        recoveryPayload = Bundle(saved)
        try {
            require(!saved.containsKey("sequenceMusicSlot") || saved.get("sequenceMusicSlot") is Int) {
                "Recovered imported audio lane is malformed."
            }
            require(musicSlot in 0..1) { "Recovered imported audio lane is invalid." }
            if (saved.containsKey("sequenceMusicDraft")) {
                require(saved.get("sequenceMusicDraft") is Bundle) { "Recovered project-music proposal is malformed." }
                draft = SequenceMusicDraft.restore(requireNotNull(saved.getBundle("sequenceMusicDraft")), token())
                require(draft?.raw?.musicSlot == musicSlot) { "Recovered raw audio belongs to another lane." }
            }
            val pendingSlot = editor.session.pendingMusic?.context?.slot ?: editor.session.musicPicker?.slot
            require(pendingSlot == null || pendingSlot == musicSlot) { "Recovered picker belongs to another imported audio lane." }
            recoveryPayload = null
        } catch (error: Exception) { restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
