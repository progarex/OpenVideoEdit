package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.TrackType

class LaneClipIndexTest {
    private val project = projectOf(
        track("tx1", TrackType.TEXT, 1000),
        track("ov1", TrackType.OVERLAY_VIDEO, 1),
        track("ov2", TrackType.OVERLAY_VIDEO, 2),
        mainTrack(),
        track("au1", TrackType.AUDIO, 0),
        track("au2", TrackType.AUDIO, 1, name = "Narration"),
    )

    @Test
    fun lanesFollowTheLayerOrderTextOverlaysMainAudio() {
        assertEquals(
            listOf("tx1", "ov2", "ov1", "main", "au1", "au2"),
            LaneLayout.order(project).map { it.id },
        )
    }

    @Test
    fun laneGeometryStacksWithGapsAndMinimumHeights() {
        val layout = LaneLayout.build(project, density = 2f)
        assertEquals(listOf(0f, 100f, 208f, 316f, 448f, 556f), layout.lanes.map { it.top })
        assertEquals(660f, layout.totalHeight, 0f)
        assertTrue(layout.lanes.all { it.height >= TimelineDims.MIN_TARGET * 2f })
        assertEquals(0, layout.indexOf("tx1"))
        assertEquals(-1, layout.indexOf("nope"))
    }

    @Test
    fun laneAtOwnsTheGapBelowEachLane() {
        val layout = LaneLayout.build(project, density = 2f)
        assertNull(layout.laneAt(-1f))
        assertEquals("tx1", layout.laneAt(0f)?.trackId)
        assertEquals("tx1", layout.laneAt(99f)?.trackId)
        assertEquals("ov2", layout.laneAt(100f)?.trackId)
        assertEquals("au2", layout.laneAt(660f)?.trackId)
        assertNull(layout.laneAt(661f))
    }

    @Test
    fun reorderIsOfferedOnlyInsideASameTypeBand() {
        val lanes = LaneLayout.build(project, 1f).lanes.associateBy { it.trackId }
        assertFalse(lanes.getValue("tx1").canMoveUp || lanes.getValue("tx1").canMoveDown)
        assertFalse(lanes.getValue("ov2").canMoveUp)
        assertTrue(lanes.getValue("ov2").canMoveDown)
        assertTrue(lanes.getValue("ov1").canMoveUp)
        assertFalse(lanes.getValue("ov1").canMoveDown)
        assertFalse(lanes.getValue("main").canMoveUp || lanes.getValue("main").canMoveDown)
        assertFalse(lanes.getValue("au1").canMoveUp)
        assertTrue(lanes.getValue("au1").canMoveDown)
        assertTrue(lanes.getValue("au2").canMoveUp)
        assertFalse(lanes.getValue("au2").canMoveDown)
    }

    @Test
    fun emptyProjectStillHasTheMainLane() {
        val layout = LaneLayout.build(projectOf(mainTrack()), 1f)
        assertEquals(1, layout.lanes.size)
        assertEquals(TimelineDims.MAIN_LANE, layout.totalHeight, 0f)
    }

    @Test
    fun defaultNamesAreNumberedByLayerRank() {
        assertEquals("Main", TrackNaming.displayName(project, project.mainTrack))
        assertEquals("Overlay 1", TrackNaming.displayName(project, project.track("ov1")!!))
        assertEquals("Overlay 2", TrackNaming.displayName(project, project.track("ov2")!!))
        assertEquals("Text 1", TrackNaming.displayName(project, project.track("tx1")!!))
        assertEquals("Audio 1", TrackNaming.displayName(project, project.track("au1")!!))
        assertEquals("Narration", TrackNaming.displayName(project, project.track("au2")!!))
        assertEquals("Audio 2", TrackNaming.defaultName(project, project.track("au2")!!))
    }

    @Test
    fun windowQueryHandlesUnsortedAndOverlappingClips() {
        val long = videoClip("long", 0L, 10 * SEC)
        val short = videoClip("short", 2 * SEC, SEC)
        val late = videoClip("late", 20 * SEC, SEC)
        val index = ClipIndex(listOf(late, short, long))
        assertEquals(listOf("long", "short", "late"), index.sorted.map { it.id })

        val ids = ArrayList<String>()
        index.forEachIn(4 * SEC, 5 * SEC) { ids += it.id }
        assertEquals(listOf("long"), ids)

        ids.clear()
        index.forEachIn(2 * SEC + 500_000L, 21 * SEC) { ids += it.id }
        assertEquals(listOf("long", "short", "late"), ids)

        ids.clear()
        index.forEachIn(11 * SEC, 19 * SEC) { ids += it.id }
        assertTrue(ids.isEmpty())
    }

    @Test
    fun clipAtPrefersTheLaterStartingClipAndTreatsTheEndAsExclusive() {
        val index = ClipIndex(listOf(videoClip("a", 0L, 10 * SEC), videoClip("b", 2 * SEC, SEC)))
        assertEquals("b", index.clipAt(2 * SEC + 500_000L)?.id)
        assertEquals("a", index.clipAt(3 * SEC)?.id)
        assertNull(index.clipAt(10 * SEC))
    }

    @Test
    fun nearestFindsShortClipsWithinTheTolerance() {
        val index = ClipIndex(listOf(videoClip("tiny", 10 * SEC, 100_000L)))
        assertEquals("tiny", index.nearest(10 * SEC + 150_000L, 100_000L)?.id)
        assertEquals("tiny", index.nearest(10 * SEC - 90_000L, 100_000L)?.id)
        assertNull(index.nearest(9 * SEC, 100_000L))
    }
}
