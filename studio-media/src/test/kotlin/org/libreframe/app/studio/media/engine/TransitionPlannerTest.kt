package org.libreframe.app.studio.media.engine

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionType

class TransitionPlannerTest {
    private val a = mediaClip("a", 0L, 2 * SEC, sourceInUs = SEC)
    private val b = mediaClip("b", 2 * SEC, 2 * SEC, sourceInUs = SEC)
    private val c = mediaClip("c", 4 * SEC, 2 * SEC, sourceInUs = SEC)
    private fun project(duration: Long = SEC) = projectOf(
        mainTrack(a, b, c),
        textTrack("titles", 10, textClip("title", SEC, 4 * SEC)),
        audioTrack("music", 0, mediaClip("music", SEC, 5 * SEC)),
        graphicTrack("graphics", 20, graphicClip("graphic", SEC, SEC)),
        overlayTrack("overlay", 1, mediaClip("overlay", SEC, 3 * SEC)),
    ).copy(transitions = listOf(
        Transition("ab", "a", "b", TransitionType.CROSS_DISSOLVE, duration),
        Transition("bc", "b", "c", TransitionType.WIPE_LEFT, duration),
    ))

    @Test fun handlesExtendPicturesButNeverTheAudioOrOtherClocks() {
        val project = project(1_000_001L)
        val export = LayerPlanner.plan(project, CANVAS_720, RenderPurpose.EXPORT)
        val preview = LayerPlanner.plan(project, CANVAS_720, RenderPurpose.PREVIEW)
        assertTrue(export.issues.toString(), export.issues.isEmpty())
        assertEquals(export.copy(purpose = RenderPurpose.PREVIEW), preview)
        assertEquals(project.totalDurationUs, export.durationUs)
        assertEquals(listOf(2 * SEC, 4 * SEC), export.transitionWindows.map { it.seamUs })
        val pictures = export.videoLanes.filter { it.transitionBase }.flatMap { it.clipItems() }.associateBy { it.clip.id }
        assertEquals(0L, pictures.getValue("a").startUs)
        assertEquals(3_500_001L, pictures.getValue("a").clip.sourceOutUs)
        assertEquals(1_500_000L, pictures.getValue("b").startUs)
        assertEquals(500_000L, pictures.getValue("b").clip.sourceInUs)
        assertEquals(3_000_001L, pictures.getValue("b").durationUs)
        assertTrue(pictures.values.all { !it.keepAudio })
        val audio = export.audioLanes.single { it.trackId.endsWith(":original-audio") }.items.filterIsInstance<ClipItem>()
        assertEquals(listOf(a, b, c), audio.map { it.clip })
        assertTrue(audio.all { it.keepAudio && !it.keepVideo })
        assertEquals(listOf(0L, 2 * SEC, 4 * SEC), audio.map { it.startUs })
        assertEquals(SEC, export.textEntries.single().clip.startInTimelineUs)
        assertEquals(SEC, export.graphicEntries.single().clip.startInTimelineUs)
        assertTrue(export.notices.isEmpty())
        for (window in export.transitionWindows) {
            val left = pictures.getValue(window.transition.leftClipId)
            val right = pictures.getValue(window.transition.rightClipId)
            for (time in listOf(window.startUs, window.seamUs, window.endUs - 1)) {
                assertEquals(project.clip(left.clip.id)!!.timelineToSourceUs(time),
                    left.clip.timelineToSourceUs(time))
                assertEquals(project.clip(right.clip.id)!!.timelineToSourceUs(time),
                    right.clip.timelineToSourceUs(time))
            }
        }
    }

    @Test fun adjacentMaximumWindowsTouchButDoNotOverlapAndEveryLaneCoversProject() {
        val plan = LayerPlanner.plan(project(2 * SEC), CANVAS_720, RenderPurpose.EXPORT)
        assertTrue(plan.issues.toString(), plan.issues.isEmpty())
        assertEquals(plan.transitionWindows[0].endUs, plan.transitionWindows[1].startUs)
        for (lane in plan.videoLanes.filter { it.transitionBase }) {
            assertEquals(0L, lane.items.first().startUs)
            assertEquals(plan.durationUs, lane.items.last().endUs)
            lane.items.zipWithNext().forEach { (left, right) -> assertEquals(left.endUs, right.startUs) }
        }

    }

    @Test fun silentMainClipsBecomeAudioGapsRatherThanDuplicatingOrRequestingAbsentAudio() {
        val project = projectOf(mainTrack(a, b.copy(muted = true), c.copy(media = testMedia(hasAudio = false))))
            .copy(transitions = listOf(Transition("ab", "a", "b", TransitionType.SLIDE_LEFT, SEC)))
        val plan = LayerPlanner.plan(project, CANVAS_720, RenderPurpose.EXPORT)
        val audio = plan.audioLanes.single().items
        assertEquals(listOf(a), audio.filterIsInstance<ClipItem>().map { it.clip })
        assertEquals(GapItem(2 * SEC, 4 * SEC), audio.last())
        assertEquals(6 * SEC, plan.durationUs)
    }

    @Test fun invalidAndHiddenTransitionsAreExplicitBlockersForBothPurposes() {
        val valid = project()
        val invalid = valid.copy(transitions = valid.transitions.map { it.copy(rightClipId = "missing") })
        val hidden = valid.copy(tracks = valid.tracks.map { if (it.isMain) it.copy(hidden = true) else it })
        for (project in listOf(invalid, hidden)) for (purpose in RenderPurpose.entries) {
            val plan = LayerPlanner.plan(project, CANVAS_720, purpose)
            assertTrue(plan.issues.any { it.kind == IssueKind.INVALID_TRANSITION })
        }
    }

    @Test fun dissolveNeverDoubleFadesAndWipeAndSlideMoveLeftAtBothLaneParities() {
        for (incoming in listOf(false, true)) {
            val top = TransitionPlanner.sample(TransitionType.CROSS_DISSOLVE, 0.5f, incoming, true, 0.2f)
            val bottom = TransitionPlanner.sample(TransitionType.CROSS_DISSOLVE, 0.5f, !incoming, false, 0.2f)
            assertEquals(0.5f, top.alpha, 0f)
            assertEquals(1f, bottom.alpha, 0f)
            val left = TransitionPlanner.sample(TransitionType.WIPE_LEFT, 0.25f, incoming, true, 0.2f)
            val right = TransitionPlanner.sample(TransitionType.WIPE_LEFT, 0.25f, incoming, true, 0.9f)
            assertEquals(if (incoming) 0f else 1f, left.alpha)
            assertEquals(if (incoming) 1f else 0f, right.alpha)
            val slide = TransitionPlanner.sample(TransitionType.SLIDE_LEFT, 0.25f, incoming, true, 0.5f)
            assertEquals(if (incoming) 0.75f else -0.25f, slide.offsetX)
        }
    }

    @Test fun allTwelveTypesHaveExactOpaquePictureEndpointsAtEitherLaneParity() {
        for (type in TransitionType.entries) for (incomingTop in listOf(false, true)) {
            for (p in listOf(-0.2f, 0f, 1f, 1.2f)) for ((x, y) in listOf(0f to 0f, 0.3f to 0.7f, 1f to 1f)) {
                val top = TransitionPlanner.evaluate(type, p, incomingTop, true, x, y, 16f / 9f)
                val bottom = TransitionPlanner.evaluate(type, p, !incomingTop, false, x, y, 16f / 9f)
                val expectedTop = if (incomingTop == (p >= 1f)) 1f else 0f
                assertEquals("$type p=$p top incoming=$incomingTop", expectedTop, top.alpha, 0f)
                assertEquals(1f, bottom.alpha, 0f)
                for (pixel in listOf(top, bottom)) {
                    assertEquals(x, pixel.x, 0f)
                    assertEquals(y, pixel.y, 0f)
                    assertEquals(1f, pixel.colorScale, 0f)
                    assertEquals(0f, pixel.colorOffset, 0f)
                    assertEquals(0f, pixel.blurRadius, 0f)
                }
            }
        }
    }

    @Test fun newTypesHaveActualTintGeometryBlurAndDistinctTwoDimensionalMasks() {
        fun pixel(type: TransitionType, x: Float = 0.8f, y: Float = 0.2f, p: Float = 0.5f) =
            TransitionPlanner.evaluate(type, p, true, true, x, y, 16f / 9f)
        assertEquals(0f, pixel(TransitionType.DIP_BLACK).colorScale, 0f)
        assertEquals(0f, pixel(TransitionType.DIP_BLACK).colorOffset, 0f)
        assertEquals(1f, pixel(TransitionType.DIP_WHITE).colorOffset, 0f)
        assertEquals(0.5f, pixel(TransitionType.DIP_WHITE, p = 0.25f).colorScale, 0f)
        assertTrue(pixel(TransitionType.ZOOM_IN).x < 0.8f)
        assertTrue(pixel(TransitionType.ZOOM_IN).y > 0.2f)
        val spin = pixel(TransitionType.SPIN)
        assertTrue(abs(spin.x - pixel(TransitionType.ZOOM_IN).x) > 0.05f)
        assertTrue(abs(spin.y - pixel(TransitionType.ZOOM_IN).y) > 0.05f)
        assertEquals(0.045f, pixel(TransitionType.BLUR_DISSOLVE).blurRadius, 0.00001f)
        assertEquals(1f, pixel(TransitionType.IRIS, 0.5f, 0.5f).alpha, 0f)
        assertEquals(0f, pixel(TransitionType.IRIS, 0.05f, 0.05f).alpha, 0f)
        assertEquals(1f, pixel(TransitionType.DIAGONAL_WIPE, 0.3f, 0.1f).alpha, 0f)
        assertEquals(0f, pixel(TransitionType.DIAGONAL_WIPE, 0.7f, 0.9f).alpha, 0f)
        assertEquals(1f, pixel(TransitionType.VENETIAN_BLINDS, 0.1f, 0.15f).alpha, 0f)
        assertEquals(0f, pixel(TransitionType.VENETIAN_BLINDS, 0.9f, 0.2f).alpha, 0f)
        val tiled = pixel(TransitionType.PIXEL_DISSOLVE, 0.41f, 0.37f)
        assertTrue(abs(tiled.x - 0.41f) > 0.005f)
        val masks = (0 until 16).map { i -> pixel(TransitionType.PIXEL_DISSOLVE, (i + 0.5f) / 16f, 0.37f).alpha }
        assertTrue(masks.any { it == 0f } && masks.any { it == 1f })
        for (type in TransitionType.entries) for (p in listOf(0.001f, 0.25f, 0.5f, 0.75f, 0.999f)) {
            val incoming = TransitionPlanner.evaluate(type, p, true, true, 0.41f, 0.37f)
            val outgoing = TransitionPlanner.evaluate(type, p, false, true, 0.41f, 0.37f)
            if (type != TransitionType.SLIDE_LEFT) assertEquals("$type complementary top masks", 1f, incoming.alpha + outgoing.alpha, 0.00001f)
        }
    }

    @Test fun minimumOddAndMaximumWindowsKeepFrameAccurateProgressAndProjectDurationForEveryType() {
        for (type in TransitionType.entries) for (duration in listOf(100_000L, 100_001L, 2_000_000L)) {
            val p = project(duration).copy(transitions = project(duration).transitions.map { it.copy(type = type) })
            val plan = LayerPlanner.plan(p, CANVAS_720, RenderPurpose.EXPORT)
            assertTrue("$type $duration ${plan.issues}", plan.issues.isEmpty())
            assertEquals(6 * SEC, plan.durationUs)
            for (window in plan.transitionWindows) {
                assertEquals(duration, window.endUs - window.startUs)
                assertEquals(0f, window.progress(window.startUs), 0f)
                assertEquals(1f, window.progress(window.endUs), 0f)
                assertEquals(0.5f, window.progress(window.seamUs), 1f / duration)
                assertTrue(window.progress(window.startUs + 33_333L) > 0f)
            }
        }
    }
}
