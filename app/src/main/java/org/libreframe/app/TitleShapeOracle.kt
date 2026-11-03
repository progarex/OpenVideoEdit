package org.libreframe.app

internal data class TitleShapeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    internal fun fields(): List<Int> = listOf(left, top, right, bottom)
}

internal data class TitleShapeResult(
    val matches: Boolean,
    val referenceBounds: TitleShapeBounds?,
    val decodedBounds: TitleShapeBounds?,
    val maximumBoundsDelta: Int,
    val referenceContourPixels: Int,
    val decodedContourPixels: Int,
    val missingReferenceContourPixels: Int,
    val extraDecodedContourPixels: Int,
)

/** Fixed-grid title test oracle: every inner/outer contour, no registration or RGB-neighbor lookup. */
internal object TitleShapeOracle {
    fun compare(width: Int, height: Int, reference: BooleanArray, decoded: BooleanArray): TitleShapeResult {
        require(width > 0 && height > 0 && width.toLong() * height <= 921_600)
        require(reference.size == width * height && decoded.size == reference.size)
        fun bounds(mask: BooleanArray): TitleShapeBounds? {
            var left = width; var top = height; var right = 0; var bottom = 0
            mask.forEachIndexed { index, ink ->
                if (ink) {
                    val x = index % width; val y = index / width
                    left = minOf(left, x); top = minOf(top, y)
                    right = maxOf(right, x + 1); bottom = maxOf(bottom, y + 1)
                }
            }
            return if (right == 0) null else TitleShapeBounds(left, top, right, bottom)
        }
        fun contour(mask: BooleanArray): BooleanArray = BooleanArray(mask.size) { i ->
            if (!mask[i]) false else {
                val x = i % width; val y = i / width
                x == 0 || y == 0 || x == width - 1 || y == height - 1 ||
                    !mask[i - 1] || !mask[i + 1] || !mask[i - width] || !mask[i + width]
            }
        }
        val rb = bounds(reference)
        val db = bounds(decoded)
        val rc = contour(reference)
        val dc = contour(decoded)
        fun unmatched(from: BooleanArray, to: BooleanArray): Int {
            var missing = 0
            from.forEachIndexed { index, ink ->
                if (ink) {
                    val x = index % width; val y = index / width
                    var found = false
                    for (dy in -1..1) for (dx in -1..1) {
                        val tx = x + dx; val ty = y + dy
                        if (tx in 0 until width && ty in 0 until height && to[ty * width + tx]) found = true
                    }
                    if (!found) missing++
                }
            }
            return missing
        }
        val delta = if (rb == null && db == null) 0 else if (rb == null || db == null) Int.MAX_VALUE
            else rb.fields().zip(db.fields()).maxOf { (a, b) -> kotlin.math.abs(a - b) }
        val missing = unmatched(rc, dc)
        val extra = unmatched(dc, rc)
        return TitleShapeResult(delta <= 1 && missing == 0 && extra == 0, rb, db, delta,
            rc.count { it }, dc.count { it }, missing, extra)
    }
}
