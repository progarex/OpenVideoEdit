package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.Clip
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** Fixed-width cells laid out from a clip's left edge and culled to the viewport; used by thumbnails and waveform bars. */
internal object CellGrid {
    /** Calls [action] with `(index, leftPx, rightPx)` for each cell of [cellPx] starting at [originPx] that meets the view. */
    inline fun forEachCell(
        originPx: Double,
        endPx: Double,
        viewLeftPx: Float,
        viewRightPx: Float,
        cellPx: Float,
        action: (index: Int, left: Float, right: Float) -> Unit,
    ) {
        if (cellPx <= 0f || endPx <= originPx) return
        val from = maxOf(viewLeftPx.toDouble(), originPx)
        val to = minOf(viewRightPx.toDouble(), endPx)
        if (to <= from) return
        val first = floor((from - originPx) / cellPx).toInt().coerceAtLeast(0)
        val last = ceil((to - originPx) / cellPx).toInt() - 1
        var i = first
        while (i <= last) {
            val left = originPx + i * cellPx.toDouble()
            action(i, left.toFloat(), minOf(left + cellPx, endPx).toFloat())
            i++
        }
    }
}

/**
 * Thumbnail strip geometry. Tiles are a fixed pixel width anchored at the clip's left edge, so panning never reshuffles
 * them; their source times are quantised to a coarse ladder so nearby zoom levels share cached frames.
 */
internal object ThumbnailTiles {
    const val MIN_ASPECT = 0.5f
    const val MAX_ASPECT = 2f
    const val HEIGHT_BUCKET_PX = 16

    private val STEPS_US = longArrayOf(
        20_000L, 50_000L, 100_000L, 200_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L,
        10_000_000L, 20_000_000L, 30_000_000L, 60_000_000L, 120_000_000L, 300_000_000L,
    )

    fun tileWidthPx(laneInnerHeightPx: Float, displayAspect: Float): Float {
        val aspect = if (displayAspect.isFinite()) displayAspect.coerceIn(MIN_ASPECT, MAX_ASPECT) else 16f / 9f
        return (laneInnerHeightPx * aspect).coerceAtLeast(1f)
    }

    /** Request height rounded up to a multiple of [HEIGHT_BUCKET_PX] so the provider cache keys stay few. */
    fun requestHeightPx(laneInnerHeightPx: Float): Int {
        val buckets = ceil(laneInnerHeightPx / HEIGHT_BUCKET_PX).toInt().coerceAtLeast(1)
        return buckets * HEIGHT_BUCKET_PX
    }

    /** Largest ladder step not above one tile's source duration, so adjacent tiles always get distinct keys. */
    fun stepFor(tileSourceDurationUs: Long): Long {
        var step = 0L
        for (s in STEPS_US) if (s <= tileSourceDurationUs) step = s
        return if (step > 0L) step else tileSourceDurationUs.coerceAtLeast(1L)
    }

    fun sourceTimeUs(clip: Clip, tileIndex: Int, tileDurationUs: Double): Long {
        val tileSourceUs = tileDurationUs * clip.speed
        val raw = clip.sourceInUs + (tileIndex * tileSourceUs).roundToLong()
        val step = stepFor(tileSourceUs.roundToLong())
        val quantised = Math.floorDiv(raw + step / 2, step) * step
        return quantised.coerceIn(clip.sourceInUs, maxOf(clip.sourceInUs, clip.sourceOutUs - 1L))
    }

    /** The drawer and the frame requester both derive tiles from this, so they always agree on the cache keys. */
    fun geometry(clip: Clip, innerHeightPx: Float, pxPerUs: Double): TileGeometry {
        val width = tileWidthPx(innerHeightPx, clip.media?.displayAspect ?: (16f / 9f))
        return TileGeometry(width, width / pxPerUs, requestHeightPx(innerHeightPx))
    }
}

internal class TileGeometry(val tileWidthPx: Float, val tileDurationUs: Double, val requestHeightPx: Int)
