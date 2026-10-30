package org.libreframe.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportBoundsTest {
    @Test fun expandsToFullGop() {
        val bounds = SyncSampleBounds(550_000, 1_200_000)
        listOf(0L, 1_000_000L, 2_000_000L).forEach(bounds::acceptSync)
        assertEquals(0L to 2_000_000L, bounds.finish(3_000_000))
    }

    @Test fun exactSyncEndIsExclusive() {
        val bounds = SyncSampleBounds(1_000_000, 2_000_000)
        listOf(0L, 1_000_000L, 2_000_000L).forEach(bounds::acceptSync)
        assertEquals(1_000_000L to 2_000_000L, bounds.finish(3_000_000))
    }

    @Test fun finalGopEndsAtValidatedEos() {
        val bounds = SyncSampleBounds(1_500_000, 2_900_000)
        listOf(0L, 1_000_000L, 2_000_000L).forEach(bounds::acceptSync)
        assertEquals(1_000_000L to 3_000_000L, bounds.finish(3_000_000))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesMissingPrecedingSync() {
        SyncSampleBounds(0, 100).apply { acceptSync(50) }.finish(200)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesRequestedEndBeyondValidatedEos() {
        SyncSampleBounds(0, 300).apply { acceptSync(0) }.finish(200)
    }

    @Test fun confirmationReflectsEitherChangedBoundary() {
        val exact = ExportPlan(0, 100, 0, 100, "hash", "source", 100)
        assertFalse(exact.requiresConfirmation)
        assertTrue(exact.copy(effectiveStartUs = 1).requiresConfirmation)
        assertTrue(exact.copy(effectiveEndUs = 101).requiresConfirmation)
        assertEquals(101L, exact.copy(outputDurationUs = 101).outputDurationUs)
    }
}
