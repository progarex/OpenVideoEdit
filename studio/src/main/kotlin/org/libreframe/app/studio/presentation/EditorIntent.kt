package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.TransitionType

/** STICKER_FILE: any image file (transparent PNG/WebP stickers); PICTURE: the photo picker, images only. */
enum class PickerKind { VIDEOS_APPEND, VIDEOS_AT_PLAYHEAD, OVERLAY_VIDEO, AUDIO_FILE, STICKER_FILE, PICTURE }

enum class DragPhase { START, MOVE, END, CANCEL }

/** Everything the UI can ask for. The ViewModel maps intents to domain commands, engine calls and effects. */
sealed interface EditorIntent {
    // top bar
    data object NavigateBack : EditorIntent
    data object Undo : EditorIntent
    data object Redo : EditorIntent
    data class Rename(val name: String) : EditorIntent
    data object OpenExport : EditorIntent

    // playback
    data object TogglePlay : EditorIntent

    /** Scrubbing seeks are throttled by the engine; the playhead state is updated immediately. */
    data class Seek(val positionUs: Long, val scrubbing: Boolean = false) : EditorIntent

    // selection
    data class SelectClip(val trackId: String, val clipId: String) : EditorIntent
    data class SelectTrack(val trackId: String) : EditorIntent
    data object ClearSelection : EditorIntent

    // bottom bar
    data class ToggleTool(val tool: PrimaryTool) : EditorIntent
    data class RunSubAction(val action: SubAction) : EditorIntent
    data object ClosePanel : EditorIntent
    data class OpenTransition(val leftClipId: String) : EditorIntent
    data class ApplyTransition(val leftClipId: String, val type: TransitionType, val durationUs: Long) : EditorIntent
    data class PreviewTransition(val leftClipId: String) : EditorIntent
    data class PrepareTransition(val leftClipId: String, val type: TransitionType, val durationUs: Long) : EditorIntent

    /** Executes a domain command; a rejection becomes a snackbar (+ haptic when the 60:00 cap is hit). */
    data class Edit(val command: EditCommand) : EditorIntent

    /**
     * Preview-only override while a gesture/slider is active (no undo entry, no re-prepare). Commit the final value
     * with [Edit]; the ViewModel clears the override for that clip after any [Edit].
     */
    data class LiveUpdate(val clipId: String, val params: LiveClipParams?) : EditorIntent

    /**
     * Trim handle drag. MOVE only updates the frame preview; END commits ONE TrimClip (one undo step) and reports a
     * rejection. [sourceUs] is a source-time position already clamped by the UI with TrimBounds/SnapEngine.
     */
    data class TrimDrag(val clipId: String, val edge: TrimEdge, val sourceUs: Long, val phase: DragPhase) : EditorIntent

    data class AddTrack(val type: TrackType) : EditorIntent

    /** Places the bundled Corto sticker [stickerId] at the playhead on a sticker lane (one undo step). */
    data class AddSticker(val stickerId: String) : EditorIntent

    // media results (picker/permission callbacks from the Activity)
    data class MediaPicked(val kind: PickerKind, val uris: List<String>) : EditorIntent
    data class RecordPermissionResult(val granted: Boolean) : EditorIntent
    data object StopRecording : EditorIntent
    data object CancelRecording : EditorIntent

    // export
    data class StartExport(val settings: ExportSettings) : EditorIntent
    data object CancelExport : EditorIntent
    data object DismissExport : EditorIntent
    data object ShareExport : EditorIntent

    // misc
    data class SetZoom(val dpPerSecond: Float) : EditorIntent
    data object DismissPreviewError : EditorIntent
}
