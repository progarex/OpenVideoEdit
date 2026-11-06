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
    internal val outputDelivery = OutputDeliveryController(application, viewModelScope)
    internal val galleryDelivery = GalleryDeliveryController(application, viewModelScope)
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
    val isExporting: Boolean get() = exportJobs.isBusy || galleryDelivery.isBusy

    init {
        restore()
        outputDelivery.updateJob(exportJobs.record.value, exportJobs.isBusy)
        outputDelivery.retryReading()
        galleryDelivery.updateJob(exportJobs.record.value, exportJobs.isBusy)
        galleryDelivery.readStatus()
        viewModelScope.launch {
            exportJobs.record.collect { record ->
                if (record != null) mutableStatus.value = record.message
                outputDelivery.updateJob(record, exportJobs.isBusy)
                galleryDelivery.updateJob(record, exportJobs.isBusy)
            }
        }
        viewModelScope.launch {
            exportJobs.busy.collect {
                outputDelivery.updateJob(exportJobs.record.value, it)
                galleryDelivery.updateJob(exportJobs.record.value, it)
            }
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
        if (!value) {
            stopAudioAudition()
            galleryDelivery.leaveForeground()
        }
    }

    internal fun loadSegmentState(projectId: String): ProjectEditState =
        checkNotNull(projects.readEditState(projectId)) { "The saved sequence project is missing." }

    @Synchronized
    internal fun beginSubtitleImport(projectId: String, format: SubtitleFormat): SubtitlePickerContext {
        checkMediaOperation()
        check(session.exportApproval == null && session.renderApproval == null) { "Finish export review first." }
        val state = loadSegmentState(projectId)
        val context = SubtitlePickerContext(projectId, state.revision, UUID.randomUUID().toString(),
            UUID.randomUUID().toString(), state.project.sequence.captionTrack?.id ?: UUID.randomUUID().toString(),
            format, List(CaptionTrack.MAX_CUES) { UUID.randomUUID().toString() })
        updateSession(session.copy(projectId = projectId, picker = Picker.SUBTITLE_IMPORT, pendingProjectId = projectId,
            subtitlePicker = context))
        return context
    }

    internal fun completeSubtitleImport(requestId: String, uri: Uri?, flags: Int): PendingSubtitleImport? {
        val pending = synchronized(this) {
            val context = checkNotNull(session.subtitlePicker) { "The subtitle picker is no longer pending. No access acquired." }
            check(session.picker == Picker.SUBTITLE_IMPORT && context.requestId == requestId) {
                "This subtitle document belongs to an older request. No access acquired."
            }
            if (uri == null) {
                updateSession(session.copy(picker = null, pendingProjectId = null, subtitlePicker = null))
                return null
            }
            check(!isExporting && session.projectId == context.projectId &&
                loadSegmentState(context.projectId).revision == context.expectedRevision) {
                "The saved project changed while choosing subtitles. Cancel this request; no access acquired."
            }
            val value = PendingSubtitleImport(context, uri.toString(), flags, media.access.hasReadGrant(uri))
            updateSession(session.copy(picker = null, pendingProjectId = null, subtitlePicker = null,
                pendingSubtitleImport = value))
            value
        }
        return readSubtitleImport(pending)
    }

    internal fun retrySubtitleImport(): PendingSubtitleImport {
        val pending = checkNotNull(session.pendingSubtitleImport)
        check(!pending.reviewConfirmed) { "This import already has a retained review; apply or discard it." }
        return readSubtitleImport(pending)
    }

    private fun readSubtitleImport(pending: PendingSubtitleImport): PendingSubtitleImport {
        val uri = Uri.parse(pending.uri)
        var name = pending.displayName
        var hash: String? = null
        val result = try {
            synchronized(this) {
                check(session.pendingSubtitleImport == pending && session.projectId == pending.context.projectId &&
                    loadSegmentState(pending.context.projectId).revision == pending.context.expectedRevision && !isExporting) {
                    "This subtitle import is stale. No access acquired."
                }
                media.access.acquireRead(uri, pending.offeredFlags)
            }
            val resolver = getApplication<Application>().contentResolver
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)?.take(1024)
            }
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val remaining = SubtitleFormats.MAX_INPUT_BYTES + 1 - output.size()
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    check(count > 0) { "The subtitle provider stopped returning data." }
                    output.write(buffer, 0, count)
                    require(output.size() <= SubtitleFormats.MAX_INPUT_BYTES) {
                        "Subtitle document exceeds 256 KiB. No captions were changed."
                    }
                }
                output.toByteArray()
            } ?: error("The subtitle document could not be opened.")
            hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            pending.copy(displayName = name, sha256 = hash, result = SubtitleFormats.parse(bytes, pending.context.format),
                error = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            pending.copy(displayName = name, sha256 = hash, result = null,
                error = (error.message ?: error.javaClass.simpleName).take(4096))
        }
        synchronized(this) {
            check(session.pendingSubtitleImport == pending) { "An older subtitle result was ignored; current pending work is retained." }
            updateSession(session.copy(pendingSubtitleImport = result))
        }
        return result
    }

    @Synchronized
    internal fun confirmSubtitleImport(requestId: String): PendingSubtitleImport {
        val pending = checkNotNull(session.pendingSubtitleImport)
        check(pending.context.requestId == requestId && pending.result?.canImport == true && pending.error == null)
        val state = loadSegmentState(pending.context.projectId)
        check(state.revision == pending.context.expectedRevision) { "The subtitle proposal is stale; saved captions were not changed." }
        requireCaptionIntervals(pending.track(state.project.sequence.captionTrack), state.project.outputDurationUs)
        val confirmed = pending.copy(reviewConfirmed = true)
        updateSession(session.copy(pendingSubtitleImport = confirmed))
        return confirmed
    }

    internal fun discardSubtitleImport(): GrantCleanup {
        val pending = session.pendingSubtitleImport
        check(!isExporting && !isMediaBusy)
        updateSession(session.copy(picker = null, pendingProjectId = null, subtitlePicker = null, pendingSubtitleImport = null))
        if (pending == null) return GrantCleanup.NONE
        if (pending.hadReadGrant) return GrantCleanup.PREEXISTING
        return media.releaseUnused(Uri.parse(pending.uri))
    }

    private fun requireSubtitleCaptionChange(projectId: String, revision: Long, operationId: String, change: CaptionChange) {
        session.pendingSubtitleImport?.let { pending ->
            check(pending.reviewConfirmed && pending.context.projectId == projectId &&
                pending.context.expectedRevision == revision && pending.context.operationId == operationId) {
                "Review and explicitly confirm the complete imported caption ledger first."
            }
            val state = loadSegmentState(projectId)
            check(change.track == pending.track(state.project.sequence.captionTrack)) {
                "Imported captions changed after confirmation. Discard and review the document again."
            }
        }
    }

    internal fun beginVideoAppendSelection(projectId: String): VideoAppendPickerContext {
        checkMediaOperation()
        check(session.exportApproval == null && session.renderApproval == null) { "Finish export review first." }
        val state = loadSegmentState(projectId)
        check(state.project.videoSources.size < 2 && state.project.sequence.clips.size < 10) {
            "APPEND_GRAPH_CAP: At most two current video sources and ten segments are supported."
        }
        val request = VideoAppendPickerContext(projectId, state.revision, UUID.randomUUID().toString(),
            UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString(), state.selectedClipId)
        updateSession(session.copy(projectId = projectId, picker = Picker.APPEND_VIDEO, pendingProjectId = projectId,
            videoAppendPicker = request))
        return request
    }

    internal fun completeVideoAppendSelection(
        requestId: String, uri: Uri?, flags: Int,
    ): PendingVideoAppendSelection? {
        val pending = synchronized(this) {
            val request = checkNotNull(session.videoAppendPicker) { "The video append request is no longer pending. No access acquired." }
            check(request.requestId == requestId && session.picker == Picker.APPEND_VIDEO) {
                "APPEND_OLD_RESULT: This video belongs to an older picker request. No read access acquired."
            }
            if (uri == null) {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoAppendPicker = null))
                return null
            }
            check(!isExporting)
            val state = loadSegmentState(request.projectId)
            check(state.revision == request.expectedRevision && state.selectedClipId == request.selectedClipId) {
                "APPEND_STALE: The project or selection changed while choosing video. Cancel this request; no access acquired."
            }
            require(uri.scheme == "content") { "Select a local document-provider video." }
            require(flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
                flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
                "The provider did not offer persistent read access. Select another local document provider."
            }
            require(uri.toString() !in state.project.renderSourceUris) {
                "APPEND_EXISTING_URI: This document is already in the project. Use Duplicate for an existing segment."
            }
            PendingVideoAppendSelection(request, uri.toString(), flags, media.access.hasReadGrant(uri)).also {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoAppendPicker = null,
                    pendingVideoAppend = it))
            }
        }
        return refreshVideoAppendSelection(pending)
    }

    internal fun refreshVideoAppendSelection(): PendingVideoAppendSelection =
        refreshVideoAppendSelection(checkNotNull(session.pendingVideoAppend) { "No video append selection is pending." })

    private fun refreshVideoAppendSelection(pending: PendingVideoAppendSelection): PendingVideoAppendSelection {
        val pins = ExportJobStore(getApplication())
        val owner = "append-acquire-${UUID.randomUUID()}"
        synchronized(this) {
            check(!isExporting && session.pendingVideoAppend == pending && session.picker == null)
            val state = loadSegmentState(pending.context.projectId)
            check(state.revision == pending.context.expectedRevision && state.selectedClipId == pending.context.selectedClipId) {
                "APPEND_STALE: The project changed. Cancel the retained selection; no replacement was guessed."
            }
            pins.pinSourceUris(owner, setOf(pending.uri))
        }
        var failure: Exception? = null
        try {
            val metadata = media.select(Uri.parse(pending.uri), pending.offeredFlags)
            val source = ProjectSource(pending.context.sourceId, metadata.uri, metadata.displayName, metadata.durationUs)
            return pending.copy(source = source).also { fresh ->
                synchronized(this) {
                    check(session.pendingVideoAppend == pending) { "The pending video selection changed during probing." }
                    updateSession(session.copy(pendingVideoAppend = fresh))
                }
            }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            pins.unpinSources(owner)
            if (!pending.hadReadGrant && session.pendingVideoAppend?.uri != pending.uri) {
                try { media.releaseUnused(Uri.parse(pending.uri)) }
                catch (cleanup: Exception) {
                    val original = failure
                    if (original != null) original.addSuppressed(cleanup) else throw java.io.IOException(
                        "Video access checking finished, but unused grant cleanup failed for ${pending.uri}: ${cleanup.message}", cleanup)
                }
            }
        }
    }

    internal fun discardVideoAppendSelection(): GrantCleanup {
        val pending = synchronized(this) {
            check(!isExporting && (session.picker == null || session.picker == Picker.APPEND_VIDEO))
            session.pendingVideoAppend.also {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoAppendPicker = null, pendingVideoAppend = null))
            }
        }
        return if (pending == null) GrantCleanup.NONE else if (pending.hadReadGrant) GrantCleanup.PREEXISTING
            else try { media.releaseUnused(Uri.parse(pending.uri)) } catch (error: Exception) {
                throw java.io.IOException("Append cancelled, but unused read-access cleanup failed for ${pending.uri}: ${error.message}", error)
            }
    }

    internal fun reviewVideoAppend(isCancelled: () -> Boolean = { false }): SequenceAppendReview {
        check(!isExporting && session.picker == null && recoveryError == null && !session.hasVideoOverlayWork)
        val pending = checkNotNull(session.pendingVideoAppend)
        val source = checkNotNull(pending.source) { "Retry checking the incoming video first." }
        val request = pending.context
        val review = projects.reviewAppendVideo(request.projectId, request.expectedRevision, request.operationId,
            source, request.clipId, isCancelled)
        check(session.pendingVideoAppend == pending) { "The video selection changed during review." }
        return review
    }

    internal fun commitVideoAppend(review: SequenceAppendReview): ProjectEditState {
        check(!isExporting && session.picker == null && recoveryError == null && !session.hasVideoOverlayWork)
        val pending = checkNotNull(session.pendingVideoAppend) { "The exact pending append is missing." }
        val request = pending.context
        check(request.projectId == review.projectId && request.expectedRevision == review.expectedRevision &&
            request.operationId == review.operationId && request.clipId == review.clipId && pending.source == review.source) {
            "The reviewed append differs from the durable selected video."
        }
        val saved = projects.commitAppendVideo(review)
        try {
            updateSession(session.copy(projectId = saved.project.id, pendingVideoAppend = null))
        } catch (error: Exception) {
            throw java.io.IOException("Append was saved, but journal acknowledgement failed. Retry this exact operation.", error)
        }
        return saved
    }

    @Synchronized
    internal fun beginVideoOverlaySelection(projectId: String): VideoOverlayPickerContext {
        checkMediaOperation()
        check(session.exportApproval == null && session.renderApproval == null) { "Finish export review first." }
        val state = loadSegmentState(projectId)
        require(state.project.sequence.videoOverlay == null) { "Remove the current video overlay before adding another." }
        state.project.sequence.videoOverlayUiProfileError()?.let { throw IllegalArgumentException(it) }
        val request = VideoOverlayPickerContext(projectId, state.revision, UUID.randomUUID().toString(),
            UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString(),
            state.project.sequence.clips.first().id, 0, 0, 0)
        updateSession(session.copy(projectId = projectId, picker = Picker.VIDEO_OVERLAY, pendingProjectId = projectId,
            videoOverlayPicker = request, exportApproval = null, renderApproval = null))
        return request
    }

    internal fun completeVideoOverlaySelection(requestId: String, uri: Uri?, flags: Int): PendingVideoOverlaySelection? {
        val pending = synchronized(this) {
            val request = checkNotNull(session.videoOverlayPicker) { "This video overlay request is no longer pending. No access acquired." }
            check(session.picker == Picker.VIDEO_OVERLAY && request.requestId == requestId) {
                "This video belongs to an older overlay request. No read access acquired."
            }
            if (uri == null) {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoOverlayPicker = null))
                return null
            }
            check(!isExporting)
            val state = loadSegmentState(request.projectId)
            check(state.revision == request.expectedRevision &&
                state.project.sequence.clips.firstOrNull()?.id == request.selectedClipId) {
                "The project changed while choosing overlay video. Cancel this request; no access acquired."
            }
            require(uri.scheme == "content") { "Select a document-provider video with persistent read access." }
            require(flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
                flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
                "The provider did not offer persistent read access. Select another local document provider."
            }
            require(state.project.sequence.musicTracks.none { music ->
                state.project.sources.singleOrNull { it.id == music.sourceId }?.uri == uri.toString()
            }) { "A music-role document cannot become a video overlay source." }
            val existingSource = state.project.videoSources.singleOrNull { it.uri == uri.toString() }
            require(existingSource != null || state.project.sources.size < 4) {
                "VIDEO_OVERLAY_SOURCE_CAP: The current capacity is four media originals plus three PNGs. " +
                    "A third video original plus two imported-audio originals exceeds it. " +
                    "Reuse an existing base original or remove an imported-audio lane first. No read access acquired."
            }
            val boundRequest = if (existingSource == null) request else request.copy(sourceId = existingSource.id)
            PendingVideoOverlaySelection(boundRequest, uri.toString(), flags, media.access.hasReadGrant(uri)).also {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoOverlayPicker = null,
                    pendingVideoOverlaySelection = it))
            }
        }
        return refreshVideoOverlaySelection(pending)
    }

    internal fun refreshVideoOverlaySelection(): PendingVideoOverlaySelection =
        refreshVideoOverlaySelection(checkNotNull(session.pendingVideoOverlaySelection) { "No overlay video selection is pending." })

    private fun refreshVideoOverlaySelection(pending: PendingVideoOverlaySelection): PendingVideoOverlaySelection {
        val pins = ExportJobStore(getApplication())
        val owner = "video-overlay-acquire-${UUID.randomUUID()}"
        synchronized(this) {
            check(!isExporting && session.pendingVideoOverlaySelection == pending && session.picker == null &&
                session.pendingVideoOverlayEdit == null)
            val state = loadSegmentState(pending.context.projectId)
            check(state.revision == pending.context.expectedRevision &&
                state.project.sequence.clips.firstOrNull()?.id == pending.context.selectedClipId) {
                "The project changed. Cancel the retained selection; no replacement was guessed."
            }
            pins.pinSourceUris(owner, setOf(pending.uri))
        }
        var failure: Exception? = null
        try {
            val metadata = media.select(Uri.parse(pending.uri), pending.offeredFlags)
            val source = ProjectSource(pending.context.sourceId, metadata.uri, metadata.displayName, metadata.durationUs)
            val context = pending.context.let { if (it.sourceEndUs == 0L) it.copy(sourceEndUs = source.durationUs) else it }
            return pending.copy(context = context, source = source).also { fresh ->
                synchronized(this) {
                    check(session.pendingVideoOverlaySelection == pending) { "The overlay selection changed during probing." }
                    updateSession(session.copy(pendingVideoOverlaySelection = fresh))
                }
            }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            pins.unpinSources(owner)
            if (!pending.hadReadGrant && session.pendingVideoOverlaySelection?.uri != pending.uri) {
                try { media.releaseUnused(Uri.parse(pending.uri)) }
                catch (cleanup: Exception) {
                    val original = failure
                    if (original != null) original.addSuppressed(cleanup) else throw java.io.IOException(
                        "Overlay read-access checking finished, but unused grant cleanup failed for ${pending.uri}: ${cleanup.message}", cleanup)
                }
            }
        }
    }

    @Synchronized
    internal fun stageVideoOverlayEdit(pending: PendingVideoOverlayEdit) {
        check(!isExporting && session.picker == null && session.relink == null && recoveryError == null &&
            session.pendingMusic == null && session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null &&
            !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasSubtitleWork &&
            session.subtitleApproval == null && session.renderApproval == null && session.exportApproval == null) {
            "Finish the current edit, source request or export before accepting video PiP."
        }
        if (session.pendingVideoOverlayEdit == pending) return
        check(session.pendingVideoOverlayEdit == null) { "Retry the exact retained overlay proposal before changing it." }
        val state = loadSegmentState(pending.projectId)
        check(state.revision == pending.expectedRevision) { "The project changed. Review the overlay again." }
        val selected = session.pendingVideoOverlaySelection
        if (selected != null) {
            check(selected.context.projectId == pending.projectId && selected.context.expectedRevision == pending.expectedRevision &&
                selected.context.operationId == pending.operationId && selected.context.nodeId == pending.change.overlay?.id &&
                selected.source == pending.change.source) { "The overlay proposal differs from the request-bound video selection." }
        } else check(pending.change.source == null) { "New overlay sources require the document picker." }
        stopAudioAudition()
        updateSession(session.copy(projectId = pending.projectId, pendingVideoOverlayEdit = pending,
            exportApproval = null, renderApproval = null))
    }

    internal fun reviewVideoOverlay(
        projectId: String, expectedRevision: Long, operationId: String, change: VideoOverlayChange,
        isCancelled: () -> Boolean = { false },
    ): VideoOverlayReview {
        check(!isExporting && session.picker == null && session.relink == null && recoveryError == null &&
            session.pendingMusic == null && session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null &&
            !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasSubtitleWork &&
            session.subtitleApproval == null && session.renderApproval == null && session.exportApproval == null) {
            "Finish the current edit, source request or export before reviewing video PiP."
        }
        session.pendingVideoOverlayEdit?.let {
            check(it == PendingVideoOverlayEdit(projectId, expectedRevision, operationId, change)) {
                "The retained overlay proposal differs. Retry its exact operation."
            }
        }
        stopAudioAudition()
        return projects.reviewVideoOverlay(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitVideoOverlay(review: VideoOverlayReview): ProjectEditState {
        check(!isExporting && session.picker == null && session.relink == null && recoveryError == null)
        val pending = checkNotNull(session.pendingVideoOverlayEdit) { "The exact pending overlay proposal is missing." }
        check(pending == PendingVideoOverlayEdit(review.projectId, review.expectedRevision, review.operationId, review.change)) {
            "The reviewed video overlay differs from the retained proposal."
        }
        val saved = projects.commitVideoOverlay(review)
        try {
            updateSession(session.copy(projectId = saved.project.id, pendingVideoOverlaySelection = null,
                pendingVideoOverlayEdit = null, videoOverlayPicker = null, exportApproval = null, renderApproval = null))
        } catch (error: Exception) {
            throw java.io.IOException("Video overlay saved, but acknowledgement failed. Retry this exact operation.", error)
        }
        return saved
    }

    internal fun discardVideoOverlayWork(): GrantCleanup {
        val pending = synchronized(this) {
            check(!isExporting && (session.picker == null || session.picker == Picker.VIDEO_OVERLAY))
            val submitted = session.pendingVideoOverlayEdit
            if (submitted != null) {
                val state = loadSegmentState(submitted.projectId)
                check(state.lastOperation?.operationId != submitted.operationId) {
                    "This overlay operation may already be saved. Retry its exact acknowledgement before leaving."
                }
            }
            session.pendingVideoOverlaySelection.also {
                updateSession(session.copy(picker = null, pendingProjectId = null, videoOverlayPicker = null,
                    pendingVideoOverlaySelection = null, pendingVideoOverlayEdit = null))
            }
        }
        return if (pending == null) GrantCleanup.NONE else if (pending.hadReadGrant) GrantCleanup.PREEXISTING
            else media.releaseUnused(Uri.parse(pending.uri))
    }

    internal fun beginGraphicSelection(
        projectId: String, purpose: GraphicPickerPurpose, selectedGraphicId: String?,
    ): GraphicPickerContext {
        checkMediaOperation()
        val state = loadSegmentState(projectId)
        val clip = state.project.sequence.clips.first { it.id == state.selectedClipId }
        val existing = selectedGraphicId?.let { id -> state.project.sequence.graphicOverlays.firstOrNull { it.id == id } }
        check(purpose != GraphicPickerPurpose.REPLACE || existing != null) { "Select the graphic to replace." }
        check(purpose != GraphicPickerPurpose.ADD || state.project.sequence.graphicOverlays.size < 3) {
            "The supported profile allows up to three graphic layers."
        }
        val request = GraphicPickerContext(projectId, state.revision, UUID.randomUUID().toString(),
            if (purpose == GraphicPickerPurpose.REPLACE) checkNotNull(existing).id else UUID.randomUUID().toString(),
            UUID.randomUUID().toString(), purpose, clip.id,
            existing?.startUs ?: clip.projectStartUs, existing?.endUs ?: clip.projectEndUs)
        updateSession(session.copy(projectId = projectId, picker = Picker.GRAPHIC,
            pendingProjectId = projectId, graphicPicker = request, exportApproval = null, renderApproval = null))
        return request
    }

    internal fun completeGraphicSelection(requestId: String, uri: Uri?, flags: Int): PendingGraphicSelection? {
        val pending = synchronized(this) {
            val request = checkNotNull(session.graphicPicker) { "The graphic request is no longer pending." }
            check(request.operationId == requestId && session.picker == Picker.GRAPHIC) {
                "This PNG belongs to an older picker request. No read access was acquired."
            }
            if (uri == null) {
                updateSession(session.copy(picker = null, pendingProjectId = null, graphicPicker = null))
                return null
            }
            check(!isExporting)
            val state = loadSegmentState(request.projectId)
            check(state.revision == request.expectedRevision) { "The project changed while choosing a PNG. Cancel this request." }
            require(uri.scheme == "content") { "Select a local document-provider PNG." }
            PendingGraphicSelection(request, uri.toString(), flags, media.access.hasReadGrant(uri)).also {
                updateSession(session.copy(picker = null, pendingProjectId = null, graphicPicker = null,
                    pendingGraphicSelection = it, exportApproval = null, renderApproval = null))
            }
        }
        return refreshGraphicSelection(pending)
    }

    internal fun refreshGraphicSelection(): PendingGraphicSelection =
        refreshGraphicSelection(checkNotNull(session.pendingGraphicSelection) { "No PNG selection is pending." })

    private fun refreshGraphicSelection(pending: PendingGraphicSelection): PendingGraphicSelection {
        val pins = ExportJobStore(getApplication())
        val ownerId = "graphic-acquire-${UUID.randomUUID()}"
        synchronized(this) {
            check(!isExporting && session.pendingGraphicSelection == pending && session.picker == null)
            check(loadSegmentState(pending.context.projectId).revision == pending.context.expectedRevision) {
                "The saved project changed. Discard this PNG request before choosing again."
            }
            pins.pinSourceUris(ownerId, setOf(pending.uri))
        }
        var failure: Exception? = null
        try {
            val uri = Uri.parse(pending.uri)
            media.access.acquireRead(uri, pending.offeredFlags)
            val source = GraphicAssetProbe(getApplication()).probe(uri)
            val metadata = GraphicImportMetadata(source.uri, source.displayName, source.width, source.height,
                source.encodedBytes, source.sha256)
            return pending.copy(source = metadata).also {
                synchronized(this) {
                    check(session.pendingGraphicSelection == pending) { "The PNG request changed during probing." }
                    updateSession(session.copy(pendingGraphicSelection = it))
                }
            }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            pins.unpinSources(ownerId)
            if (!pending.hadReadGrant && session.pendingGraphicSelection?.uri != pending.uri) {
                try { media.releaseUnused(Uri.parse(pending.uri)) }
                catch (cleanup: Exception) {
                    val original = failure
                    if (original != null) original.addSuppressed(cleanup)
                    else throw java.io.IOException("Unused PNG read-access cleanup failed: ${cleanup.message}", cleanup)
                }
            }
        }
    }

    internal fun confirmGraphicRights(confirmed: Boolean) {
        synchronized(this) {
            check(!isExporting && session.pendingGraphicEdit == null) { "Discard the reviewed proposal before changing permission." }
            val selected = checkNotNull(session.pendingGraphicSelection)
            check(selected.source != null) { "Check the PNG source before confirming permission." }
            updateSession(session.copy(pendingGraphicSelection = selected.copy(rightsConfirmed = confirmed)))
        }
    }

    internal fun stageGraphicEdit(pending: PendingGraphicEdit) {
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null &&
            session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null &&
            !session.hasVideoOverlayWork && !session.hasVideoAppendWork) {
            "Finish the current operation first."
        }
        stopAudioAudition()
        synchronized(this) {
            if (session.pendingGraphicEdit == pending) return
            check(session.pendingGraphicEdit == null) { "Discard the reviewed graphic proposal before changing it." }
            val state = loadSegmentState(pending.projectId)
            check(state.revision == pending.expectedRevision) { "The project changed. Review layers again." }
            session.pendingGraphicSelection?.let {
                check(it.rightsConfirmed && it.source != null) { "Confirm permission to use this PNG first." }
                check(pending.operationId == it.context.operationId &&
                    pending.change.assets.any { asset ->
                        asset.id == it.context.assetId && asset.uri == it.uri && asset.sha256 == it.source.sha256
                    } && pending.change.overlays.any { node ->
                        node.id == it.context.nodeId && node.assetId == it.context.assetId
                    }) { "The graphic proposal no longer matches the selected PNG." }
            }
            updateSession(session.copy(projectId = pending.projectId, pendingGraphicEdit = pending,
                exportApproval = null, renderApproval = null))
        }
    }

    internal fun reviewGraphicEdit(
        pending: PendingGraphicEdit, isCancelled: () -> Boolean = { false },
    ): GraphicReview {
        check(!isExporting && session.pendingGraphicEdit == pending) { "The pending graphic proposal changed." }
        stopAudioAudition()
        val result = projects.reviewGraphics(pending.projectId, pending.expectedRevision, pending.operationId,
            pending.change, isCancelled)
        check(session.pendingGraphicEdit == pending) { "The graphic proposal changed during review." }
        return result
    }

    internal fun commitGraphicEdit(review: GraphicReview): ProjectEditState {
        check(!isExporting)
        val pending = checkNotNull(session.pendingGraphicEdit)
        check(pending.projectId == review.projectId && pending.expectedRevision == review.expectedRevision &&
            pending.operationId == review.operationId && pending.change == review.change) {
            "The graphic proposal changed. Review again."
        }
        stopAudioAudition()
        val saved = projects.commitGraphics(review)
        try {
            updateSession(session.copy(projectId = saved.project.id, graphicPicker = null,
                pendingGraphicSelection = null, pendingGraphicEdit = null, exportApproval = null, renderApproval = null))
        } catch (error: Exception) {
            throw java.io.IOException("Graphic layers were saved, but editor acknowledgement failed. Retry the exact proposal.", error)
        }
        return saved
    }

    internal fun discardGraphicWork(): GrantCleanup {
        stopAudioAudition()
        val selected = synchronized(this) {
            check(session.picker == null || session.picker == Picker.GRAPHIC) { "Finish the other document operation first." }
            session.pendingGraphicSelection.also {
                updateSession(session.copy(picker = null, pendingProjectId = null, graphicPicker = null,
                    pendingGraphicSelection = null, pendingGraphicEdit = null))
            }
        }
        return if (selected == null) GrantCleanup.NONE
            else if (selected.hadReadGrant) GrantCleanup.PREEXISTING else media.releaseUnused(Uri.parse(selected.uri))
    }

    internal fun selectSegment(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
    ): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.selectClip(projectId, expectedRevision, operationId, clipId)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun stageSegmentSplit(pending: PendingSegmentSplit) {
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null &&
            session.pendingSegmentSpeed == null && !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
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
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null &&
            session.pendingSegmentSpeed == null && !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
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
        check(!isExporting && session.picker == null && session.relink == null && session.pendingMusic == null &&
            session.pendingSegmentSpeed == null && !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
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

    internal fun stageSegmentSpeed(pending: PendingSegmentSpeed) {
        check(!isExporting && session.picker == null && session.relink == null &&
            session.pendingMusic == null && session.pendingSegmentSplit == null && !session.hasGraphicWork &&
            !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
            "Finish the current edit, source/document selection or export before changing speed."
        }
        stopAudioAudition()
        synchronized(this) {
            if (session.pendingSegmentSpeed == pending) return
            check(session.pendingSegmentSpeed == null) { "Discard the retained speed proposal before starting another." }
            val state = loadSegmentState(pending.projectId)
            check(state.revision == pending.expectedRevision && state.selectedClipId == pending.selectedClipId) {
                "The sequence or selected segment changed. Review speed again."
            }
            updateSession(session.copy(projectId = pending.projectId, pendingSegmentSpeed = pending,
                exportApproval = null, renderApproval = null))
        }
    }

    internal fun discardSegmentSpeed() {
        stopAudioAudition()
        synchronized(this) { updateSession(session.copy(pendingSegmentSpeed = null)) }
    }

    internal fun reviewSegmentSpeed(
        pending: PendingSegmentSpeed, isCancelled: () -> Boolean = { false },
    ): SequenceSpeedReview {
        check(!isExporting && session.picker == null && session.relink == null &&
            session.pendingMusic == null && session.pendingSegmentSplit == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
        check(session.pendingSegmentSpeed == pending) { "The speed proposal changed. Review it again." }
        stopAudioAudition()
        val review = projects.reviewSpeed(pending.projectId, pending.expectedRevision, pending.operationId,
            pending.selectedClipId, pending.speed, isCancelled)
        check(session.pendingSegmentSpeed == pending) { "The speed proposal changed during review." }
        return review
    }

    internal fun commitSegmentSpeed(review: SequenceSpeedReview): ProjectEditState {
        check(!isExporting && session.picker == null && session.relink == null &&
            session.pendingMusic == null && session.pendingSegmentSplit == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
        val pending = checkNotNull(session.pendingSegmentSpeed) { "No segment speed proposal is pending." }
        check(pending.projectId == review.projectId && pending.expectedRevision == review.expectedRevision &&
            pending.operationId == review.operationId && pending.selectedClipId == review.clipId &&
            pending.speed == review.speed) { "The speed proposal changed. Review it again." }
        stopAudioAudition()
        val accepted = projects.commitSpeed(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedTrim(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        sourceStartUs: Long, sourceEndUs: Long, isCancelled: () -> Boolean = { false },
    ): SequenceTrimReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewTrimClip(projectId, expectedRevision, operationId, clipId, sourceStartUs, sourceEndUs, isCancelled)
    }

    internal fun commitSelectedTrim(review: SequenceTrimReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitTrimClip(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewTransition(
        projectId: String, expectedRevision: Long, operationId: String, change: TransitionChange,
        isCancelled: () -> Boolean = { false },
    ): TransitionReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewTransition(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitTransition(review: TransitionReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitTransition(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedMergeNext(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, rightClipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceMergeReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewMergeNext(projectId, expectedRevision, operationId, clipId, rightClipId, isCancelled)
    }

    internal fun commitSelectedMergeNext(review: SequenceMergeReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitMergeNext(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedDuplicate(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, duplicateClipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceDuplicateReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewDuplicate(projectId, expectedRevision, operationId, clipId, duplicateClipId, isCancelled)
    }

    internal fun commitSelectedDuplicate(review: SequenceDuplicateReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitDuplicate(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedMove(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, targetIndex: Int,
        isCancelled: () -> Boolean = { false },
    ): SequenceMoveReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewMove(projectId, expectedRevision, operationId, clipId, targetIndex, isCancelled)
    }

    internal fun commitSelectedMove(review: SequenceMoveReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitMove(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedDelete(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceDeleteReview {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        return projects.reviewDelete(projectId, expectedRevision, operationId, clipId, isCancelled)
    }

    internal fun commitSelectedDelete(review: SequenceDeleteReview): ProjectEditState {
        checkMediaOperation()
        check(session.renderApproval == null && session.exportApproval == null) { "Finish export review first." }
        val accepted = projects.commitDelete(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedPicture(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        visual: ClipVisual, adoptDefaultCanvas: Boolean = false, isCancelled: () -> Boolean = { false },
    ): SelectedPictureReview {
        checkMediaOperation()
        return projects.reviewSelectedPicture(projectId, expectedRevision, operationId, clipId, visual,
            adoptDefaultCanvas, isCancelled)
    }

    internal fun commitSelectedPicture(review: SelectedPictureReview): ProjectEditState {
        checkMediaOperation()
        val accepted = projects.commitSelectedPicture(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSelectedSound(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        audio: ClipAudio, isCancelled: () -> Boolean = { false },
    ): AudioReview {
        checkMediaOperation()
        return projects.reviewSelectedSound(projectId, expectedRevision, operationId, clipId, audio, isCancelled)
    }

    internal fun commitSelectedSound(review: AudioReview): ProjectEditState {
        checkMediaOperation()
        val accepted = projects.commitSelectedSound(review)
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun reviewSequenceTitle(
        projectId: String, expectedRevision: Long, operationId: String, change: TitleChange,
        isCancelled: () -> Boolean = { false },
    ): TitleReview {
        checkMediaOperation()
        return projects.reviewSequenceTitle(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun reviewCaptions(
        projectId: String, expectedRevision: Long, operationId: String, change: CaptionChange,
        isCancelled: () -> Boolean = { false },
    ): CaptionReview {
        checkMediaOperation(allowSubtitleImport = true)
        requireSubtitleCaptionChange(projectId, expectedRevision, operationId, change)
        return projects.reviewCaptions(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitCaptions(review: CaptionReview): ProjectEditState {
        checkMediaOperation(allowSubtitleImport = true)
        requireSubtitleCaptionChange(review.projectId, review.expectedRevision, review.operationId, review.change)
        val accepted = projects.commitCaptions(review)
        if (session.pendingSubtitleImport?.context?.operationId == review.operationId) {
            updateSession(session.copy(pendingSubtitleImport = null))
        }
        acknowledgeSegmentState(accepted)
        return accepted
    }

    internal fun commitSequenceTitle(review: TitleReview): ProjectEditState {
        checkMediaOperation()
        val accepted = projects.commitSequenceTitle(review)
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
                projectId = accepted.project.id, pendingSegmentSplit = null, pendingSegmentSpeed = null,
                exportApproval = null, renderApproval = null,
            ))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Sequence state was saved, but editor journal cleanup failed: ${error.message}. Retry the exact action; do not duplicate it.",
                error,
            )
        }
    }

    internal fun beginMusicSelection(projectId: String, purpose: MusicPickerPurpose, slot: Int = 0): MusicPickerContext {
        return beginMusicSelection(projectId, purpose, sequenceMusic = false, slot = slot)
    }

    internal fun beginSequenceMusicSelection(projectId: String, purpose: MusicPickerPurpose, slot: Int = 0): MusicPickerContext {
        return beginMusicSelection(projectId, purpose, sequenceMusic = true, slot = slot)
    }

    private fun beginMusicSelection(
        projectId: String, purpose: MusicPickerPurpose, sequenceMusic: Boolean, slot: Int,
    ): MusicPickerContext {
        checkMediaOperation()
        require(slot in 0..1) { "Select imported audio lane 1 or 2." }
        if (sequenceMusic) check(session.renderApproval == null && session.exportApproval == null) { "Finish the approved export first." }
        val state = checkNotNull(projects.readEditState(projectId)) { "The project awaiting music is missing." }
        if (!sequenceMusic) state.project.requireSingleClipWorkflow()
        val music = if (slot == 0) state.project.sequence.musicTrack else state.project.sequence.secondMusicTrack
        check((purpose == MusicPickerPurpose.ADD) == (music == null)) {
            "The music track changed. Reopen its controls before selecting a document."
        }
        val request = MusicPickerContext(projectId, state.revision, UUID.randomUUID().toString(), purpose, music?.id, slot)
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
            check(!isExporting && session.pendingMusic == null && session.relink == null && !session.hasVideoOverlayWork) {
                "Finish the current operation first."
            }
            val state = checkNotNull(projects.readEditState(request.projectId)) { "The project awaiting music is missing." }
            check(state.revision == request.expectedRevision) {
                "The project changed while selecting music. Cancel this request and review it again. No access was acquired."
            }
            val previous = if (request.slot == 0) state.project.sequence.musicTrack else state.project.sequence.secondMusicTrack
            check(previous?.id == request.existingMusicId) { "The music track changed. No access was acquired." }
            require(uri.scheme == "content") { "Select a document-provider music file." }
            val document = uri.toString()
            require(state.project.videoSources.none { it.uri == document } &&
                state.project.sequence.graphicAssets.none { it.uri == document }) {
                "A video or graphic document cannot become an imported audio source. No access was acquired."
            }
            val existingSource = state.project.sequence.musicTracks.map { track ->
                state.project.sources.single { it.id == track.sourceId }
            }.distinctBy { it.id }.singleOrNull { it.uri == document }
            require(request.purpose != MusicPickerPurpose.RELINK || existingSource == null ||
                existingSource.id == previous?.sourceId) {
                "That document already belongs to the other imported audio source. Use Replace to reuse its identity; no access was acquired."
            }
            PendingMusicSelection(
                request,
                if (request.purpose == MusicPickerPurpose.RELINK) checkNotNull(previous).sourceId
                else existingSource?.id ?: UUID.randomUUID().toString(),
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
            check(!isExporting && session.picker == null && session.relink == null && !session.hasVideoOverlayWork) {
                "Finish the current operation first."
            }
            val state = checkNotNull(projects.readEditState(pending.context.projectId)) { "The project awaiting music is missing." }
            check(state.revision == pending.context.expectedRevision) {
                "The project changed. Discard this pending selection before choosing music again."
            }
            val previous = if (pending.context.slot == 0) state.project.sequence.musicTrack else state.project.sequence.secondMusicTrack
            check(previous?.id == pending.context.existingMusicId) {
                "The selected imported audio lane changed. Discard this pending selection; no lane was retargeted."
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

    internal fun reviewSequenceMusic(
        projectId: String, expectedRevision: Long, operationId: String, change: AudioChange,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        stopAudioAudition()
        checkSequenceMusicOperation()
        if (projects.readEditState(projectId)?.lastOperation?.operationId != operationId)
            requirePendingMusic(projectId, expectedRevision, change)
        return projects.reviewSequenceMusic(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitSequenceMusic(review: AudioReview): ProjectEditState {
        stopAudioAudition()
        checkSequenceMusicOperation()
        if (projects.readEditState(review.projectId)?.lastOperation?.operationId != review.operationId)
            requirePendingMusic(review.projectId, review.expectedRevision, review.change)
        val accepted = projects.commitSequenceMusic(review)
        try {
            updateSession(session.copy(projectId = accepted.project.id, pendingMusic = null,
                exportApproval = null, renderApproval = null))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Project music was saved, but editor journal cleanup failed: ${error.message}. Retry the exact reviewed action; do not duplicate it.", error)
        }
        return accepted
    }

    private fun checkSequenceMusicOperation() {
        check(!isExporting && session.picker == null && session.relink == null &&
            session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null &&
            !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork &&
            session.renderApproval == null && session.exportApproval == null) {
            "Finish the current operation first."
        }
    }

    internal fun reviewAudio(
        projectId: String,
        expectedRevision: Long,
        operationId: String,
        change: AudioChange,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        stopAudioAudition()
        check(!isExporting && session.picker == null && session.relink == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
        requirePendingMusic(projectId, expectedRevision, change)
        return projects.reviewAudio(projectId, expectedRevision, operationId, change, isCancelled)
    }

    internal fun commitAudio(review: AudioReview): ProjectEditState {
        stopAudioAudition()
        check(!isExporting && session.picker == null && session.relink == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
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
        val put = (if (pending.context.slot == 0) change.music else change.secondMusic) as? MusicEdit.Put
            ?: error("Review or discard the pending music selection in its original imported audio lane first.")
        check((if (pending.context.slot == 0) change.secondMusic else change.music) == MusicEdit.Keep &&
            change.overlayAudio == null) { "The pending picker can only change its originally selected imported audio lane." }
        check(put.track.id == pending.trackId && put.track.sourceId == pending.sourceId &&
            put.source.id == pending.sourceId && put.source.uri == source.uri &&
            put.source.displayName == source.displayName && put.source.durationUs == source.durationUs) {
            "The music selection or its metadata changed. Review it again."
        }
    }

    internal fun listenAudio(
        review: AudioReview, startUs: Long = 0, endUs: Long? = null,
        isCancelled: () -> Boolean = { false },
    ) {
        check(foreground && !cleared && !isExporting && !isCancelled()) { "Audio can only be heard in the foreground editor." }
        require(review.canAudition) { "Resolve the audio review diagnostics before listening." }
        check(session.picker == null && session.relink == null &&
            session.renderApproval == null && session.exportApproval == null) { "Finish the pending document selection or approved export first." }
        val generation = audioGeneration.incrementAndGet()
        synchronized(audioWorkerLock) {
            closeActiveAudition()
            val cancelled = { audioGeneration.get() != generation || !foreground || cleared || isCancelled() }
            if (cancelled()) throw CancellationException("Audio preparation was cancelled.")
            val prepared = SequenceAudioAudition(getApplication()).prepare(review, cancelled) { foreground && !cleared && !isCancelled() }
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
        outputDelivery.cancelPreparation()
        galleryDelivery.leaveForeground()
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

    private fun checkMediaOperation(allowSubtitleImport: Boolean = false) {
        check(!isExporting) { "Wait for export cancellation before changing projects or sources." }
        check(session.subtitleApproval == null && session.subtitlePicker == null &&
            (session.pendingSubtitleImport == null || allowSubtitleImport)) {
            "Finish or discard the subtitle import or separate subtitle export review first."
        }
        check(session.picker == null && session.relink == null && session.pendingMusic == null &&
            session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null && !session.hasGraphicWork &&
            !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
            "Finish or cancel the pending source/music/document selection or segment edit first."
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

    internal fun prepareSubtitleExport(project: EditProject, format: SubtitleFormat): SubtitleApproval {
        checkMediaOperation()
        check(session.exportApproval == null && session.renderApproval == null) { "Finish the pending video export review first." }
        val state = loadSegmentState(project.id)
        check(state.project == project) { "The saved caption ledger changed. Review it again." }
        val approval = SubtitleApproval(project, state.revision, format)
        requireCurrentApproval(approval)
        updateSession(session.copy(subtitleApproval = approval))
        return approval
    }

    internal fun confirmSubtitleExport(approval: SubtitleApproval) {
        check(!isExporting && !isMediaBusy && session.picker == null && !session.hasSubtitleWork && !session.hasVideoOverlayWork)
        check(session.subtitleApproval == approval) { "The separate subtitle export review changed." }
        requireCurrentApproval(approval)
        updateSession(session.copy(subtitleApproval = approval.copy(confirmed = true)))
    }

    @Synchronized
    internal fun beginSubtitleExportDestination(approval: SubtitleApproval): String {
        check(session.subtitleApproval == approval && approval.confirmed && session.picker == null && !session.hasVideoOverlayWork)
        requireCurrentApproval(approval)
        val requestId = UUID.randomUUID().toString()
        updateSession(session.copy(picker = Picker.SUBTITLE_EXPORT, pendingProjectId = approval.project.id,
            subtitleExportRequestId = requestId))
        return requestId
    }

    @Synchronized
    internal fun startSubtitleExport(requestId: String, destination: Uri?, flags: Int = 0) {
        val approval = checkNotNull(session.subtitleApproval) { "The subtitle export approval is missing." }
        check(session.subtitleExportRequestId == requestId && session.picker == Picker.SUBTITLE_EXPORT &&
            session.pendingProjectId == approval.project.id && approval.confirmed) {
            "This destination belongs to another subtitle approval. No job was queued."
        }
        if (destination == null) {
            updateSession(session.copy(picker = null, pendingProjectId = null, subtitleExportRequestId = null))
            return
        }
        check(foreground && !isExporting && !isMediaBusy && !session.hasSubtitleWork && !session.hasVideoOverlayWork)
        requireCurrentApproval(approval)
        queueApprovedExport(approval, destination, flags)
    }

    internal fun confirmExport(approval: ExportApproval) {
        check(!isExporting && !isMediaBusy && session.picker == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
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
        check(!isExporting && !isMediaBusy && session.picker == null && !session.hasVideoOverlayWork) {
            "Finish the current operation first."
        }
        check(session.renderApproval == approval) { "Render review changed. Review again." }
        requireCurrentApproval(approval)
        updateSession(session.copy(renderApproval = RenderApproval(approval.plan, confirmed = true)))
    }

    @Synchronized
    fun startExport(project: EditProject, destination: Uri, flags: Int = 0) {
        check(foreground) { "Export was not started because the editor left the foreground. Check the new destination: $destination" }
        check(!isExporting) { "An export is already running." }
        check(session.relink == null && session.pendingMusic == null && session.pendingSegmentSplit == null &&
            session.pendingSegmentSpeed == null && !session.hasGraphicWork && !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
            "Confirm or cancel the pending source/music replacement or segment edit first."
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
        check(session.relink == null && session.picker == null && session.pendingMusic == null &&
            session.pendingSegmentSplit == null && session.pendingSegmentSpeed == null && !session.hasGraphicWork &&
            !session.hasVideoAppendWork && !session.hasVideoOverlayWork) {
            "Finish the pending source/music/document selection or segment edit first."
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
            updateSession(session.copy(exportApproval = null, renderApproval = null, subtitleApproval = null,
                picker = null, pendingProjectId = null, subtitleExportRequestId = null))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Export was queued, but editor-state cleanup failed: ${error.message}. Follow export status; destination: $destination",
                error,
            )
        }
    }

    fun cancelExport(): Boolean = exportJobs.cancel()
}
