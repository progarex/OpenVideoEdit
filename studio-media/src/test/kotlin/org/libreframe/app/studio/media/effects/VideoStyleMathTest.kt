package org.libreframe.app.studio.media.effects

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType

class VideoStyleMathTest {
    private val sample: (Float, Float) -> FloatArray = { u, v -> floatArrayOf(u, v, (u + v) / 2f, 0.6f) }

    private fun pixel(type: VideoEffectType, strength: Float, u: Float = 0.78f, v: Float = 0.23f, time: Long = 2_500_000L) =
        VideoStyleMath.pixel(VideoEffectSelection(type, strength), "stable-clip", time, 128, 96, u, v, sample)

    @Test fun zeroIsExactIdentityAndStrengthBlendsEveryOperatorIncludingAlpha() {
        for (type in VideoEffectType.entries) {
            val original = sample(0.78f, 0.23f)
            val full = pixel(type, 1f)
            assertArrayEquals("$type zero", original, pixel(type, 0f), 0f)
            val half = pixel(type, 0.5f)
            for (c in 0..3) assertEquals("$type channel $c", (original[c] + full[c]) / 2f, half[c], 1e-6f)
        }
        assertArrayEquals(floatArrayOf(1f, 0f, 0.3f, 0.4f),
            VideoStyleMath.blend(FloatArray(4), floatArrayOf(1f, 0f, 0.3f, 0.4f), 1f), 0f)
    }

    @Test fun repeatPanelsAndMirrorUseSelectedSourceCoordinates() {
        assertArrayEquals(sample(0.56f, 0.46f), pixel(VideoEffectType.GRID_2X2, 1f), 1e-6f)
        assertArrayEquals(sample(0.34f, 0.23f), pixel(VideoEffectType.TRIPTYCH, 1f), 1e-6f)
        assertArrayEquals(sample(0.22f, 0.23f), pixel(VideoEffectType.MIRROR, 1f), 1e-6f)
    }

    @Test fun focusAndTiltKeepTheirFixedCentreSharpAndBlurTheirOutside() {
        val checker: (Float, Float) -> FloatArray = { u, v ->
            val c = if ((u * 128).toInt() % 2 == (v * 96).toInt() % 2) 1f else 0f
            floatArrayOf(c, c, c, 1f)
        }
        for (type in listOf(VideoEffectType.BLUR_FOCUS, VideoEffectType.TILT_SHIFT)) {
            fun at(u: Float, v: Float) = VideoStyleMath.pixel(VideoEffectSelection(type), "c", 0, 128, 96, u, v, checker)
            assertArrayEquals(checker(0.5f, 0.5f), at(0.5f, 0.5f), 0f)
            assertTrue("$type outside did not blur", abs(checker(0.08f, 0.08f)[0] - at(0.08f, 0.08f)[0]) > 0.1f)
        }
    }

    @Test fun proceduralFramesAreStableAcrossSeekAndDependOnProjectTimeAndClipIdentity() {
        for (type in listOf(VideoEffectType.GLITCH, VideoEffectType.FILM_GRAIN, VideoEffectType.VHS)) {
            val first = pixel(type, 1f, time = 2_500_000L)
            pixel(type, 1f, time = 5_000_000L)
            assertArrayEquals("$type backwards seek", first, pixel(type, 1f, time = 2_500_000L), 0f)
            assertFalse("$type time ignored", first.contentEquals(pixel(type, 1f, time = 3_000_000L)))
            val other = VideoStyleMath.pixel(VideoEffectSelection(type), "another-clip", 2_500_000L, 128, 96, 0.78f, 0.23f, sample)
            assertFalse("$type clip identity ignored", first.contentEquals(other))
        }
        assertEquals(30f, VideoStyleMath.phase(2_500_000L), 0f)
    }

    @Test fun invalidStateThrowsBeforeSamplingInsteadOfBecomingIdentity() {
        for (invalid in listOf(VideoEffectSelection(intensity = Float.NaN), VideoEffectSelection(intensity = 2f),
            VideoEffectSelection(version = 2), VideoEffectSelection(VideoEffectType.NONE, 0f, 99))) {
            try {
                VideoStyleMath.pixel(invalid, "c", 0, 16, 16, 0.5f, 0.5f) { _, _ -> error("Invalid state reached sampler") }
                fail("Expected explicit validation failure for $invalid")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
