package org.libreframe.app.studio.presentation

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import org.libreframe.app.studio.container.StudioDependencies
import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.TimelineEditor
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.usecase.MediaPlanner
import org.libreframe.app.studio.media.PreviewEngine
import kotlin.coroutines.cancellation.CancellationException

/** Source URIs of every media clip and imported sticker/picture in the project (text and bundled stickers have none). */
internal fun Project.referencedSources(): Set<String> =
    tracks.flatMapTo(HashSet()) { track -> track.clips.mapNotNull { it.sourceUri ?: it.graphicUri } }

/**
 * State and plumbing shared by the ViewModel's controllers: the document ([editor]), the UI state, the effect channel
 * and the preview engine hand-off. Main-thread only; the controllers all run in the ViewModel scope.
 */
internal class EditorCore(
    val deps: StudioDependencies,
    val scope: CoroutineScope,
    preview: PreviewEngine,
    initialProject: Project,
) {
    /** The engine in use. Replaced after the engine reported a fatal error, at once by [recoverPreview] or else by the next change of the document. */
    var preview: PreviewEngine = preview
        private set

    private val mutablePreviewPlayer = MutableStateFlow(preview.player)

    /** The player the UI draws into. Emits again whenever the engine is replaced, so the screen always rebinds. */
    val previewPlayer: StateFlow<Player> = mutablePreviewPlayer.asStateFlow()

    /**
     * Mirrors whether the engine currently reports an error. A Media3 CompositionPlayer that failed never recovers, so
     * the next change of the document swaps in a fresh engine instead of feeding the dead one.
     */
    var previewFailed = false

    private val recoveries = ArrayDeque<Long>()

    /** Runs after the engine was replaced, so whatever observed the old one can attach to the new one. */
    var onPreviewReplaced: () -> Unit = {}

    val editor = TimelineEditor(initialProject)
    val playhead = PlayheadState()
    val planner = MediaPlanner(deps.mediaProbe, deps.ids)

    private val mutableState = MutableStateFlow(
        EditorUiState(project = initialProject, transitionPreviewUnavailableReason = deps.transitionPreviewUnavailableReason),
    )
    val state: StateFlow<EditorUiState> = mutableState.asStateFlow()
    val current: EditorUiState get() = mutableState.value

    private val effectChannel = Channel<EditorEffect>(Channel.UNLIMITED)
    val effects: Flow<EditorEffect> = effectChannel.receiveAsFlow()

    /** Sources a readability probe could not open; the UI sees only those the project still references. */
    private val unreadable = mutableSetOf<String>()
    private val liveOverrides = mutableSetOf<String>()

    /** Runs after every change of the document (edit, undo, redo, restore). */
    var onProjectChanged: (Project) -> Unit = {}

    /** True between the host stopping and the next user intent; changes are then persisted immediately. */
    var inBackground = false

    fun update(transform: (EditorUiState) -> EditorUiState) {
        mutableState.update(transform)
    }

    fun emit(effect: EditorEffect) {
        effectChannel.trySend(effect)
    }

    fun snackbar(message: String, actionLabel: String? = null, action: EditorIntent? = null) {
        emit(EditorEffect.Snackbar(message, actionLabel, action))
    }

    fun haptic(kind: HapticKind) {
        emit(EditorEffect.Haptic(kind))
    }

    fun reject(rejection: Rejection) {
        snackbar(RejectionCopy.message(rejection))
        if (rejection is Rejection.DurationCapExceeded) haptic(HapticKind.LIMIT_REACHED)
    }

    /** Runs [command] through the history. Returns null if it threw; a rejection has already been reported. */
    fun execute(command: EditCommand): EditOutcome? {
        val outcome = try {
            editor.execute(command)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            snackbar("Something went wrong with that change. Your project was not modified.")
            return null
        }
        when (outcome) {
            is EditOutcome.Applied -> syncFromEditor()
            is EditOutcome.Rejected -> reject(outcome.rejection)
        }
        return outcome
    }

    /** Publishes the editor's document to the UI state and the preview engine. Idempotent. */
    fun syncFromEditor() {
        val project = editor.project
        val changed = project !== current.project
        if (changed) {
            if (previewFailed) replacePreview()
            preview.setProject(project)
            // After setProject, so a paused frame never flashes the old value between the two calls.
            clearLiveOverrides()
        }
        update { state ->
            val selection = SelectionRules.reconcile(project, state.selection)
            state.copy(
                project = project,
                selection = selection,
                panel = PanelRules.reconcile(state.panel, selection.clipId?.let(project::clip)),
                canUndo = editor.canUndo,
                canRedo = editor.canRedo,
                undoLabel = editor.undoLabel,
                redoLabel = editor.redoLabel,
                missingSources = unreadable.intersect(project.referencedSources()),
                trimPreview = if (changed) null else state.trimPreview,
            )
        }
        if (changed) {
            clampPlayhead(project.totalDurationUs)
            onProjectChanged(project)
        }
    }

    fun selectClip(trackId: String, clipId: String) {
        update { state ->
            val clip = state.project.clip(clipId)
            state.copy(selection = Selection(trackId, clipId), panel = PanelRules.reconcile(state.panel, clip))
        }
    }

    fun setLive(clipId: String, params: LiveClipParams?) {
        if (params == null) liveOverrides.remove(clipId) else liveOverrides.add(clipId)
        preview.setLive(clipId, params)
    }

    fun clearLiveOverrides() {
        if (liveOverrides.isEmpty()) return
        val clipIds = liveOverrides.toList()
        liveOverrides.clear()
        clipIds.forEach { preview.setLive(it, null) }
    }

    fun setPlayhead(positionUs: Long) {
        playhead.positionUs = positionUs
    }

    fun markUnreadable(uris: Collection<String>) {
        if (uris.isEmpty() || !unreadable.addAll(uris)) return
        refreshMissing()
    }

    fun markReadable(uris: Collection<String>) {
        if (uris.isEmpty() || !unreadable.removeAll(uris.toSet())) return
        refreshMissing()
    }

    private fun refreshMissing() {
        update { it.copy(missingSources = unreadable.intersect(it.project.referencedSources())) }
    }

    /** Replaces the document after a draft restore and forgets history. */
    fun restore(project: Project, restoredFromDraft: Boolean) {
        editor.reset(project)
        syncFromEditor()
        setPlayhead(0L)
        update { it.copy(selection = Selection.None, draftRestored = restoredFromDraft) }
    }

    /**
     * Swaps a failed preview engine for a fresh one that starts at the playhead; the caller then feeds it the project.
     * False when no engine could be created (the banner says so and the next change of the document tries again).
     */
    private fun replacePreview(): Boolean {
        preview.release()
        val fresh = try {
            deps.previewEngineFactory()
        } catch (e: Exception) {
            update { it.copy(previewError = "The preview couldn't restart. Your project is safe; try another edit or reopen the editor.") }
            return false
        }
        previewFailed = false
        preview = fresh
        mutablePreviewPlayer.value = fresh.player
        fresh.seekTo(playhead.positionUs)
        onPreviewReplaced()
        update { it.copy(previewError = null, previewNotice = null) }
        return true
    }

    /**
     * The engine reported a fatal error: swaps in a fresh engine and feeds it the project right away, so the preview does
     * not stay black until the next edit. Bounded, so an engine that keeps failing ends in the error banner, which the
     * next change of the document still retries.
     */
    fun recoverPreview() {
        val now = deps.clock()
        while (recoveries.isNotEmpty() && now - recoveries.first() >= RECOVERY_WINDOW_MS) recoveries.removeFirst()
        if (recoveries.size >= MAX_RECOVERIES_PER_WINDOW) return
        recoveries.addLast(now)
        if (replacePreview()) preview.setProject(editor.project)
    }

    private fun clampPlayhead(totalUs: Long) {
        if (playhead.positionUs <= totalUs) return
        playhead.positionUs = totalUs
        preview.seekTo(totalUs)
    }

    private companion object {
        const val RECOVERY_WINDOW_MS = 30_000L
        const val MAX_RECOVERIES_PER_WINDOW = 3
    }
}
