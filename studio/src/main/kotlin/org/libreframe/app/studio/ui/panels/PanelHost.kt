package org.libreframe.app.studio.ui.panels

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorPanel
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.ui.theme.StudioMotion

/** Why the selected clip cannot use [panel], or null when it can. The message tells the user what to select instead. */
internal fun panelBlocker(panel: EditorPanel, clip: Clip?, track: Track?): String? = when (panel) {
    EditorPanel.CANVAS, EditorPanel.STICKER_LIBRARY -> null
    EditorPanel.TEXT_EDITOR, EditorPanel.TEXT_ANIMATION ->
        if (clip?.isText == true) null else "Select a text clip on the timeline to edit it."
    EditorPanel.GRAPHIC_OPACITY, EditorPanel.GRAPHIC_ANIMATION ->
        if (clip?.isGraphic == true) null else "Select a sticker or picture on the timeline."
    EditorPanel.COLOR, EditorPanel.FILTERS, EditorPanel.CROP, EditorPanel.OPACITY, EditorPanel.BLEND ->
        if (clip != null && !clip.isVirtual && track?.type.isVideoLayer()) null else "Select a video or overlay clip on the timeline."
    EditorPanel.SPEED ->
        if (clip != null && !clip.isVirtual) null else "Select a video or audio clip on the timeline."
    EditorPanel.TRANSITION ->
        if (clip != null && track?.isMain == true) null else "Select a join on the main video track."
    EditorPanel.VOLUME, EditorPanel.FADE -> when {
        clip == null || clip.isVirtual -> "Select a video or audio clip on the timeline."
        track?.type != TrackType.AUDIO && clip.media?.hasAudio != true -> "This clip has no audio."
        else -> null
    }
}

private fun TrackType?.isVideoLayer() = this == TrackType.VIDEO || this == TrackType.OVERLAY_VIDEO

internal fun EditorPanel.title(): String = when (this) {
    EditorPanel.TEXT_EDITOR -> "Edit text"
    EditorPanel.TEXT_ANIMATION -> "Text animation"
    EditorPanel.COLOR -> "Color"
    EditorPanel.FILTERS -> "Filters"
    EditorPanel.SPEED -> "Speed"
    EditorPanel.VOLUME -> "Volume"
    EditorPanel.FADE -> "Fade"
    EditorPanel.OPACITY -> "Opacity"
    EditorPanel.BLEND -> "Blend mode"
    EditorPanel.CROP -> "Crop"
    EditorPanel.CANVAS -> "Canvas"
    EditorPanel.STICKER_LIBRARY -> "Stickers"
    EditorPanel.GRAPHIC_OPACITY -> "Sticker opacity"
    EditorPanel.GRAPHIC_ANIMATION -> "Sticker animation"
    EditorPanel.TRANSITION -> "Transition"
}

/** Keeps the last open panel's state so the exit animation does not flash an empty "select a clip" message. */
private class LastPanelState {
    var state: EditorUiState? = null
}

/**
 * Docked panel above the sub-action strip. Collapses to nothing when [EditorUiState.panel] is null; the caller limits
 * the height with [modifier] so the preview and timeline always keep their share.
 */
@Composable
fun PanelHost(
    state: EditorUiState,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val last = remember { LastPanelState() }
    if (state.panel != null) last.state = state
    val shown = if (state.panel != null) state else last.state ?: state

    AnimatedContent(
        targetState = state.panel,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(StudioMotion.ENTER_MS)) + slideInVertically(tween(StudioMotion.ENTER_MS)) { it / 4 })
                .togetherWith(fadeOut(tween(StudioMotion.EXIT_MS)))
                .using(SizeTransform(clip = false) { _, _ -> tween(StudioMotion.ENTER_MS) })
        },
        label = "panel",
    ) { panel ->
        if (panel != null) PanelContent(panel, shown, onIntent)
    }
}

@Composable
private fun PanelContent(panel: EditorPanel, state: EditorUiState, onIntent: (EditorIntent) -> Unit) {
    val onDone = remember(onIntent) { { onIntent(EditorIntent.ClosePanel) } }
    if (panel == EditorPanel.CANVAS) {
        CanvasPanel(state.project, onIntent, onDone)
        return
    }
    if (panel == EditorPanel.STICKER_LIBRARY) {
        StickerLibraryPanel(onIntent, onDone)
        return
    }
    if (panel == EditorPanel.TRANSITION) {
        TransitionPanel(state, onIntent, onDone)
        return
    }
    val clip = state.selectedClip
    val blocker = panelBlocker(panel, clip, state.selectedTrack)
    if (clip == null || blocker != null) {
        PanelMessage(panel.title(), blocker ?: "Select a clip on the timeline.", onDone)
        return
    }
    when (panel) {
        EditorPanel.TEXT_EDITOR -> TextEditorPanel(clip, onIntent, onDone)
        EditorPanel.TEXT_ANIMATION -> TextAnimationPanel(clip, onIntent, onDone)
        EditorPanel.COLOR -> ColorPanel(clip, onIntent, onDone)
        EditorPanel.FILTERS -> FiltersPanel(clip, onIntent, onDone)
        EditorPanel.SPEED -> SpeedPanel(clip, onIntent, onDone)
        EditorPanel.VOLUME -> VolumePanel(clip, onIntent, onDone)
        EditorPanel.FADE -> FadePanel(clip, onIntent, onDone)
        EditorPanel.OPACITY -> OpacityPanel(clip, onIntent, onDone)
        EditorPanel.BLEND -> BlendPanel(clip, onIntent, onDone)
        EditorPanel.CROP -> CropPanel(clip, onIntent, onDone)
        EditorPanel.GRAPHIC_OPACITY -> OpacityPanel(clip, onIntent, onDone)
        EditorPanel.GRAPHIC_ANIMATION -> GraphicAnimationPanel(clip, onIntent, onDone)
        EditorPanel.CANVAS, EditorPanel.STICKER_LIBRARY, EditorPanel.TRANSITION -> Unit
    }
}
