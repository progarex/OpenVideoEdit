package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.media.TextLayoutMetrics
import org.libreframe.app.studio.presentation.Selection

/** Fully transparent clips cannot be picked in the preview, but a selected one keeps its handles. */
private const val PICKABLE_OPACITY_FLOOR = 0.001f

/** Titles are measured on a 720p-class canvas; the box is stored as fractions so any preview size reuses it. */
private const val TEXT_MEASURE_SHORT_SIDE = 720

/** The selected clip together with its track, resolved against the current project. */
internal data class SelectedClip(val track: Track, val clip: Clip)

internal fun selectedClip(project: Project, selection: Selection): SelectedClip? {
    val clipId = selection.clipId ?: return null
    val track = project.trackOf(clipId) ?: return null
    if (!track.isVisual) return null
    val clip = track.clip(clipId) ?: return null
    return SelectedClip(track, clip)
}

/**
 * Whether a clip contributes to the frame at [timelineUs]. The end is exclusive except for the very last frame of the
 * project, where the player rests on the final picture.
 */
internal fun isActiveAt(clip: Clip, projectEndUs: Long, timelineUs: Long): Boolean {
    if (timelineUs < clip.startInTimelineUs) return false
    val end = clip.endInTimelineUs
    return timelineUs < end || (timelineUs == end && end == projectEndUs)
}

/** A selected clip shows handles only while it is on screen: visible track, active at the playhead, with a picture. */
internal fun isShownAt(selected: SelectedClip, projectEndUs: Long, timelineUs: Long): Boolean =
    !selected.track.hidden &&
        selected.clip.media?.hasVideo != false &&
        isActiveAt(selected.clip, projectEndUs, timelineUs)

/** Natural (scale 1) box of any visual clip as canvas fractions. */
internal fun naturalBoxOf(clip: Clip, aspect: AspectRatio): ElementBox {
    val text = clip.text
    if (text != null) {
        val (canvasWidth, canvasHeight) = aspect.sizeForShortSide(TEXT_MEASURE_SHORT_SIDE)
        val bounds = TextLayoutMetrics.measure(text, canvasWidth, canvasHeight)
        return TransformGeometry.textNaturalBox(bounds.widthPx, bounds.heightPx, canvasWidth, canvasHeight)
    }
    val graphic = clip.graphic
    if (graphic != null) {
        // The renderer contain-fits the whole image and ignores crop.
        return TransformGeometry.mediaNaturalBox(graphic.aspect, CropRect.FULL, aspect.ratio)
    }
    val displayAspect = clip.media?.displayAspect ?: aspect.ratio
    return TransformGeometry.mediaNaturalBox(displayAspect, clip.transform.crop, aspect.ratio)
}

/**
 * Topmost visible clip under [point] at the playhead, walking tracks from the top of the stack. Hidden tracks, clips
 * that are not on screen and fully transparent clips are skipped. Tiny clips are inflated to [minHalfExtent] so they
 * stay tappable.
 */
internal fun pickTopmost(
    project: Project,
    timelineUs: Long,
    point: Offset,
    canvas: Rect,
    minHalfExtent: Float,
    natural: (Clip) -> ElementBox,
): Selection? {
    val projectEndUs = project.totalDurationUs
    for (track in project.visualTracksTopDown) {
        if (track.hidden) continue
        for (clip in track.clips.asReversed()) {
            if (clip.media?.hasVideo == false) continue
            if (clip.transform.opacity <= PICKABLE_OPACITY_FLOOR) continue
            if (!isActiveAt(clip, projectEndUs, timelineUs)) continue
            val box = TransformGeometry.boxOf(clip.transform, natural(clip), canvas)
            if (box.contains(point, minHalfExtent)) return Selection(track.id, clip.id)
        }
    }
    return null
}
