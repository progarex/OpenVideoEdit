package org.libreframe.app.studio.media.engine

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.model.TransitionType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Project-clock windows; handles extend pictures only, never the project or its audio. */
internal data class TransitionWindow(
    val transition: Transition,
    val seamUs: Long,
) {
    val beforeUs: Long get() = transition.durationUs / 2L
    val afterUs: Long get() = transition.durationUs - beforeUs
    val startUs: Long get() = seamUs - beforeUs
    val endUs: Long get() = seamUs + afterUs

    fun progress(timeUs: Long): Float =
        ((timeUs - startUs).toDouble() / transition.durationUs).coerceIn(0.0, 1.0).toFloat()
}

internal object TransitionPlanner {
    fun windows(project: Project): List<TransitionWindow> =
        project.transitions.map { TransitionWindow(it, TransitionRules.seamUs(project, it)) }.sortedBy { it.startUs }

    fun lanes(main: VideoLane, windows: List<TransitionWindow>, durationUs: Long): List<VideoLane> {
        val clips = main.items.filterIsInstance<ClipItem>()
        return (0..1).map { parity ->
            val items = ArrayList<LaneItem>()
            var cursor = 0L
            for ((index, item) in clips.withIndex()) {
                if (index % 2 != parity) continue
                val head = windows.singleOrNull { it.transition.rightClipId == item.clip.id }?.beforeUs ?: 0L
                val tail = windows.singleOrNull { it.transition.leftClipId == item.clip.id }?.afterUs ?: 0L
                val start = item.startUs - head
                if (start > cursor) items += GapItem(cursor, start - cursor)
                items += item.copy(
                    clip = item.clip.copy(
                        sourceInUs = item.clip.sourceInUs - head,
                        sourceOutUs = item.clip.sourceOutUs + tail,
                        startInTimelineUs = start,
                    ),
                    startUs = start,
                    durationUs = item.durationUs + head + tail,
                    keepAudio = false,
                )
                cursor = item.endUs + tail
            }
            if (cursor < durationUs) items += GapItem(cursor, durationUs - cursor)
            VideoLane("${main.trackId}:transition:$parity", main.zIndex, LaneRole.BASE, items, transitionBase = true)
        }
    }

    /** The top picture uses source-over; leave the bottom opaque to avoid a dip through black at 50%. */
    fun sample(type: TransitionType, progress: Float, incoming: Boolean, top: Boolean, x: Float): TransitionSample {
        val p = progress.coerceIn(0f, 1f)
        val pixel = evaluate(type, p, incoming, top, x, 0.5f)
        return TransitionSample(pixel.alpha, if (type == TransitionType.SLIDE_LEFT) {
            if (incoming) 1f - p else -p
        } else 0f)
    }

    /** CPU reference in top-left picture coordinates; matches the shader's straight-alpha black-flattened output. */
    fun evaluate(
        type: TransitionType, progress: Float, incoming: Boolean, top: Boolean,
        x: Float, y: Float, aspect: Float = 1f,
    ): TransitionPixel {
        val p = progress.coerceIn(0f, 1f)
        if (p == 0f || p == 1f) {
            val visible = incoming == (p == 1f)
            return TransitionPixel(if (visible || !top) 1f else 0f, x, y)
        }
        var alpha = if (!top) 1f else if (incoming) p else 1f - p
        var u = x
        var v = y
        var colorScale = 1f
        var colorOffset = 0f
        var blur = 0f
        fun mask(revealed: Boolean) {
            alpha = if (!top || revealed == incoming) 1f else 0f
        }
        when (type) {
            TransitionType.CROSS_DISSOLVE -> Unit
            TransitionType.WIPE_LEFT -> mask(x >= 1f - p)
            TransitionType.SLIDE_LEFT -> {
                u -= if (incoming) 1f - p else -p
                alpha = if (u >= 0f && u <= 1f) 1f else 0f
            }
            TransitionType.DIP_BLACK, TransitionType.DIP_WHITE -> {
                mask(p >= 0.5f)
                colorScale = abs(2f * p - 1f)
                if (type == TransitionType.DIP_WHITE) colorOffset = 1f - colorScale
            }
            TransitionType.ZOOM_IN -> {
                val scale = if (incoming) 1.6f - 0.6f * p else 1f + 0.6f * p
                u = 0.5f + (x - 0.5f) / scale
                v = 0.5f + (y - 0.5f) / scale
            }
            TransitionType.SPIN -> {
                val angle = (if (incoming) -(1f - p) else p) * (PI / 2).toFloat()
                val scale = 1f + 0.3f * sin(PI.toFloat() * p)
                val dx = (x - 0.5f) * aspect / scale
                val dy = (0.5f - y) / scale
                u = 0.5f + (cos(angle) * dx + sin(angle) * dy) / aspect
                v = 0.5f - (-sin(angle) * dx + cos(angle) * dy)
            }
            TransitionType.BLUR_DISSOLVE -> blur = 0.045f * sin(PI.toFloat() * p)
            TransitionType.IRIS -> {
                val dx = (x - 0.5f) * aspect
                val dy = y - 0.5f
                mask(sqrt(dx * dx + dy * dy) <= p * sqrt(aspect * aspect + 1f) * 0.5f)
            }
            TransitionType.PIXEL_DISSOLVE -> {
                val cx = floor(x.coerceIn(0f, 0.999999f) * 16f)
                val cy = floor(y.coerceIn(0f, 0.999999f) * 12f)
                val threshold = ((cx * 37f + cy * 17f + cx * cy * 13f) % 101f + 0.5f) / 101f
                mask(p >= threshold)
                val cells = 64f - 52f * sin(PI.toFloat() * p)
                u = (floor(x * cells) + 0.5f) / cells
                v = (floor(y * cells) + 0.5f) / cells
            }
            TransitionType.DIAGONAL_WIPE -> mask((x + 1f - y) * 0.5f >= 1f - p)
            TransitionType.VENETIAN_BLINDS -> mask(y * 8f - floor(y * 8f) < p)
        }
        return TransitionPixel(alpha, u, v, colorScale, colorOffset, blur)
    }
}

internal data class TransitionSample(val alpha: Float, val offsetX: Float)

internal data class TransitionPixel(
    val alpha: Float,
    val x: Float,
    val y: Float,
    val colorScale: Float = 1f,
    val colorOffset: Float = 0f,
    val blurRadius: Float = 0f,
)
