package org.libreframe.app.studio.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.container.StudioDependencies
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.edit.AddTrack
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.RenameProject
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import org.libreframe.app.studio.domain.port.WaveformProvider
import kotlin.coroutines.cancellation.CancellationException

/**
 * Single owner of the editor session: the document and its history, the preview engine, autosave, imports, voice
 * recording and export. The UI only sends [EditorIntent]s and renders [state]; one-shot results arrive as [effects].
 * Everything here runs on the main thread; blocking work goes through the injected IO dispatcher.
 *
 * [projectId] is the library project being opened from the projects home (its store is `deps.projectStore`); a new
 * project gets that id. Without it the session restores whatever draft the store holds and announces the restore.
 */
class EditorViewModel(
    private val deps: StudioDependencies,
    actionBar: (EditorUiState, Long) -> List<ToolState> = ::buildActionBar,
    private val projectId: String? = null,
) : ViewModel() {
    private val core = EditorCore(deps, viewModelScope, deps.previewEngineFactory(), newProject())
    private val draft = DraftSync(core, core.editor.project)
    private val playback = PlaybackController(core)
    private val voice = VoiceRecordingController(core, playback)
    private val importer = MediaImporter(core, playback)
    private val exporter = ExportController(core, playback) { voice.isActive }
    private val subActions = SubActionHandler(core, playback, voice, actionBar)

    /** Intents that arrive before the saved draft has been loaded wait here, so they apply to the restored project. */
    private val pending = ArrayDeque<EditorIntent>()
    private var ready = false
    private var leaving = false
    private var leaveAnyway = false

    val state: StateFlow<EditorUiState> = core.state
    val playhead: PlayheadState = core.playhead
    val effects: Flow<EditorEffect> = core.effects
    val previewPlayer: StateFlow<Player> = core.previewPlayer
    val thumbnails: ThumbnailProvider = deps.thumbnails
    val waveforms: WaveformProvider = deps.waveforms

    init {
        core.onProjectChanged = { project ->
            leaveAnyway = false
            draft.markChanged()
            playback.onProjectChanged(project)
        }
        core.onPreviewReplaced = playback::attach
        playback.attach()
        viewModelScope.launch { restoreDraft() }
    }

    fun onIntent(intent: EditorIntent) {
        core.inBackground = false
        if (ready) handle(intent) else pending.addLast(intent)
    }

    /** Saves the draft now (used when the UI stops). The returned job completes when the write has finished. */
    fun flushDraft(): Job = draft.flush()

    /** The UI left the foreground: pause, close any recording cleanly and persist the draft. */
    fun onHostStopped() {
        core.inBackground = true
        playback.pause()
        voice.onHostStopped()
        draft.flush()
    }

    override fun onCleared() {
        voice.onCleared()
        core.preview.release()
    }

    private fun newProject(): Project {
        val now = deps.clock()
        return Project(id = projectId ?: deps.ids.newId(), createdAtMs = now, updatedAtMs = now)
    }

    private suspend fun restoreDraft() {
        val loaded = try {
            withContext(deps.ioDispatcher) { deps.projectStore.load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProjectLoadResult.Unreadable(e.message.orEmpty(), null)
        }
        // Sources a draft we could not read may still reference must not be treated as abandoned.
        var referenced: Set<String>? = emptySet()
        when (loaded) {
            ProjectLoadResult.Empty -> Unit
            is ProjectLoadResult.Loaded -> {
                draft.adopt(loaded.project)
                // Opening a saved project from the home screen is not a crash recovery, so it is not announced.
                core.restore(loaded.project, restoredFromDraft = projectId == null && !loaded.project.isEmpty)
                referenced = loaded.project.referencedSources()
            }
            is ProjectLoadResult.Unreadable -> {
                val kept = if (loaded.quarantinedAs != null) " The damaged draft was kept aside, not deleted." else ""
                core.snackbar("Your last draft couldn't be opened, so a new project was started.$kept")
                referenced = null
            }
            is ProjectLoadResult.NewerSchema -> {
                core.snackbar(
                    "Your last draft was saved by a newer version of Corto, so it can't be opened here. " +
                        "It was kept, not deleted, and a new project was started.",
                )
                referenced = null
            }
        }
        referenced?.let { pruneRecordings(it) }
        ready = true
        while (pending.isNotEmpty()) handle(pending.removeFirst())
        probeSources()
    }

    private suspend fun pruneRecordings(referenced: Set<String>) {
        try {
            withContext(deps.ioDispatcher) { deps.pruneRecordings(referenced) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Housekeeping only; a leftover take is harmless.
        }
    }

    /** Grants can be revoked between sessions; flag unreadable sources now so export is blocked with a clear reason. */
    private fun probeSources() {
        val sources = core.current.project.referencedSources()
        if (sources.isEmpty()) return
        viewModelScope.launch {
            val unreadable = withContext(deps.ioDispatcher) {
                sources.filterNot { isReadable(it) }
            }
            core.markUnreadable(unreadable)
        }
    }

    private suspend fun isReadable(uri: String): Boolean = try {
        deps.mediaProbe.isReadable(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun handle(intent: EditorIntent) {
        if (isRefused(intent)) return
        when (intent) {
            EditorIntent.NavigateBack -> navigateBack()
            EditorIntent.Undo -> if (core.editor.undo()) core.syncFromEditor()
            EditorIntent.Redo -> if (core.editor.redo()) core.syncFromEditor()
            is EditorIntent.Rename -> rename(intent.name)
            EditorIntent.OpenExport -> exporter.open()

            EditorIntent.TogglePlay -> playback.toggle()
            is EditorIntent.Seek -> playback.seek(intent.positionUs, intent.scrubbing)

            is EditorIntent.SelectClip -> selectClip(intent)
            is EditorIntent.SelectTrack -> selectTrack(intent.trackId)
            EditorIntent.ClearSelection -> core.update {
                it.copy(selection = Selection.None, panel = PanelRules.reconcile(it.panel, null))
            }

            is EditorIntent.ToggleTool -> toggleTool(intent.tool)
            is EditorIntent.RunSubAction -> subActions.run(intent.action)
            EditorIntent.ClosePanel -> core.update { it.copy(panel = null) }
            is EditorIntent.OpenTransition -> subActions.openTransition(intent.leftClipId)
            is EditorIntent.ApplyTransition -> subActions.applyTransition(intent.leftClipId, intent.type, intent.durationUs)
            is EditorIntent.PreviewTransition -> subActions.previewTransition(intent.leftClipId)
            is EditorIntent.PrepareTransition -> subActions.prepareTransition(intent.leftClipId, intent.type, intent.durationUs)

            is EditorIntent.Edit -> {
                core.execute(intent.command)
                // A rejected or no-op edit leaves the project untouched, so drop the gesture's preview override here.
                core.clearLiveOverrides()
            }
            is EditorIntent.LiveUpdate -> liveUpdate(intent)
            is EditorIntent.TrimDrag -> trimDrag(intent)
            is EditorIntent.AddTrack -> addTrack(intent)
            is EditorIntent.AddSticker -> subActions.addSticker(intent.stickerId)

            is EditorIntent.MediaPicked -> importer.import(intent.kind, intent.uris)
            is EditorIntent.RecordPermissionResult -> voice.permissionResult(intent.granted)
            EditorIntent.StopRecording -> voice.stop()
            EditorIntent.CancelRecording -> voice.cancel()

            is EditorIntent.StartExport -> exporter.start(intent.settings)
            EditorIntent.CancelExport -> exporter.cancel()
            EditorIntent.DismissExport -> exporter.dismiss()
            EditorIntent.ShareExport -> exporter.share()

            is EditorIntent.SetZoom -> setZoom(intent.dpPerSecond)
            EditorIntent.DismissPreviewError -> core.update { it.copy(previewError = null) }
        }
    }

    /** Edits are refused (with a reason) while an export renders the project or an import is still planning against it. */
    private fun isRefused(intent: EditorIntent): Boolean {
        val state = core.current
        if (intent is EditorIntent.LiveUpdate) return state.export is ExportUiState.Running
        val mutates = when (intent) {
            is EditorIntent.Edit, is EditorIntent.RunSubAction, is EditorIntent.AddTrack, is EditorIntent.AddSticker,
            is EditorIntent.ApplyTransition,
            is EditorIntent.PrepareTransition,
            is EditorIntent.MediaPicked,
            is EditorIntent.Rename, EditorIntent.Undo, EditorIntent.Redo -> true
            is EditorIntent.TrimDrag -> intent.phase == DragPhase.END
            else -> false
        }
        if (!mutates) return false
        return when {
            state.export is ExportUiState.Running -> {
                core.snackbar("Wait for the export to finish, or cancel it first.")
                true
            }
            state.busyMessage != null -> {
                core.snackbar("Please wait for the import to finish.")
                true
            }
            else -> false
        }
    }

    private fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed != core.current.project.name) core.execute(RenameProject(trimmed))
    }

    private fun selectClip(intent: EditorIntent.SelectClip) {
        val track = core.current.project.trackOf(intent.clipId) ?: return
        core.selectClip(track.id, intent.clipId)
    }

    private fun selectTrack(trackId: String) {
        if (core.current.project.track(trackId) == null) return
        core.update { it.copy(selection = Selection(trackId, null), panel = PanelRules.reconcile(it.panel, null)) }
    }

    private fun toggleTool(tool: PrimaryTool) {
        core.update { state ->
            val next = if (state.expandedTool == tool) null else tool
            state.copy(expandedTool = next, panel = state.panel?.takeIf { PanelRules.owner(it) == next })
        }
    }

    private fun liveUpdate(intent: EditorIntent.LiveUpdate) {
        if (core.current.project.clip(intent.clipId) == null) return
        core.setLive(intent.clipId, intent.params)
    }

    private fun addTrack(intent: EditorIntent.AddTrack) {
        val trackId = deps.ids.newId()
        if (core.execute(AddTrack(trackId, intent.type)) is EditOutcome.Applied) {
            core.update { it.copy(selection = Selection(trackId, null)) }
        }
    }

    private fun trimDrag(drag: EditorIntent.TrimDrag) {
        when (drag.phase) {
            DragPhase.START, DragPhase.MOVE -> {
                val uri = core.current.project.clip(drag.clipId)?.sourceUri ?: return
                core.update { it.copy(trimPreview = TrimPreview(uri, drag.sourceUs)) }
            }
            DragPhase.END -> {
                core.update { it.copy(trimPreview = null) }
                core.execute(TrimClip(drag.clipId, drag.edge, drag.sourceUs))
            }
            DragPhase.CANCEL -> core.update { it.copy(trimPreview = null) }
        }
    }

    private fun setZoom(dpPerSecond: Float) {
        if (dpPerSecond.isNaN()) return
        core.update {
            it.copy(dpPerSecond = dpPerSecond.coerceIn(EditorUiState.MIN_DP_PER_SECOND, EditorUiState.MAX_DP_PER_SECOND))
        }
    }

    private fun navigateBack() {
        val state = core.current
        when {
            state.export is ExportUiState.Running ->
                core.snackbar("An export is running. Cancel it first if you want to leave.")
            state.recording != null || voice.isActive ->
                core.snackbar("Finish or cancel the voice recording before you leave.")
            else -> leave()
        }
    }

    // Leaving always tries to persist first; if that fails the user is told once and the next back press leaves anyway.
    private fun leave() {
        if (leaving) return
        leaving = true
        viewModelScope.launch {
            try {
                val saved = draft.flushAndWait(notify = false)
                if (saved || leaveAnyway) {
                    core.emit(EditorEffect.NavigateBack)
                } else {
                    leaveAnyway = true
                    core.snackbar("Couldn't save your draft. Tap back again to leave without saving.")
                }
            } finally {
                leaving = false
            }
        }
    }

    class Factory(private val deps: StudioDependencies, private val projectId: String? = null) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(EditorViewModel::class.java)) { "Unknown ViewModel class: ${modelClass.name}" }
            return EditorViewModel(deps, projectId = projectId) as T
        }
    }
}
