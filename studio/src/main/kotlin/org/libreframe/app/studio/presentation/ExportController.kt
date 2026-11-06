package org.libreframe.app.studio.presentation

import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.data.PublishResult
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.port.ExportProgress
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The export state machine: Idle -> Configuring -> Running -> Done | Failed | back to Configuring (cancelled).
 * The project is snapshotted when the export starts, so later edits (which are refused meanwhile) can never change the
 * file being rendered. Rendering and gallery publishing are separate steps; once publishing has begun the export can
 * no longer be cancelled, so a finished file is never half-moved.
 */
internal class ExportController(
    private val core: EditorCore,
    private val playback: PlaybackController,
    private val isRecordingActive: () -> Boolean,
) {
    private var job: Job? = null
    private var ticker: Job? = null
    private var publishing = false
    private var cancelling = false
    private var lastSettings = ExportSettings()

    fun blockedReason(state: EditorUiState = core.current): String? = when {
        isRecordingActive() -> "Finish or cancel the voice recording before exporting."
        state.busyMessage != null -> "Wait for the import to finish before exporting."
        state.project.isEmpty -> "Add at least one clip before exporting."
        state.missingSources.isNotEmpty() -> "Some media can no longer be opened. Delete those clips or add the media again."
        else -> null
    }

    fun open() {
        if (core.current.export is ExportUiState.Running) return
        core.update { it.copy(export = ExportUiState.Configuring(lastSettings, blockedReason(it))) }
    }

    fun start(settings: ExportSettings) {
        val state = core.current
        if (state.export !is ExportUiState.Configuring || job?.isActive == true) return
        lastSettings = settings
        val reason = blockedReason(state)
        if (reason != null) {
            core.update { it.copy(export = ExportUiState.Configuring(settings, reason)) }
            return
        }
        val snapshot = state.project
        playback.pause()
        // Running is set before anything is launched: a second StartExport now fails the state check above.
        core.update { it.copy(export = ExportUiState.Running(settings, 0f, 0L)) }
        publishing = false
        startTicker()
        job = core.scope.launch { run(snapshot, settings) }
    }

    fun cancel() {
        val running = core.current.export as? ExportUiState.Running ?: return
        val active = job ?: return
        if (publishing || cancelling) return
        cancelling = true
        core.scope.launch {
            try {
                active.cancelAndJoin()
            } finally {
                cancelling = false
            }
            // Done and Failed are final: only a still-running state goes back to the settings.
            core.update { state ->
                if (state.export is ExportUiState.Running) {
                    state.copy(export = ExportUiState.Configuring(running.settings, blockedReason(state)))
                } else {
                    state
                }
            }
        }
    }

    fun dismiss() {
        if (core.current.export is ExportUiState.Running) return
        core.update { it.copy(export = ExportUiState.Idle) }
    }

    fun share() {
        val done = core.current.export as? ExportUiState.Done ?: return
        core.emit(EditorEffect.Share(done.savedUri))
    }

    private suspend fun run(project: Project, settings: ExportSettings) {
        var renderedPath: String? = null
        try {
            if (!sourcesStillReadable(project, settings)) return

            var terminal: ExportProgress? = null
            core.deps.exportEngine.export(project, settings).collect { progress ->
                when (progress) {
                    ExportProgress.Started -> Unit
                    is ExportProgress.Running -> setFraction(progress.fraction)
                    is ExportProgress.Completed -> {
                        renderedPath = progress.filePath
                        terminal = progress
                    }
                    is ExportProgress.Failed, ExportProgress.Cancelled -> terminal = progress
                }
            }
            when (val result = terminal) {
                is ExportProgress.Completed -> publish(project, result.filePath)
                is ExportProgress.Failed -> setFinal(ExportUiState.Failed(result.error.message, result.error.technical ?: result.error.code))
                ExportProgress.Cancelled -> setFinal(ExportUiState.Configuring(settings, blockedReason()))
                else -> setFinal(ExportUiState.Failed("The export stopped unexpectedly. Please try again."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setFinal(ExportUiState.Failed("The export could not be completed. Please try again.", e.toString()))
        } finally {
            ticker?.cancel()
            publishing = false
            renderedPath?.let { deleteLeftover(it) }
        }
    }

    /** Last check before rendering: grants can be revoked at any time. Returns false after sending the user back. */
    private suspend fun sourcesStillReadable(project: Project, settings: ExportSettings): Boolean {
        val unreadable = withContext(core.deps.ioDispatcher) {
            project.referencedSources().filterNot { core.deps.mediaProbe.isReadable(it) }
        }
        if (unreadable.isEmpty()) return true
        core.markUnreadable(unreadable)
        setFinal(ExportUiState.Configuring(settings, blockedReason()))
        return false
    }

    private suspend fun publish(project: Project, filePath: String) {
        publishing = true
        val displayName = ExportNaming.fileName(project.name, core.deps.clock())
        val result = withContext(NonCancellable) {
            withContext(core.deps.ioDispatcher) { core.deps.outputPublisher.publish(filePath, displayName) }
        }
        when (result) {
            is PublishResult.Saved -> {
                setFinal(ExportUiState.Done(result.uri, result.displayName))
                core.haptic(HapticKind.CONFIRM)
            }
            // The publisher's reason is already plain language ("not enough free storage", "needs Android 10"...).
            is PublishResult.Failed -> setFinal(
                ExportUiState.Failed(
                    message = if (result.reason.isBlank()) PUBLISH_FAILED else "$PUBLISH_FAILED_PREFIX ${result.reason}",
                    technical = "Saving to the gallery failed: ${result.reason.ifBlank { "no reason given" }}",
                ),
            )
        }
    }

    private fun setFraction(fraction: Float) {
        val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        core.update { state ->
            val running = state.export as? ExportUiState.Running ?: return@update state
            state.copy(export = running.copy(fraction = maxOf(running.fraction, clamped)))
        }
    }

    private fun setFinal(next: ExportUiState) {
        core.update { it.copy(export = next) }
    }

    private fun startTicker() {
        ticker?.cancel()
        val startedAtMs = core.deps.clock()
        ticker = core.scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val elapsedMs = (core.deps.clock() - startedAtMs).coerceAtLeast(0L)
                core.update { state ->
                    val running = state.export as? ExportUiState.Running ?: return@update state
                    state.copy(export = running.copy(elapsedMs = elapsedMs))
                }
            }
        }
    }

    // A successful publish moves the file away; whatever is still here belongs to a failed or cancelled attempt.
    private suspend fun deleteLeftover(path: String) {
        withContext(NonCancellable) {
            withContext(core.deps.ioDispatcher) { runCatching { File(path).delete() } }
        }
    }

    private companion object {
        const val TICK_MS = 500L
        const val PUBLISH_FAILED_PREFIX = "The video was created but couldn't be saved to your gallery."
        const val PUBLISH_FAILED = "$PUBLISH_FAILED_PREFIX Check your free storage and try again."
    }
}
