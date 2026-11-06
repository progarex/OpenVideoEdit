package org.libreframe.app.studio.media.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.TextContent

class TextAnimatorTest {
    private val duration = 2_000_000L
    private val state = TitleAnimState()

    private fun content(
        animationIn: TextAnimation = TextAnimation.NONE,
        animationOut: TextAnimation = TextAnimation.NONE,
        windowUs: Long = 400_000L,
    ) = TextContent(animationIn = animationIn, animationOut = animationOut, animationDurationUs = windowUs)

    // The returned state is shared, so callers read it before the next call.
    private fun at(content: TextContent, localUs: Long, clipUs: Long = duration): TitleAnimState {
        TextAnimator.evaluate(content, localUs, clipUs, state)
        return state
    }

    @Test
    fun fadeInStartsTransparentAndIsOpaqueAfterTheWindow() {
        val fade = content(animationIn = TextAnimation.FADE)
        assertEquals(0f, at(fade, 0L).alpha, 0f)
        assertEquals(1f, at(fade, 400_000L).alpha, 0f)
        assertEquals(1f, at(fade, 1_000_000L).alpha, 0f)
    }

    @Test
    fun fadeInIsMonotoneAndBounded() {
        val fade = content(animationIn = TextAnimation.FADE)
        var previous = -1f
        for (t in 0L..400_000L step 5_000L) {
            val alpha = at(fade, t).alpha
            assertTrue(alpha in 0f..1f)
            assertTrue(alpha >= previous)
            previous = alpha
        }
    }

    @Test
    fun fadeOutIsTheMirrorImageOfFadeIn() {
        val fadeIn = content(animationIn = TextAnimation.FADE)
        val fadeOut = content(animationOut = TextAnimation.FADE)
        for (t in 0L..400_000L step 20_000L) {
            val expected = at(fadeIn, t).alpha
            assertEquals(expected, at(fadeOut, duration - t).alpha, 1e-6f)
        }
        assertEquals(1f, at(fadeOut, duration - 400_000L).alpha, 0f)
    }

    @Test
    fun animationWindowsNeverExceedHalfOfAShortClip() {
        val both = content(animationIn = TextAnimation.FADE, animationOut = TextAnimation.FADE, windowUs = 400_000L)
        val clipUs = 300_000L
        assertEquals(1f, at(both, 150_000L, clipUs).alpha, 0f)
        assertEquals(0.875f, at(both, 75_000L, clipUs).alpha, 1e-6f)
        assertEquals(0.875f, at(both, 225_000L, clipUs).alpha, 1e-6f)
    }

    @Test
    fun titleIsTransparentOutsideTheClipWindow() {
        val plain = content()
        assertEquals(0f, at(plain, -1L).alpha, 0f)
        assertEquals(1f, at(plain, 0L).alpha, 0f)
        assertEquals(1f, at(plain, duration - 1L).alpha, 0f)
        assertEquals(0f, at(plain, duration).alpha, 0f)
        assertEquals(0f, at(plain, duration + 1L).alpha, 0f)
        assertEquals(0f, at(plain, 0L, 0L).alpha, 0f)
    }

    @Test
    fun noAnimationKeepsFullAlphaScaleAndPosition() {
        val plain = content()
        for (t in 0L until duration step 100_000L) {
            val s = at(plain, t)
            assertEquals(1f, s.alpha, 0f)
            assertEquals(1f, s.scale, 0f)
            assertEquals(0f, s.slideY, 0f)
        }
    }

    @Test
    fun slideInStartsLowAndSettlesAtTheWindowEnd() {
        val slide = content(animationIn = TextAnimation.SLIDE)
        assertEquals(0f, at(slide, 0L).alpha, 0f)
        assertEquals(TextAnimator.SLIDE_DISTANCE, at(slide, 0L).slideY, 1e-6f)
        assertEquals(0f, at(slide, 400_000L).slideY, 0f)
        var previous = Float.MAX_VALUE
        for (t in 0L..400_000L step 10_000L) {
            val offset = at(slide, t).slideY
            assertTrue(offset <= previous)
            previous = offset
        }
    }

    @Test
    fun slideOutLeavesFromRestToTheLowOffset() {
        val slide = content(animationOut = TextAnimation.SLIDE)
        assertEquals(0f, at(slide, duration - 400_000L).slideY, 0f)
        assertEquals(TextAnimator.SLIDE_DISTANCE, at(slide, duration - 1L).slideY, 1e-3f)
    }

    @Test
    fun popGrowsFromHalfSizeToFullSize() {
        val pop = content(animationIn = TextAnimation.POP)
        assertEquals(TextAnimator.POP_START_SCALE, at(pop, 0L).scale, 1e-6f)
        assertEquals(1f, at(pop, 400_000L).scale, 0f)
        var previous = 0f
        for (t in 0L..400_000L step 10_000L) {
            val scale = at(pop, t).scale
            assertTrue(scale in 0.5f..1f)
            assertTrue(scale >= previous)
            previous = scale
        }
    }

    @Test
    fun nonPositiveAnimationDurationDisablesTheAnimation() {
        for (window in longArrayOf(0L, -5L)) {
            val both = content(TextAnimation.FADE, TextAnimation.FADE, window)
            assertEquals(1f, at(both, 0L).alpha, 0f)
            assertEquals(1f, at(both, duration - 1L).alpha, 0f)
        }
    }

    @Test
    fun evaluateResetsTheReusedState() {
        at(content(animationIn = TextAnimation.POP), 0L)
        val s = at(content(), 500_000L)
        assertEquals(1f, s.alpha, 0f)
        assertEquals(1f, s.scale, 0f)
        assertEquals(0f, s.slideY, 0f)
    }
}
