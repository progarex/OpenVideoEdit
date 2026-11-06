package org.libreframe.app.studio.domain.usecase

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.FakeProbe
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.SequentialIds
import org.libreframe.app.studio.domain.aclip
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.clipIds
import org.libreframe.app.studio.domain.edit.AddClip
import org.libreframe.app.studio.domain.edit.AddTrack
import org.libreframe.app.studio.domain.edit.CompositeCommand
import org.libreframe.app.studio.domain.edit.EditCommand
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.ExtractAudio
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.SetAspectRatio
import org.libreframe.app.studio.domain.edit.TimelineEditor
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProbeResult
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import kotlin.coroutines.cancellation.CancellationException

private const val CAP_US = StudioLimits.MAX_PROJECT_DURATION_US
private const val CAP_REASON = "Not added: a project can't be longer than 60:00."
private const val UNREADABLE = "Couldn't read this file."
private const val NOT_A_VIDEO = "It isn't a video, so it can't be added here."
private const val NO_SOUND = "It has no sound to add."
private const val MAIN = Project.MAIN_TRACK_ID

private class Rig(files: Map<String, ProbeResult>) {
    val probe = FakeProbe(files)
    val planner = MediaPlanner(probe, SequentialIds())
}

private fun rig(vararg files: Pair<String, ProbeResult>) = Rig(files.toMap())

private fun found(info: MediaInfo): ProbeResult = ProbeResult.Ok(info)

private fun EditPlan.steps(): List<EditCommand> = (command as CompositeCommand).commands

private fun EditPlan.clipStep(): AddClip = steps().filterIsInstance<AddClip>().single()

/** A project whose main track is one clip of [lengthUs]. */
private fun longMain(lengthUs: Long): Project =
    project(listOf(vclip("a", 0, lengthUs, media = media(durationUs = lengthUs))))

private class Insert(val atUs: Long?, val index: Int, val startUs: Long)

private class Pip(val canvas: AspectRatio, val width: Int, val height: Int, val rotation: Int, val x: Float, val y: Float)

class MediaPlannerTest {
    private val crashing = object : MediaProbe {
        override suspend fun probe(uri: String): ProbeResult = throw IllegalStateException("provider crashed")
        override suspend fun isReadable(uri: String): Boolean = false
    }

    // ---- appendVideos -------------------------------------------------------------------------------------

    @Test
    fun nothingPickedPlansNothingAndProbesNothing(): Unit = runBlocking {
        val rig = rig()
        assertEquals(EditPlan(command = null), rig.planner.appendVideos(project(), emptyList()))
        assertTrue(rig.probe.probed.isEmpty())
    }

    @Test
    fun aSingleVideoBecomesOneClipThatPlaysItsWholeSource(): Unit = runBlocking {
        val info = media(uri = "u1", durationUs = 8 * SEC, name = "Beach.mp4")
        val rig = rig("u1" to found(info))
        val plan = rig.planner.appendVideos(project(), listOf("u1"))

        assertEquals("Add video", plan.command!!.label)
        assertEquals(listOf("id1"), plan.addedClipIds)
        assertEquals(0L, plan.firstStartUs)
        assertTrue(plan.skipped.isEmpty())
        assertNull(plan.rejection)
        val add = plan.clipStep()
        assertEquals(MAIN to 0, add.trackId to add.index)

        val clip = project().ok(plan.command!!).clip("id1")!!
        assertEquals(info, clip.media)
        assertEquals(0L, clip.startInTimelineUs)
        assertEquals(0L to 8 * SEC, clip.sourceInUs to clip.sourceOutUs)
        assertEquals(1f, clip.speed, 0f)
        assertEquals("Beach.mp4", clip.label)
    }

    @Test
    fun theFirstVideoInAnEmptyProjectSetsTheCanvasToTheNearestPreset(): Unit = runBlocking {
        val cases = listOf(
            Triple(1080, 1920, AspectRatio.R9_16),
            Triple(1440, 1080, AspectRatio.R4_3),
            Triple(1920, 1080, AspectRatio.R16_9),
            Triple(1000, 1000, AspectRatio.R1_1),
        )
        for ((width, height, expected) in cases) {
            val rig = rig("u" to found(media(uri = "u", durationUs = 8 * SEC, width = width, height = height)))
            val plan = rig.planner.appendVideos(project(), listOf("u"))
            assertEquals("$width x $height", expected, (plan.steps().first() as SetAspectRatio).aspectRatio)
            assertEquals(expected, project().ok(plan.command!!).aspectRatio)
        }
    }

    @Test
    fun aRotatedFirstVideoUsesItsDisplayedShapeForTheCanvas(): Unit = runBlocking {
        val rig = rig("u" to found(media(uri = "u", width = 1920, height = 1080, rotationDegrees = 90)))
        val plan = rig.planner.appendVideos(project(), listOf("u"))
        assertEquals(AspectRatio.R9_16, (plan.steps().first() as SetAspectRatio).aspectRatio)
    }

    @Test
    fun theCanvasFollowsTheFirstImportedVideoOnly(): Unit = runBlocking {
        val rig = rig(
            "bad" to ProbeResult.Failed("Nope"),
            "p1" to found(media(uri = "p1", durationUs = 4 * SEC, width = 1080, height = 1920)),
            "l1" to found(media(uri = "l1", durationUs = 4 * SEC, width = 1920, height = 1080)),
        )
        val plan = rig.planner.appendVideos(project(), listOf("bad", "p1", "l1"))

        assertEquals(
            listOf("SetAspectRatio", "AddClip", "AddClip"),
            plan.steps().map { it::class.simpleName },
        )
        assertEquals(AspectRatio.R9_16, (plan.steps().first() as SetAspectRatio).aspectRatio)
        assertEquals(AspectRatio.R9_16, project().ok(plan.command!!).aspectRatio)
    }

    @Test
    fun aProjectThatAlreadyHasClipsKeepsItsCanvas(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 10 * SEC)))
        val rig = rig("u" to found(media(uri = "u", durationUs = 4 * SEC, width = 1080, height = 1920)))
        val plan = rig.planner.appendVideos(p, listOf("u"))
        assertTrue(plan.steps().none { it is SetAspectRatio })
        assertEquals(AspectRatio.R16_9, p.ok(plan.command!!).aspectRatio)
    }

    @Test
    fun severalVideosAreAppendedBackToBackInPickerOrderAfterTheExistingClips(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 10 * SEC)))
        val rig = rig(
            "u1" to found(media(uri = "u1", durationUs = 4 * SEC)),
            "u2" to found(media(uri = "u2", durationUs = 6 * SEC)),
        )
        val plan = rig.planner.appendVideos(p, listOf("u1", "u2"))

        assertEquals("Add videos", plan.command!!.label)
        assertEquals(listOf("id1", "id2"), plan.addedClipIds)
        assertEquals(10 * SEC, plan.firstStartUs)
        assertEquals(listOf(1, 2), plan.steps().map { (it as AddClip).index })

        val after = p.ok(plan.command!!)
        assertEquals(listOf("a", "id1", "id2"), after.clipIds(MAIN))
        assertEquals(listOf(0L, 10 * SEC, 14 * SEC), after.track(MAIN)!!.clips.map { it.startInTimelineUs })
    }

    @Test
    fun videosGoInAtTheNextClipBoundaryAtOrAfterThePlayhead(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC), vclip("c", 20 * SEC, 10 * SEC)))
        val cases = listOf(
            Insert(null, 3, 30 * SEC),
            Insert(-5 * SEC, 0, 0L),
            Insert(0L, 0, 0L),
            Insert(1L, 1, 10 * SEC),
            Insert(10 * SEC, 1, 10 * SEC),
            Insert(12 * SEC, 2, 20 * SEC),
            Insert(30 * SEC, 3, 30 * SEC),
            Insert(99 * SEC, 3, 30 * SEC),
        )
        for (case in cases) {
            val rig = rig("u" to found(media(uri = "u", durationUs = 4 * SEC)))
            val plan = rig.planner.appendVideos(p, listOf("u"), case.atUs)
            val label = "insert at ${case.atUs}"

            assertEquals(label, case.index, plan.clipStep().index)
            assertEquals(label, case.startUs, plan.firstStartUs)
            val after = p.ok(plan.command!!)
            val expectedOrder = listOf("a", "b", "c").toMutableList().apply { add(case.index, "id1") }
            assertEquals(label, expectedOrder, after.clipIds(MAIN))
            assertEquals(label, case.startUs, after.clip("id1")!!.startInTimelineUs)
            assertEquals(label, 34 * SEC, after.totalDurationUs)
        }
    }

    @Test
    fun severalVideosInsertedMidTimelineStayTogetherAndInOrder(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)))
        val rig = rig(
            "u1" to found(media(uri = "u1", durationUs = 3 * SEC)),
            "u2" to found(media(uri = "u2", durationUs = 2 * SEC)),
        )
        val plan = rig.planner.appendVideos(p, listOf("u1", "u2"), insertAtUs = 10 * SEC)
        assertEquals(listOf(1, 2), plan.steps().map { (it as AddClip).index })
        val after = p.ok(plan.command!!)
        assertEquals(listOf("a", "id1", "id2", "b"), after.clipIds(MAIN))
        assertEquals(listOf(0L, 10 * SEC, 13 * SEC, 15 * SEC), after.track(MAIN)!!.clips.map { it.startInTimelineUs })
    }

    @Test
    fun unreadableAndNonVideoFilesAreSkippedWithAReasonWhileTheRestStillImport(): Unit = runBlocking {
        val rig = rig(
            "denied" to ProbeResult.Failed("Permission denied"),
            "blank" to ProbeResult.Failed("  "),
            "photo" to found(media(uri = "photo", hasVideo = false, durationUs = 5 * SEC)),
            "zero" to found(media(uri = "zero", durationUs = 0L)),
            "good" to found(media(uri = "good", durationUs = 5 * SEC)),
        )
        val uris = listOf("denied", "blank", "photo", "zero", "ghost", "good")
        val plan = rig.planner.appendVideos(project(), uris)

        assertEquals(
            listOf(
                SkippedImport("denied", "Permission denied"),
                SkippedImport("blank", UNREADABLE),
                SkippedImport("photo", NOT_A_VIDEO),
                SkippedImport("zero", NOT_A_VIDEO),
                SkippedImport("ghost", "unknown file"),
            ),
            plan.skipped,
        )
        assertEquals(listOf("id1"), plan.addedClipIds)
        assertNull(plan.rejection)
        assertEquals(uris, rig.probe.probed)
    }

    @Test
    fun whenNothingCanBeImportedThereIsNoCommand(): Unit = runBlocking {
        val rig = rig("bad" to ProbeResult.Failed("Nope"))
        val plan = rig.planner.appendVideos(project(), listOf("bad"))
        assertEquals(EditPlan(command = null, skipped = listOf(SkippedImport("bad", "Nope"))), plan)
    }

    @Test
    fun aVideoWithoutAFileNameIsLabelledVideo(): Unit = runBlocking {
        val rig = rig("u" to found(media(uri = "u", name = "")))
        val plan = rig.planner.appendVideos(project(), listOf("u"))
        assertEquals("Video", project().ok(plan.command!!).clip("id1")!!.label)
    }

    @Test
    fun aProbeThatThrowsIsAnUnreadableFileNotACrash(): Unit = runBlocking {
        val planner = MediaPlanner(crashing, SequentialIds())
        val skipped = listOf(SkippedImport("x", UNREADABLE))

        assertEquals(EditPlan(command = null, skipped = skipped), planner.appendVideos(project(), listOf("x")))
        assertEquals(EditPlan(command = null, skipped = skipped), planner.addOverlay(project(), "x", 0L))
        assertEquals(EditPlan(command = null, skipped = skipped), planner.addAudio(project(), "x", 0L))
    }

    @Test
    fun cancellationPropagatesInsteadOfBecomingASkippedFile(): Unit = runBlocking {
        val cancelling = object : MediaProbe {
            override suspend fun probe(uri: String): ProbeResult = throw CancellationException("stopped")
            override suspend fun isReadable(uri: String): Boolean = false
        }
        val planner = MediaPlanner(cancelling, SequentialIds())
        val outcome = try {
            planner.appendVideos(project(), listOf("x"))
            "returned"
        } catch (cancelled: CancellationException) {
            "cancelled"
        }
        assertEquals("cancelled", outcome)
    }

    @Test
    fun theImportStopsAtTheFirstVideoThatWouldPassTheCapAndNeverProbesTheRest(): Unit = runBlocking {
        val p = longMain(3590 * SEC)
        val rig = rig(
            "u1" to found(media(uri = "u1", durationUs = 5 * SEC)),
            "u2" to found(media(uri = "u2", durationUs = 10 * SEC)),
            "u3" to found(media(uri = "u3", durationUs = 2 * SEC)),
        )
        val plan = rig.planner.appendVideos(p, listOf("u1", "u2", "u3"))

        assertEquals(listOf("id1"), plan.addedClipIds)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = 3605 * SEC, currentUs = 3595 * SEC), plan.rejection)
        assertEquals(listOf(SkippedImport("u2", CAP_REASON), SkippedImport("u3", CAP_REASON)), plan.skipped)
        assertEquals(listOf("u1", "u2"), rig.probe.probed)
        assertEquals(3595 * SEC, p.ok(plan.command!!).totalDurationUs)
    }

    @Test
    fun aVideoThatEndsExactlyAtTheCapIsAccepted(): Unit = runBlocking {
        val p = longMain(3590 * SEC)
        val rig = rig("u" to found(media(uri = "u", durationUs = 10 * SEC)))
        val plan = rig.planner.appendVideos(p, listOf("u"))

        assertNull(plan.rejection)
        assertEquals(CAP_US, p.ok(plan.command!!).totalDurationUs)
        assertTrue(TimelineEditor(p).execute(plan.command!!) is EditOutcome.Applied)
    }

    @Test
    fun anImportThatAlreadyHasNoRoomIsRefusedWithoutACommand(): Unit = runBlocking {
        val p = longMain(CAP_US)
        val rig = rig("u" to found(media(uri = "u", durationUs = 5 * SEC)))
        val plan = rig.planner.appendVideos(p, listOf("u"))

        assertNull(plan.command)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = CAP_US + 5 * SEC, currentUs = CAP_US), plan.rejection)
        assertEquals(listOf(SkippedImport("u", CAP_REASON)), plan.skipped)
    }

    @Test
    fun theCapCountsTheLongestTrackNotJustTheMainTrack(): Unit = runBlocking {
        val p = project(
            listOf(vclip("a", 0, 3590 * SEC, media = media(durationUs = 4000 * SEC))),
            overlay("o", 1, vclip("ov", 3590 * SEC, 8 * SEC)),
        )
        val fits = rig("u" to found(media(uri = "u", durationUs = 5 * SEC))).planner.appendVideos(p, listOf("u"))
        assertNull(fits.rejection)
        assertEquals(listOf("id1"), fits.addedClipIds)

        val tooLong = rig("u" to found(media(uri = "u", durationUs = 15 * SEC))).planner.appendVideos(p, listOf("u"))
        assertNull(tooLong.command)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = 3605 * SEC, currentUs = 3598 * SEC), tooLong.rejection)
    }

    @Test
    fun aLockedOrMissingMainTrackPlansNothingAndProbesNothing(): Unit = runBlocking {
        val locked = Project(id = "p", tracks = listOf(Track(MAIN, TrackType.VIDEO, 0, "Main", locked = true)))
        val missing = Project(id = "p", tracks = emptyList())
        val rig = rig("u" to found(media(uri = "u")))

        assertEquals(Rejection.TrackLocked("Main"), rig.planner.appendVideos(locked, listOf("u")).rejection)
        assertEquals(Rejection.TrackNotFound(MAIN), rig.planner.appendVideos(missing, listOf("u")).rejection)
        assertNull(rig.planner.appendVideos(locked, listOf("u")).command)
        assertTrue(rig.probe.probed.isEmpty())
    }

    @Test
    fun theWholeImportIsOneUndoStepThatAlsoRestoresTheCanvas(): Unit = runBlocking {
        val rig = rig(
            "u1" to found(media(uri = "u1", durationUs = 4 * SEC, width = 1080, height = 1920)),
            "u2" to found(media(uri = "u2", durationUs = 6 * SEC, width = 1080, height = 1920)),
        )
        val editor = TimelineEditor(project())
        val plan = rig.planner.appendVideos(editor.project, listOf("u1", "u2"))

        assertTrue(editor.execute(plan.command!!) is EditOutcome.Applied)
        assertEquals("Add videos", editor.undoLabel)
        assertEquals(AspectRatio.R9_16, editor.project.aspectRatio)
        assertEquals(listOf("id1", "id2"), editor.project.clipIds(MAIN))

        editor.undo()
        assertEquals(project(), editor.project)
        assertFalse(editor.canUndo)
    }

    // ---- addOverlay ---------------------------------------------------------------------------------------

    @Test
    fun anOverlayIsANewLayerWithAPictureInPictureTransform(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 30 * SEC)))
        val rig = rig("o" to found(media(uri = "o", durationUs = 20 * SEC, name = "Drone.mp4")))
        val plan = rig.planner.addOverlay(p, "o", 5 * SEC)

        assertEquals("Add overlay", plan.command!!.label)
        val addTrack = plan.steps()[0] as AddTrack
        val addClip = plan.steps()[1] as AddClip
        assertEquals("id1" to TrackType.OVERLAY_VIDEO, addTrack.trackId to addTrack.type)
        assertEquals("id1", addClip.trackId)
        assertEquals(listOf("id2"), plan.addedClipIds)
        assertEquals(5 * SEC, plan.firstStartUs)
        assertNull(plan.rejection)
        assertTrue(plan.skipped.isEmpty())

        val clip = addClip.clip
        assertEquals("id2", clip.id)
        assertEquals(5 * SEC, clip.startInTimelineUs)
        assertEquals(0L to 20 * SEC, clip.sourceInUs to clip.sourceOutUs)
        assertEquals("Drone.mp4", clip.label)
        assertEquals(0.4f, clip.transform.scale, 1e-6f)
        assertEquals(0.26f, clip.transform.x, 1e-5f)
        assertEquals(0.26f, clip.transform.y, 1e-5f)

        val after = p.ok(plan.command!!)
        assertEquals(TrackType.OVERLAY_VIDEO, after.track("id1")!!.type)
        assertEquals(listOf("id2"), after.clipIds("id1"))
    }

    @Test
    fun theOverlayFootprintFollowsTheCanvasAndTheDisplayedShapeOfTheVideo(): Unit = runBlocking {
        val cases = listOf(
            Pip(AspectRatio.R16_9, 1920, 1080, 0, 0.26f, 0.26f),
            Pip(AspectRatio.R16_9, 1080, 1920, 0, 0.39671875f, 0.26f),
            Pip(AspectRatio.R16_9, 1920, 1080, 90, 0.39671875f, 0.26f),
            Pip(AspectRatio.R9_16, 1000, 1000, 0, 0.26f, 0.3475f),
        )
        for (case in cases) {
            val p = project().copy(aspectRatio = case.canvas)
            val info = media(uri = "o", durationUs = 5 * SEC, width = case.width, height = case.height, rotationDegrees = case.rotation)
            val plan = rig("o" to found(info)).planner.addOverlay(p, "o", 0L)
            val transform = plan.clipStep().clip.transform
            val label = "${case.canvas} ${case.width}x${case.height} rot ${case.rotation}"

            assertEquals(label, case.x, transform.x, 1e-5f)
            assertEquals(label, case.y, transform.y, 1e-5f)
            assertEquals(label, 0.4f, transform.scale, 1e-6f)
        }
    }

    @Test
    fun noOverlayIsPlannedOnceAllSixLayersAreInUse(): Unit = runBlocking {
        val full = project(emptyList(), *(1..6).map { overlay("o$it", it) }.toTypedArray())
        val rig = rig("o" to found(media(uri = "o")))
        val plan = rig.planner.addOverlay(full, "o", 0L)

        assertNull(plan.command)
        assertEquals(Rejection.LayerLimit(TrackType.OVERLAY_VIDEO, 6), plan.rejection)
        assertTrue(rig.probe.probed.isEmpty())
    }

    @Test
    fun anUnreadableOrAudioOnlyFileIsNotAnOverlay(): Unit = runBlocking {
        val rig = rig(
            "bad" to ProbeResult.Failed(""),
            "song" to found(media(uri = "song", hasVideo = false)),
        )
        assertEquals(
            EditPlan(command = null, skipped = listOf(SkippedImport("bad", UNREADABLE))),
            rig.planner.addOverlay(project(), "bad", 0L),
        )
        assertEquals(
            EditPlan(command = null, skipped = listOf(SkippedImport("song", NOT_A_VIDEO))),
            rig.planner.addOverlay(project(), "song", 0L),
        )
    }

    @Test
    fun anOverlayThatWouldPassTheCapIsShortenedToFitAndSaysWhy(): Unit = runBlocking {
        val p = longMain(3590 * SEC)
        val rig = rig("o" to found(media(uri = "o", durationUs = 20 * SEC)))
        val plan = rig.planner.addOverlay(p, "o", 3590 * SEC)

        val clip = plan.clipStep().clip
        assertEquals(3590 * SEC, clip.startInTimelineUs)
        assertEquals(10 * SEC, clip.durationUs)
        assertEquals(10 * SEC, clip.sourceOutUs)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = 3610 * SEC, currentUs = 3590 * SEC), plan.rejection)

        val editor = TimelineEditor(p)
        assertTrue(editor.execute(plan.command!!) is EditOutcome.Applied)
        assertEquals(CAP_US, editor.project.totalDurationUs)
    }

    @Test
    fun noOverlayIsPlannedWhenLessThanTheMinimumClipFitsBeforeTheCap(): Unit = runBlocking {
        val rig = rig("o" to found(media(uri = "o", durationUs = 20 * SEC)))
        val tooLate = CAP_US - 50_000L
        val plan = rig.planner.addOverlay(project(), "o", tooLate)

        assertNull(plan.command)
        assertTrue(plan.addedClipIds.isEmpty())
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = tooLate + 20 * SEC, currentUs = tooLate), plan.rejection)
        assertNull(rig.planner.addOverlay(project(), "o", CAP_US + 5 * SEC).command)

        val justFits = rig.planner.addOverlay(project(), "o", CAP_US - StudioLimits.MIN_CLIP_DURATION_US)
        assertEquals(StudioLimits.MIN_CLIP_DURATION_US, justFits.clipStep().clip.durationUs)
    }

    @Test
    fun aNegativePlayheadStartsTheOverlayAtZero(): Unit = runBlocking {
        val rig = rig("o" to found(media(uri = "o", durationUs = 5 * SEC)))
        val plan = rig.planner.addOverlay(project(), "o", -3 * SEC)
        assertEquals(0L, plan.firstStartUs)
        assertEquals(0L, plan.clipStep().clip.startInTimelineUs)
    }

    // ---- addAudio -----------------------------------------------------------------------------------------

    @Test
    fun audioGoesOnANewAudioTrackAtThePlayhead(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 30 * SEC)))
        val rig = rig("m" to found(media(uri = "m", hasVideo = false, durationUs = 20 * SEC, name = "Song.m4a")))
        val plan = rig.planner.addAudio(p, "m", 2 * SEC)

        assertEquals("Add audio", plan.command!!.label)
        val addTrack = plan.steps()[0] as AddTrack
        val addClip = plan.steps()[1] as AddClip
        assertEquals("id1" to TrackType.AUDIO, addTrack.trackId to addTrack.type)
        assertEquals("id1", addClip.trackId)
        assertEquals(listOf("id2"), plan.addedClipIds)
        assertEquals(2 * SEC, plan.firstStartUs)
        assertNull(plan.rejection)

        val clip = addClip.clip
        assertEquals(2 * SEC, clip.startInTimelineUs)
        assertEquals(0L to 20 * SEC, clip.sourceInUs to clip.sourceOutUs)
        assertEquals("Song.m4a", clip.label)
        assertEquals(listOf("id2"), p.ok(plan.command!!).audioTracks.single().clips.map { it.id })
    }

    @Test
    fun theClipLabelPrefersTheGivenNameThenTheFileNameThenAudio(): Unit = runBlocking {
        val cases = listOf(
            Triple("Song.m4a", "  Voice-over  ", "Voice-over"),
            Triple("Song.m4a", "   ", "Song.m4a"),
            Triple("Song.m4a", null, "Song.m4a"),
            Triple("", null, "Audio"),
        )
        for ((fileName, label, expected) in cases) {
            val rig = rig("m" to found(media(uri = "m", hasVideo = false, name = fileName)))
            val plan = rig.planner.addAudio(project(), "m", 0L, label)
            assertEquals("$fileName / $label", expected, plan.clipStep().clip.label)
        }
    }

    @Test
    fun aFreeLaneIsReusedInLaneOrderNotListOrder(): Unit = runBlocking {
        val p = project(
            listOf(vclip("a", 0, 30 * SEC)),
            audio("hi", 1),
            audio("lo", 0, aclip("x", 0, 4 * SEC)),
        )
        val file = "m" to found(media(uri = "m", hasVideo = false, durationUs = 3 * SEC))

        val later = rig(file).planner.addAudio(p, "m", 5 * SEC)
        assertEquals(listOf("lo"), later.steps().map { (it as AddClip).trackId })
        assertEquals("Add audio", later.command!!.label)
        assertEquals(listOf("id1"), later.addedClipIds)

        val overlapping = rig(file).planner.addAudio(p, "m", 2 * SEC)
        assertEquals(listOf("hi"), overlapping.steps().map { (it as AddClip).trackId })
    }

    @Test
    fun mutedLockedAndSoloedOutLanesAreNotReused(): Unit = runBlocking {
        val file = "m" to found(media(uri = "m", hasVideo = false, durationUs = 3 * SEC))
        val unusable = listOf(
            project(emptyList(), audio("m", 0, muted = true)),
            project(emptyList(), audio("l", 0, locked = true)),
            project(emptyList(), audio("quiet", 0), audio("solo", 1, solo = true, muted = true)),
        )
        for (p in unusable) {
            val plan = rig(file).planner.addAudio(p, "m", 0L)
            assertEquals(listOf("AddTrack", "AddClip"), plan.steps().map { it::class.simpleName })
            assertEquals("id1", (plan.steps()[1] as AddClip).trackId)
        }

        val soloLane = project(emptyList(), audio("quiet", 0), audio("solo", 1, solo = true))
        val reused = rig(file).planner.addAudio(soloLane, "m", 0L)
        assertEquals(listOf("solo"), reused.steps().map { (it as AddClip).trackId })
    }

    @Test
    fun aBusyLaneGetsANewTrackBesideIt(): Unit = runBlocking {
        val p = project(listOf(vclip("a", 0, 30 * SEC)), audio("au", 0, aclip("ac", 0, 4 * SEC)))
        val rig = rig("m" to found(media(uri = "m", hasVideo = false, durationUs = 5 * SEC)))
        val plan = rig.planner.addAudio(p, "m", 2 * SEC)

        assertEquals(listOf("AddTrack", "AddClip"), plan.steps().map { it::class.simpleName })
        val after = p.ok(plan.command!!)
        assertEquals(listOf("au", "id1"), after.audioTracks.map { it.id })
        assertEquals(listOf("id2"), after.clipIds("id1"))
    }

    @Test
    fun aFileWithoutSoundIsNotAnAudioClip(): Unit = runBlocking {
        val rig = rig(
            "silent" to found(media(uri = "silent", hasAudio = false)),
            "empty" to found(media(uri = "empty", hasVideo = false, durationUs = 0L)),
            "bad" to ProbeResult.Failed("Bad file"),
        )
        for ((uri, reason) in listOf("silent" to NO_SOUND, "empty" to NO_SOUND, "bad" to "Bad file")) {
            assertEquals(
                uri,
                EditPlan(command = null, skipped = listOf(SkippedImport(uri, reason))),
                rig.planner.addAudio(project(), uri, 0L),
            )
        }
    }

    @Test
    fun noAudioIsPlannedWhenSixLanesAreAllBusy(): Unit = runBlocking {
        val busy = (0..5).map { audio("a$it", it, aclip("c$it", 0, 10 * SEC)) }.toTypedArray()
        val rig = rig("m" to found(media(uri = "m", hasVideo = false, durationUs = 5 * SEC)))
        val plan = rig.planner.addAudio(project(emptyList(), *busy), "m", 5 * SEC)

        assertNull(plan.command)
        assertEquals(Rejection.LayerLimit(TrackType.AUDIO, 6), plan.rejection)
    }

    @Test
    fun audioIsShortenedToTheCapToo(): Unit = runBlocking {
        val p = longMain(3590 * SEC)
        val rig = rig("m" to found(media(uri = "m", hasVideo = false, durationUs = 20 * SEC)))
        val plan = rig.planner.addAudio(p, "m", 3595 * SEC)

        val clip = plan.clipStep().clip
        assertEquals(5 * SEC, clip.durationUs)
        assertEquals(5 * SEC, clip.sourceOutUs)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = 3615 * SEC, currentUs = 3595 * SEC), plan.rejection)
        assertTrue(TimelineEditor(p).execute(plan.command!!) is EditOutcome.Applied)

        val none = rig.planner.addAudio(p, "m", CAP_US - 10_000L)
        assertNull(none.command)
        assertTrue(none.rejection is Rejection.DurationCapExceeded)
    }

    // ---- addText ------------------------------------------------------------------------------------------

    @Test
    fun aTitleIsThreeSecondsLongOnANewTextLayer() {
        val p = project(listOf(vclip("a", 0, 30 * SEC)))
        val plan = rig().planner.addText(p, 1 * SEC)

        assertEquals("Add text", plan.command!!.label)
        val addTrack = plan.steps()[0] as AddTrack
        val addClip = plan.steps()[1] as AddClip
        assertEquals("id1" to TrackType.TEXT, addTrack.trackId to addTrack.type)
        assertEquals("id1", addClip.trackId)
        assertEquals(listOf("id2"), plan.addedClipIds)
        assertEquals(1 * SEC, plan.firstStartUs)
        assertNull(plan.rejection)

        val clip = addClip.clip
        assertNull(clip.media)
        assertEquals(TextContent(), clip.text)
        assertEquals("Your text", clip.label)
        assertEquals(1 * SEC, clip.startInTimelineUs)
        assertEquals(0L to 3 * SEC, clip.sourceInUs to clip.sourceOutUs)
        assertEquals(3 * SEC, clip.durationUs)

        val after = p.ok(plan.command!!)
        assertEquals(TrackType.TEXT, after.track("id1")!!.type)
        assertEquals(StudioLimits.TEXT_Z_BASE, after.track("id1")!!.zIndex)
    }

    @Test
    fun theTopmostFreeTextLayerIsReused() {
        val bothFree = project(emptyList(), titles("lo", 1000), titles("hi", 1001))
        val first = rig().planner.addText(bothFree, 0L)
        assertEquals(listOf("hi"), first.steps().map { (it as AddClip).trackId })

        val topBusy = project(emptyList(), titles("lo", 1000), titles("hi", 1001, tclip("x", 0, 3 * SEC)))
        val second = rig().planner.addText(topBusy, 1 * SEC)
        assertEquals(listOf("lo"), second.steps().map { (it as AddClip).trackId })
        assertEquals("Add text", second.command!!.label)
    }

    @Test
    fun hiddenOrLockedTextLayersAreNotReused() {
        val p = project(emptyList(), titles("hi", 1001, hidden = true), titles("lo", 1000, locked = true))
        val plan = rig().planner.addText(p, 0L)
        assertEquals(listOf("AddTrack", "AddClip"), plan.steps().map { it::class.simpleName })
        assertEquals("id1", (plan.steps()[1] as AddClip).trackId)
    }

    @Test
    fun noTitleIsPlannedOnceAllFourTextLayersAreBusy() {
        val busy = (0..3).map { titles("t$it", 1000 + it, tclip("x$it", 0, 3 * SEC)) }.toTypedArray()
        val plan = rig().planner.addText(project(emptyList(), *busy), 1 * SEC)

        assertNull(plan.command)
        assertEquals(Rejection.LayerLimit(TrackType.TEXT, 4), plan.rejection)
    }

    @Test
    fun aTitleNearTheCapIsShortenedAndWhenNothingFitsItIsRefused() {
        val near = rig().planner.addText(project(), CAP_US - 1 * SEC)
        assertEquals(1 * SEC, near.clipStep().clip.durationUs)
        assertEquals(
            Rejection.DurationCapExceeded(attemptedUs = CAP_US + 2 * SEC, currentUs = CAP_US - 1 * SEC),
            near.rejection,
        )
        assertTrue(TimelineEditor(project()).execute(near.command!!) is EditOutcome.Applied)

        val tooLate = CAP_US - 50_000L
        val none = rig().planner.addText(project(), tooLate)
        assertNull(none.command)
        assertEquals(Rejection.DurationCapExceeded(attemptedUs = tooLate + 3 * SEC, currentUs = tooLate), none.rejection)
    }

    // ---- extractAudio -------------------------------------------------------------------------------------

    @Test
    fun extractingCreatesTheAudioLaneAndMutesTheOriginalInOneUndoStep() {
        val p = project(listOf(vclip("v0", 0, 2 * SEC), vclip("v", 2 * SEC, 6 * SEC)))
        val plan = rig().planner.extractAudio(p, "v")

        assertEquals("Extract audio", plan.command!!.label)
        val addTrack = plan.steps()[0] as AddTrack
        val extract = plan.steps()[1] as ExtractAudio
        assertEquals("id1" to TrackType.AUDIO, addTrack.trackId to addTrack.type)
        assertEquals(Triple("v", "id2", "id1"), Triple(extract.clipId, extract.newClipId, extract.audioTrackId))
        assertEquals(listOf("id2"), plan.addedClipIds)
        assertEquals(2 * SEC, plan.firstStartUs)

        val after = p.ok(plan.command!!)
        assertEquals(listOf("id2"), after.clipIds("id1"))
        assertEquals(2 * SEC, after.clip("id2")!!.startInTimelineUs)
        assertTrue(after.clip("v")!!.muted)

        val editor = TimelineEditor(p)
        assertTrue(editor.execute(plan.command!!) is EditOutcome.Applied)
        editor.undo()
        assertEquals(p, editor.project)
    }

    @Test
    fun aFreeAudioLaneIsReusedForTheExtractionAndABusyOneIsNot() {
        val free = project(listOf(vclip("v", 0, 6 * SEC)), audio("au", 0, aclip("x", 8 * SEC, 4 * SEC)))
        val reused = rig().planner.extractAudio(free, "v")
        val step = reused.steps().single() as ExtractAudio
        assertEquals(Triple("v", "id1", "au"), Triple(step.clipId, step.newClipId, step.audioTrackId))
        assertEquals(listOf("id1"), reused.addedClipIds)

        val busy = project(listOf(vclip("v", 0, 6 * SEC)), audio("au", 0, aclip("x", 2 * SEC, 4 * SEC)))
        val fresh = rig().planner.extractAudio(busy, "v")
        assertEquals(listOf("AddTrack", "ExtractAudio"), fresh.steps().map { it::class.simpleName })
        assertEquals("id1", (fresh.steps()[1] as ExtractAudio).audioTrackId)
    }

    @Test
    fun extractionRefusesWhatHasNoAudioToExtract() {
        val p = project(
            listOf(vclip("silent", 0, 4 * SEC, media = media(hasAudio = false)), vclip("v", 4 * SEC, 4 * SEC)),
            overlay("lo", 1, vclip("ovl", 0, 4 * SEC), locked = true),
            audio("au", 0, aclip("song", 0, 4 * SEC)),
            titles("tt", 1000, tclip("t", 0, 3 * SEC)),
        )
        val planner = rig().planner
        val onlyVideo = Rejection.InvalidArgument("Only video clips have audio to extract.")

        assertEquals(Rejection.ClipNotFound("nope"), planner.extractAudio(p, "nope").rejection)
        assertEquals(Rejection.TrackLocked("Overlay 1"), planner.extractAudio(p, "ovl").rejection)
        assertEquals(onlyVideo, planner.extractAudio(p, "song").rejection)
        assertEquals(onlyVideo, planner.extractAudio(p, "t").rejection)
        assertEquals(
            Rejection.InvalidArgument("This video has no audio to extract."),
            planner.extractAudio(p, "silent").rejection,
        )
        assertNull(planner.extractAudio(p, "silent").command)
        assertNull(planner.extractAudio(p, "v").rejection)
    }

    @Test
    fun noExtractionIsPlannedWhenSixAudioLanesAreAllBusy() {
        val busy = (0..5).map { audio("a$it", it, aclip("c$it", 0, 10 * SEC)) }.toTypedArray()
        val plan = rig().planner.extractAudio(project(listOf(vclip("v", 0, 6 * SEC)), *busy), "v")

        assertNull(plan.command)
        assertEquals(Rejection.LayerLimit(TrackType.AUDIO, 6), plan.rejection)
    }
}
