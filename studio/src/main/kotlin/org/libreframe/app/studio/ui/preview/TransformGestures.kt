package org.libreframe.app.studio.ui.preview

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PlayheadState
import kotlin.math.max

/**
 * The transform shown for one clip while a gesture runs, and held after it ends until the committed edit arrives, so
 * the element never jumps back for a frame. Everything the draw pass reads is snapshot state, so the overlay redraws
 * without recomposing.
 */
@Stable
internal class TransformSession {
    var clipId: String? by mutableStateOf(null)
        private set
    var transform: Transform by mutableStateOf(Transform())
        private set
    var guides: List<SnapGuide> by mutableStateOf(emptyList())
        private set

    /** Bumped each time a finished gesture is waiting for its edit; keys the "edit never arrived" timeout. */
    var pendingVersion: Int by mutableIntStateOf(0)
        private set

    /** True while a finger is moving the element; a latched session is not live. */
    var live: Boolean = false
        private set

    fun update(clipId: String, transform: Transform, guides: List<SnapGuide>) {
        this.clipId = clipId
        this.transform = transform
        this.guides = guides
        live = true
    }

    fun latch(clipId: String, transform: Transform) {
        this.clipId = clipId
        this.transform = transform
        guides = emptyList()
        live = false
        pendingVersion++
    }

    fun clear() {
        clipId = null
        guides = emptyList()
        live = false
    }

    fun displayed(clipId: String, committed: Transform): Transform = if (this.clipId == clipId) transform else committed
}

/** Everything a gesture needs to know about the current frame of the editor, rebuilt when any of it changes. */
internal class GestureEnvironment(
    val project: Project,
    val selected: SelectedClip?,
    val canvas: Rect,
    val handleBounds: Rect,
    val metrics: PreviewMetrics,
    /** The trim handles own the preview while a trim frame is shown; transform gestures are off. */
    val trimActive: Boolean,
    /** Any clip, audio included, so a tap on empty space can clear it. */
    val hasSelection: Boolean,
) {
    val projectEndUs: Long = project.totalDurationUs

    fun naturalOf(clip: Clip): ElementBox = naturalBoxOf(clip, project.aspectRatio)
}

/**
 * Plain holder the pointer coroutine reads at event time, so recomposition never restarts it and nothing is observed
 * (the playhead in particular is only ever read here, never in composition).
 */
internal class GestureHost(val session: TransformSession) {
    var playhead: PlayheadState? = null
    var environment: GestureEnvironment? = null
    var onIntent: (EditorIntent) -> Unit = {}
    var haptic: () -> Unit = {}

    fun beginGesture(down: PointerInputChange, touchSlop: Float, longPressTimeoutMillis: Long): PreviewGesture? {
        val environment = environment ?: return null
        val playhead = playhead ?: return null
        if (environment.trimActive || environment.canvas.isEmpty) return null
        return PreviewGesture(this, environment, playhead.positionUs, down, touchSlop, longPressTimeoutMillis)
    }
}

internal suspend fun PointerInputScope.detectPreviewGestures(host: GestureHost) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val gesture = host.beginGesture(down, viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis)
            ?: return@awaitEachGesture
        try {
            do {
                val event = awaitPointerEvent()
            } while (gesture.onEvent(event))
        } finally {
            gesture.finish()
        }
    }
}

/**
 * One touch gesture over the preview stage, from first down to last up.
 *
 * It either moves the selected element (body drag, pinch and twist, the two handles) or is a tap that selects the
 * topmost clip under the finger. Live frames go to the view model as LiveUpdate; ONE SetClipTransform is committed
 * when the gesture completes. A gesture that is cancelled, or ends where it started, commits nothing.
 */
internal class PreviewGesture(
    private val host: GestureHost,
    private val env: GestureEnvironment,
    private val timelineUs: Long,
    down: PointerInputChange,
    private val touchSlop: Float,
    private val longPressTimeoutMillis: Long,
) {
    private val session = host.session
    private val downId: PointerId = down.id
    private val downPosition: Offset = down.position
    private val downUptime: Long = down.uptimeMillis

    // The element this gesture acts on is fixed at the first touch, even if the playhead moves meanwhile.
    private val target: SelectedClip? = env.selected?.takeIf { isShownAt(it, env.projectEndUs, timelineUs) }
    private val clip: Clip? = target?.clip
    private val locked: Boolean = target?.track?.locked == true
    private val natural: ElementBox? = clip?.let { env.naturalOf(it) }
    private val startTransform: Transform? = clip?.let { session.displayed(it.id, it.transform) }
    private val startBox: OrientedBox? =
        if (startTransform != null && natural != null) TransformGeometry.boxOf(startTransform, natural, env.canvas) else null

    private val grab: HandleHit = grabAt(downPosition)
    private var tracker: TransformGestureTracker? = when (grab) {
        HandleHit.ROTATE -> createTracker(GestureMode.ROTATE_HANDLE)
        HandleHit.CORNER -> createTracker(GestureMode.CORNER_HANDLE)
        HandleHit.BODY -> createTracker(GestureMode.BODY)
        HandleHit.NONE -> null
    }

    private var multiTouch = false
    private var maxExcursion = 0f
    private var liveSent = false
    private var lastPublished: Transform? = null
    private var rejectedLocked = false
    private var completed = false
    private var finished = false

    private fun grabAt(point: Offset): HandleHit {
        val box = startBox ?: return HandleHit.NONE
        val rotateHandle = if (locked) null else TransformGeometry.rotationHandlePosition(box, env.metrics.rotateGap, env.handleBounds)
        return TransformGeometry.hitHandle(box, rotateHandle, point, env.metrics.handles, handlesEnabled = !locked)
    }

    private fun createTracker(mode: GestureMode): TransformGestureTracker? {
        val start = startTransform ?: return null
        val natural = natural ?: return null
        val box = startBox ?: return null
        return TransformGestureTracker(start, natural, env.canvas, mode, box.center, downPosition, touchSlop, env.metrics.snapThreshold)
    }

    /** Returns true while the gesture continues. */
    fun onEvent(event: PointerEvent): Boolean {
        val changes = event.changes
        // Someone else took the gesture (a parent scroll, a system gesture): abandon it without committing.
        if (changes.any { it.isConsumed }) return false

        val pressedCount = changes.count { it.pressed }
        if (pressedCount >= 2) multiTouch = true
        val grabbing = changes.firstOrNull { it.id == downId }
        if (grabbing != null) maxExcursion = max(maxExcursion, (grabbing.position - downPosition).getDistance())

        val handleTracker = tracker?.takeIf { it.mode != GestureMode.BODY }
        if (handleTracker != null) return onHandleEvent(handleTracker, grabbing)

        if (pressedCount == 0) {
            completed = true
            if (isTap(changes)) {
                onTap()
                changes.forEach { it.consume() }
            } else if (tracker?.engaged == true) {
                changes.forEach { it.consume() }
            }
            return false
        }

        // A pinch may start anywhere on the canvas, not only on the element.
        if (tracker == null && pressedCount >= 2) tracker = createTracker(GestureMode.BODY)
        val body = tracker ?: return true
        val step = body.onTransform(
            pan = event.calculatePan(),
            zoom = event.calculateZoom(),
            rotationDegrees = event.calculateRotation(),
            centroidSize = event.calculateCentroidSize(useCurrent = false),
            pointerCount = changes.count { it.pressed && it.previousPressed },
        )
        if (step != null) publish(step)
        if (body.engaged) changes.forEach { it.consume() }
        return true
    }

    private fun onHandleEvent(handleTracker: TransformGestureTracker, grabbing: PointerInputChange?): Boolean {
        if (grabbing == null) return false
        if (!grabbing.pressed) {
            completed = true
            if (handleTracker.engaged) grabbing.consume()
            return false
        }
        val step = handleTracker.onHandleMove(grabbing.position)
        if (step != null) publish(step)
        if (handleTracker.engaged) grabbing.consume()
        return true
    }

    private fun publish(step: GestureStep) {
        val clip = clip ?: return
        if (locked) {
            // The command layer rejects edits on a locked track and tells the user why; the clip itself stays put.
            if (!rejectedLocked) {
                rejectedLocked = true
                host.onIntent(EditorIntent.Edit(SetClipTransform(clip.id, clip.transform, null)))
            }
            return
        }
        if (step.transform != lastPublished) {
            lastPublished = step.transform
            host.onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(transform = step.transform)))
            liveSent = true
        }
        session.update(clip.id, step.transform, step.guides)
        if (step.snapped) host.haptic()
    }

    private fun isTap(changes: List<PointerInputChange>): Boolean {
        if (tracker?.engaged == true || multiTouch || maxExcursion > touchSlop) return false
        if (grab == HandleHit.ROTATE || grab == HandleHit.CORNER) return false
        val upTime = changes.maxOf { it.uptimeMillis }
        return upTime - downUptime < longPressTimeoutMillis
    }

    private fun onTap() {
        val picked = pickTopmost(env.project, timelineUs, downPosition, env.canvas, env.metrics.handles.minHalfExtent, env::naturalOf)
        val trackId = picked?.trackId
        val clipId = picked?.clipId
        when {
            trackId != null && clipId != null -> if (clipId != env.selected?.clip?.id) host.onIntent(EditorIntent.SelectClip(trackId, clipId))
            // Inside the selected element's own area (for example a fully transparent clip): keep it selected.
            grab == HandleHit.BODY -> Unit
            env.hasSelection -> host.onIntent(EditorIntent.ClearSelection)
        }
    }

    /** Commits or abandons the gesture; safe to call more than once and from a cancelled coroutine. */
    fun finish() {
        if (finished) return
        finished = true
        val clip = clip ?: return
        if (rejectedLocked) return
        val tracker = tracker
        val stillThere = host.environment?.project?.trackOf(clip.id) != null
        if (completed && tracker != null && tracker.changed && stillThere) {
            val finalTransform = tracker.latest
            // Latch first so the committed project can only ever replace an identical picture.
            session.latch(clip.id, finalTransform)
            host.onIntent(EditorIntent.Edit(SetClipTransform(clip.id, finalTransform, null)))
        } else {
            if (liveSent) host.onIntent(EditorIntent.LiveUpdate(clip.id, null))
            if (session.clipId == clip.id) session.clear()
        }
    }
}
