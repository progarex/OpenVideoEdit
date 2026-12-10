package org.libreframe.app.studio.domain.model

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class OriginalColorLooksTest {
    private val newIds = listOf("peach", "copper", "silver", "teal_amber", "pastel", "deep_blue")

    @Test fun appendedLooksBlendOnManualValuesAndZeroDoesNotAlterThem() {
        val manual = ColorAdjustments(brightness = -0.03f, saturation = 0.05f)
        for (id in newIds) {
            val recipe = requireNotNull(FilterPresets.byId(id))
            assertFalse("$id is a disguised identity", recipe.adjustments.isIdentity)
            assertEquals(manual, ClipEffects(manual, FilterSelection(id, 0f)).resolved())
            assertEquals(manual + recipe.adjustments, ClipEffects(manual, FilterSelection(id, 1f)).resolved())
            assertEquals(manual + recipe.adjustments.scaled(0.35f), ClipEffects(manual, FilterSelection(id, 0.35f)).resolved())
        }
        assertEquals(newIds, FilterPresets.ALL.drop(10).map { it.id })
        assertEquals(newIds.size, newIds.map { FilterPresets.byId(it)!!.adjustments }.distinct().size)
    }

    @Test fun storedRecipesAndSelectionsRetainTheirResolvedIngredients() {
        val json = Json { encodeDefaults = true }
        for (id in newIds) {
            val preset = requireNotNull(FilterPresets.byId(id))
            assertEquals(preset, json.decodeFromString(FilterPreset.serializer(), json.encodeToString(FilterPreset.serializer(), preset)))
            val original = ClipEffects(ColorAdjustments(tint = -0.03f), FilterSelection(id, 0.42f),
                VideoEffectSelection(VideoEffectType.GLOW, 0.4f))
            val reopened = json.decodeFromString(ClipEffects.serializer(), json.encodeToString(ClipEffects.serializer(), original))
            assertEquals(original, reopened)
            assertEquals(original.resolved(), reopened.resolved())
        }
    }
}
