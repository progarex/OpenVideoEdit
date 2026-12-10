package org.libreframe.app.studio.domain.model

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class VideoEffectSelectionTest {
    @Test fun invalidNumbersBoundsAndVersionsGiveActionableErrorsEvenWhenBypassed() {
        for (strength in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.01f, 1.01f)) {
            val invalid = VideoEffectSelection(intensity = strength)
            assertTrue(requireNotNull(invalid.validationError()).contains("0 to 1"))
        }
        for (version in listOf(0, 2, -1, Int.MAX_VALUE)) {
            assertTrue(requireNotNull(VideoEffectSelection(version = version).validationError()).contains("compatible"))
        }
        assertNull(VideoEffectSelection(VideoEffectType.GLOW, 0f).validationError())
        assertNull(VideoEffectSelection(VideoEffectType.GLOW, 1f).validationError())
    }

    @Test fun zeroStrengthIsIdentityButActiveStyleDoesNotChangeResolvedManualGrade() {
        val manual = ColorAdjustments(brightness = 0.15f, contrast = -0.2f)
        for (type in VideoEffectType.entries) {
            val effects = ClipEffects(manual, FilterSelection("peach", 0.5f), VideoEffectSelection(type))
            assertEquals(ClipEffects(manual, FilterSelection("peach", 0.5f)).resolved(), effects.resolved())
            assertTrue(ClipEffects(videoEffect = VideoEffectSelection(type, 0f)).isIdentity)
            assertEquals(type == VideoEffectType.NONE, ClipEffects(videoEffect = VideoEffectSelection(type)).isIdentity)
        }
    }

    @Test fun oldEffectsDefaultToNoneAndSavedUnknownVersionsArePreservedForRejection() {
        val old = Json.decodeFromString(ClipEffects.serializer(), """{"filter":{"presetId":"vivid","intensity":0.4}}""")
        assertEquals(VideoEffectSelection(), old.videoEffect)
        val unknown = ClipEffects(videoEffect = VideoEffectSelection(VideoEffectType.GLITCH, 0.7f, 99))
        val loaded = Json.decodeFromString(ClipEffects.serializer(), Json.encodeToString(ClipEffects.serializer(), unknown))
        assertEquals(unknown, loaded)
        assertNotNull(loaded.videoEffect.validationError())
    }
}
