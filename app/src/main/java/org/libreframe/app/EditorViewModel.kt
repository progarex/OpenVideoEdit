package org.libreframe.app

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal data class MediaOperationState(
    val label: String? = null,
    val message: String? = null,
    val failed: Boolean = false,
)

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    val projects = ProjectStore(application)
    internal val media = ProjectMedia(projects, MediaAccess(application))
    private val journal = EditorJournal(application)
    internal val exportJobs = ExportJobs.get(application)
    @Volatile internal var session = EditorSession()
        private set
    private var editorRecoveryError: String? = null
    internal val recoveryError: String? get() = editorRecoveryError ?: exportJobs.recoveryError
    private val mutableStatus = MutableStateFlow("")
    val status = mutableStatus.asStateFlow()
    private val mutableMediaOperation = MutableStateFlow(MediaOperationState())
    internal val mediaOperation = mutableMediaOperation.asStateFlow()
    internal val isMediaBusy: Boolean get() = mediaOperation.value.label != null
    @Volatile private var foreground = false
    @Volatile private var cleared = false
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioWorkerLock = Any()
    private val audioGeneration = AtomicLong()
    @Volatile private var activeAudition: PreparedAudioAudition? = null
    private var audioStateCollector: Job? = null
    private val mutableAudioAuditionState = MutableStateFlow(AudioAuditionState(AudioAuditionPhase.CLOSED, 0))
    internal val audioAuditionState = mutableAudioAuditionState.asStateFlow()
    val isExporting: Boolean get() = exportJobs.isBusy

    init {
        restore()
        viewModelScope.launch {
            exportJobs.record.collect { record -> if (record != null) mutableStatus.value = record.message }
        }
    }

    internal fun restore() {
        try {
            var restored = journal.load()
            val record = restored.export
            if (record?.state == ExportState.RUNNING) {
                restored = restored.copy(export = record.copy(
                    state = ExportState.INTERRUPTED,
                    message = "Export interrupted. Partial output may remain at ${record.destination}. Restart into a new destination.",
                ))
                journal.save(restored)
            }
            session = restored
            mutableStatus.value = exportJobs.record.value?.message ?: restored.export?.message.orEmpty()
            editorRecoveryError = null
            if (exportJobs.recoveryError != null) exportJobs.restore()
        } catch (error: Exception) {
            editorRecoveryError = "Editor recovery failed: ${error.message}. Saved project files have not been changed."
        }
    }

    internal fun resetSession() {
        check(!isExporting) { "Wait for export cancellation before resetting editor state." }
        journal.resetKeepingCopy()
        if (exportJobs.recoveryError != null) exportJobs.resetKeepingCopy()
        restore()
    }

    @Synchronized
    internal fun updateSession(value: EditorSession) {
        check(recoveryError == null) { "Recover or explicitly reset the editor journal before changing it." }
        journal.save(value)
        session = value
    }

    internal fun runMediaOperation(label: String, action: (EditorViewModel) -> String) {
        check(!isMediaBusy && !isExporting) { "Wait for the current media/export operation to finish." }
        mutableMediaOperation.value = MediaOperationState(label = label)
        viewModelScope.launch {
            try {
                val message = withContext(Dispatchers.IO) { action(this@EditorViewModel) }
                mutableMediaOperation.value = MediaOperationState(message = message)
            } catch (error: CancellationException) {
                mutableMediaOperation.value = MediaOperationState(
                    message = "$label cancelled. Reopen the project to check the last saved state.",
                )
                throw error
            } catch (error: Exception) {
                mutableMediaOperation.value = MediaOperationState(
                    message = "$label: ${error.message ?: error.javaClass.simpleName}", failed = true,
                )
            }
        }
    }

    internal fun consumeMediaOutcome() {
        if (!isMediaBusy) mutableMediaOperation.value = MediaOperationState()
    }

    @Synchronized
    internal fun setForeground(value: Boolean) {
        foreground = value
        if (!value) stopAudioAudition()
    }

    internal fun loadSegmentState(projectId: String): ProjectEditState =
        checkNotNull(projects.readEditState(projectId)) { "The saved sequence project is missing." }

    internal fun selectSegment(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
    ): ProjectEditState {
        checkMediaOperation()
        val accepted = projects.selectClip(projectId, expectedRevision, operationId, clipId)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun stageSegmentSplit(pending: PendingSegmentSplit) {
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null) {
            "Finish the current source/document/export operation before editing a split."
        }
        stopAudioAudition()
        synchronized(this) {
            if (session.pendingSegmentSplit == pending) return
            val previous = session.pendingSegmentSplit
            check(previous == null || (previous.projectId == pending.projectId &&
                previous.expectedRevision == pending.expectedRevision && previous.selectedClipId == pending.selectedClipId &&
                previous.operationId == pending.operationId && previous.rightClipId == pending.rightClipId)) {
                "Confirm discarding the current split before starting another proposal."
            }
            val state = loadSegmentState(pending.projectId)
            check(state.revision == pending.expectedRevision && state.selectedClipId == pending.selectedClipId) {
                "The sequence or selected segment changed. Review the split again."
            }
            updateSession(session.copy(
                projectId = pending.projectId, pendingSegmentSplit = pending,
                exportApproval = null, renderApproval = null,
            ))
        }
    }

    internal fun discardSegmentSplit() {
        stopAudioAudition()
        synchronized(this) {
            updateSession(session.copy(pendingSegmentSplit = null))
        }
    }

    internal fun reviewSegmentSplit(
        pending: PendingSegmentSplit,
        isCancelled: () -> Boolean = { false },
    ): SequenceSplitReview {
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null) {
            "Finish the current source/document/export operation first."
        }
        check(session.pendingSegmentSplit == pending) { "The pending split changed. Review it again." }
        stopAudioAudition()
        val timeUs = pending.rawProjectTimeUs.trim().toLongOrNull()
            ?: throw IllegalArgumentException("Enter an integer project time in microseconds. The split draft is retained.")
        val review = projects.reviewSplit(
            pending.projectId, pending.expectedRevision, pending.operationId, pending.rightClipId, timeUs, isCancelled,
        )
        check(review.clipId == null || review.clipId == pending.selectedClipId) {
            "The selected segment changed. Review the split again."
        }
        check(session.pendingSegmentSplit == pending) { "The split draft changed during review." }
        return review
    }

    internal fun commitSegmentSplit(review: SequenceSplitReview): ProjectEditState {
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null) {
            "Finish the current source/document/export operation first."
        }
        val pending = checkNotNull(session.pendingSegmentSplit) { "No segment split is pending." }
        check(pending.projectId == review.projectId && pending.expectedRevision == review.expectedRevision &&
            pending.operationId == review.operationId && pending.rightClipId == review.rightClipId &&
            pending.selectedClipId == review.clipId &&
            pending.rawProjectTimeUs.trim().toLongOrNull() == review.projectSplitUs) {
            "The split proposal changed. Review it again."
        }
        stopAudioAudition()
        val accepted = projects.commitSplit(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun applySegmentHistory(
        projectId: String, expectedRevision: Long, operationId: String, redo: Boolean,
    ): ProjectEditState {
        checkMediaOperation()
        val accepted = projects.commit(
            projectId, expectedRevision, operationId, if (redo) EditAction.Redo else EditAction.Undo,
        )
        acknowledgeSegmentState(accepted)
        return accepted
    }

    private fun acknowledgeSegmentState(accepted: ProjectEditState) {
        try {
            updateSession(session.copy(
                projectId = accepted.project.id, pendingSegmentSplit = null,
                exportApproval = null, renderApproval = null,
            ))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Sequence state was saved, but editor journal cleanup failed: ${error.message}. Retry the exact action; do not duplicate it.",
                error,
            )
        }
    }

    internal fun beginMusicSelection(projectId: String, purpose: MusicPickerPurpose): MusicPickerContext {
        checkMediaOperation()
        val state = checkNotNull(projects.readEditState(projectId)) { "The project awaiting music is missing." }
        state.project.requireSingleClipWorkflow()
        val music = state.project.sequence.musicTrack
        check((purpose == MusicPickerPurpose.ADD) == (music == null)) {
            "The music track changed. Reopen its controls before selecting a document."
        }
        val request = MusicPickerContext(projectId, state.revision, UUID.randomUUID().toString(), purpose, music?.id)
        updateSession(session.copy(
            projectId = projectId, picker = Picker.MUSIC, pendingProjectId = projectId,
            musicPicker = request, exportApproval = null, renderApproval = null,
        ))
        return request
    }

    internal fun completeMusicSelection(requestId: String, uri: Uri?, flags: Int): PendingMusicSelection? {
        val pending = synchronized(this) {
            val request = checkNotNull(session.musicPicker) { "This music selection is no longer pending. No access was acquired." }
            check(request.requestId == requestId && session.picker == Picker.MUSIC) {
                "This music result belongs to an older request. The current selection and read access are unchanged."
            }
            if (uri == null) {
                updateSession(session.copy(picker = null, pendingProjectId = null, musicPicker = null))
                return null
            }
            check(!isExporting && session.pendingMusic == null && session.relink == null) { "Finish the current operation first." }
            val state = checkNotNull(projects.readEditState(request.projectId)) { "The project awaiting music is missing." }
            check(state.revision == request.expectedRevision) {
                "The project changed while selecting music. Cancel this request and review it again. No access was acquired."
            }
            val previous = state.project.sequence.musicTrack
            check(previous?.id == request.existingMusicId) { "The music track changed. No access was acquired." }
            require(uri.scheme == "content") { "Select a document-provider music file." }
            PendingMusicSelection(
                request,
                if (request.purpose == MusicPickerPurpose.RELINK) checkNotNull(previous).sourceId else UUID.randomUUID().toString(),
                previous?.id ?: UUID.randomUUID().toString(),
                uri.toString(), flags, media.access.hasReadGrant(uri),
            ).also {
                // The URI and grant ownership must survive a kill during permission acquisition or probing.
                updateSession(session.copy(
                    picker = null, pendingProjectId = null, musicPicker = null, pendingMusic = it,
                    exportApproval = null, renderApproval = null,
                ))
            }
        }
        return refreshMusicSelection(pending)
    }

    internal fun refreshMusicSelection(): PendingMusicSelection =
        refreshMusicSelection(checkNotNull(session.pendingMusic) { "No music selection is pending." })

    private fun refreshMusicSelection(pending: PendingMusicSelection): PendingMusicSelection {
        val pins = ExportJobStore(getApplication())
        val ownerId = "music-acquire-${UUID.randomUUID()}"
        synchronized(this) {
            check(session.pendingMusic == pending) { "The pending music selection changed before checking access." }
            check(!isExporting && session.picker == null && session.relink == null) { "Finish the current operation first." }
            val state = checkNotNull(projects.readEditState(pending.context.projectId)) { "The project awaiting music is missing." }
            check(state.revision == pending.context.expectedRevision) {
                "The project changed. Discard this pending selection before choosing music again."
            }
            pins.pinSourceUris(ownerId, setOf(pending.uri))
        }
        var failure: Exception? = null
        try {
            val source = media.selectMusic(Uri.parse(pending.uri), pending.offeredFlags)
            return pending.copy(source = source).also { fresh ->
                synchronized(this) {
                    check(session.pendingMusic == pending) { "The pending music selection changed while it was being checked." }
                    updateSession(session.copy(pendingMusic = fresh))
                }
            }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            pins.unpinSources(ownerId)
            if (!pending.hadReadGrant && session.pendingMusic?.uri != pending.uri) {
                try {
                    media.releaseUnused(Uri.parse(pending.uri))
                } catch (cleanup: Exception) {
                    val original = failure
                    if (original != null) original.addSuppressed(cleanup) else throw java.io.IOException(
                        "Music access checking finished, but unused read-access cleanup failed: ${cleanup.message}", cleanup,
                    )
                }
            }
        }
    }

    internal fun discardMusicSelection(): GrantCleanup {
        stopAudioAudition()
        val pending = synchronized(this) {
            check(session.picker == null || session.picker == Picker.MUSIC) { "Finish the current document selection first." }
            session.pendingMusic.also {
                updateSession(session.copy(
                    picker = null, pendingProjectId = null, musicPicker = null, pendingMusic = null,
                ))
            }
        }
        return if (pending == null) GrantCleanup.NONE
            else if (pending.hadReadGrant) GrantCleanup.PREEXISTING
            else media.releaseUnused(Uri.parse(pending.uri))
    }

    internal fun reviewAudio(
        projectId: String,
        expectedRevision: Long,
        operationId: String,
        change: AudioChange,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        stopAudioAudition()
        check(!isExporting && session.picker == null && session.relink == null) { "Finish the current operation first." }
        requirePendingMusic(projectId, expectedRevision, change)
        return projects.reviewAudio(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitAudio(review: AudioReview): ProjectEditState {
        stopAudioAudition()
        check(!isExporting && session.picker == null && session.relink == null) { "Finish the current operation first." }
        requirePendingMusic(review.projectId, review.expectedRevision, review.change)
        val accepted = projects.commitAudio(review)
        try {
            updateSession(session.copy(
                projectId = accepted.project.id, pendingMusic = null, exportApproval = null, renderApproval = null,
            ))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Audio edits were saved, but editor-state cleanup failed: ${error.message}. Retry the exact reviewed action; do not duplicate it.",
                error,
            )
        }
        return accepted
    }

    private fun requirePendingMusic(projectId: String, expectedRevision: Long, change: AudioChange) {
        val pending = session.pendingMusic ?: return
        check(pending.context.projectId == projectId && pending.context.expectedRevision == expectedRevision) {
            "The pending music belongs to a different project revision."
        }
        val source = checkNotNull(pending.source) { "Retry music access and metadata checking before reviewing it." }
        val put = change.music as? MusicEdit.Put ?: error("Review or discard the pending music selection first.")
        check(put.track.id == pending.trackId && put.track.sourceId == pending.sourceId &&
            put.source.id == pending.sourceId && put.source.uri == source.uri &&
            put.source.displayName == source.displayName && put.source.durationUs == source.durationUs) {
            "The music selection or its metadata changed. Review it again."
        }
    }

    internal fun listenAudio(review: AudioReview, startUs: Long = 0, endUs: Long? = null) {
        check(foreground && !cleared && !isExporting) { "Audio can only be heard in the foreground editor." }
        require(review.canAudition) { "Resolve the audio review diagnostics before listening." }
        check(session.picker == null && session.relink == null) { "Finish the pending document selection first." }
        val generation = audioGeneration.incrementAndGet()
        synchronized(audioWorkerLock) {
            closeActiveAudition()
            val cancelled = { audioGeneration.get() != generation || !foreground || cleared }
            if (cancelled()) throw CancellationException("Audio preparation was cancelled.")
            val prepared = SequenceAudioAudition(getApplication()).prepare(review, cancelled) { foreground && !cleared }
            activeAudition = prepared
            try {
                if (cancelled()) throw CancellationException("Audio preparation was cancelled.")
                mutableAudioAuditionState.value = prepared.state.value
                audioStateCollector = audioScope.launch {
                    prepared.state.collect { state ->
                        if (activeAudition === prepared) mutableAudioAuditionState.value = state
                    }
                }
                prepared.play(startUs, endUs ?: prepared.durationUs)
            } catch (error: Exception) {
                try {
                    closeActiveAudition()
                } catch (cleanup: Exception) {
                    error.addSuppressed(cleanup)
                    recordAudioCleanupFailure(cleanup)
                }
                throw error
            }
        }
    }

    internal fun stopAudioAudition() {
        audioGeneration.incrementAndGet()
        val active = activeAudition
        try {
            active?.stop()
        } catch (error: Exception) {
            recordAudioCleanupFailure(error)
        }
        audioScope.launch {
            synchronized(audioWorkerLock) {
                if (active != null && activeAudition === active) {
                    try {
                        closeActiveAudition()
                    } catch (error: Exception) {
                        recordAudioCleanupFailure(error)
                    }
                }
            }
        }
    }

    private fun closeActiveAudition() {
        val active = activeAudition ?: return
        active.close()
        check(active.state.value.phase == AudioAuditionPhase.CLOSED) { "Audio cleanup is incomplete; owned resources are retained." }
        activeAudition = null
        audioStateCollector?.cancel()
        audioStateCollector = null
        mutableAudioAuditionState.value = active.state.value
    }

    private fun recordAudioCleanupFailure(error: Exception) {
        val message = "Audio preview cleanup failed: ${error.message}. Owned resources remain protected; retry Stop."
        mutableAudioAuditionState.value = AudioAuditionState(
            AudioAuditionPhase.FAILED, mutableAudioAuditionState.value.projectPositionUs, message,
        )
        Log.e("CortoAudio", message, error)
    }

    override fun onCleared() {
        cleared = true
        foreground = false
        stopAudioAudition()
        audioScope.launch {
            try {
                synchronized(audioWorkerLock) { closeActiveAudition() }
            } catch (error: Exception) {
                recordAudioCleanupFailure(error)
            } finally {
                audioScope.cancel()
            }
        }
        super.onCleared()
    }

    internal fun importSource(uri: Uri, flags: Int): EditProject {
        checkMediaOperation()
        val source = media.select(uri, flags)
        val project = media.import(source)
        updateSession(session.copy(projectId = project.id, exportApproval = null, renderApproval = null))
        return project
    }

    internal fun prepareRelink(projectId: String, uri: Uri, flags: Int) {
        checkMediaOperation()
        val project = checkNotNull(projects.get(projectId)) { "The project awaiting relink is missing." }
        project.requireSingleClipWorkflow()
        val source = media.select(uri, flags)
        try {
            updateSession(session.copy(relink = PendingRelink(projectId, source)))
        } catch (error: Exception) {
            media.failWithCleanup(uri, error)
        }
    }

    internal fun refreshRelink(): PendingRelink {
        val pending = session.relink ?: error("No source replacement is pending.")
        val fresh = pending.copy(source = media.access.probe(Uri.parse(pending.source.uri)))
        updateSession(session.copy(relink = fresh))
        return fresh
    }

    internal fun reviewRelinkVisuals(
        expected: EditProject,
        reviewed: PendingRelink,
        expectedRevision: Long,
    ): RenderApproval? {
        check(session.relink == reviewed) { "The pending source changed. Review it again." }
        val state = projects.readEditState(expected.id)
        check(state != null && state.project == expected && state.revision == expectedRevision) {
            "The project changed. Review the replacement again."
        }
        if (!expected.requiresRenderedExport) return null
        val candidate = expected.withSource(
            reviewed.source.uri, reviewed.source.displayName, reviewed.source.durationUs,
        )
        preflightRenderSources(getApplication(), candidate)
        return RenderApproval(
            SequenceRenderPlanner(getApplication()).plan(
                candidate, expectedRevision, visualRenderProfile(candidate),
            ),
        )
    }

    internal fun confirmRelink(
        expected: EditProject,
        reviewed: PendingRelink,
        expectedRevision: Long,
        visualReview: RenderApproval? = null,
    ): Pair<EditProject, GrantCleanup> {
        check(!isExporting && session.picker == null) { "Finish the current export or document selection first." }
        check(session.relink == reviewed) { "The pending source changed. Review it again." }
        check(projects.get(reviewed.projectId) == expected) { "The project changed. Review the replacement again." }
        val actual = media.access.probe(Uri.parse(reviewed.source.uri))
        if (actual != reviewed.source) {
            updateSession(session.copy(relink = reviewed.copy(source = actual)))
            error("The replacement media changed after review. Review it again before confirming.")
        }
        val candidate = expected.withSource(reviewed.source.uri, reviewed.source.displayName, reviewed.source.durationUs)
        val updated = if (expected.requiresRenderedExport) {
            val approval = checkNotNull(visualReview) { "Review replacement framing and title timing before confirming." }
            check(approval.projectRevision == expectedRevision &&
                approval.project.id == candidate.id && approval.project.name == candidate.name &&
                approval.project.createdAtEpochMillis == candidate.createdAtEpochMillis &&
                approval.project.sequence == candidate.sequence) {
                "Replacement framing or title timing changed. Review it again."
            }
            preflightRenderSources(getApplication(), approval.project)
            val fresh = SequenceRenderPlanner(getApplication()).plan(
                approval.project, expectedRevision, visualRenderProfile(approval.project),
            )
            check(fresh == approval.plan) { "Replacement media or geometry changed. Review it again." }
            approval.project
        } else {
            check(visualReview == null) { "The project no longer has the reviewed picture, canvas or title settings." }
            candidate
        }
        val accepted = projects.commit(
            updated.id, expectedRevision, java.util.UUID.randomUUID().toString(),
            EditAction.ReplaceProject(updated, EditKind.RELINK),
        ).project
        updateSession(session.copy(projectId = accepted.id, relink = null, exportApproval = null, renderApproval = null))
        val cleanup = try {
            media.releaseUnused(Uri.parse(expected.sourceUri))
        } catch (error: Exception) {
            throw java.io.IOException("Source replacement saved. Old read-access cleanup failed: ${error.message}", error)
        }
        return accepted to cleanup
    }

    internal fun cancelRelink(): GrantCleanup {
        val pending = session.relink ?: error("No source replacement is pending.")
        updateSession(session.copy(relink = null))
        return media.releaseUnused(Uri.parse(pending.source.uri))
    }

    internal fun deleteProject(id: String): String {
        checkMediaOperation()
        if (session.projectId == id || session.exportApproval?.project?.id == id || session.renderApproval?.project?.id == id) {
            updateSession(session.copy(
                projectId = session.projectId.takeUnless { it == id },
                exportApproval = session.exportApproval.takeUnless { it?.project?.id == id },
                renderApproval = session.renderApproval.takeUnless { it?.project?.id == id },
            ))
        }
        return media.delete(id)
    }

    private fun checkMediaOperation() {
        check(!isExporting) { "Wait for export cancellation before changing projects or sources." }
        check(session.picker == null && session.relink == null && session.pendingMusic == null && session.pendingSegmentSplit == null) {
            "Finish or cancel the pending source/music/document selection or segment split first."
        }
        stopAudioAudition()
    }

    internal fun prepareExport(project: EditProject): ExportApproval {
        checkMediaOperation()
        require(!project.requiresRenderedExport) {
            "Multiple segments, visual edits, titles or audio edits require rendered export; sample copy would omit accepted changes."
        }
        val state = checkNotNull(projects.readEditState(project.id)) { "The saved project is missing." }
        check(state.project == project) { "The saved project changed. Review it again." }
        media.access.preflight(project)
        val plan = ExportPlanner(getApplication()).plan(project)
        val approval = ExportApproval(
            project, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint,
            projectRevision = state.revision,
        )
        requireCurrentApproval(approval)
        updateSession(session.copy(exportApproval = approval, renderApproval = null))
        return approval
    }

    internal fun confirmExport(approval: ExportApproval) {
        check(!isExporting && !isMediaBusy && session.picker == null) { "Finish the current operation first." }
        check(session.exportApproval == approval) { "Export review changed. Review again." }
        requireCurrentApproval(approval)
        updateSession(session.copy(exportApproval = approval.copy(confirmed = true)))
    }

    internal fun requireCurrentApproval(approval: JobApproval) {
        val state = projects.readEditState(approval.project.id)
        check(state != null && state.project == approval.project && state.revision == approval.projectRevision) {
            "The project revision changed. Review export again and select a fresh destination."
        }
    }

    internal fun prepareRenderExport(
        project: EditProject,
        profile: SequenceRenderProfile = visualRenderProfile(project),
    ): RenderApproval {
        checkMediaOperation()
        val state = checkNotNull(projects.readEditState(project.id)) { "The saved project is missing." }
        check(state.project == project) { "The saved project changed. Review it again." }
        preflightRenderSources(getApplication(), project)
        val approval = RenderApproval(
            SequenceRenderPlanner(getApplication()).plan(project, state.revision, profile),
        )
        requireCurrentApproval(approval)
        updateSession(session.copy(exportApproval = null, renderApproval = approval))
        return approval
    }

    internal fun confirmRenderExport(approval: RenderApproval) {
        check(!isExporting && !isMediaBusy && session.picker == null) { "Finish the current operation first." }
        check(session.renderApproval == approval) { "Render review changed. Review again." }
        requireCurrentApproval(approval)
        updateSession(session.copy(renderApproval = RenderApproval(approval.plan, confirmed = true)))
    }

    @Synchronized
    fun startExport(project: EditProject, destination: Uri, flags: Int = 0) {
        check(foreground) { "Export was not started because the editor left the foreground. Check the new destination: $destination" }
        check(!isExporting) { "An export is already running." }
        check(session.relink == null && session.pendingMusic == null && session.pendingSegmentSplit == null) {
            "Confirm or cancel the pending source/music replacement or segment split first."
        }
        val approval = session.exportApproval ?: error("Review and confirm effective export bounds first.")
        check(approval.confirmed && approval.project == project) {
            "The project or export approval changed. Review again and select a fresh destination."
        }
        requireCurrentApproval(approval)
        queueApprovedExport(approval, destination, flags)
    }

    @Synchronized
    internal fun startRenderExport(destination: Uri, flags: Int = 0) {
        check(foreground) { "Render was not started because the editor left the foreground. Check the new destination: $destination" }
        check(!isExporting) { "An export is already running." }
        check(session.relink == null && session.picker == null && session.pendingMusic == null && session.pendingSegmentSplit == null) {
            "Finish the pending source/music/document selection or segment split first."
        }
        val approval = session.renderApproval ?: error("Review and confirm the rendered export first.")
        check(approval.confirmed) { "Review and confirm the rendered export first." }
        requireCurrentApproval(approval)
        queueApprovedExport(approval, destination, flags)
    }

    private fun queueApprovedExport(approval: JobApproval, destination: Uri, flags: Int) {
        val resolver = getApplication<Application>().contentResolver
        val readWrite = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        val previous = resolver.persistedUriPermissions.firstOrNull { it.uri == destination }
        val previousFlags = (if (previous?.isReadPermission == true) android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (previous?.isWritePermission == true) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        val ownedFlags = readWrite and previousFlags.inv()
        if (ownedFlags != 0) {
            require(flags and readWrite == readWrite && flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
                "The provider did not offer persistent read/write output access. Select another provider."
            }
        }
        exportJobs.submit(approval, destination, ownedFlags) {
            if (ownedFlags != 0) {
                resolver.takePersistableUriPermission(destination, readWrite)
                check(resolver.persistedUriPermissions.any { it.uri == destination && it.isReadPermission && it.isWritePermission }) {
                    "The output read/write grant was not retained."
                }
            }
        }
        try {
            updateSession(session.copy(exportApproval = null, renderApproval = null, picker = null, pendingProjectId = null))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Export was queued, but editor-state cleanup failed: ${error.message}. Follow export status; destination: $destination",
                error,
            )
        }
    }

    fun cancelExport(): Boolean = exportJobs.cancel()
}
