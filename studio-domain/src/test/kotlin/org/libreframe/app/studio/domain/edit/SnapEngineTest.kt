package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.Project

class SnapEngineTest {
    private fun twoClipsAndAnOverlay(): Project = project(
        listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)),
        overlay("t", 1, vclip("o", 25 * SEC, 5 * SEC)),
    )

    private val edge1 = SnapTarget(SnapKind.CLIP_EDGE, 1_000_000L, "s")
    private val edge4 = SnapTarget(SnapKind.CLIP_EDGE, 4_000_000L, "e")

    @Test
    fun targetsListThePlayheadTheOriginAndEveryClipEdgeInOrder() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 7 * SEC)

        assertEquals(SnapTarget(SnapKind.PLAYHEAD, 7 * SEC), targets[0])
        assertEquals(SnapTarget(SnapKind.ORIGIN, 0L), targets[1])
        val edges = targets.drop(2)
        assertTrue(edges.all { it.kind == SnapKind.CLIP_EDGE })
        assertEquals(listOf(0L, 10 * SEC, 10 * SEC, 20 * SEC, 25 * SEC, 30 * SEC), edges.map { it.positionUs })
        assertEquals(listOf("a", "a", "b", "b", "o", "o"), edges.map { it.clipId })
    }

    @Test
    fun excludedClipsContributeNoEdges() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 7 * SEC, excludeClipIds = setOf("b", "o"))
        assertEquals(listOf("a", "a"), targets.drop(2).map { it.clipId })
    }

    @Test
    fun anEmptyProjectOnlyOffersThePlayheadAndTheOrigin() {
        val targets = SnapEngine.targets(project(), playheadUs = 3 * SEC)
        assertEquals(listOf(SnapKind.PLAYHEAD, SnapKind.ORIGIN), targets.map { it.kind })
    }

    @Test
    fun aPointSnapsToTheNearestTargetWithinTheThreshold() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 7 * SEC)
        val result = SnapEngine.snapPoint(20 * SEC - 30_000L, targets, thresholdUs = 50_000L)

        assertTrue(result.snapped)
        assertEquals(20 * SEC, result.positionUs)
        assertEquals(SnapTarget(SnapKind.CLIP_EDGE, 20 * SEC, "b"), result.target)
    }

    @Test
    fun theThresholdIsInclusive() {
        val targets = listOf(edge1)
        assertEquals(edge1, SnapEngine.snapPoint(1_050_000L, targets, 50_000L).target)
        assertEquals(edge1, SnapEngine.snapPoint(950_000L, targets, 50_000L).target)

        val miss = SnapEngine.snapPoint(1_050_001L, targets, 50_000L)
        assertFalse(miss.snapped)
        assertEquals(1_050_001L, miss.positionUs)
        assertNull(miss.target)
    }

    @Test
    fun aZeroThresholdOnlySnapsOnExactHits() {
        assertTrue(SnapEngine.snapPoint(1_000_000L, listOf(edge1), 0L).snapped)
        assertFalse(SnapEngine.snapPoint(1_000_001L, listOf(edge1), 0L).snapped)
    }

    @Test
    fun aNegativeThresholdDisablesSnapping() {
        val result = SnapEngine.snapPoint(1_000_000L, listOf(edge1), thresholdUs = -1L)
        assertFalse(result.snapped)
        assertEquals(1_000_000L, result.positionUs)
    }

    @Test
    fun noTargetsMeansNoSnap() {
        assertFalse(SnapEngine.snapPoint(5L, emptyList(), 1_000L).snapped)
    }

    @Test
    fun equallyDistantTargetsKeepTheEarlierOneInTheList() {
        assertEquals(edge1, SnapEngine.snapPoint(2_500_000L, listOf(edge1, edge4), 2_000_000L).target)
        assertEquals(edge4, SnapEngine.snapPoint(2_500_000L, listOf(edge4, edge1), 2_000_000L).target)
    }

    @Test
    fun theNearerTargetWinsOverAnEarlierOne() {
        val result = SnapEngine.snapPoint(3_900_000L, listOf(edge1, edge4), 4_000_000L)
        assertEquals(edge4, result.target)
        assertEquals(4_000_000L, result.positionUs)
    }

    @Test
    fun thePlayheadWinsAnExactTieWithAClipEdge() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 10 * SEC)
        assertEquals(SnapKind.PLAYHEAD, SnapEngine.snapPoint(10 * SEC, targets, 50_000L).target!!.kind)
    }

    @Test
    fun aSpanSnapsItsStartToATarget() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 40 * SEC)
        val result = SnapEngine.snapSpan(startUs = 10 * SEC - 20_000L, durationUs = 3 * SEC, targets = targets, thresholdUs = 50_000L)

        assertEquals(10 * SEC, result.positionUs)
        assertEquals(SnapKind.CLIP_EDGE, result.target!!.kind)
    }

    @Test
    fun aSpanSnapsItsEndAndReturnsTheAdjustedStart() {
        val targets = SnapEngine.targets(twoClipsAndAnOverlay(), playheadUs = 40 * SEC)
        val result = SnapEngine.snapSpan(startUs = 17 * SEC - 20_000L, durationUs = 3 * SEC, targets = targets, thresholdUs = 50_000L)

        assertEquals(17 * SEC, result.positionUs)
        assertEquals(SnapTarget(SnapKind.CLIP_EDGE, 20 * SEC, "b"), result.target)
    }

    @Test
    fun theNearerEdgeOfASpanWins() {
        val targets = listOf(edge1, edge4)
        // Start is 40 ms from the first target, end is 10 ms from the second.
        val result = SnapEngine.snapSpan(startUs = 1_040_000L, durationUs = 2_970_000L, targets = targets, thresholdUs = 100_000L)

        assertEquals(edge4, result.target)
        assertEquals(1_030_000L, result.positionUs)
    }

    @Test
    fun theStartWinsWhenBothEdgesAreEquallyClose() {
        val targets = listOf(edge1, edge4)
        val result = SnapEngine.snapSpan(startUs = 1_020_000L, durationUs = 2_960_000L, targets = targets, thresholdUs = 100_000L)

        assertEquals(edge1, result.target)
        assertEquals(1_000_000L, result.positionUs)
    }

    @Test
    fun aSpanThatIsNotCloseToAnythingIsReturnedUnchanged() {
        val result = SnapEngine.snapSpan(startUs = 2_000_000L, durationUs = 500_000L, targets = listOf(edge1, edge4), thresholdUs = 100_000L)

        assertFalse(result.snapped)
        assertEquals(2_000_000L, result.positionUs)
    }

    @Test
    fun aNegativeThresholdDisablesSpanSnapping() {
        val result = SnapEngine.snapSpan(startUs = 1_000_000L, durationUs = 3_000_000L, targets = listOf(edge1, edge4), thresholdUs = -1L)
        assertFalse(result.snapped)
        assertEquals(1_000_000L, result.positionUs)
    }
}
