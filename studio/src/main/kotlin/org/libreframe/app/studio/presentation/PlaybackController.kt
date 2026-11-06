package org.libreframe.app.studio.presentation

import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.media.PreviewStatus

/**
 * Play/pause/seek on top of the preview engine plus the per-frame playhead loop. The displayed `isPlaying` is derived
 * from what the user asked for and what the engine reports, so the button never claims playback that is not happening.
 */
internal class PlaybackController(private val core: EditorCore) {
    private var playRequested = false
    private var status = PreviewStatus()
    private var lastError: String? = null
    private var loop: Job? = null
    private var statusJob: Job? = null

    /** Starts following the engine's status. Called again when the engine is replaced, which resets what was known. */
    fun attach() {
        statusJob?.cancel()
        status = PreviewStatus()
        lastError = null
        statusJob = core.scope.launch { core.preview.status.collect(::onStatus) }
    }

    fun toggle() {
        val state = core.current
        when {
            state.isPlaying -> pause()
            state.recording != null -> core.snackbar("Stop recording before you play the project.")
            state.export is ExportUiState.Running -> core.snackbar("Playback is unavailable while exporting.")
            state.totalUs <= 0L -> core.snackbar("There is nothing to play yet. Add a clip first.")
            else -> play(state.totalUs)
        }
    }

    fun pause() {
        playRequested = false
        core.preview.pause()
        refresh()
    }

    fun seek(positionUs: Long, scrubbing: Boolean) {
        val target = positionUs.coerceIn(0L, core.current.totalUs)
        if (scrubbing && (playRequested || core.current.isPlaying)) pause()
        core.setPlayhead(target)
        core.preview.seekTo(target)
    }

    fun onProjectChanged(project: Project) {
        if (project.totalDurationUs <= 0L && (playRequested || core.current.isPlaying)) pause()
    }

    private fun play(totalUs: Long) {
        if (core.playhead.positionUs >= totalUs) {
            core.setPlayhead(0L)
            core.preview.seekTo(0L)
        }
        playRequested = true
        core.preview.play()
        refresh()
    }

    private fun onStatus(next: PreviewStatus) {
        status = next
        core.previewFailed = next.error != null
        if (next.error != lastError) {
            lastError = next.error
            core.update { it.copy(previewError = next.error) }
        }
        if (next.notice != core.current.previewNotice) core.update { it.copy(previewNotice = next.notice) }
        // An engine that reports an error is not going to play; do not leave the button on Pause.
        if (next.error != null && playRequested) pause()
        if (next.ended && playRequested) finishAtEnd()
        refresh()
        // Last: the swap attaches this controller to the new engine and resets what it knew about the old one.
        if (next.fatal) core.recoverPreview()
    }

    private fun finishAtEnd() {
        playRequested = false
        core.preview.pause()
        core.setPlayhead(core.current.totalUs)
    }

    private fun refresh() {
        // Not ready yet counts as playing: the button flips to Pause the moment the user taps it.
        val playing = playRequested && !status.ended && (status.isPlaying || !status.isReady)
        core.update { if (it.isPlaying == playing) it else it.copy(isPlaying = playing) }
        // After a pause request the engine still draws a few frames before it stops; the playhead keeps following them.
        val following = playing || (!playRequested && status.isPlaying)
        if (following) startLoop() else stopLoop()
    }

    private fun startLoop() {
        if (loop?.isActive == true) return
        loop = core.scope.launch {
            // A seek back to 0 is applied asynchronously; only treat "at the end" as real once the playhead moved off it.
            var armed = false
            while (isActive) {
                core.deps.awaitFrame()
                val totalUs = core.current.totalUs
                val positionUs = core.preview.currentPositionUs().coerceIn(0L, totalUs)
                core.setPlayhead(positionUs)
                if (positionUs < totalUs) {
                    armed = true
                } else if (armed) {
                    finishAtEnd()
                    refresh()
                    return@launch
                }
            }
        }
    }

    private fun stopLoop() {
        val wasFollowing = loop != null
        loop?.cancel()
        loop = null
        if (wasFollowing) adoptEnginePosition()
    }

    /**
     * Playback has stopped, so the engine's position is the picture left on screen. A pause lands a few frames after the
     * last loop sample, and Split and the readout must act on the frame the user sees. The end of the project is already exact.
     */
    private fun adoptEnginePosition() {
        val totalUs = core.current.totalUs
        if (status.ended || core.playhead.positionUs >= totalUs) return
        core.setPlayhead(core.preview.currentPositionUs().coerceIn(0L, totalUs))
    }
}
