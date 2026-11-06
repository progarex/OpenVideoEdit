package org.libreframe.app.studio.data

import kotlinx.coroutines.flow.StateFlow

/** Why a take ended before the user asked for it. The take recorded so far is kept; nothing resumes by itself. */
enum class VoiceInterruption {
    /** The recording length limit was reached. */
    MAX_DURATION,

    /** The device is running out of free storage. */
    STORAGE_FULL,

    /** Another app (a call, an alarm, another recorder) took the audio session. */
    AUDIO_FOCUS_LOST,

    /** The platform recorder reported an error. */
    RECORDER_ERROR,
}

/**
 * Additive extension of [VoiceRecorder] implemented by the recorder from [StudioData.createVoiceRecorder] (cast to read it).
 * When a take is interrupted, `isRecording` turns false and [interruption] names the reason. The salvaged take is held until
 * the caller resolves it: `stop()` returns it (Keep, or null when nothing usable was recorded) and `cancel()` deletes it
 * (Discard). Both clear [interruption]. Starting a new take abandons an unresolved one.
 */
interface InterruptibleVoiceRecorder : VoiceRecorder {
    val interruption: StateFlow<VoiceInterruption?>
}
