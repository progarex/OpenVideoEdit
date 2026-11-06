package org.libreframe.app.studio.data

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** What the recorder needs from the platform; [AndroidRecordingEnvironment] is the real implementation. */
internal interface RecordingEnvironment {
    fun hasPermission(): Boolean

    fun usableSpaceBytes(directory: File): Long

    /** Takes exclusive audio focus; [onLost] runs, on any thread, when another app takes the audio session away. */
    fun requestFocus(onLost: () -> Unit): Boolean

    fun abandonFocus()

    /** Duration of a finished take as the platform reads it back, or null when the file is not playable media. */
    fun durationUsOf(file: File): Long?

    fun createCapture(): AudioCapture
}

/** One microphone session. */
internal interface AudioCapture {
    /** Configures and starts recording into [output]; throws on any failure, after which only [release] is called. */
    fun start(output: File, maxDurationMs: Int, maxFileBytes: Long, onInterrupted: (VoiceInterruption) -> Unit)

    /** Finalises the file; throws when nothing usable was recorded. */
    fun stop()

    fun release()
}

/**
 * Records voice takes into app-private storage. Every state change runs on one serial dispatcher, so the microphone,
 * the audio focus, the take files and the flows can never disagree, whichever thread the platform callbacks arrive on.
 *
 * An interruption (error, length or storage limit, audio focus lost) finalises the take and holds it: `stop()` then
 * returns the salvaged take (Keep) and `cancel()` deletes it (Discard). Nothing ever resumes on its own.
 */
internal class MediaRecorderVoiceRecorder(
    private val directory: File,
    private val environment: RecordingEnvironment,
    serial: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) : InterruptibleVoiceRecorder {
    private class Take(val file: File) {
        var capture: AudioCapture? = null
        var startedAtMs = 0L
        var endedAtMs = 0L
        var cleanStop = false
    }

    private val scope = CoroutineScope(SupervisorJob() + serial)
    private val recording = MutableStateFlow(false)
    private val interrupted = MutableStateFlow<VoiceInterruption?>(null)

    // Both are touched only from the serial dispatcher.
    private var active: Take? = null
    private var held: Take? = null

    override val isRecording: StateFlow<Boolean> = recording.asStateFlow()
    override val interruption: StateFlow<VoiceInterruption?> = interrupted.asStateFlow()

    override suspend fun start(): Boolean {
        val outcome = CompletableDeferred<Boolean>()
        scope.launch { outcome.complete(guarded(false) { begin() }) }
        return try {
            outcome.await()
        } catch (e: CancellationException) {
            // The caller gave up waiting; a take nobody owns must not keep the microphone open.
            cancel()
            throw e
        }
    }

    override suspend fun stop(): RecordedVoice? {
        val outcome = CompletableDeferred<RecordedVoice?>()
        scope.launch { outcome.complete(guarded(null) { finish() }) }
        return outcome.await()
    }

    override fun cancel() {
        scope.launch { guarded(Unit) { discard() } }
    }

    private fun begin(): Boolean {
        if (active != null) return false
        abandonHeld()
        if (!environment.hasPermission()) return false
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
        val maxBytes = minOf(MAX_FILE_BYTES, environment.usableSpaceBytes(directory) - RESERVE_BYTES)
        if (maxBytes < MIN_FILE_BYTES) return false

        val take = Take(RecordingFiles.newFile(directory, wallClockMs()))
        RecordingFiles.protect(take.file)
        var focusHeld = false
        try {
            if (!environment.requestFocus { post(take, VoiceInterruption.AUDIO_FOCUS_LOST) }) {
                removeFile(take)
                return false
            }
            focusHeld = true
            val capture = environment.createCapture()
            take.capture = capture
            capture.start(take.file, MAX_DURATION_MS, maxBytes) { reason -> post(take, reason) }
            take.startedAtMs = elapsedMs()
            active = take
            interrupted.value = null
            recording.value = true
            return true
        } catch (e: Exception) {
            take.capture?.let { quietly { it.release() } }
            if (focusHeld) quietly { environment.abandonFocus() }
            removeFile(take)
            return false
        }
    }

    private fun post(take: Take, reason: VoiceInterruption) {
        scope.launch { guarded(Unit) { interrupt(take, reason) } }
    }

    private fun interrupt(take: Take, reason: VoiceInterruption) {
        if (active !== take) return
        active = null
        finalise(take)
        if (take.file.isFile && take.file.length() > 0L) held = take else removeFile(take)
        interrupted.value = reason
        recording.value = false
    }

    private fun finish(): RecordedVoice? {
        val running = active
        if (running != null) {
            active = null
            finalise(running)
            recording.value = false
            return handOver(running)
        }
        val salvaged = held ?: return null
        held = null
        interrupted.value = null
        return handOver(salvaged)
    }

    private fun discard() {
        active?.let { running ->
            active = null
            running.capture?.let { quietly { it.release() } }
            quietly { environment.abandonFocus() }
            removeFile(running)
        }
        held?.let { removeFile(it) }
        held = null
        interrupted.value = null
        recording.value = false
    }

    /** A new take replaces an unresolved one: its file stays on disk, unprotected, for the unreferenced-take prune. */
    private fun abandonHeld() {
        held?.let { RecordingFiles.unprotect(it.file) }
        held = null
        interrupted.value = null
    }

    private fun finalise(take: Take) {
        take.endedAtMs = elapsedMs()
        take.cleanStop = try {
            take.capture?.stop()
            true
        } catch (e: Exception) {
            false
        }
        take.capture?.let { quietly { it.release() } }
        quietly { environment.abandonFocus() }
    }

    private fun handOver(take: Take): RecordedVoice? {
        val file = take.file
        val durationUs = if (file.isFile && file.length() > 0L) {
            environment.durationUsOf(file)
                ?: if (take.cleanStop) (take.endedAtMs - take.startedAtMs) * 1_000L else null
        } else {
            null
        }
        if (durationUs == null || durationUs < MIN_TAKE_US) {
            removeFile(take)
            return null
        }
        RecordingFiles.unprotect(file)
        return RecordedVoice(RecordingFiles.uriOf(file), durationUs)
    }

    private fun removeFile(take: Take) {
        quietly { take.file.delete() }
        RecordingFiles.unprotect(take.file)
    }

    private inline fun <T> guarded(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        fallback
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // Best-effort cleanup.
        }
    }

    companion object {
        const val MAX_DURATION_MS = 60 * 60_000
        const val MAX_FILE_BYTES = 96L * 1024 * 1024
        const val RESERVE_BYTES = 8L * 1024 * 1024
        const val MIN_FILE_BYTES = 4L * 1024 * 1024

        /** Anything shorter is an accidental tap, not a take. */
        const val MIN_TAKE_US = 500_000L
    }
}
