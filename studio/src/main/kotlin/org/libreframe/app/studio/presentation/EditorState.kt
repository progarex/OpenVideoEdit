package org.libreframe.app.studio.presentation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track

/*
 * FROZEN presentation contract: UI in (EditorUiState + PlayheadState), intents out (EditorIntent).
 * The ViewModel is the only writer. UI composables are stateless with respect to the project.
 */

@Immutable
data class Selection(val trackId: String? = null, val clipId: String? = null) {
    companion object {
        val None = Selection()
    }
}

/** Primary tools in bottom-bar order. */
enum class PrimaryTool(val label: String) {
    ADD_MEDIA("Add Media"),
    SPLIT("Split"),
    TRIM("Trim"),
    TRANSITIONS("Transitions"),
    OVERLAY("Overlay"),
    TEXT("Text"),
    STICKER("Stickers"),
    AUDIO("Audio"),
    ADJUST("Adjust"),
    SPEED("Speed"),
    EFFECTS("Effects"),
}

/** Sub-actions shown as labeled chips in the strip above the bar. Order within a tool = chip order. */
enum class SubAction(val tool: PrimaryTool, val label: String) {
    MEDIA_APPEND(PrimaryTool.ADD_MEDIA, "Add videos"),
    MEDIA_INSERT(PrimaryTool.ADD_MEDIA, "At playhead"),

    SPLIT_AT_PLAYHEAD(PrimaryTool.SPLIT, "Split"),
    SPLIT_ALL(PrimaryTool.SPLIT, "Split all"),

    TRIM_START_TO_PLAYHEAD(PrimaryTool.TRIM, "Start here"),
    TRIM_END_TO_PLAYHEAD(PrimaryTool.TRIM, "End here"),
    TRIM_RESET(PrimaryTool.TRIM, "Reset trim"),
    DUPLICATE(PrimaryTool.TRIM, "Duplicate"),
    DELETE(PrimaryTool.TRIM, "Delete"),

    TRANSITION_EDIT(PrimaryTool.TRANSITIONS, "Between clips"),

    OVERLAY_ADD(PrimaryTool.OVERLAY, "Add overlay"),
    OVERLAY_OPACITY(PrimaryTool.OVERLAY, "Opacity"),
    OVERLAY_BLEND(PrimaryTool.OVERLAY, "Blend"),
    OVERLAY_FIT(PrimaryTool.OVERLAY, "Fit"),
    OVERLAY_FILL(PrimaryTool.OVERLAY, "Fill"),

    TEXT_ADD(PrimaryTool.TEXT, "Add text"),
    TEXT_EDIT(PrimaryTool.TEXT, "Edit"),
    TEXT_ANIMATION(PrimaryTool.TEXT, "Animation"),

    STICKER_LIBRARY(PrimaryTool.STICKER, "Corto"),
    STICKER_IMPORT(PrimaryTool.STICKER, "Import"),
    STICKER_PICTURE(PrimaryTool.STICKER, "Picture"),
    STICKER_OPACITY(PrimaryTool.STICKER, "Opacity"),
    STICKER_ANIMATION(PrimaryTool.STICKER, "Animation"),

    AUDIO_EXTRACT(PrimaryTool.AUDIO, "Extract"),
    AUDIO_ADD_MUSIC(PrimaryTool.AUDIO, "Add music"),
    AUDIO_RECORD(PrimaryTool.AUDIO, "Record voice"),
    AUDIO_VOLUME(PrimaryTool.AUDIO, "Volume"),
    AUDIO_FADE(PrimaryTool.AUDIO, "Fade"),
    AUDIO_MUTE(PrimaryTool.AUDIO, "Mute"),

    ADJUST_COLOR(PrimaryTool.ADJUST, "Color"),
    ADJUST_ROTATE(PrimaryTool.ADJUST, "Rotate"),
    ADJUST_FLIP_H(PrimaryTool.ADJUST, "Flip H"),
    ADJUST_FLIP_V(PrimaryTool.ADJUST, "Flip V"),
    ADJUST_CROP(PrimaryTool.ADJUST, "Crop"),
    ADJUST_CANVAS(PrimaryTool.ADJUST, "Canvas"),
    ADJUST_RESET(PrimaryTool.ADJUST, "Reset"),

    SPEED_HALF(PrimaryTool.SPEED, "0.5\u00D7"),
    SPEED_NORMAL(PrimaryTool.SPEED, "1\u00D7"),
    SPEED_DOUBLE(PrimaryTool.SPEED, "2\u00D7"),
    SPEED_CUSTOM(PrimaryTool.SPEED, "Custom"),

    EFFECT_FILTERS(PrimaryTool.EFFECTS, "Filters"),
    EFFECT_INTENSITY(PrimaryTool.EFFECTS, "Intensity"),
    EFFECT_REMOVE(PrimaryTool.EFFECTS, "Remove"),
    ;

    companion object {
        fun of(tool: PrimaryTool): List<SubAction> = entries.filter { it.tool == tool }
    }
}

/** Non-modal panels shown directly above the sub-action strip so the preview stays visible. */
enum class EditorPanel {
    TEXT_EDITOR,
    TEXT_ANIMATION,
    COLOR,
    FILTERS,
    SPEED,
    VOLUME,
    FADE,
    OPACITY,
    BLEND,
    CROP,
    CANVAS,

    /** The bundled Corto sticker grid; needs no selection. */
    STICKER_LIBRARY,
    GRAPHIC_OPACITY,
    GRAPHIC_ANIMATION,
    TRANSITION,
}

/** Frame shown over the player while a trim handle is being dragged (decoded by ThumbnailProvider, exact=true). */
@Immutable
data class TrimPreview(val uri: String, val sourceTimeUs: Long)

@Immutable
data class RecordingUiState(val elapsedMs: Long = 0L)

sealed interface ExportUiState {
    data object Idle : ExportUiState

    /** Export sheet is open (resolution/fps/codec chooser). */
    data class Configuring(val settings: ExportSettings = ExportSettings(), val blockedReason: String? = null) : ExportUiState

    data class Running(val settings: ExportSettings, val fraction: Float, val elapsedMs: Long) : ExportUiState

    data class Done(val savedUri: String, val displayName: String) : ExportUiState

    data class Failed(val message: String, val technical: String? = null) : ExportUiState
}

@Immutable
data class EditorUiState(
    val project: Project,
    val selection: Selection = Selection.None,
    val expandedTool: PrimaryTool? = null,
    val panel: EditorPanel? = null,
    val isPlaying: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String? = null,
    val redoLabel: String? = null,
    /** Timeline zoom: how many dp one second occupies. */
    val dpPerSecond: Float = DEFAULT_DP_PER_SECOND,
    val trimPreview: TrimPreview? = null,
    /** Source URIs that can no longer be read (revoked grants after restore). Export is blocked while non-empty. */
    val missingSources: Set<String> = emptySet(),
    /** Non-null while a long operation runs on the UI's behalf (e.g. "Importing 3 videos…"). */
    val busyMessage: String? = null,
    val recording: RecordingUiState? = null,
    val export: ExportUiState = ExportUiState.Idle,
    val previewError: String? = null,
    val draftRestored: Boolean = false,
    /** Standing note about something the preview cannot show (overlay video layers are drawn only in the export). */
    val previewNotice: String? = null,
    val transitionPreviewUnavailableReason: String? = null,
) {
    val totalUs: Long get() = project.totalDurationUs
    val remainingUs: Long get() = project.remainingUs

    val selectedTrack: Track? get() = selection.trackId?.let(project::track)
    val selectedClip: Clip? get() = selection.clipId?.let(project::clip)

    companion object {
        const val DEFAULT_DP_PER_SECOND = 64f
        const val MIN_DP_PER_SECOND = 8f
        const val MAX_DP_PER_SECOND = 640f
    }
}

/**
 * High-frequency playback position, kept OUT of [EditorUiState] so the whole screen does not recompose 60 times a
 * second. Read [positionUs] only inside draw/layout lambdas or derivedStateOf. Only the ViewModel writes it.
 */
@Stable
class PlayheadState(initialUs: Long = 0L) {
    var positionUs: Long by mutableLongStateOf(initialUs)
        internal set
}
