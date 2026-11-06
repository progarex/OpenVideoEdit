package org.libreframe.app.studio.presentation

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.data.InterruptibleVoiceRecorder
import org.libreframe.app.studio.data.RecordedVoice
import org.libreframe.app.studio.data.VoiceInterruption
import org.libreframe.app.studio.domain.edit.DeleteClip
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.Timecode
import kotlin.coroutines.cancellation.CancellationException

/**
 * Voice recording flow: permission result, start, elapsed ticker, stop/cancel and the safe handling of interruptions
 * (another app takes the microphone, storage runs out, the app goes to the background). Nothing records until the
 * user has tapped Record voice and the microphone permission was granted; a take that ends early is kept, not lost.
 */
internal class VoiceRecordingController(
    private val core: EditorCore,
    private val playback: PlaybackController,
) {
    private var startJob: Job? = null
    private var ticker: Job? = null
    private var watcher: Job? = null
    private var finishing = false
    private var recordStartUs = 0L
    private var startedAtMs = 0L

    private val recorder get() = core.deps.voiceRecorder

    /** True from the moment a start was requested until the take has been stored or discarded. */
    val isActive: Boolean
        get() = core.current.recording != null || startJob?.isActive == true || finishing

    fun requestPermission() {
        if (isActive) return
        core.emit(EditorEffect.RequestRecordPermission)
    }

    fun permissionResult(granted: Boolean) {
        if (!granted) {
            core.snackbar("Microphone access was declined, so voice recording is off. Everything else still works.")
            return
        }
        if (isActive) return
        if (core.current.export is ExportUiState.Running) {
            core.snackbar("Recording is unavailable while exporting.")
            return
        }
        start()
    }

    fun stop() {
        finish(interrupted = false, background = false)
    }

    fun cancel() {
        if (finishing) return
        if (core.current.recording == null && startJob?.isActive != true) return
        stopJobs()
        recorder.cancel()
        core.update { it.copy(recording = null) }
    }

    /** The app left the foreground: Android silences background microphone input, so close the take cleanly now. */
    fun onHostStopped() {
        if (core.current.recording != null) {
            finish(interrupted = true, background = true)
        } else if (startJob?.isActive == true) {
            stopJobs()
            recorder.cancel()
        }
    }

    fun onCleared() {
        if (core.current.recording != null || startJob?.isActive == true) recorder.cancel()
    }

    private fun start() {
        startJob = core.scope.launch {
            playback.pause()
            val started = try {
                recorder.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!started) {
                core.snackbar("Couldn't start recording. The microphone may be in use by another app.")
                return@launch
            }
            recordStartUs = core.playhead.positionUs
            startedAtMs = core.deps.clock()
            core.update { it.copy(recording = RecordingUiState(0L)) }
            core.haptic(HapticKind.CONFIRM)
            startTicker()
            startWatcher()
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = core.scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val elapsedMs = (core.deps.clock() - startedAtMs).coerceAtLeast(0L)
                core.update { state -> if (state.recording == null) state else state.copy(recording = RecordingUiState(elapsedMs)) }
            }
        }
    }

    // The recorder reports an interruption by turning isRecording off; the take so far is held until stop() collects it.
    private fun startWatcher() {
        watcher?.cancel()
        watcher = core.scope.launch {
            recorder.isRecording.first { !it }
            finish(interrupted = true, background = false)
        }
    }

    private fun stopJobs() {
        ticker?.cancel()
        watcher?.cancel()
        startJob?.cancel()
    }

    private fun finish(interrupted: Boolean, background: Boolean) {
        if (finishing || core.current.recording == null) return
        finishing = true
        val reason = (recorder as? InterruptibleVoiceRecorder)?.interruption?.value
        ticker?.cancel()
        watcher?.cancel()
        // A new coroutine, never a child of the watcher that may be calling this and was just cancelled.
        core.scope.launch {
            try {
                val take = try {
                    recorder.stop()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                core.update { it.copy(recording = null) }
                if (take == null) {
                    core.snackbar("Nothing usable was recorded, so no audio was added.")
                } else {
                    store(take, interrupted, background, reason)
                }
            } finally {
                finishing = false
            }
        }
    }

    private suspend fun store(take: RecordedVoice, interrupted: Boolean, background: Boolean, reason: VoiceInterruption?) {
        val project = core.current.project
        val startUs = recordStartUs
        val plan = withContext(core.deps.ioDispatcher) { core.planner.addAudio(project, take.uri, startUs, VOICE_LABEL) }
        val command = plan.command
        if (command == null) {
            val message = ImportReport.message(1, 0, plan.skipped, plan.rejection) ?: "The recording couldn't be added."
            core.snackbar(message)
            if (plan.rejection is Rejection.DurationCapExceeded) core.haptic(HapticKind.LIMIT_REACHED)
            return
        }
        if (core.execute(command) !is EditOutcome.Applied) return
        val clipId = plan.addedClipIds.firstOrNull()
        clipId?.let { id -> core.current.project.trackOf(id)?.let { core.selectClip(it.id, id) } }

        val clamped = plan.rejection is Rejection.DurationCapExceeded
        if (clamped) core.haptic(HapticKind.LIMIT_REACHED)
        when {
            interrupted -> {
                val kept = "Kept what was recorded (${Timecode.clock(take.durationUs)})."
                val extra = if (clamped) " It was shortened to fit the ${RejectionCopy.capLabel()} project limit." else ""
                core.snackbar(
                    message = "${interruptionCopy(reason, background)} $kept$extra",
                    actionLabel = "Discard",
                    action = clipId?.let { EditorIntent.Edit(DeleteClip(it)) },
                )
            }

            clamped -> core.snackbar("Shortened to fit the ${RejectionCopy.capLabel()} project limit.")
            else -> core.haptic(HapticKind.CONFIRM)
        }
    }

    private fun interruptionCopy(reason: VoiceInterruption?, background: Boolean): String = when {
        background -> "Recording stopped because Corto went to the background."
        reason == VoiceInterruption.MAX_DURATION -> "Recording reached its maximum length."
        reason == VoiceInterruption.STORAGE_FULL -> "Recording stopped because the device is almost out of storage."
        reason == VoiceInterruption.AUDIO_FOCUS_LOST -> "Recording stopped because another app took the microphone."
        reason == VoiceInterruption.RECORDER_ERROR -> "Recording stopped because of a microphone error."
        else -> "Recording was interrupted."
    }

    private companion object {
        const val TICK_MS = 250L
        const val VOICE_LABEL = "Voice"
    }
}
