package org.libreframe.app.studio.ui.actionbar

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Filter
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.ui.graphics.vector.ImageVector
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.SubAction

/**
 * Icons for the bottom bar and the sub-action strip. They are decorative where a text label sits next to them;
 * the label (and the state semantics on the container) is what TalkBack reads.
 */
internal fun PrimaryTool.icon(): ImageVector = when (this) {
    PrimaryTool.ADD_MEDIA -> Icons.Filled.AddCircle
    PrimaryTool.SPLIT -> Icons.Filled.VerticalSplit
    PrimaryTool.TRIM -> Icons.Filled.ContentCut
    PrimaryTool.TRANSITIONS -> Icons.Filled.Animation
    PrimaryTool.OVERLAY -> Icons.Filled.Layers
    PrimaryTool.TEXT -> Icons.Filled.TextFields
    PrimaryTool.STICKER -> Icons.Filled.EmojiEmotions
    PrimaryTool.AUDIO -> Icons.Filled.MusicNote
    PrimaryTool.ADJUST -> Icons.Filled.Tune
    PrimaryTool.SPEED -> Icons.Filled.Speed
    PrimaryTool.EFFECTS -> Icons.Filled.PhotoFilter
}

internal fun SubAction.icon(): ImageVector = when (this) {
    SubAction.MEDIA_APPEND -> Icons.Filled.VideoLibrary
    SubAction.MEDIA_INSERT -> Icons.Filled.Add
    SubAction.SPLIT_AT_PLAYHEAD -> Icons.Filled.VerticalSplit
    SubAction.SPLIT_ALL -> Icons.AutoMirrored.Filled.CallSplit
    SubAction.TRIM_START_TO_PLAYHEAD -> Icons.Filled.FirstPage
    SubAction.TRIM_END_TO_PLAYHEAD -> Icons.AutoMirrored.Filled.LastPage
    SubAction.TRIM_RESET -> Icons.Filled.Restore
    SubAction.DUPLICATE -> Icons.Filled.ContentCopy
    SubAction.DELETE -> Icons.Filled.Delete
    SubAction.TRANSITION_EDIT -> Icons.Filled.Animation
    SubAction.OVERLAY_ADD -> Icons.Filled.PictureInPictureAlt
    SubAction.OVERLAY_OPACITY -> Icons.Filled.Opacity
    SubAction.OVERLAY_BLEND -> Icons.Filled.Contrast
    SubAction.OVERLAY_FIT -> Icons.Filled.FitScreen
    SubAction.OVERLAY_FILL -> Icons.Filled.Fullscreen
    SubAction.TEXT_ADD -> Icons.Filled.Title
    SubAction.TEXT_EDIT -> Icons.Filled.Edit
    SubAction.TEXT_ANIMATION -> Icons.Filled.Animation
    SubAction.STICKER_LIBRARY -> Icons.Filled.EmojiEmotions
    SubAction.STICKER_IMPORT -> Icons.Filled.FileOpen
    SubAction.STICKER_PICTURE -> Icons.Filled.Image
    SubAction.STICKER_OPACITY -> Icons.Filled.Opacity
    SubAction.STICKER_ANIMATION -> Icons.Filled.Animation
    SubAction.AUDIO_EXTRACT -> Icons.Filled.AudioFile
    SubAction.AUDIO_ADD_MUSIC -> Icons.Filled.LibraryMusic
    SubAction.AUDIO_RECORD -> Icons.Filled.Mic
    SubAction.AUDIO_VOLUME -> Icons.AutoMirrored.Filled.VolumeUp
    SubAction.AUDIO_FADE -> Icons.Filled.Gradient
    SubAction.AUDIO_MUTE -> Icons.AutoMirrored.Filled.VolumeOff
    SubAction.ADJUST_COLOR -> Icons.Filled.Palette
    SubAction.ADJUST_ROTATE -> Icons.Filled.Rotate90DegreesCw
    SubAction.ADJUST_FLIP_H -> Icons.Filled.Flip
    SubAction.ADJUST_FLIP_V -> Icons.Filled.SwapVert
    SubAction.ADJUST_CROP -> Icons.Filled.Crop
    SubAction.ADJUST_CANVAS -> Icons.Filled.AspectRatio
    SubAction.ADJUST_RESET -> Icons.Filled.RestartAlt
    SubAction.SPEED_HALF -> Icons.Filled.SlowMotionVideo
    SubAction.SPEED_NORMAL -> Icons.Filled.Speed
    SubAction.SPEED_DOUBLE -> Icons.Filled.FastForward
    SubAction.SPEED_CUSTOM -> Icons.Filled.Tune
    SubAction.EFFECT_FILTERS -> Icons.Filled.Filter
    SubAction.EFFECT_INTENSITY -> Icons.Filled.Exposure
    SubAction.EFFECT_REMOVE -> Icons.Filled.Block
}
