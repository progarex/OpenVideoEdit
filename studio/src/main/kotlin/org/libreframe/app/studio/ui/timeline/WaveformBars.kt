package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.port.Waveform
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Waveform bar geometry: bars sit on a fixed dp pitch from the clip's left edge and show the peak of their source range. */
internal object WaveformBars {
    const val BAR_DP = 2f
    const val PITCH_DP = 3f

    /** Maximum absolute peak (0..1, 1.0 = digital full scale) over the source range `[fromUs, toUs)`; always reads at least one peak. */
    fun peak(waveform: Waveform, fromUs: Double, toUs: Double): Float {
        val peaks = waveform.peaks
        val perSecond = waveform.peaksPerSecond
        if (peaks.isEmpty() || perSecond <= 0) return 0f
        val first = floor(fromUs * perSecond / 1_000_000.0).toInt().coerceAtLeast(0)
        if (first >= peaks.size) return 0f
        val last = maxOf(first + 1, ceil(toUs * perSecond / 1_000_000.0).toInt()).coerceAtMost(peaks.size)
        var max = 0f
        for (i in first until last) if (peaks[i] > max) max = peaks[i]
        return max.coerceIn(0f, 1f)
    }

    /**
     * Bar height as a fraction of the lane's inner height. Peaks are absolute, so a quiet source would look flat on a
     * linear scale; the square root lifts it while the 6 % floor keeps silence a thin baseline.
     */
    fun barFraction(peak: Float): Float = MIN_FRACTION + (1f - MIN_FRACTION) * sqrt(peak.coerceIn(0f, 1f))

    private const val MIN_FRACTION = 0.06f
}
