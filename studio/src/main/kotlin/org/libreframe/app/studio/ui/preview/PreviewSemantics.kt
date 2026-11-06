package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Rect
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import kotlin.math.abs
import kotlin.math.roundToInt

private const val EXCERPT_LIMIT = 40
private const val MOVE_STEP = 0.05f
private const val SCALE_STEP = 1.1f
private const val ROTATE_STEP_DEGREES = 15f
private val WHITESPACE = Regex("\\s+")

/** What a screen reader says about the whole preview canvas. */
internal fun canvasDescription(project: Project): String {
    val visual = project.tracks.filter { it.isVisual }
    val layers = visual.sumOf { it.clips.size }
    val label = project.aspectRatio.label
    if (layers == 0) return "Preview, $label, empty"
    val hidden = visual.filter { it.hidden }.sumOf { it.clips.size }
    val base = "Preview, $label, $layers ${if (layers == 1) "layer" else "layers"}"
    return if (hidden > 0) "$base, $hidden hidden" else base
}

/** The selected element as a screen reader names it: its kind, its name or text, and whether it is locked. */
internal fun layerDescription(selected: SelectedClip): String {
    val kind = when (selected.track.type) {
        TrackType.VIDEO -> "main video"
        TrackType.OVERLAY_VIDEO -> "overlay"
        TrackType.TEXT -> "title"
        TrackType.GRAPHIC -> if (selected.clip.graphic?.kind == GraphicKind.PICTURE) "picture" else "sticker"
        TrackType.AUDIO -> "audio"
    }
    val clip = selected.clip
    val name = clip.text?.text?.let(::excerpt)
        ?: clip.label.takeIf { it.isNotBlank() }
        ?: clip.media?.displayName?.takeIf { it.isNotBlank() }
        ?: clip.graphic?.stickerId?.let { CortoStickers.byId(it)?.label }
    return buildString {
        append("Selected ").append(kind).append(" layer")
        if (!name.isNullOrBlank()) append(", ").append(name)
        if (selected.track.locked) append(", locked")
    }
}

private fun excerpt(text: String): String? {
    val collapsed = text.replace(WHITESPACE, " ").trim()
    if (collapsed.isEmpty()) return null
    return if (collapsed.length <= EXCERPT_LIMIT) collapsed else collapsed.take(EXCERPT_LIMIT).trimEnd() + "…"
}

/** The placement in words, for the state a screen reader reads next to the layer. */
internal fun transformStateDescription(transform: Transform): String {
    val x = (transform.x * 100f).roundToInt()
    val y = (transform.y * 100f).roundToInt()
    val position = when {
        x == 0 && y == 0 -> "centered"
        else -> listOf(
            if (x == 0) "centered horizontally" else "${abs(x)}% ${if (x > 0) "right" else "left"}",
            if (y == 0) "centered vertically" else "${abs(y)}% ${if (y > 0) "down" else "up"}",
        ).joinToString(", ")
    }
    val rotation = transform.rotationDegrees.roundToInt()
    val turn = when {
        rotation == 0 -> "upright"
        else -> {
            val degrees = abs(rotation)
            "rotated $degrees ${if (degrees == 1) "degree" else "degrees"} ${if (rotation > 0) "clockwise" else "counterclockwise"}"
        }
    }
    return "$position, scale ${(transform.scale * 100f).roundToInt()}%, $turn"
}

/** Every drag, pinch and twist has a named alternative here, offered as a TalkBack custom action. */
internal enum class TransformAction(val label: String) {
    MOVE_LEFT("Move left 5%"),
    MOVE_RIGHT("Move right 5%"),
    MOVE_UP("Move up 5%"),
    MOVE_DOWN("Move down 5%"),
    SCALE_UP("Scale up 10%"),
    SCALE_DOWN("Scale down 10%"),
    ROTATE_CLOCKWISE("Rotate clockwise 15 degrees"),
    ROTATE_COUNTERCLOCKWISE("Rotate counterclockwise 15 degrees"),
    RESET("Reset position, scale and rotation"),
    ;

    fun applyTo(transform: Transform, natural: ElementBox, canvas: Rect): Transform = when (this) {
        MOVE_LEFT -> TransformGeometry.nudged(transform, -MOVE_STEP, 0f, natural, canvas)
        MOVE_RIGHT -> TransformGeometry.nudged(transform, MOVE_STEP, 0f, natural, canvas)
        MOVE_UP -> TransformGeometry.nudged(transform, 0f, -MOVE_STEP, natural, canvas)
        MOVE_DOWN -> TransformGeometry.nudged(transform, 0f, MOVE_STEP, natural, canvas)
        SCALE_UP -> TransformGeometry.scaledBy(transform, SCALE_STEP, natural, canvas)
        SCALE_DOWN -> TransformGeometry.scaledBy(transform, 1f / SCALE_STEP, natural, canvas)
        ROTATE_CLOCKWISE -> TransformGeometry.rotatedBy(transform, ROTATE_STEP_DEGREES, natural, canvas)
        ROTATE_COUNTERCLOCKWISE -> TransformGeometry.rotatedBy(transform, -ROTATE_STEP_DEGREES, natural, canvas)
        RESET -> TransformGeometry.reset(transform, natural, canvas)
    }
}
