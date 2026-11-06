package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.libreframe.app.studio.domain.model.Transform
import kotlin.math.PI
import kotlin.math.abs

internal enum class GestureMode { BODY, ROTATE_HANDLE, CORNER_HANDLE }

/** One resolved live frame. [snapped] is true only when a guide engages that was not engaged on the frame before. */
internal data class GestureStep(val transform: Transform, val guides: List<SnapGuide>, val snapped: Boolean)

/**
 * The maths of one touch gesture on the selected element, free of pointer-event types so it can be tested directly.
 *
 * Every frame is a pure function of [start] and the accumulated gesture totals, so clamping and snapping never wind
 * up: dragging far past a limit and back returns exactly to where the finger belongs. Movement made before the touch
 * slop is crossed is part of the totals, which keeps the element under the finger once the gesture engages.
 */
internal class TransformGestureTracker(
    val start: Transform,
    private val natural: ElementBox,
    private val canvas: Rect,
    val mode: GestureMode,
    /** Element centre in stage pixels when the gesture began. */
    private val pivot: Offset,
    private val downPosition: Offset,
    private val touchSlop: Float,
    private val snapThreshold: Float,
) {
    var engaged = false
        private set

    /** The last resolved transform; equal to [start] until the gesture engages. */
    var latest: Transform = start
        private set

    /** Becomes true when a second finger joins a body gesture. */
    var multiTouch = false
        private set

    /** Engaged and ending somewhere other than where it started. */
    val changed: Boolean get() = engaged && latest != start

    private var totalPan = Offset.Zero
    private var totalZoom = 1f
    private var totalRotation = 0f
    private var grabAngle = TransformGeometry.angleDegrees(pivot, downPosition)
    private var handleTurn = 0f

    // Guides already engaged at the start never tick: the haptic is for snaps the user moves into.
    private var previousGuides: List<SnapGuide> =
        TransformGeometry.snap(start, natural, canvas, SnapSpec(snapThreshold, rotation = true, x = true, y = true)).guides

    /** Per-event pan/zoom/rotation of the fingers on the element (any pointer count). Returns null until engaged. */
    fun onTransform(pan: Offset, zoom: Float, rotationDegrees: Float, centroidSize: Float, pointerCount: Int): GestureStep? {
        if (mode != GestureMode.BODY) return null
        if (pointerCount >= 2) multiTouch = true
        totalPan += pan
        totalZoom *= zoom
        totalRotation += rotationDegrees
        if (!engaged) {
            val zoomMotion = abs(1f - totalZoom) * centroidSize
            val rotationMotion = abs(totalRotation * PI.toFloat() * centroidSize / 180f)
            if (zoomMotion <= touchSlop && rotationMotion <= touchSlop && totalPan.getDistance() <= touchSlop) return null
            engaged = true
        }
        return resolve(TransformGeometry.transformed(start, totalPan, totalZoom, totalRotation, canvas))
    }

    /** The single finger that grabbed a handle moved to [position] (stage pixels). Returns null until engaged. */
    fun onHandleMove(position: Offset): GestureStep? {
        if (mode == GestureMode.BODY) return null
        if (mode == GestureMode.ROTATE_HANDLE) {
            val angle = TransformGeometry.angleDegrees(pivot, position)
            handleTurn += TransformGeometry.angleDelta(grabAngle, angle)
            grabAngle = angle
        }
        if (!engaged) {
            if ((position - downPosition).getDistance() <= touchSlop) return null
            engaged = true
        }
        val raw = when (mode) {
            GestureMode.ROTATE_HANDLE -> TransformGeometry.rotated(start, handleTurn)
            else -> TransformGeometry.scaledFromHandle(start, pivot, downPosition, position)
        }
        return resolve(raw)
    }

    private fun resolve(raw: Transform): GestureStep {
        val result = TransformGeometry.resolve(raw, natural, canvas, snapSpec())
        val snapped = result.guides.any { it !in previousGuides }
        previousGuides = result.guides
        latest = result.transform
        return GestureStep(result.transform, result.guides, snapped)
    }

    // A pinch never drags the element onto a guide: positions snap only while the fingers are really panning.
    private fun snapSpec(): SnapSpec = when (mode) {
        GestureMode.BODY ->
            if (multiTouch) {
                val panning = totalPan.getDistance() > touchSlop
                SnapSpec(snapThreshold, rotation = true, x = panning, y = panning)
            } else {
                SnapSpec(snapThreshold, rotation = false, x = true, y = true)
            }
        GestureMode.ROTATE_HANDLE -> SnapSpec(snapThreshold, rotation = true, x = false, y = false)
        GestureMode.CORNER_HANDLE -> SnapSpec.None
    }
}
