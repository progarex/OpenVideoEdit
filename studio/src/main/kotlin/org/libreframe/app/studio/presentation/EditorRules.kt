package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transform
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Which panels exist for which tool, and which selection each one needs. Pure so tests pin the rules. */
internal object PanelRules {
    fun owner(panel: EditorPanel): PrimaryTool = when (panel) {
        EditorPanel.TEXT_EDITOR, EditorPanel.TEXT_ANIMATION -> PrimaryTool.TEXT
        EditorPanel.COLOR, EditorPanel.CROP, EditorPanel.CANVAS -> PrimaryTool.ADJUST
        EditorPanel.FILTERS -> PrimaryTool.EFFECTS
        EditorPanel.SPEED -> PrimaryTool.SPEED
        EditorPanel.VOLUME, EditorPanel.FADE -> PrimaryTool.AUDIO
        EditorPanel.OPACITY, EditorPanel.BLEND -> PrimaryTool.OVERLAY
        EditorPanel.STICKER_LIBRARY, EditorPanel.GRAPHIC_OPACITY, EditorPanel.GRAPHIC_ANIMATION -> PrimaryTool.STICKER
        EditorPanel.TRANSITION -> PrimaryTool.TRANSITIONS
    }

    /**
     * Canvas settings and the sticker library need no clip; text panels need a text clip; sticker panels a sticker or
     * picture; every other panel needs a clip with media.
     */
    fun isValidFor(panel: EditorPanel, selected: Clip?): Boolean = when (panel) {
        EditorPanel.CANVAS, EditorPanel.STICKER_LIBRARY -> true
        EditorPanel.TEXT_EDITOR, EditorPanel.TEXT_ANIMATION -> selected?.isText == true
        EditorPanel.GRAPHIC_OPACITY, EditorPanel.GRAPHIC_ANIMATION -> selected?.isGraphic == true
        else -> selected != null && !selected.isVirtual
    }

    /** [panel] if it still makes sense for the current selection, otherwise null (the panel closes). */
    fun reconcile(panel: EditorPanel?, selected: Clip?): EditorPanel? =
        panel?.takeIf { isValidFor(it, selected) }
}

internal object SelectionRules {
    /** Keeps the selection pointing at things that still exist (after undo, delete, import...). */
    fun reconcile(project: Project, selection: Selection): Selection {
        val clipId = selection.clipId
        if (clipId != null) {
            val track = project.trackOf(clipId) ?: return Selection.None
            return if (track.id == selection.trackId) selection else Selection(track.id, clipId)
        }
        val trackId = selection.trackId
        return if (trackId != null && project.track(trackId) == null) Selection.None else selection
    }
}

/**
 * Scale for Fit / Fill on a visual clip. Scale 1 is the clip contain-fitted inside the canvas (see [Transform]).
 * Everything is computed in "canvas height units": the canvas is [canvasAspect] wide and 1 tall.
 */
internal object FitFill {
    /** Largest scale at which the clip, rotated by [rotationDegrees], still fits completely inside the canvas. */
    fun fit(canvasAspect: Float, contentAspect: Float, rotationDegrees: Float): Float {
        val box = containBox(canvasAspect, contentAspect) ?: return 1f
        val (cos, sin) = rotationFactors(rotationDegrees)
        val rotatedWidth = box.first * cos + box.second * sin
        val rotatedHeight = box.first * sin + box.second * cos
        return clamp(min(canvasAspect / rotatedWidth, 1.0 / rotatedHeight))
    }

    /** Smallest scale at which the clip, rotated by [rotationDegrees], covers the whole canvas. */
    fun fill(canvasAspect: Float, contentAspect: Float, rotationDegrees: Float): Float {
        val box = containBox(canvasAspect, contentAspect) ?: return 1f
        val (cos, sin) = rotationFactors(rotationDegrees)
        // The canvas seen from the clip's own (rotated) frame must lie inside the clip.
        val neededWidth = canvasAspect * cos + sin
        val neededHeight = canvasAspect * sin + cos
        return clamp(max(neededWidth / box.first, neededHeight / box.second))
    }

    /** Displayed aspect of the visible part of the clip (rotation of the source and the crop included). */
    fun contentAspect(clip: Clip): Float? {
        clip.graphic?.let { return it.aspect }
        val media = clip.media ?: return null
        val crop = clip.transform.crop
        val base = media.displayAspect
        if (!base.isFinite() || base <= 0f) return null
        val cropWidth = crop.width
        val cropHeight = crop.height
        return if (cropWidth > 0f && cropHeight > 0f) base * cropWidth / cropHeight else base
    }

    private fun containBox(canvasAspect: Float, contentAspect: Float): Pair<Double, Double>? {
        if (!canvasAspect.isFinite() || !contentAspect.isFinite() || canvasAspect <= 0f || contentAspect <= 0f) return null
        val c = canvasAspect.toDouble()
        val a = contentAspect.toDouble()
        return if (a >= c) c to c / a else a to 1.0
    }

    private fun rotationFactors(rotationDegrees: Float): Pair<Double, Double> {
        val radians = Math.toRadians(rotationDegrees.toDouble())
        return abs(cos(radians)) to abs(sin(radians))
    }

    private fun clamp(scale: Double): Float = scale.toFloat().coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
}

internal object ExportNaming {
    private const val DEFAULT_BASE = "Corto"
    private const val DEFAULT_PROJECT_NAME = "Untitled"
    private const val MAX_BASE_LENGTH = 60
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /** `<project name>_yyyyMMdd_HHmmss.mp4`; the publisher still sanitizes it and never overwrites an existing item. */
    fun fileName(projectName: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val stamp = STAMP.format(Instant.ofEpochMilli(nowMs).atZone(zone))
        return "${baseName(projectName)}_$stamp.mp4"
    }

    private fun baseName(projectName: String): String {
        val cleaned = projectName.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").replace(Regex("\\s+"), " ").trim()
        val base = cleaned.take(MAX_BASE_LENGTH).trim()
        return if (base.isEmpty() || base == DEFAULT_PROJECT_NAME) DEFAULT_BASE else base
    }
}
