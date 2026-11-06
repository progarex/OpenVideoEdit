package org.libreframe.app.studio.media.effects

import kotlin.math.max
import kotlin.math.min
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.TextContent

/** Result of [TextAnimator.evaluate]. Reused frame to frame so the render thread does not allocate. */
internal class TitleAnimState {
    /** Opacity multiplier, 0..1. */
    var alpha = 1f

    /** Size multiplier, 0.5..1. */
    var scale = 1f

    /** Extra downward offset as a fraction of the canvas height, 0..[TextAnimator.SLIDE_DISTANCE]. */
    var slideY = 0f
}

/**
 * Pure entrance/exit animation of a title, a function of the time inside the clip only. The in and out windows are
 * `min(animationDurationUs, clipDuration / 2)` long, so they can never overlap and short clips stay well defined.
 * The title is fully transparent outside `[0, clipDuration)`.
 */
internal object TextAnimator {
    const val SLIDE_DISTANCE = 0.08f
    const val POP_START_SCALE = 0.5f

    fun evaluate(content: TextContent, localUs: Long, clipDurationUs: Long, out: TitleAnimState): TitleAnimState =
        evaluate(content.animationIn, content.animationOut, content.animationDurationUs, localUs, clipDurationUs, out)

    /** The same entrance/exit rules for anything else placed like a title (stickers and pictures). */
    fun evaluate(
        animationIn: TextAnimation,
        animationOut: TextAnimation,
        animationDurationUs: Long,
        localUs: Long,
        clipDurationUs: Long,
        out: TitleAnimState,
    ): TitleAnimState {
        out.alpha = 1f
        out.scale = 1f
        out.slideY = 0f
        if (clipDurationUs <= 0L || localUs < 0L || localUs >= clipDurationUs) {
            out.alpha = 0f
            return out
        }
        val windowUs = min(max(animationDurationUs, 0L), clipDurationUs / 2)
        if (windowUs <= 0L) return out

        if (animationIn != TextAnimation.NONE) {
            val progress = localUs.toDouble() / windowUs
            if (progress < 1.0) apply(animationIn, easeOut(progress), out)
        }
        if (animationOut != TextAnimation.NONE) {
            val remaining = (clipDurationUs - localUs).toDouble() / windowUs
            if (remaining < 1.0) apply(animationOut, easeOut(remaining), out)
        }
        return out
    }

    private fun easeOut(x: Double): Float {
        val inverse = 1.0 - x.coerceIn(0.0, 1.0)
        return (1.0 - inverse * inverse * inverse).toFloat()
    }

    private fun apply(animation: TextAnimation, eased: Float, out: TitleAnimState) {
        when (animation) {
            TextAnimation.NONE -> Unit
            TextAnimation.FADE -> out.alpha *= eased
            TextAnimation.SLIDE -> {
                out.alpha *= eased
                out.slideY += (1f - eased) * SLIDE_DISTANCE
            }
            TextAnimation.POP -> {
                out.alpha *= eased
                out.scale *= POP_START_SCALE + (1f - POP_START_SCALE) * eased
            }
        }
    }
}
