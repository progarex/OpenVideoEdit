package org.libreframe.app

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class VideoOverlayEditorController(
    private val activity: ComponentActivity,
    private val editor: EditorViewModel,
    private val view: VideoOverlayEditorView,
    initial: ProjectEditState,
    private val nativeMutex: Mutex,
    private val onState: (ProjectEditState) -> Unit,
    private val onBack: (ProjectEditState) -> Unit,
    private val onPick: (VideoOverlayPickerContext) -> Unit,
    restored: Bundle? = null,
) {
    private var edit = initial
    private var draft: VideoOverlayDraft? = null
    private var review: VideoOverlayReview? = null
    private var frameReceipt: String? = null
    private var shownGeneration: Long? = null
    private var shownPlanFingerprint: String? = null
    private var message: String? = null
    private var restoreFailure: String? = null
    private var recoveryPayload: Bundle? = null
    private var presentationTimes: List<Long>? = null
    private var sourceAudioSupported: Boolean? = null
    private var gestureBaseline: VideoOverlayDraft? = null
    private var working = false
    private var active = true
    private var bitmap: Bitmap? = null
    private var workJob: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private val generation = AtomicLong()
    private val selected get() = editor.session.pendingVideoOverlaySelection
    private val proposedSource get() = selected?.source
    private val source get() = proposedSource ?: edit.project.sources.singleOrNull { it.id == draft?.sourceId }
    val isBusy: Boolean get() = working

    init {
        val retained = editor.session.pendingVideoOverlayEdit
        if (retained != null) {
            val overlay = retained.change.overlay ?: edit.project.sequence.videoOverlay
                ?: edit.history.getOrNull(edit.cursor - 1)?.before?.sequence?.videoOverlay
            requireNotNull(overlay) { "The exact retained video overlay identity is missing." }
            draft = fromOverlay(overlay, retained.expectedRevision, retained.operationId).copy(
                removal = retained.change.overlay == null, submitted = true)
        } else adoptSelectionOrSaved()
        if (restored?.getBoolean("videoOverlayEditorOpen") == true) restore(restored)
        view.onAdd = ::choose
        view.onReview = ::reviewDraft
        view.onApply = ::apply
        view.onRemove = ::remove
        view.onBack = ::leave
        view.onGeometry = { x, y, size, alpha ->
            change { it.copy(centerX = x, centerY = y, sizeFraction = size, opacity = alpha) }
        }
        view.onPlacement = { time ->
            val count = (edit.project.outputDurationUs * 30 / 1_000_000L).toInt()
            val snapped = (0..count).map(::renderFrameTimeUs).minByOrNull { kotlin.math.abs(it - time) } ?: time
            change { it.copy(projectStartUs = snapped) }
        }
        view.onPosition = { column, row -> change {
            fun anchor(index: Int) = when (index) { 0 -> it.sizeFraction / 2; 1 -> .5; else -> 1 - it.sizeFraction / 2 }
            it.copy(centerX = anchor(column), centerY = anchor(row))
        } }
        view.onVisible = { visible -> change { it.copy(visible = visible) } }
        view.onAudioMuted = { muted ->
            if (muted || sourceAudioSupported == true) change { it.copy(audio = it.audio.copy(muted = muted)) }
        }
        view.onAudioGain = { gain -> change {
            it.copy(audio = it.audio.copy(gainMilliDb = gain), rawAudioGainText = EditorAudioDraft.gainText(gain),
                audioGainSelection = TitleSelectionState(0, 0))
        } }
        view.onAudioRaw = { raw -> change(rebind = false) {
            it.copy(rawAudioGainText = raw.text, audioGainSelection = raw.selection)
        } }
        view.onAudioExact = { change { it.copy(audioExactExpanded = !it.audioExactExpanded) } }
        view.range.projectCandidate = { snap(it) }
        view.range.projectStepCandidate = { candidate, direction -> snap(candidate, direction) }
        view.range.onGestureBegin = { gestureBaseline = draft; pause() }
        view.range.onCandidateChanged = { candidate -> change(rebind = false) { it.withRange(candidate) } }
        view.range.onCommitCandidate = { candidate -> change { it.withRange(candidate) }; gestureBaseline = null }
        view.range.onGestureCancelled = { gestureBaseline?.let { draft = it }; gestureBaseline = null; bind() }
        view.range.onRawInputChanged = { raw -> change(rebind = false) {
            it.copy(rawStartText = raw.startText, rawEndText = raw.endText, rawEdited = true)
        } }
        view.range.onRetryRawInput = ::reviewDraft
        view.range.setExactInputExpanded(restored?.getBoolean("videoOverlayExactExpanded") == true)
        bind()
    }

    fun start() {
        if (!active || working || externalBusy() || restoreFailure != null || editor.session.videoOverlayPicker != null) { bind(); return }
        // A persisted command may already be accepted. Reconcile it before opening any media descriptor.
        if (draft?.submitted == true) { reviewDraft(); return }
        if (selected != null && selected?.source == null) {
            work {
                withContext(Dispatchers.IO) { editor.refreshVideoOverlaySelection() }
                adoptSelectionOrSaved()
                loadPresentationTimes()
            }
        } else if (draft != null && presentationTimes == null) work { loadPresentationTimes() }
        else bind()
    }

    fun capture() = Bundle().apply {
        recoveryPayload?.let(::putAll)
        putBoolean("videoOverlayEditorOpen", true)
        putString("editorProjectId", edit.project.id)
        putLong("editorRevision", edit.revision)
        putBoolean("videoOverlayExactExpanded", view.range.isExactInputExpanded)
        if (restoreFailure == null) draft?.let {
            putString("videoOverlayProjectId", it.projectId)
            putLong("videoOverlayExpectedRevision", it.expectedRevision)
            putString("videoOverlayOperationId", it.operationId)
            putString("videoOverlayNodeId", it.nodeId)
            putString("videoOverlaySourceId", it.sourceId)
            putString("videoOverlayRequestId", it.requestId)
            putLong("videoOverlayStartUs", it.sourceStartUs)
            putLong("videoOverlayEndUs", it.sourceEndUs)
            putLong("videoOverlayProjectStartUs", it.projectStartUs)
            putDouble("videoOverlayX", it.centerX)
            putDouble("videoOverlayY", it.centerY)
            putDouble("videoOverlaySize", it.sizeFraction)
            putDouble("videoOverlayOpacity", it.opacity)
            putBoolean("videoOverlayVisible", it.visible)
            putString("videoOverlayRawStart", it.rawStartText)
            putString("videoOverlayRawEnd", it.rawEndText)
            putBoolean("videoOverlayRawEdited", it.rawEdited)
            putBoolean("videoOverlayRemoval", it.removal)
            putBoolean("videoOverlaySubmitted", it.submitted)
            putBoolean("videoOverlayAudioMuted", it.audio.muted)
            putInt("videoOverlayAudioGain", it.audio.gainMilliDb)
            putString("videoOverlayAudioGainRaw", it.rawAudioGainText)
            putIntArray("videoOverlayAudioGainSelection", intArrayOf(it.audioGainSelection.start, it.audioGainSelection.end,
                it.audioGainSelection.composingStart, it.audioGainSelection.composingEnd))
            putBoolean("videoOverlayAudioExact", it.audioExactExpanded)
        }
    }

    fun diagnostics() = "videoOverlay revision=${edit.revision} draft=$draft busy=$working " +
        "request=${editor.session.videoOverlayPicker} pending=$selected retained=${editor.session.pendingVideoOverlayEdit} " +
        "review=${review?.canApply} alreadyAccepted=${review?.alreadyAccepted} sourcePTS=${presentationTimes?.size} sourceAudio=$sourceAudioSupported " +
        "shownPlan=$shownPlanFingerprint layeredRoles=${review?.plan?.layeredVideoProof?.mapping?.decoderRoles?.size} " +
        "generation=${generation.get()} shown=$shownGeneration restore=$restoreFailure message=$message diagnostics=${review?.diagnostics}"
    fun updateEnabled() { if (externalBusy()) pause(); bind() }
    fun resume() { if (active && !working) start() }
    fun pause() {
        generation.incrementAndGet()
        shownGeneration = null
        shownPlanFingerprint = null
        frameReceipt = null
        view.image.setImageDrawable(null)
        bitmap?.takeIf { !it.isRecycled }?.recycle()
        bitmap = null
        view.invalidateReview()
    }
    suspend fun awaitPreviewStopped() { pause(); workJob?.cancelAndJoin() }
    fun close() { active = false; pause(); workJob?.cancel(); dialog?.dismiss() }

    private fun externalBusy() = editor.isExporting || editor.isMediaBusy || editor.recoveryError != null ||
        editor.session.picker != null && editor.session.picker != Picker.VIDEO_OVERLAY || editor.session.relink != null ||
        editor.session.pendingMusic != null || editor.session.pendingSegmentSplit != null || editor.session.pendingSegmentSpeed != null ||
        editor.session.hasGraphicWork || editor.session.hasVideoAppendWork || editor.session.hasSubtitleWork ||
        editor.session.subtitleApproval != null || editor.session.renderApproval != null || editor.session.exportApproval != null

    private fun bind() {
        if (!active) return
        val proposed = draft
        val metadata = source
        val checked = review
        val range = if (proposed != null && metadata != null && proposed.sourceStartUs >= 0 &&
            proposed.sourceStartUs < proposed.sourceEndUs && proposed.sourceEndUs <= metadata.durationUs)
            TrimRangeUiState(EditorWidgetToken(proposed.projectId, proposed.expectedRevision, proposed.nodeId),
                metadata.durationUs, proposed.sourceStartUs, proposed.sourceEndUs, EditorWidgetSaveState.DRAFT,
                "Unaccepted overlay source range · actual PTS snapping · end exclusive",
                rawStartText = proposed.rawStartText, rawEndText = proposed.rawEndText,
                recoverRawInput = proposed.rawEdited, hasUnacceptedRawInput = proposed.rawEdited,
                enabled = restoreFailure == null, gesturesEnabled = presentationTimes != null)
            else null
        val sequence = edit.project.sequence
        val rawError = if (proposed != null && metadata != null && !proposed.removal) runCatching {
            val overlay = requireNotNull(proposed.change(proposedSource).overlay)
            require(overlay.sourceEndUs <= metadata.durationUs) { "Source end exceeds the selected video. Its raw value was kept." }
            require(overlay.projectEndUs <= edit.project.outputDurationUs) {
                "Overlay ends at ${seconds(overlay.projectEndUs)} s, beyond this ${seconds(edit.project.outputDurationUs)} s project. " +
                    "Shorten its source interval or move it earlier. No automatic trim or source offset was applied."
            }
        }.exceptionOrNull()?.message else null
        val profileError = sequence.videoOverlayUiProfileError()
        val summary = buildString {
            append("Selected video layer: ${proposed?.nodeId ?: sequence.videoOverlay?.id ?: "none"}")
            append("\nProject duration unchanged · ${seconds(edit.project.outputDurationUs)} s")
            metadata?.let {
                append("\nSource passport: ${it.displayName} · ${seconds(it.durationUs)} s · ${it.id}\n${it.uri}")
            }
            proposed?.let {
                append("\nSource [${seconds(it.sourceStartUs)}, ${seconds(it.sourceEndUs)}) s")
                append(" · project placement ${seconds(it.projectStartUs)} s")
            }
            append("\nPiP source sound · ${if (proposed?.audio?.muted != false) "Muted" else "Use source"}")
            append("\n" + activity.getString(R.string.video_overlay_resource_profile))
        }
        view.bind(VideoOverlayEditorUiState(summary, proposed, range, edit.project.outputDurationUs, working, externalBusy(),
            canAdd = proposed == null && sequence.videoOverlay == null && !editor.session.hasVideoOverlayWork && profileError == null && restoreFailure == null,
            canReview = proposed != null && restoreFailure == null && editor.session.videoOverlayPicker == null,
            canApply = proposed != null && checked != null && proposed.matches(checked, proposedSource) && checked.canApply &&
                !checked.alreadyAccepted && shownGeneration == generation.get() &&
                shownPlanFingerprint != null && shownPlanFingerprint == checked.plan?.fingerprint,
            canRemove = sequence.videoOverlay != null && proposed?.submitted != true && restoreFailure == null,
            message = restoreFailure?.let { "Recovery blocked: $it. The original draft and sources were not changed." }
                ?: if (working) "Checking complete project. No new overlay accepted yet."
                else if (editor.session.videoOverlayPicker != null)
                    message ?: "Video picker pending. Return to the existing picker or go Back to cancel."
                else (listOfNotNull(message ?: profileError, rawError).takeIf { it.isNotEmpty() }?.joinToString("\n")),
            frameReceipt = frameReceipt, canEdit = restoreFailure == null &&
                proposed?.expectedRevision == edit.revision && metadata != null && editor.session.videoOverlayPicker == null,
            sourceAudioSupported = sourceAudioSupported,
            mixSummary = checked?.plan?.audioMixProof?.analysis?.let { analysis ->
                (if (analysis.hasClipping) "Whole-mix clipping. Listen and export are blocked; lower lane gains.\n"
                else "Whole-mix analysis · base + PiP + imported 1 + imported 2\n") +
                    analysis.channelPeaks.joinToString("\n") { EditorAudioPeakDisplay.summary(it) }
            }))
    }

    private fun seconds(time: Long) = EditorTimeDisplay.tenths(time).toPlainString()
    private fun fromOverlay(overlay: VideoOverlay, revision: Long = edit.revision, operation: String = UUID.randomUUID().toString()) =
        VideoOverlayDraft(edit.project.id, revision, operation, overlay.id, overlay.sourceId,
            selected?.context?.requestId, overlay.sourceStartUs, overlay.sourceEndUs, overlay.projectStartUs,
            overlay.centerX, overlay.centerY, overlay.sizeFraction, overlay.opacity, overlay.visible, audio = overlay.audio)

    private fun adoptSelectionOrSaved() {
        val selected = selected
        if (selected?.source != null) {
            val c = selected.context
            val retained = draft
            if (retained != null) {
                require(retained.projectId == c.projectId && retained.expectedRevision == c.expectedRevision &&
                    retained.operationId == c.operationId && retained.nodeId == c.nodeId && retained.requestId == c.requestId) {
                    "The probed source belongs to another overlay request. The raw proposal was retained."
                }
                if (retained.sourceEndUs == 0L && !retained.rawEdited && !retained.submitted) {
                    draft = retained.copy(sourceId = c.sourceId, sourceStartUs = c.sourceStartUs,
                        sourceEndUs = c.sourceEndUs, rawStartText = (c.sourceStartUs / 1000).toString(),
                        rawEndText = (c.sourceEndUs / 1000).toString())
                } else require(retained.sourceId == c.sourceId) {
                    "The probed source identity changed. The raw source interval was not replaced."
                }
            } else {
                draft = VideoOverlayDraft(c.projectId, c.expectedRevision, c.operationId, c.nodeId, c.sourceId, c.requestId,
                    c.sourceStartUs, c.sourceEndUs, c.projectStartUs, c.centerX, c.centerY, c.sizeFraction, c.opacity, c.visible,
                    audio = c.audio)
            }
        } else if (draft == null) edit.project.sequence.videoOverlay?.let { draft = fromOverlay(it) }
    }

    private fun choose() {
        if (!active || working || externalBusy() || draft != null || restoreFailure != null) return
        work {
            val request = withContext(Dispatchers.IO) { editor.beginVideoOverlaySelection(edit.project.id) }
            if (active) {
                draft = VideoOverlayDraft(request.projectId, request.expectedRevision, request.operationId,
                    request.nodeId, request.sourceId, request.requestId)
                onPick(request)
            }
        }
    }

    fun completePicker(requestId: String, uri: Uri?, flags: Int) {
        if (!active || working || externalBusy() || editor.session.videoOverlayPicker?.requestId != requestId) return
        work {
            val result = withContext(Dispatchers.IO) { editor.completeVideoOverlaySelection(requestId, uri, flags) }
            if (result != null) {
                adoptSelectionOrSaved()
                presentationTimes = null
                loadPresentationTimes()
                message = "Full source selected, not trimmed automatically. Adjust source handles and placement, then review. Project duration unchanged."
            } else {
                draft = null
                message = "Video selection cancelled. The project and existing grants were kept."
            }
        }
    }

    private suspend fun loadPresentationTimes() {
        val metadata = source ?: return
        val request = generation.get()
        val metadataResult = withContext(Dispatchers.IO) {
            val extractor = MediaExtractor()
            try {
                activity.contentResolver.openFileDescriptor(Uri.parse(metadata.uri), "r").use { descriptor ->
                    extractor.setDataSource(requireNotNull(descriptor) { "Overlay source cannot be opened." }.fileDescriptor)
                    val audioFormats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                        .filter { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                    val supportedAudio = audioFormats.size == 1 && audioFormats.single().let {
                        it.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC &&
                            it.containsKey(MediaFormat.KEY_SAMPLE_RATE) && it.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000 &&
                            it.containsKey(MediaFormat.KEY_CHANNEL_COUNT) && it.getInteger(MediaFormat.KEY_CHANNEL_COUNT) in 1..2 &&
                            (!it.containsKey(MediaFormat.KEY_AAC_PROFILE) || it.getInteger(MediaFormat.KEY_AAC_PROFILE) == 2)
                    }
                    val track = (0 until extractor.trackCount).firstOrNull {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                    } ?: error("No readable video track. The selected source remains unaccepted.")
                    extractor.selectTrack(track)
                    val values = mutableListOf<Long>()
                    while (extractor.sampleTime >= 0) {
                        checkExportCancellation { !active || generation.get() != request }
                        require(values.size < 300) { "Overlay source exceeds this profile's 300-frame bound. No trim was assumed." }
                        values += extractor.sampleTime
                        if (!extractor.advance()) break
                    }
                    require(values.isNotEmpty())
                    values.distinct().sorted() to supportedAudio
                }
            } finally { extractor.release() }
        }
        if (active && generation.get() == request) {
            presentationTimes = metadataResult.first
            sourceAudioSupported = metadataResult.second
        }
    }

    private fun snap(candidate: TrimRangeCandidate, direction: Long = 0): TrimRangeCandidate {
        val proposal = draft ?: return candidate
        val pts = presentationTimes ?: return candidate.copy(startUs = proposal.sourceStartUs, endUs = proposal.sourceEndUs)
        return snapVideoOverlayRange(candidate, pts, requireNotNull(source).durationUs,
            proposal.sourceStartUs, proposal.sourceEndUs, direction)
    }

    private fun change(rebind: Boolean = true, transform: (VideoOverlayDraft) -> VideoOverlayDraft) {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || proposal.submitted || restoreFailure != null) return
        draft = transform(proposal)
        review = null
        message = null
        pause()
        if (rebind) bind()
    }

    private fun remove() {
        if (!active || working || externalBusy() || draft?.submitted == true || restoreFailure != null) return
        val existing = edit.project.sequence.videoOverlay ?: return
        draft = fromOverlay(existing).copy(removal = true)
        reviewDraft()
    }

    private fun reviewDraft() {
        val proposal = draft ?: return
        if (!active || working || externalBusy() || editor.session.videoOverlayPicker != null || restoreFailure != null) return
        work {
            val request = generation.get()
            val checked = withContext(Dispatchers.IO) {
                nativeMutex.withLock {
                    editor.reviewVideoOverlay(proposal.projectId, proposal.expectedRevision, proposal.operationId,
                        proposal.change(proposedSource), isCancelled = { !active || generation.get() != request })
                }
            }
            if (!active || generation.get() != request || draft != proposal) return@work
            check(proposal.matches(checked, proposedSource)) { "The native review differs from the exact retained proposal." }
            review = checked
            message = (listOf(checked.receiptText) + checked.diagnostics).filter { it.isNotBlank() }.joinToString("\n")
            if (checked.alreadyAccepted) {
                val accepted = withContext(Dispatchers.IO + NonCancellable) {
                    nativeMutex.withLock { editor.commitVideoOverlay(checked) }
                }
                if (active) adopt(accepted)
            } else if (checked.canApply) captureCandidate(checked, proposal)
        }
    }

    private suspend fun captureCandidate(checked: VideoOverlayReview, proposal: VideoOverlayDraft) {
        val plan = requireNotNull(checked.plan)
        val index = requireNotNull(checked.frameIndex)
        check(plan.project == checked.candidate && plan.projectRevision == Math.addExact(proposal.expectedRevision, 1))
        check(plan.project.sequence.videoOverlay == proposal.change(proposedSource).overlay)
        check(plan.project.sequence.crossDissolve == edit.project.sequence.crossDissolve) {
            "Video overlay review changed the saved transition."
        }
        check(!plan.project.requiresLayeredVideoRender || plan.layeredVideoProof != null) {
            "The complete multi-clip PiP candidate requires its three-role native profile; no fallback is allowed."
        }
        val request = generation.get()
        val transfer = AtomicReference<Bitmap?>()
        try {
            val captured = withContext(Dispatchers.IO) { nativeMutex.withLock {
                Media3HeadlessSequencePreview(activity).captureFrame(plan, index,
                    isCancelled = { !active || generation.get() != request }).also { transfer.set(it.bitmap) }
            } }
            if (!active || generation.get() != request || draft != proposal || externalBusy() ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            check(withContext(Dispatchers.IO) { editor.loadSegmentState(edit.project.id) } == edit) {
                "The saved project changed during review. No overlay was accepted."
            }
            check(review === checked && proposal.matches(checked, proposedSource) &&
                captured.projectRevision == plan.projectRevision && captured.frameIndex == index &&
                kotlin.math.abs(captured.actualPresentationTimeUs - plan.schedule.frame(index).projectTimeUs) <= 1)
            bitmap = captured.bitmap
            transfer.set(null)
            view.image.setImageBitmap(captured.bitmap)
            shownGeneration = request
            shownPlanFingerprint = plan.fingerprint
            frameReceipt = plan.mixedFrameDescription(index) ?: "Native complete-graph frame ${index + 1} · " +
                "project ${plan.schedule.frame(index).projectTimeUs} us · overlay removed"
        } finally { transfer.getAndSet(null)?.takeIf { !it.isRecycled }?.recycle() }
    }

    private fun apply() {
        val proposal = draft ?: return
        val checked = review ?: return
        if (!active || working || externalBusy() || !proposal.matches(checked, proposedSource) || !checked.canApply ||
            checked.alreadyAccepted || shownGeneration != generation.get() ||
            shownPlanFingerprint == null || shownPlanFingerprint != checked.plan?.fingerprint) return
        draft = proposal.copy(submitted = true)
        work {
            val accepted = withContext(Dispatchers.IO + NonCancellable) { nativeMutex.withLock {
                editor.stageVideoOverlayEdit(PendingVideoOverlayEdit(proposal.projectId, proposal.expectedRevision,
                    proposal.operationId, proposal.change(proposedSource)))
                editor.commitVideoOverlay(checked)
            } }
            if (active) adopt(accepted)
        }
    }

    private fun adopt(accepted: ProjectEditState) {
        val previousSourceId = draft?.sourceId
        val previousTimes = presentationTimes
        edit = accepted
        draft = null
        review = null
        restoreFailure = null
        recoveryPayload = null
        presentationTimes = previousTimes.takeIf { accepted.project.sequence.videoOverlay?.sourceId == previousSourceId }
        if (presentationTimes == null) sourceAudioSupported = null
        adoptSelectionOrSaved()
        message = "Saved video overlay change. Project duration unchanged. Base sound, music, graphics and text kept."
        pause()
        onState(accepted)
    }

    fun leave() {
        if (!active || working || externalBusy()) return
        val changed = draft?.let { proposal ->
            runCatching { proposal.change(proposedSource).overlay != edit.project.sequence.videoOverlay }.getOrDefault(true)
        } == true
        if (!editor.session.hasVideoOverlayWork && draft?.submitted != true && !changed) { pause(); onBack(edit); return }
        if (dialog?.isShowing == true) return
        dialog = MaterialAlertDialogBuilder(activity)
            .setMessage("Discard this unaccepted video overlay proposal? Saved project and originals stay unchanged.")
            .setNegativeButton("Keep editing", null)
            .setPositiveButton("Discard proposal") { _, _ ->
                work {
                    val retained = draft
                    val accepted = withContext(Dispatchers.IO + NonCancellable) {
                        nativeMutex.withLock {
                            val current = editor.loadSegmentState(edit.project.id)
                            val receipt = current.lastOperation
                            if (retained?.submitted == true && receipt?.operationId == retained.operationId &&
                                receipt.expectedRevision == retained.expectedRevision) {
                                val checked = editor.reviewVideoOverlay(retained.projectId, retained.expectedRevision,
                                    retained.operationId, retained.change(proposedSource))
                                check(checked.alreadyAccepted && retained.matches(checked, proposedSource))
                                editor.commitVideoOverlay(checked)
                            } else { editor.discardVideoOverlayWork(); current }
                        }
                    }
                    if (active) { onState(accepted); onBack(accepted) }
                }
            }.show()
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
                    message = "Not accepted: ${error.message ?: error.javaClass.simpleName}\n" +
                        "The exact source, timing and geometry are retained. Adjust the proposal or retry; no automatic trim, offset or geometry clamp."
                    Log.e("CortoVideoOverlay", diagnostics(), error)
                }
            } finally { working = false; bind() }
        }
    }

    private fun restore(bundle: Bundle) {
        recoveryPayload = Bundle(bundle)
        try {
            require(bundle.getString("editorProjectId") == edit.project.id)
            if (bundle.containsKey("videoOverlayOperationId")) {
                var restored = VideoOverlayDraft(requireNotNull(bundle.getString("videoOverlayProjectId")),
                    bundle.getLong("videoOverlayExpectedRevision", -1), requireNotNull(bundle.getString("videoOverlayOperationId")),
                    requireNotNull(bundle.getString("videoOverlayNodeId")), requireNotNull(bundle.getString("videoOverlaySourceId")),
                    bundle.getString("videoOverlayRequestId"), bundle.getLong("videoOverlayStartUs"), bundle.getLong("videoOverlayEndUs"),
                    bundle.getLong("videoOverlayProjectStartUs"), bundle.getDouble("videoOverlayX"), bundle.getDouble("videoOverlayY"),
                    bundle.getDouble("videoOverlaySize"), bundle.getDouble("videoOverlayOpacity"), bundle.getBoolean("videoOverlayVisible"),
                    requireNotNull(bundle.getString("videoOverlayRawStart")), requireNotNull(bundle.getString("videoOverlayRawEnd")),
                    bundle.getBoolean("videoOverlayRawEdited"), bundle.getBoolean("videoOverlayRemoval"), bundle.getBoolean("videoOverlaySubmitted"),
                    audio = if (bundle.containsKey("videoOverlayAudioMuted")) ClipAudio(bundle.getBoolean("videoOverlayAudioMuted"),
                        bundle.getInt("videoOverlayAudioGain"))
                    else edit.project.sequence.videoOverlay?.takeIf { it.id == bundle.getString("videoOverlayNodeId") }?.audio
                        ?: ClipAudio(muted = true))
                val rawGain = bundle.getString("videoOverlayAudioGainRaw") ?: restored.rawAudioGainText
                require(rawGain.length <= EditorAudioDraft.NUMBER_UNITS) { "Recovered PiP gain input exceeds its bound." }
                val selection = bundle.getIntArray("videoOverlayAudioGainSelection")?.let {
                    require(it.size == 4) { "Recovered PiP gain selection is malformed." }
                    TitleSelectionState(it[0], it[1], it[2], it[3]).withText(rawGain).selection
                } ?: TitleSelectionState(0, 0)
                restored = restored.copy(rawAudioGainText = rawGain, audioGainSelection = selection,
                    audioExactExpanded = bundle.getBoolean("videoOverlayAudioExact"))
                require(restored.projectId == edit.project.id && restored.expectedRevision >= 0)
                listOf(restored.operationId, restored.nodeId, restored.sourceId).forEach(::requireStableId)
                require(restored.centerX in 0.0..1.0 && restored.centerY in 0.0..1.0 &&
                    restored.sizeFraction in .1.. .75 && restored.opacity in 0.0..1.0 &&
                    restored.projectStartUs in 0..edit.project.outputDurationUs) { "Recovered raw control bounds are invalid." }
                selected?.let {
                    val context = it.context
                    require(context.operationId == restored.operationId && context.nodeId == restored.nodeId &&
                        context.requestId == restored.requestId && context.expectedRevision == restored.expectedRevision) {
                        "Recovered overlay request identity differs from the durable journal."
                    }
                    // The picker reservation had no source yet. The durable result may reuse the base's canonical source ID.
                    if (restored.sourceEndUs == 0L && !restored.submitted && !restored.rawEdited) {
                        restored = restored.copy(sourceId = context.sourceId, sourceStartUs = context.sourceStartUs,
                            sourceEndUs = context.sourceEndUs, rawStartText = (context.sourceStartUs / 1000).toString(),
                            rawEndText = (context.sourceEndUs / 1000).toString())
                    }
                    require(context.sourceId == restored.sourceId) { "Recovered overlay source identity differs from the durable result." }
                }
                editor.session.videoOverlayPicker?.let {
                    require(it.projectId == restored.projectId && it.expectedRevision == restored.expectedRevision &&
                        it.operationId == restored.operationId && it.nodeId == restored.nodeId &&
                        it.sourceId == restored.sourceId && it.requestId == restored.requestId) {
                        "Recovered overlay picker identity differs from the durable journal."
                    }
                }
                editor.session.pendingVideoOverlayEdit?.let {
                    require(restored.submitted && restored.projectId == it.projectId && restored.expectedRevision == it.expectedRevision &&
                        restored.operationId == it.operationId && restored.change(proposedSource) == it.change) {
                        "Recovered raw overlay differs from the submitted operation."
                    }
                }
                if (restored.submitted && editor.session.pendingVideoOverlayEdit == null) {
                    val receipt = edit.lastOperation
                    val change = (receipt?.action as? EditAction.SetVideoOverlay)?.change
                    if (receipt?.operationId == restored.operationId) {
                        require(receipt.expectedRevision == restored.expectedRevision &&
                            change?.overlay == restored.change(null).overlay &&
                            (change?.source?.let { it.id == restored.sourceId } != false)) {
                            "Submitted overlay acknowledgement differs from the saved operation."
                        }
                        draft = null
                        adoptSelectionOrSaved()
                        message = "The exact overlay operation was already saved. No duplicate Add was created."
                    } else {
                        require(edit.revision == restored.expectedRevision &&
                            (selected?.context?.operationId == restored.operationId ||
                                edit.project.sequence.videoOverlay?.id == restored.nodeId)) {
                            "Submitted overlay identity is missing; the raw proposal was retained without retargeting it."
                        }
                        draft = restored
                    }
                } else draft = restored
            }
            recoveryPayload = null
        } catch (error: Exception) { restoreFailure = error.message ?: error.javaClass.simpleName }
    }
}
