package org.libreframe.app.studio.data

import kotlinx.coroutines.flow.StateFlow

sealed interface PublishResult {
    data class Saved(val uri: String, val displayName: String) : PublishResult
    data class Failed(val reason: String) : PublishResult
}

/** Moves a finished export out of app cache into the public gallery (MediaStore Movies/Corto) without overwriting. */
interface OutputPublisher {
    suspend fun publish(filePath: String, displayName: String): PublishResult
}

data class RecordedVoice(val uri: String, val durationUs: Long)

/** Local microphone recording into app-private storage. The caller must already hold RECORD_AUDIO. */
interface VoiceRecorder {
    val isRecording: StateFlow<Boolean>

    /** Starts recording; false if the microphone is unavailable or the permission is missing. */
    suspend fun start(): Boolean

    /** Finishes the take; null when nothing usable was recorded. */
    suspend fun stop(): RecordedVoice?

    /** Discards the take in progress. */
    fun cancel()
}
