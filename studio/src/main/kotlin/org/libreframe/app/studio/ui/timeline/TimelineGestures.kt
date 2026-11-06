package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import org.libreframe.app.studio.domain.edit.SnapTarget
import org.libreframe.app.studio.presentation.DragPhase
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PlayheadState
import kotlin.math.abs

internal enum class GestureRegion { RULER, LANES }

/** Everything a pointer handler reads at event time; [env] always reflects the latest editor state. */
internal class GestureContext(
    private val envState: State<TimelineEnv>,
    val view: TimelineViewState,
    val playhead: PlayheadState,
    val feedback: TimelineFeedback,
) {
    val env: TimelineEnv get() = envState.value

    fun pxPerUs(): Double = TimeScale.pxPerUs(view.effectiveDp(env.dpPerSecond), env.density)

    /** The time <-> x mapping of this instant; [widthPx] is the canvas width, the playhead sits at its centre. */
    fun scale(widthPx: Int): TimeScale = TimeScale(pxPerUs(), playhead.positionUs, widthPx / 2f)
}

/**
 * Pointer input of the ruler and the lanes: tap to select or seek, drag to scrub, long-press to move a clip, drag a
 * selected clip's handle to trim, two fingers to zoom. Vertical drags in the lanes are left unconsumed so the
 * surrounding vertical scroll takes them. Every gesture has a non-gesture alternative in the semantics layer.
 */
internal fun Modifier.timelineGestures(
    region: GestureRegion,
    env: State<TimelineEnv>,
    view: TimelineViewState,
    playhead: PlayheadState,
    feedback: TimelineFeedback,
): Modifier = pointerInput(region, view, playhead, feedback) {
    val context = GestureContext(env, view, playhead, feedback)
    awaitEachGesture {
        when (region) {
            GestureRegion.RULER -> rulerGesture(context)
            GestureRegion.LANES -> lanesGesture(context)
        }
    }
}

private sealed interface Press {
    data object Tap : Press
    data object LongPress : Press
    data object Vertical : Press
    data object Pinch : Press
    data object Cancel : Press

    /** The slop was crossed by [change], which is not consumed yet. */
    class Scrub(val change: PointerInputChange) : Press
}

private suspend fun AwaitPointerEventScope.rulerGesture(c: GestureContext) {
    val down = awaitFirstDown(requireUnconsumed = false)
    when (val press = awaitPress(down, allowLongPress = false, horizontalOnly = false)) {
        Press.Tap -> {
            val target = c.scale(size.width).timeAt(down.position.x).coerceIn(0L, c.env.totalUs)
            c.env.onIntent(EditorIntent.Seek(target, scrubbing = false))
        }

        is Press.Scrub -> scrubGesture(c, down.id, press.change)
        Press.Pinch -> pinchGesture(c)
        Press.LongPress, Press.Vertical, Press.Cancel -> Unit
    }
}

private suspend fun AwaitPointerEventScope.lanesGesture(c: GestureContext) {
    val down = awaitFirstDown(requireUnconsumed = false)
    val env = c.env
    val scale = c.scale(size.width)
    val hit = TimelineHitTest.hit(
        xPx = down.position.x,
        yPx = down.position.y,
        project = env.project,
        lanes = env.lanes,
        clipIndex = { env.clipIndexes[it] },
        scale = scale,
        density = env.density,
        selectedClipId = env.selection.clipId,
    )
    if (hit is TimelineHit.Handle) {
        val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return
        val session = TrimDragSession.create(
            env.project, hit.clipId, hit.edge, scale, c.playhead.positionUs, env.density, down.position.x,
        )
        if (session != null) trimGesture(c, session, down.id, first)
        return
    }
    val movable = hit is TimelineHit.ClipBody && env.project.track(hit.trackId)?.locked == false
    when (val press = awaitPress(down, allowLongPress = movable, horizontalOnly = true)) {
        Press.Tap -> TapIntents.forHit(hit, env.selection)?.let(env.onIntent)
        Press.LongPress -> if (hit is TimelineHit.ClipBody) {
            val session = MoveDragSession.create(
                env.project, hit.clipId, env.lanes, scale, c.playhead.positionUs, env.density, down.position.x,
            )
            if (session != null) moveGesture(c, session, hit, down.id)
        }

        is Press.Scrub -> scrubGesture(c, down.id, press.change)
        Press.Pinch -> pinchGesture(c)
        Press.Vertical, Press.Cancel -> Unit
    }
}

/**
 * Classifies a press until it resolves. With [horizontalOnly] a mostly vertical drag ends as [Press.Vertical] without
 * consuming anything, so a parent scroll can take over.
 */
private suspend fun AwaitPointerEventScope.awaitPress(
    down: PointerInputChange,
    allowLongPress: Boolean,
    horizontalOnly: Boolean,
): Press {
    val slop = viewConfiguration.touchSlop
    val longPressMs = viewConfiguration.longPressTimeoutMillis
    var elapsedMs = 0L
    while (true) {
        val event: PointerEvent? = if (allowLongPress) {
            withTimeoutOrNull((longPressMs - elapsedMs).coerceAtLeast(1L)) { awaitPointerEvent() }
        } else {
            awaitPointerEvent()
        }
        if (event == null) return Press.LongPress
        val change = event.changes.firstOrNull { it.id == down.id } ?: return Press.Cancel
        if (change.isConsumed) return Press.Cancel
        if (event.changes.count { it.pressed } >= 2) return Press.Pinch
        if (change.changedToUpIgnoreConsumed()) return Press.Tap
        val moved = change.position - down.position
        if (moved.getDistance() > slop) {
            return if (!horizontalOnly || abs(moved.x) >= abs(moved.y)) Press.Scrub(change) else Press.Vertical
        }
        elapsedMs = change.uptimeMillis - down.uptimeMillis
        if (allowLongPress && elapsedMs >= longPressMs) return Press.LongPress
    }
}

private suspend fun AwaitPointerEventScope.trimGesture(
    c: GestureContext,
    session: TrimDragSession,
    pointerId: PointerId,
    first: PointerInputChange,
) {
    val env = c.env
    val clipId = session.clipId
    val edge = session.edgeOfClip
    var lastSent = session.initialSourceUs
    var lastSnap: SnapTarget? = null
    var wasLimited = false
    var lifted = false
    env.onIntent(EditorIntent.TrimDrag(clipId, edge, lastSent, DragPhase.START))
    try {
        var change = first
        while (true) {
            c.view.drag = session.update(change.position.x)
            if (session.snap != null && session.snap != lastSnap) c.feedback.snap()
            lastSnap = session.snap
            if (session.limited && !wasLimited) c.feedback.limit()
            wasLimited = session.limited
            if (session.sourceUs != lastSent) {
                lastSent = session.sourceUs
                env.onIntent(EditorIntent.TrimDrag(clipId, edge, lastSent, DragPhase.MOVE))
            }
            change.consume()
            val event = awaitPointerEvent()
            change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (change.isConsumed) break
            if (!change.pressed) {
                lifted = true
                break
            }
        }
    } finally {
        c.view.drag = null
        // Cancellation or no net change ends without a commit, so a tap-sized wiggle never creates an undo step.
        val commit = lifted && session.changed
        env.onIntent(
            EditorIntent.TrimDrag(clipId, edge, session.sourceUs, if (commit) DragPhase.END else DragPhase.CANCEL),
        )
    }
}

private suspend fun AwaitPointerEventScope.moveGesture(
    c: GestureContext,
    session: MoveDragSession,
    hit: TimelineHit.ClipBody,
    pointerId: PointerId,
) {
    val env = c.env
    c.feedback.grab()
    if (env.selection.clipId != hit.clipId) env.onIntent(EditorIntent.SelectClip(hit.trackId, hit.clipId))
    var lastSnap: Long? = null
    var lastIndex = session.reorderIndex
    var commit: EditorIntent? = null
    c.view.drag = session.drag
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (change.isConsumed) break
            if (!change.pressed) {
                commit = session.commit()?.let { EditorIntent.Edit(it) }
                break
            }
            if (change.positionChanged()) {
                val drag = session.update(change.position.x, change.position.y)
                c.view.drag = drag
                if ((drag.snapUs != null && drag.snapUs != lastSnap) || session.reorderIndex != lastIndex) c.feedback.snap()
                lastSnap = drag.snapUs
                lastIndex = session.reorderIndex
                change.consume()
            }
        }
    } finally {
        c.view.drag = null
    }
    commit?.let(env.onIntent)
}

private suspend fun AwaitPointerEventScope.scrubGesture(c: GestureContext, pointerId: PointerId, start: PointerInputChange) {
    val pxPerUs = c.pxPerUs()
    val anchorX = start.position.x
    val anchorUs = c.playhead.positionUs
    var last = anchorUs
    var sought = false
    try {
        var change = start
        while (true) {
            val target = ScrubMath.targetUs(anchorUs, anchorX, change.position.x, pxPerUs, c.env.totalUs)
            if (target != last) {
                last = target
                sought = true
                c.env.onIntent(EditorIntent.Seek(target, scrubbing = true))
            }
            change.consume()
            val event = awaitPointerEvent()
            change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (!change.pressed) break
        }
    } finally {
        // The closing seek is the exact one; the scrubbing seeks before it may be throttled by the engine.
        if (sought) c.env.onIntent(EditorIntent.Seek(last, scrubbing = false))
    }
}

private suspend fun AwaitPointerEventScope.pinchGesture(c: GestureContext) {
    val pinch = PinchZoom(c.view.effectiveDp(c.env.dpPerSecond))
    var lastSentUptime = Long.MIN_VALUE
    var changed = false
    c.view.pinching = true
    try {
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.none { it.pressed }) break
            if (event.changes.count { it.pressed } < 2) continue
            val zoom = event.calculateZoom()
            if (zoom != 1f) {
                val dp = pinch.apply(zoom)
                changed = true
                c.view.liveDpPerSecond = dp
                val uptime = event.changes[0].uptimeMillis
                if (uptime - lastSentUptime >= ZOOM_INTENT_INTERVAL_MS) {
                    lastSentUptime = uptime
                    c.env.onIntent(EditorIntent.SetZoom(dp))
                }
            }
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } finally {
        if (changed) c.env.onIntent(EditorIntent.SetZoom(pinch.dpPerSecond))
        c.view.pinching = false
    }
}

private const val ZOOM_INTENT_INTERVAL_MS = 50L
