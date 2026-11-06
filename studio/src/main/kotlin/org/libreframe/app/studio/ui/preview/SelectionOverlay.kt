package org.libreframe.app.studio.ui.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private const val OUTLINE_ALPHA = 0.18f
private const val LOCKED_ALPHA = 0.7f

/**
 * The canvas outline, the selected element's box and handles, and the snap guides, in one draw-only layer. The live
 * transform comes from [session] and is read only while drawing, so a gesture never recomposes anything. [shown] is
 * false while the selected clip is not on screen at the playhead (or a trim frame owns the canvas).
 */
@Composable
internal fun SelectionLayer(
    selected: SelectedClip?,
    natural: ElementBox?,
    shown: Boolean,
    canvas: Rect,
    handleBounds: Rect,
    metrics: PreviewMetrics,
    session: TransformSession,
    modifier: Modifier = Modifier,
) {
    val selection = StudioPalette.selection
    val casingColor = StudioPalette.selectionEdge
    val guideColor = StudioPalette.snapGuide
    val onInk = MaterialTheme.colorScheme.onSurface
    val lockPainter = rememberVectorPainter(Icons.Filled.Lock)
    val path = remember { Path() }
    val dashEffect = remember(metrics) { PathEffect.dashPathEffect(floatArrayOf(metrics.dash, metrics.dashGap)) }

    Canvas(modifier) {
        if (!canvas.isEmpty) {
            drawRect(
                color = Color.White.copy(alpha = OUTLINE_ALPHA),
                topLeft = canvas.topLeft,
                size = canvas.size,
                style = Stroke(width = metrics.stroke / 2f),
            )
        }
        if (selected == null || natural == null || !shown || canvas.isEmpty) return@Canvas

        val clip = selected.clip
        val transform = session.displayed(clip.id, clip.transform)
        val box = TransformGeometry.boxOf(transform, natural, canvas)
        val locked = selected.track.locked

        if (!locked && session.clipId == clip.id) {
            for (guide in session.guides) drawGuide(guide, box, canvas, metrics, casingColor, guideColor)
        }

        path.reset()
        val corners = box.corners()
        path.moveTo(corners[0].x, corners[0].y)
        for (i in 1..3) path.lineTo(corners[i].x, corners[i].y)
        path.close()
        drawPath(path, casingColor, style = Stroke(width = metrics.casing))
        if (locked) {
            // A dashed outline and a lock say "inert" without relying on colour.
            drawPath(path, selection.copy(alpha = LOCKED_ALPHA), style = Stroke(width = metrics.stroke, pathEffect = dashEffect))
            drawCircle(casingColor.copy(alpha = 0.85f), radius = metrics.lockDisc, center = box.center)
            translate(box.center.x - metrics.lockIcon / 2f, box.center.y - metrics.lockIcon / 2f) {
                with(lockPainter) { draw(size = Size(metrics.lockIcon, metrics.lockIcon), colorFilter = ColorFilter.tint(onInk)) }
            }
            return@Canvas
        }
        drawPath(path, selection, style = Stroke(width = metrics.stroke))

        val handle = TransformGeometry.rotationHandlePosition(box, metrics.rotateGap, handleBounds)
        val handleBelow = box.toLocal(handle).y > 0f
        val stemStart = box.toWorld(Offset(0f, if (handleBelow) box.halfHeight else -box.halfHeight))
        drawLine(casingColor, stemStart, handle, strokeWidth = metrics.casing)
        drawLine(selection, stemStart, handle, strokeWidth = metrics.stroke)
        for (corner in corners) {
            drawCircle(casingColor, radius = metrics.cornerCasing, center = corner)
            drawCircle(selection, radius = metrics.cornerDot, center = corner)
        }
        drawCircle(casingColor, radius = metrics.rotateCasing, center = handle)
        drawCircle(selection, radius = metrics.rotateDot, center = handle)
        drawRotateGlyph(handle, metrics.rotateIcon / 2f, casingColor, metrics.stroke)
    }
}

private fun DrawScope.drawGuide(
    guide: SnapGuide,
    box: OrientedBox,
    canvas: Rect,
    metrics: PreviewMetrics,
    casingColor: Color,
    guideColor: Color,
) {
    val from: Offset
    val to: Offset
    when (guide.kind) {
        GuideKind.CENTER_X -> {
            from = Offset(canvas.center.x, canvas.top)
            to = Offset(canvas.center.x, canvas.bottom)
        }
        GuideKind.CENTER_Y -> {
            from = Offset(canvas.left, canvas.center.y)
            to = Offset(canvas.right, canvas.center.y)
        }
        GuideKind.LEFT_EDGE -> {
            from = Offset(canvas.left, canvas.top)
            to = Offset(canvas.left, canvas.bottom)
        }
        GuideKind.RIGHT_EDGE -> {
            from = Offset(canvas.right, canvas.top)
            to = Offset(canvas.right, canvas.bottom)
        }
        GuideKind.TOP_EDGE -> {
            from = Offset(canvas.left, canvas.top)
            to = Offset(canvas.right, canvas.top)
        }
        GuideKind.BOTTOM_EDGE -> {
            from = Offset(canvas.left, canvas.bottom)
            to = Offset(canvas.right, canvas.bottom)
        }
        GuideKind.ROTATION -> {
            // The element's own horizontal axis, once it sits on the detent.
            val radians = guide.rotationDetent * PI / 180.0
            val reach = hypot(canvas.width, canvas.height)
            val direction = Offset((cos(radians) * reach).toFloat(), (sin(radians) * reach).toFloat())
            from = box.center - direction
            to = box.center + direction
        }
    }
    val bleed = metrics.guideCasing
    clipRect(canvas.left - bleed, canvas.top - bleed, canvas.right + bleed, canvas.bottom + bleed) {
        drawLine(casingColor, from, to, strokeWidth = metrics.guideCasing)
        drawLine(guideColor, from, to, strokeWidth = metrics.guideStroke)
    }
}

/** A clockwise circular arrow, drawn by hand so it never mirrors in right-to-left layouts. */
private fun DrawScope.drawRotateGlyph(center: Offset, radius: Float, color: Color, strokeWidth: Float) {
    val arcRadius = radius * 0.62f
    val startDegrees = -40f
    val sweepDegrees = 290f
    drawArc(
        color = color,
        startAngle = startDegrees,
        sweepAngle = sweepDegrees,
        useCenter = false,
        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
        size = Size(arcRadius * 2f, arcRadius * 2f),
        style = Stroke(width = strokeWidth * 0.8f, cap = StrokeCap.Round),
    )
    val endRadians = (startDegrees + sweepDegrees) * PI / 180.0
    val radial = Offset(cos(endRadians).toFloat(), sin(endRadians).toFloat())
    val tangent = Offset(-radial.y, radial.x)
    val tip = center + radial * arcRadius + tangent * (arcRadius * 0.9f)
    val wing = arcRadius * 0.7f
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        val baseCenter = center + radial * arcRadius
        lineTo(baseCenter.x + radial.x * wing, baseCenter.y + radial.y * wing)
        lineTo(baseCenter.x - radial.x * wing, baseCenter.y - radial.y * wing)
        close()
    }
    drawPath(head, color)
}

/**
 * Screen-reader stand-in for the selected element: it covers the element on screen, names the layer, reads its
 * placement, and offers every drag, pinch and twist as a named action. It carries no pointer handling of its own.
 */
@Composable
internal fun SelectedElementNode(
    selected: SelectedClip,
    natural: ElementBox,
    aspect: AspectRatio,
    stageSize: Size,
    canvas: Rect,
    metrics: PreviewMetrics,
    onIntent: (EditorIntent) -> Unit,
) {
    val clip = selected.clip
    val locked = selected.track.locked
    val density = LocalDensity.current
    val latestClip by rememberUpdatedState(clip)
    val latestIntent by rememberUpdatedState(onIntent)
    val nominalCanvas = remember(aspect) {
        val (width, height) = aspect.sizeForShortSide(NOMINAL_SHORT_SIDE)
        Rect(0f, 0f, width.toFloat(), height.toFloat())
    }
    val actions = remember(clip.id, locked, natural, nominalCanvas) {
        if (locked) {
            emptyList()
        } else {
            TransformAction.entries.map { action ->
                CustomAccessibilityAction(action.label) {
                    val current = latestClip
                    val after = action.applyTo(current.transform, natural, nominalCanvas)
                    if (after == current.transform) {
                        false
                    } else {
                        // A shared merge key folds a run of nudges into one undo step.
                        latestIntent(EditorIntent.Edit(SetClipTransform(current.id, after, "transform:${current.id}")))
                        true
                    }
                }
            }
        }
    }
    val bounds = remember(clip.transform, natural, canvas, stageSize, metrics) {
        nodeBounds(TransformGeometry.boxOf(clip.transform, natural, canvas), stageSize, metrics.minNode)
    }
    val description = remember(selected) { layerDescription(selected) }
    val state = remember(clip.transform) { transformStateDescription(clip.transform) }
    Box(
        Modifier
            .absoluteOffset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
            .semantics {
                contentDescription = description
                stateDescription = state
                if (actions.isNotEmpty()) customActions = actions
            },
    )
}

private const val NOMINAL_SHORT_SIDE = 720

/** The element's on-screen footprint, grown to the minimum touch size and kept inside the stage. */
internal fun nodeBounds(box: OrientedBox, stage: Size, minSize: Float): Rect {
    val bounds = box.bounds()
    val halfWidth = max(bounds.width, minSize) / 2f
    val halfHeight = max(bounds.height, minSize) / 2f
    val grown = Rect(bounds.center.x - halfWidth, bounds.center.y - halfHeight, bounds.center.x + halfWidth, bounds.center.y + halfHeight)
    val inside = grown.intersect(Rect(0f, 0f, stage.width, stage.height))
    return if (inside.width > 0f && inside.height > 0f) inside else grown
}
