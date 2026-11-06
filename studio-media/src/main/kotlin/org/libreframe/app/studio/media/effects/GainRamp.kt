package org.libreframe.app.studio.media.effects

import kotlin.math.max
import kotlin.math.min
import org.libreframe.app.studio.domain.model.StudioLimits

/** Gain arithmetic shared by [ClipGainAudioProcessor] and its tests; times are microseconds from the clip's first sample. */
internal object GainRamp {
    /**
     * Linear fade multiplier (0..1) at [positionUs] of a clip lasting [durationUs]. Fade-in rises from the clip start,
     * fade-out falls to the clip end, and overlapping or over-long fades simply take the smaller of the two ramps.
     * A zero-length fade means no fade at all.
     */
    fun fade(positionUs: Double, durationUs: Long, fadeInUs: Long, fadeOutUs: Long): Float {
        val fadeIn = if (fadeInUs > 0L) (positionUs / fadeInUs).coerceIn(0.0, 1.0) else 1.0
        val fadeOut = if (fadeOutUs > 0L) ((durationUs - positionUs) / fadeOutUs).coerceIn(0.0, 1.0) else 1.0
        return min(fadeIn, fadeOut).toFloat()
    }

    /** Fade-independent gain: clip volume (0..[StudioLimits.MAX_VOLUME]) times track gain, 0 when muted. */
    fun steadyGain(volume: Float, trackGain: Float, muted: Boolean): Float {
        if (muted) return 0f
        val clipGain = if (volume.isNaN()) 0f else volume.coerceIn(0f, StudioLimits.MAX_VOLUME)
        val track = if (trackGain.isNaN()) 0f else max(trackGain, 0f)
        return clipGain * track
    }
}
