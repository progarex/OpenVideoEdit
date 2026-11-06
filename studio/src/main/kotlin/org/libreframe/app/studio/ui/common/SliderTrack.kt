package org.libreframe.app.studio.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

private val TRACK_HEIGHT = 16.dp
private val THUMB_GAP = 6.dp
private val INNER_CORNER = 2.dp
private const val EDGE_EPSILON = 0.5f

/** One drawable stretch of a slider track. [active] pieces carry the value; the rest is the unfilled track. */
internal data class TrackPiece(val start: Float, val end: Float, val active: Boolean)

/**
 * Splits a track of [width] pixels into pieces around the thumb at [valueX] (leaving [gap] free on both sides).
 * The active piece spans from [originX] to the thumb, so a signed range fills from its zero instead of from the start.
 */
internal fun sliderTrackPieces(width: Float, valueX: Float, originX: Float, gap: Float): List<TrackPiece> {
    val v = valueX.coerceIn(0f, width)
    val o = originX.coerceIn(0f, width)
    val pieces = ArrayList<TrackPiece>(3)
    fun add(start: Float, end: Float, active: Boolean) {
        if (end - start > EDGE_EPSILON) pieces += TrackPiece(start, end, active)
    }
    if (v >= o) {
        add(0f, min(o, v - gap), false)
        add(o, v - gap, true)
        add(v + gap, width, false)
    } else {
        add(0f, v - gap, false)
        add(v + gap, o, true)
        add(max(o, v + gap), width, false)
    }
    return pieces
}

/** Zero is the fill origin only when it lies strictly inside the range (brightness, temperature, rotation...). */
internal fun sliderOriginFraction(start: Float, end: Float): Float {
    val span = end - start
    return if (span > 0f && start < 0f && end > 0f) -start / span else 0f
}

/** Track for the Studio sliders: coral fill from the range origin to the thumb, readable unfilled track, thumb gap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSliderTrack(state: SliderState, enabled: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val activeColor = if (enabled) scheme.primary else scheme.onSurface.copy(alpha = 0.38f)
    val inactiveColor = if (enabled) scheme.outline.copy(alpha = 0.8f) else scheme.onSurface.copy(alpha = 0.12f)
    Canvas(modifier.fillMaxWidth().height(TRACK_HEIGHT)) {
        val range = state.valueRange
        val span = range.endInclusive - range.start
        if (span <= 0f) return@Canvas
        val width = size.width
        val valueX = (state.value - range.start) / span * width
        val originX = sliderOriginFraction(range.start, range.endInclusive) * width
        val pieces = sliderTrackPieces(width, valueX, originX, THUMB_GAP.toPx())
        val mirror = layoutDirection == LayoutDirection.Rtl
        withTransform({ if (mirror) scale(scaleX = -1f, scaleY = 1f) }) {
            pieces.forEach { drawPiece(it, if (it.active) activeColor else inactiveColor) }
        }
    }
}

private fun DrawScope.drawPiece(piece: TrackPiece, color: Color) {
    val outer = CornerRadius(size.height / 2f)
    val inner = CornerRadius(INNER_CORNER.toPx())
    val left = if (piece.start <= EDGE_EPSILON) outer else inner
    val right = if (piece.end >= size.width - EDGE_EPSILON) outer else inner
    val path = Path().apply {
        addRoundRect(RoundRect(piece.start, 0f, piece.end, size.height, left, right, right, left))
    }
    drawPath(path, color)
}
