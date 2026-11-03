package org.libreframe.app

import java.util.Collections

internal data class VisualEncoderPixel(
    val x: Int,
    val y: Int,
    val rgb: Int,
    val luma: Int,
    val cb: Int,
    val cr: Int,
)

internal data class VisualEncoderFrameSample(
    val frameIndex: Int,
    val presentationTimeUs: Long,
    val codecName: String,
    val pixels: List<VisualEncoderPixel>,
)

/** Opt-in bounded observation only; callbacks never own native images or change encoder samples. */
internal class VisualEncoderProbe(
    points: List<Pair<Int, Int>>,
    private val observed: (VisualEncoderFrameSample) -> Unit,
) {
    val points: List<Pair<Int, Int>> = Collections.unmodifiableList(points.distinct().toList())
    init {
        require(this.points.size in 1..16)
        require(this.points.all { it.first >= 0 && it.second >= 0 })
    }

    fun record(frameIndex: Int, timeUs: Long, codec: String, sample: (Int, Int) -> VisualEncoderPixel) {
        observed(VisualEncoderFrameSample(frameIndex, timeUs, codec,
            Collections.unmodifiableList(points.map { (x, y) -> sample(x, y) })))
    }
}
