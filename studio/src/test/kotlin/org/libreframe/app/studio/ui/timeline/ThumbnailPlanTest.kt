package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

class ThumbnailPlanTest {
    private fun wanted(
        project: Project,
        fromUs: Long = 0L,
        toUs: Long = 60 * SEC,
        centreUs: Long = 0L,
        skip: Set<String> = emptySet(),
        dpPerSecond: Float = 64f,
    ): List<TileKey> = ThumbnailPlan.wanted(
        project = project,
        lanes = LaneLayout.build(project, 1f),
        density = 1f,
        pxPerUs = TimeScale.pxPerUs(dpPerSecond, 1f),
        fromUs = fromUs,
        toUs = toUs,
        centreUs = centreUs,
        skipUris = skip,
    )

    private fun uris(keys: List<TileKey>): Set<String> = keys.map { it.uri }.toSet()

    private fun audioOnly(id: String, startUs: Long, durationUs: Long, uri: String = "content://audio/$id", hasAudio: Boolean = true): Clip {
        val base = videoClip(id, startUs, durationUs)
        return base.copy(media = base.media!!.copy(uri = uri, hasVideo = false, hasAudio = hasAudio))
    }

    // ---- wanted ------------------------------------------------------------------------------------------------

    @Test
    fun onlyClipsIntersectingTheWindowAreRequested() {
        val project = projectOf(
            mainTrack(
                videoClip("a", 0L, 10 * SEC),
                videoClip("b", 10 * SEC, 10 * SEC),
                videoClip("c", 20 * SEC, 10 * SEC),
            ),
        )
        // The window is half-open: a clip ending at its start or starting at its end is outside.
        assertEquals(setOf("content://media/b"), uris(wanted(project, fromUs = 10 * SEC, toUs = 20 * SEC, centreUs = 15 * SEC)))
    }

    @Test
    fun onlyTheTilesInsideTheWindowAreRequestedForALongClip() {
        val project = projectOf(mainTrack(videoClip("b", 0L, 60 * SEC)))
        val keys = wanted(project, fromUs = 12 * SEC, toUs = 16 * SEC, centreUs = 14 * SEC)
        assertTrue("tiles ${keys.size}", keys.size in 3..4)
        assertTrue(keys.all { it.timeUs in 10 * SEC..17 * SEC })
    }

    @Test
    fun skippedSourcesAreLeftOut() {
        val project = projectOf(mainTrack(videoClip("a", 0L, 10 * SEC), videoClip("b", 10 * SEC, 10 * SEC)))
        assertEquals(setOf("content://media/b"), uris(wanted(project, skip = setOf("content://media/a"))))
        assertTrue(wanted(project, skip = setOf("content://media/a", "content://media/b")).isEmpty())
    }

    @Test
    fun nearestTilesComeFirst() {
        val project = projectOf(mainTrack(videoClip("a", 0L, 10 * SEC)))
        val times = wanted(project, toUs = 10 * SEC, centreUs = 9 * SEC).map { it.timeUs }
        assertTrue(times.size > 3)
        assertTrue("first ${times.first()}", times.first() >= 8 * SEC)
        assertEquals(0L, times.last())
    }

    @Test
    fun onlyVideoAndOverlayLanesWithPictureAreRequested() {
        val project = projectOf(
            mainTrack(videoClip("m", 0L, 10 * SEC)),
            track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o", 0L, 10 * SEC))),
            track("tx", TrackType.TEXT, 1000, listOf(textClip("t", 0L, 10 * SEC))),
            track("au", TrackType.AUDIO, 0, listOf(audioOnly("music", 0L, 10 * SEC))),
        )
        assertEquals(setOf("content://media/m", "content://media/o"), uris(wanted(project)))
    }

    @Test
    fun mediaWithoutPictureOnAVideoLaneGetsNoThumbnails() {
        val project = projectOf(mainTrack(audioOnly("voice", 0L, 10 * SEC)))
        assertTrue(wanted(project).isEmpty())
    }

    @Test
    fun requestHeightFollowsTheLaneInBuckets() {
        val project = projectOf(
            mainTrack(videoClip("m", 0L, 10 * SEC)),
            track("ov", TrackType.OVERLAY_VIDEO, 1, listOf(videoClip("o", 0L, 10 * SEC))),
        )
        val keys = wanted(project)
        // Inner lane heights are 58 px (main) and 46 px (overlay), rounded up to a multiple of 16.
        assertEquals(setOf(64), keys.filter { it.uri.endsWith("/m") }.map { it.heightPx }.toSet())
        assertEquals(setOf(48), keys.filter { it.uri.endsWith("/o") }.map { it.heightPx }.toSet())
    }

    @Test
    fun theSameFrameIsRequestedOnceEvenWhenTwoLanesShowIt() {
        val shared = videoClip("s", 0L, 4 * SEC)
        val one = projectOf(mainTrack(), track("ov1", TrackType.OVERLAY_VIDEO, 1, listOf(shared)))
        val two = projectOf(
            mainTrack(),
            track("ov1", TrackType.OVERLAY_VIDEO, 1, listOf(shared)),
            track("ov2", TrackType.OVERLAY_VIDEO, 2, listOf(shared.copy(id = "s2"))),
        )
        assertEquals(wanted(one), wanted(two))
        assertTrue(wanted(two).isNotEmpty())
    }

    @Test
    fun theRequestListIsCappedAndHasNoDuplicates() {
        val project = projectOf(mainTrack(videoClip("long", 0L, 600 * SEC)))
        val keys = wanted(project, toUs = 600 * SEC, centreUs = 300 * SEC, dpPerSecond = 640f)
        assertEquals(ThumbnailPlan.MAX_TILES, keys.size)
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun tilesOfASpeedChangedClipAskForSourceTimesInsideItsSourceRange() {
        val fast = videoClip("fast", 0L, 10 * SEC, sourceInUs = 20 * SEC, speed = 2f)
        val keys = wanted(projectOf(mainTrack(fast)), toUs = 10 * SEC)
        assertTrue(keys.isNotEmpty())
        assertTrue(keys.all { it.timeUs >= fast.sourceInUs && it.timeUs < fast.sourceOutUs })
    }

    // ---- audioSources ------------------------------------------------------------------------------------------

    private val audioProject = projectOf(
        mainTrack(videoClip("m", 0L, 10 * SEC)),
        track(
            "au1",
            TrackType.AUDIO,
            0,
            listOf(audioOnly("x1", 0L, 5 * SEC, uri = "content://audio/x"), audioOnly("y1", 20 * SEC, 5 * SEC, uri = "content://audio/y")),
        ),
        track(
            "au2",
            TrackType.AUDIO,
            1,
            listOf(
                audioOnly("x2", 2 * SEC, 4 * SEC, uri = "content://audio/x"),
                audioOnly("silent", 3 * SEC, 5 * SEC, uri = "content://audio/silent", hasAudio = false),
            ),
        ),
    )

    @Test
    fun audioSourcesAreDistinctAndLimitedToTheWindow() {
        assertEquals(
            listOf("content://audio/x"),
            ThumbnailPlan.audioSources(audioProject, 0L, 10 * SEC, emptySet()).map { it.uri },
        )
        assertEquals(
            listOf("content://audio/x", "content://audio/y"),
            ThumbnailPlan.audioSources(audioProject, 0L, 30 * SEC, emptySet()).map { it.uri },
        )
    }

    @Test
    fun audioSourcesCarryTheDurationAndSkipFailedSources() {
        val all = ThumbnailPlan.audioSources(audioProject, 0L, 30 * SEC, emptySet())
        assertEquals(AudioSource("content://audio/y", 600 * SEC), all.last())
        val skipped = ThumbnailPlan.audioSources(audioProject, 0L, 30 * SEC, setOf("content://audio/x"))
        assertEquals(listOf("content://audio/y"), skipped.map { it.uri })
    }

    @Test
    fun audioSourcesIgnoreVideoLanesAndSilentMedia() {
        // The main clip carries sound but waveforms are only drawn on audio lanes; "silent" has no audio stream.
        val uris = ThumbnailPlan.audioSources(audioProject, 0L, 30 * SEC, emptySet()).map { it.uri }
        assertTrue("content://media/m" !in uris)
        assertTrue("content://audio/silent" !in uris)
    }

    @Test
    fun audioSourcesUseAHalfOpenWindow() {
        assertTrue(ThumbnailPlan.audioSources(audioProject, 25 * SEC, 30 * SEC, emptySet()).isEmpty())
        assertTrue(ThumbnailPlan.audioSources(audioProject, 10 * SEC, 20 * SEC, emptySet()).isEmpty())
    }
}
