package org.libreframe.app.studio.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.ui.panels.CropEdge
import org.libreframe.app.studio.ui.panels.MIN_VISIBLE_FRACTION
import org.libreframe.app.studio.ui.panels.cutAt
import org.libreframe.app.studio.ui.panels.fadeSecondsToUs
import org.libreframe.app.studio.ui.panels.maxCutAt
import org.libreframe.app.studio.ui.panels.maxFadeUs
import org.libreframe.app.studio.ui.panels.snapAdjustment
import org.libreframe.app.studio.ui.panels.snapVolume
import org.libreframe.app.studio.ui.panels.withCut

private const val S = StudioLimits.US_PER_SECOND
private const val EPS = 1e-5f

class ClipPanelHelpersTest {
    @Test
    fun volumeSnapsToWholePercentWithADetentAtOneHundred() {
        assertEquals(1f, snapVolume(0.985f), 0f)
        assertEquals(1f, snapVolume(1.02f), 0f)
        assertEquals(0.5f, snapVolume(0.5f), EPS)
        assertEquals(0.57f, snapVolume(0.5712f), EPS)
        assertEquals(1.05f, snapVolume(1.05f), EPS)
    }

    @Test
    fun volumeStaysInsideTheDomainRange() {
        assertEquals(0f, snapVolume(-0.4f), 0f)
        assertEquals(StudioLimits.MAX_VOLUME, snapVolume(9f), 0f)
    }

    @Test
    fun fadeRoomIsCappedAtTenSecondsAndRoundedDownToTenths() {
        assertEquals(10 * S, maxFadeUs(60 * S, 0L))
        assertEquals(10 * S, maxFadeUs(10 * S, 0L))
        assertEquals(1_000_000L, maxFadeUs(1_050_000L, 0L))
    }

    @Test
    fun fadeRoomLeavesSpaceForTheOtherFade() {
        assertEquals(3 * S, maxFadeUs(5 * S, 2 * S))
        assertEquals(0L, maxFadeUs(5 * S, 5 * S))
        assertEquals(0L, maxFadeUs(5 * S, 6 * S))
        assertEquals(10 * S, maxFadeUs(30 * S, 4 * S))
    }

    @Test
    fun fadeSecondsConvertToWholeTenths() {
        assertEquals(1_500_000L, fadeSecondsToUs(1.5f))
        assertEquals(100_000L, fadeSecondsToUs(0.1f))
        assertEquals(100_000L, fadeSecondsToUs(0.06f))
        assertEquals(0L, fadeSecondsToUs(0.04f))
        assertEquals(0L, fadeSecondsToUs(0f))
    }

    @Test
    fun signedAdjustmentsHaveADetentAtNeutral() {
        assertEquals(0f, snapAdjustment(0.015f, signed = true), 0f)
        assertEquals(0f, snapAdjustment(-0.02f, signed = true), 0f)
        assertEquals(0.03f, snapAdjustment(0.03f, signed = true), EPS)
        assertEquals(-0.25f, snapAdjustment(-0.2512f, signed = true), EPS)
    }

    @Test
    fun unsignedAdjustmentsKeepSmallValues() {
        assertEquals(0.01f, snapAdjustment(0.01f, signed = false), EPS)
        assertEquals(0.12f, snapAdjustment(0.123f, signed = false), EPS)
        assertEquals(0f, snapAdjustment(0.004f, signed = false), 0f)
    }

    @Test
    fun cutsAreReadFromTheVisibleRegion() {
        val crop = CropRect(left = 0.1f, top = 0.2f, right = 0.8f, bottom = 0.7f)
        assertEquals(0.1f, crop.cutAt(CropEdge.LEFT), EPS)
        assertEquals(0.2f, crop.cutAt(CropEdge.TOP), EPS)
        assertEquals(0.2f, crop.cutAt(CropEdge.RIGHT), EPS)
        assertEquals(0.3f, crop.cutAt(CropEdge.BOTTOM), EPS)
    }

    @Test
    fun withCutWritesTheMatchingEdgeAndLeavesTheOthers() {
        val full = CropRect.FULL
        assertEquals(CropRect(left = 0.25f), full.withCut(CropEdge.LEFT, 0.25f))
        assertEquals(CropRect(top = 0.25f), full.withCut(CropEdge.TOP, 0.25f))
        assertEquals(CropRect(right = 0.75f), full.withCut(CropEdge.RIGHT, 0.25f))
        assertEquals(CropRect(bottom = 0.75f), full.withCut(CropEdge.BOTTOM, 0.25f))
    }

    @Test
    fun withCutRoundTripsThroughCutAt() {
        CropEdge.entries.forEach { edge ->
            val cropped = CropRect.FULL.withCut(edge, 0.3f)
            assertEquals("$edge", 0.3f, cropped.cutAt(edge), EPS)
        }
    }

    @Test
    fun aCutCannotBeNegative() {
        CropEdge.entries.forEach { edge ->
            assertEquals("$edge", CropRect.FULL, CropRect.FULL.withCut(edge, -0.4f))
        }
    }

    @Test
    fun aCutNeverLeavesLessThanTheMinimumVisible() {
        CropEdge.entries.forEach { edge ->
            val cropped = CropRect.FULL.withCut(edge, 5f)
            assertEquals("max $edge", 1f - MIN_VISIBLE_FRACTION, cropped.cutAt(edge), EPS)
            assertTrue("width $edge", cropped.width >= MIN_VISIBLE_FRACTION - EPS)
            assertTrue("height $edge", cropped.height >= MIN_VISIBLE_FRACTION - EPS)
        }
    }

    @Test
    fun theOppositeEdgeAlreadyCutShrinksWhatIsLeftToCut() {
        val leftHeavy = CropRect.FULL.withCut(CropEdge.LEFT, 0.6f)
        assertEquals(1f - MIN_VISIBLE_FRACTION - 0.6f, leftHeavy.maxCutAt(CropEdge.RIGHT), EPS)
        val almostGone = CropRect.FULL.withCut(CropEdge.LEFT, 5f)
        assertEquals(0f, almostGone.maxCutAt(CropEdge.RIGHT), EPS)
        assertEquals(almostGone, almostGone.withCut(CropEdge.RIGHT, 0.5f))
    }

    @Test
    fun cuttingOnePairOfEdgesDoesNotLimitTheOtherAxis() {
        val tall = CropRect.FULL.withCut(CropEdge.LEFT, 5f)
        assertEquals(1f - MIN_VISIBLE_FRACTION, tall.maxCutAt(CropEdge.TOP), EPS)
    }
}
