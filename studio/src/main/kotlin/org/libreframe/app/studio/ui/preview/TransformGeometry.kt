package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Transform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Size of an element at scale 1, as fractions of the canvas width and height (the [Transform] contract). */
internal data class ElementBox(val widthFraction: Float, val heightFraction: Float)

/** A rotated rectangle in stage pixels. Positive rotation is clockwise on screen (y grows downwards). */
internal data class OrientedBox(
    val center: Offset,
    val halfWidth: Float,
    val halfHeight: Float,
    val rotationDegrees: Float,
) {
    private val radians: Double get() = rotationDegrees * PI / 180.0

    fun toWorld(local: Offset): Offset {
        val c = cos(radians)
        val s = sin(radians)
        return Offset(
            (center.x + local.x * c - local.y * s).toFloat(),
            (center.y + local.x * s + local.y * c).toFloat(),
        )
    }

    fun toLocal(world: Offset): Offset {
        val dx = (world.x - center.x).toDouble()
        val dy = (world.y - center.y).toDouble()
        val c = cos(radians)
        val s = sin(radians)
        return Offset((dx * c + dy * s).toFloat(), (-dx * s + dy * c).toFloat())
    }

    /** Top-left, top-right, bottom-right, bottom-left of the unrotated element, rotated into stage space. */
    fun corners(): List<Offset> = listOf(
        toWorld(Offset(-halfWidth, -halfHeight)),
        toWorld(Offset(halfWidth, -halfHeight)),
        toWorld(Offset(halfWidth, halfHeight)),
        toWorld(Offset(-halfWidth, halfHeight)),
    )

    /** Axis-aligned bounds of the rotated rectangle. */
    fun bounds(): Rect {
        val c = abs(cos(radians))
        val s = abs(sin(radians))
        val halfW = (halfWidth * c + halfHeight * s).toFloat()
        val halfH = (halfWidth * s + halfHeight * c).toFloat()
        return Rect(center.x - halfW, center.y - halfH, center.x + halfW, center.y + halfH)
    }

    /** True when [point] is inside the rectangle after growing each half extent to at least [minHalfExtent] plus [inflate]. */
    fun contains(point: Offset, minHalfExtent: Float = 0f, inflate: Float = 0f): Boolean {
        val local = toLocal(point)
        return abs(local.x) <= max(halfWidth, minHalfExtent) + inflate &&
            abs(local.y) <= max(halfHeight, minHalfExtent) + inflate
    }
}

internal enum class HandleHit { NONE, BODY, ROTATE, CORNER }

/** Touch geometry of the selection handles, in pixels. The 24 dp radii give the 48 dp minimum target. */
internal data class HandleMetrics(
    val touchRadius: Float,
    val cornerInnerRadius: Float,
    val bodyInflate: Float,
    val minHalfExtent: Float,
)

internal enum class GuideKind { CENTER_X, CENTER_Y, LEFT_EDGE, RIGHT_EDGE, TOP_EDGE, BOTTOM_EDGE, ROTATION }

/** One engaged guide. Equal guides mean "the same snap", so a new value is what triggers the haptic tick. */
internal data class SnapGuide(val kind: GuideKind, val rotationDetent: Float = 0f)

internal data class SnapResult(val transform: Transform, val guides: List<SnapGuide>)

/** Which properties the active gesture is manipulating, so a pinch never drags the element onto a guide. */
internal data class SnapSpec(val thresholdPx: Float, val rotation: Boolean, val x: Boolean, val y: Boolean) {
    companion object {
        val None = SnapSpec(0f, rotation = false, x = false, y = false)
    }
}

/**
 * Pure placement maths for the preview. Everything is expressed against the [Transform] contract: x/y are the clip
 * centre offset in canvas fractions (y down), scale 1 is the contain-fit (media) or natural (text) size, rotation is
 * clockwise on screen and applied around the clip centre after the fit.
 */
internal object TransformGeometry {
    const val ROTATION_DETENT_DEGREES = 45f
    const val ROTATION_DETENT_TOLERANCE = 3f

    /** An element can never be dragged further off the canvas than leaving this share of its bounds visible. */
    const val MIN_VISIBLE_FRACTION = 0.08f

    private const val MIN_TEXT_FRACTION = 0.02f
    private const val MIN_HANDLE_DISTANCE_PX = 4f
    private const val POSITION_QUANTUM = 10_000.0
    private const val SCALE_QUANTUM = 1_000.0
    private const val ROTATION_QUANTUM = 10.0

    // ---- canvas --------------------------------------------------------------------------------------------------

    /** Largest rect of [aspect] (width / height) centred inside the stage after [padding] on every side. */
    fun fitCanvas(stageWidth: Float, stageHeight: Float, aspect: Float, padding: Float): Rect {
        if (!(stageWidth > 0f && stageHeight > 0f && aspect > 0f)) return Rect.Zero
        val pad = padding.coerceIn(0f, min(stageWidth, stageHeight) / 4f)
        val availableWidth = stageWidth - 2f * pad
        val availableHeight = stageHeight - 2f * pad
        val width: Float
        val height: Float
        if (availableWidth / availableHeight >= aspect) {
            height = availableHeight
            width = availableHeight * aspect
        } else {
            width = availableWidth
            height = availableWidth / aspect
        }
        val left = (stageWidth - width) / 2f
        val top = (stageHeight - height) / 2f
        return Rect(left, top, left + width, top + height)
    }

    /** Rounds every edge to a whole pixel so the video surface and the overlays share one exact rectangle. */
    fun pixelAligned(rect: Rect): Rect = Rect(
        rect.left.roundToInt().toFloat(),
        rect.top.roundToInt().toFloat(),
        rect.right.roundToInt().toFloat(),
        rect.bottom.roundToInt().toFloat(),
    )

    // ---- element boxes -------------------------------------------------------------------------------------------

    /** Contain-fit box of a media clip. A degenerate crop falls back to the uncropped aspect. */
    fun mediaNaturalBox(displayAspect: Float, crop: CropRect, canvasAspect: Float): ElementBox {
        val mediaAspect = cropAspect(displayAspect, crop)
        return if (mediaAspect >= canvasAspect) {
            ElementBox(1f, canvasAspect / mediaAspect)
        } else {
            ElementBox(mediaAspect / canvasAspect, 1f)
        }
    }

    /** Aspect ratio of the visible part of the source after cropping. */
    fun cropAspect(displayAspect: Float, crop: CropRect): Float {
        val safeAspect = if (displayAspect.isFinite() && displayAspect > 0f) displayAspect else 16f / 9f
        val cropWidth = crop.width
        val cropHeight = crop.height
        return if (cropWidth > 0f && cropHeight > 0f) safeAspect * cropWidth / cropHeight else safeAspect
    }

    /** Natural box of a title measured in canvas pixels at scale 1. */
    fun textNaturalBox(widthPx: Float, heightPx: Float, canvasWidthPx: Int, canvasHeightPx: Int): ElementBox = ElementBox(
        (widthPx / max(canvasWidthPx, 1)).coerceAtLeast(MIN_TEXT_FRACTION),
        (heightPx / max(canvasHeightPx, 1)).coerceAtLeast(MIN_TEXT_FRACTION),
    )

    /** The element's rotated rectangle in stage pixels. Flips mirror the picture only, never the box. */
    fun boxOf(transform: Transform, natural: ElementBox, canvas: Rect): OrientedBox = OrientedBox(
        center = Offset(
            canvas.center.x + transform.x * canvas.width,
            canvas.center.y + transform.y * canvas.height,
        ),
        halfWidth = natural.widthFraction * transform.scale * canvas.width / 2f,
        halfHeight = natural.heightFraction * transform.scale * canvas.height / 2f,
        rotationDegrees = transform.rotationDegrees,
    )

    // ---- gesture maths (raw, unclamped: always a pure function of the transform at gesture start) -----------------

    /** Pan in pixels, then scale and rotation about the element centre. */
    fun transformed(start: Transform, pan: Offset, zoom: Float, rotationDegrees: Float, canvas: Rect): Transform = start.copy(
        x = start.x + pan.x / canvas.width,
        y = start.y + pan.y / canvas.height,
        scale = start.scale * zoom,
        rotationDegrees = start.rotationDegrees + rotationDegrees,
    )

    /** Corner handle: scale follows the pointer's distance from the element centre relative to where it was grabbed. */
    fun scaledFromHandle(start: Transform, center: Offset, down: Offset, current: Offset): Transform {
        val grabbed = max((down - center).getDistance(), MIN_HANDLE_DISTANCE_PX)
        val now = (current - center).getDistance()
        return start.copy(scale = start.scale * now / grabbed)
    }

    fun rotated(start: Transform, degrees: Float): Transform = start.copy(rotationDegrees = start.rotationDegrees + degrees)

    /** Clockwise angle of [to] as seen from [from], in degrees, with y pointing down. */
    fun angleDegrees(from: Offset, to: Offset): Float =
        (atan2((to.y - from.y).toDouble(), (to.x - from.x).toDouble()) * 180.0 / PI).toFloat()

    /** Signed shortest turn from angle [previous] to angle [current]. */
    fun angleDelta(previous: Float, current: Float): Float = normalizeDegrees(current - previous)

    /** Wraps into (-180, 180]. */
    fun normalizeDegrees(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        var wrapped = degrees % 360f
        if (wrapped > 180f) {
            wrapped -= 360f
        } else if (wrapped <= -180f) {
            wrapped += 360f
        }
        return wrapped
    }

    // ---- limits --------------------------------------------------------------------------------------------------

    /** Keeps the scale inside the contract range and at least [MIN_VISIBLE_FRACTION] of the rotated bounds on the canvas. */
    fun clamp(transform: Transform, natural: ElementBox, canvas: Rect): Transform {
        val scale = if (transform.scale.isFinite()) transform.scale.coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE) else 1f
        val rotation = if (transform.rotationDegrees.isFinite()) transform.rotationDegrees else 0f
        val bounds = boundsSize(natural, scale, rotation, canvas)
        val limitX = (canvas.width / 2f + bounds.first / 2f - min(MIN_VISIBLE_FRACTION * bounds.first, canvas.width)) / canvas.width
        val limitY = (canvas.height / 2f + bounds.second / 2f - min(MIN_VISIBLE_FRACTION * bounds.second, canvas.height)) / canvas.height
        val x = if (transform.x.isFinite()) transform.x.coerceIn(-limitX, limitX) else 0f
        val y = if (transform.y.isFinite()) transform.y.coerceIn(-limitY, limitY) else 0f
        return transform.copy(x = x, y = y, scale = scale, rotationDegrees = rotation)
    }

    /** Rounds to the precision worth persisting; never produces negative zero. */
    fun quantize(transform: Transform): Transform = transform.copy(
        x = round(transform.x, POSITION_QUANTUM),
        y = round(transform.y, POSITION_QUANTUM),
        scale = round(transform.scale, SCALE_QUANTUM),
        rotationDegrees = round(normalizeDegrees(transform.rotationDegrees), ROTATION_QUANTUM),
    )

    // ---- snapping ------------------------------------------------------------------------------------------------

    /** Rotation detents first, then position guides measured with the (possibly detented) rotation. */
    fun snap(transform: Transform, natural: ElementBox, canvas: Rect, spec: SnapSpec): SnapResult {
        val rotation = snapRotation(transform, spec)
        val position = snapPosition(rotation.transform, natural, canvas, spec)
        return SnapResult(position.transform, rotation.guides + position.guides)
    }

    fun snapRotation(transform: Transform, spec: SnapSpec): SnapResult {
        if (!spec.rotation || !transform.rotationDegrees.isFinite()) return SnapResult(transform, emptyList())
        val detent = (transform.rotationDegrees / ROTATION_DETENT_DEGREES).roundToInt() * ROTATION_DETENT_DEGREES
        if (abs(transform.rotationDegrees - detent) > ROTATION_DETENT_TOLERANCE) return SnapResult(transform, emptyList())
        val snapped = normalizeDegrees(detent)
        return SnapResult(transform.copy(rotationDegrees = snapped), listOf(SnapGuide(GuideKind.ROTATION, snapped)))
    }

    /** Centre and edge guides: the nearest candidate per axis within the threshold wins, the centre wins ties. */
    fun snapPosition(transform: Transform, natural: ElementBox, canvas: Rect, spec: SnapSpec): SnapResult {
        if (!spec.x && !spec.y) return SnapResult(transform, emptyList())
        val bounds = boundsSize(natural, transform.scale, transform.rotationDegrees, canvas)
        val guides = ArrayList<SnapGuide>(2)
        var x = transform.x
        var y = transform.y
        if (spec.x) {
            axisSnap(transform.x * canvas.width, bounds.first / 2f, canvas.width, spec.thresholdPx, GuideKind.CENTER_X, GuideKind.LEFT_EDGE, GuideKind.RIGHT_EDGE)
                ?.let {
                    x = (transform.x * canvas.width + it.delta) / canvas.width
                    guides += SnapGuide(it.kind)
                }
        }
        if (spec.y) {
            axisSnap(transform.y * canvas.height, bounds.second / 2f, canvas.height, spec.thresholdPx, GuideKind.CENTER_Y, GuideKind.TOP_EDGE, GuideKind.BOTTOM_EDGE)
                ?.let {
                    y = (transform.y * canvas.height + it.delta) / canvas.height
                    guides += SnapGuide(it.kind)
                }
        }
        return SnapResult(transform.copy(x = x, y = y), guides)
    }

    /** The full pipeline of one live frame: rotation detent, limits, position guides, quantisation. */
    fun resolve(raw: Transform, natural: ElementBox, canvas: Rect, spec: SnapSpec): SnapResult {
        val rotation = snapRotation(raw, spec)
        val clamped = clamp(rotation.transform, natural, canvas)
        val position = snapPosition(clamped, natural, canvas, spec)
        return SnapResult(quantize(position.transform), rotation.guides + position.guides)
    }

    // ---- handles -------------------------------------------------------------------------------------------------

    /**
     * Deterministic priority: rotation handle, corner centre zone, element body, corner outer zone, inflated body.
     * Without [handlesEnabled] (locked clips) only the body is hit-testable.
     */
    fun hitHandle(box: OrientedBox, rotateHandle: Offset?, point: Offset, metrics: HandleMetrics, handlesEnabled: Boolean): HandleHit {
        val corners = if (handlesEnabled) box.corners() else emptyList()
        if (handlesEnabled && rotateHandle != null && (point - rotateHandle).getDistance() <= metrics.touchRadius) return HandleHit.ROTATE
        val shortSide = min(box.halfWidth, box.halfHeight) * 2f
        val inner = min(metrics.cornerInnerRadius, 0.3f * shortSide)
        if (corners.any { (point - it).getDistance() <= inner }) return HandleHit.CORNER
        if (box.contains(point, metrics.minHalfExtent)) return HandleHit.BODY
        if (corners.any { (point - it).getDistance() <= metrics.touchRadius }) return HandleHit.CORNER
        if (box.contains(point, metrics.minHalfExtent, metrics.bodyInflate)) return HandleHit.BODY
        return HandleHit.NONE
    }

    /** Above the top edge, else below the bottom edge, else clamped into [bounds]. */
    fun rotationHandlePosition(box: OrientedBox, gap: Float, bounds: Rect): Offset {
        val above = box.toWorld(Offset(0f, -(box.halfHeight + gap)))
        if (bounds.width <= 0f || bounds.height <= 0f || bounds.contains(above)) return above
        val below = box.toWorld(Offset(0f, box.halfHeight + gap))
        if (bounds.contains(below)) return below
        return Offset(above.x.coerceIn(bounds.left, bounds.right), above.y.coerceIn(bounds.top, bounds.bottom))
    }

    // ---- accessibility / numeric alternatives --------------------------------------------------------------------

    fun nudged(transform: Transform, dx: Float, dy: Float, natural: ElementBox, canvas: Rect): Transform =
        quantize(clamp(transform.copy(x = transform.x + dx, y = transform.y + dy), natural, canvas))

    fun scaledBy(transform: Transform, factor: Float, natural: ElementBox, canvas: Rect): Transform =
        quantize(clamp(transform.copy(scale = transform.scale * factor), natural, canvas))

    fun rotatedBy(transform: Transform, degrees: Float, natural: ElementBox, canvas: Rect): Transform =
        quantize(clamp(transform.copy(rotationDegrees = transform.rotationDegrees + degrees), natural, canvas))

    /** Back to the contain-fit centre, upright. Opacity, flips and crop belong to other tools and are kept. */
    fun reset(transform: Transform, natural: ElementBox, canvas: Rect): Transform =
        quantize(clamp(transform.copy(x = 0f, y = 0f, scale = 1f, rotationDegrees = 0f), natural, canvas))

    // ---- internals -----------------------------------------------------------------------------------------------

    /** Width and height in pixels of the axis-aligned bounds of the rotated element. */
    private fun boundsSize(natural: ElementBox, scale: Float, rotationDegrees: Float, canvas: Rect): Pair<Float, Float> {
        val width = natural.widthFraction * scale * canvas.width
        val height = natural.heightFraction * scale * canvas.height
        val radians = rotationDegrees * PI / 180.0
        val c = abs(cos(radians)).toFloat()
        val s = abs(sin(radians)).toFloat()
        return (width * c + height * s) to (width * s + height * c)
    }

    private class AxisSnap(val delta: Float, val kind: GuideKind)

    private fun axisSnap(
        centerPx: Float,
        halfExtent: Float,
        canvasExtent: Float,
        threshold: Float,
        center: GuideKind,
        low: GuideKind,
        high: GuideKind,
    ): AxisSnap? {
        val deltas = floatArrayOf(
            -centerPx,
            -canvasExtent / 2f - (centerPx - halfExtent),
            canvasExtent / 2f - (centerPx + halfExtent),
        )
        val kinds = arrayOf(center, low, high)
        var best = -1
        for (i in deltas.indices) {
            val distance = abs(deltas[i])
            if (distance <= threshold && (best < 0 || distance < abs(deltas[best]))) best = i
        }
        return if (best < 0) null else AxisSnap(deltas[best], kinds[best])
    }

    private fun round(value: Float, quantum: Double): Float =
        if (value.isFinite()) (Math.round(value * quantum) / quantum).toFloat() else 0f
}
