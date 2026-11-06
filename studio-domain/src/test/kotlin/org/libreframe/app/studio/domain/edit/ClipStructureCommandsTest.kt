package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.aclip
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.clipIds
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Transform

class ClipStructureCommandsTest {
    private val main = Project.MAIN_TRACK_ID
    private val m30 = media(durationUs = 30 * SEC)

    private fun Project.start(clipId: String) = clip(clipId)!!.startInTimelineUs

    private fun assertGapless(project: Project) {
        var cursor = 0L
        for (clip in project.track(main)!!.clips) {
            assertEquals("${clip.id} should start where the previous clip ends", cursor, clip.startInTimelineUs)
            cursor = clip.endInTimelineUs
        }
    }

    // ---- AddClip ------------------------------------------------------------------------------------------

    @Test
    fun addingToTheMainTrackAppendsAndPacksGaplessly() {
        val after = project(listOf(vclip("a", 0, 10 * SEC))).ok(AddClip(main, vclip("b", 99 * SEC, 5 * SEC)))
        assertEquals(listOf("a", "b"), after.clipIds(main))
        assertEquals(10 * SEC, after.start("b"))
        assertGapless(after)
    }

    @Test
    fun anIndexInsertsAndOutOfRangeIndicesAreCoerced() {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)))
        val expected = mapOf(0 to listOf("n", "a", "b"), 1 to listOf("a", "n", "b"), 99 to listOf("a", "b", "n"), -5 to listOf("n", "a", "b"))
        for ((index, ids) in expected) {
            val after = p.ok(AddClip(main, vclip("n", 0, 5 * SEC), index))
            assertEquals("index $index", ids, after.clipIds(main))
            assertGapless(after)
        }
    }

    @Test
    fun aFreeTrackKeepsTheClipWhereItWasPlacedAndStaysSorted() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 8 * SEC, 4 * SEC)))
        val after = p.ok(AddClip("t", vclip("o2", 2 * SEC, 3 * SEC)))
        assertEquals(listOf("o2", "o1"), after.clipIds("t"))
        assertEquals(2 * SEC, after.start("o2"))
    }

    @Test
    fun touchingClipsOnAFreeTrackAreNotAnOverlap() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 0, 4 * SEC)))
        assertEquals(listOf("o1", "o2"), p.ok(AddClip("t", vclip("o2", 4 * SEC, 3 * SEC))).clipIds("t"))
    }

    @Test
    fun overlappingClipsOnAFreeTrackAreRejected() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 2 * SEC, 4 * SEC)))
        for (start in listOf(0L, 1 * SEC + 1L, 3 * SEC, 5 * SEC)) {
            assertTrue("start $start", p.rejection(AddClip("t", vclip("n", start, 3 * SEC))) is Rejection.Overlap)
        }
        assertTrue(p.rejection(AddClip("t", vclip("n", 3 * SEC, 1 * SEC))) is Rejection.Overlap)
    }

    @Test
    fun aNegativeStartOnAFreeTrackIsRejected() {
        val p = project(emptyList(), overlay("t", 1))
        assertTrue(p.rejection(AddClip("t", vclip("n", -1L, 3 * SEC))) is Rejection.InvalidArgument)
    }

    @Test
    fun clipsMustMatchTheTypeOfTheirTrack() {
        val p = project(emptyList(), overlay("o", 1), titles("tt", 1000), audio("au", 0))
        assertTrue(p.rejection(AddClip(main, tclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("o", tclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("au", tclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("tt", vclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip(main, aclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("o", aclip("x", 0, 3 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("au", vclip("x", 0, 3 * SEC, media = media(hasAudio = false)))) is Rejection.TrackTypeMismatch)
    }

    @Test
    fun theMatchingTracksAcceptEveryKindOfClip() {
        val p = project(emptyList(), overlay("o", 1), titles("tt", 1000), audio("au", 0))
        assertEquals(listOf("x"), p.ok(AddClip(main, vclip("x", 0, 3 * SEC))).clipIds(main))
        assertEquals(listOf("x"), p.ok(AddClip("o", vclip("x", 0, 3 * SEC))).clipIds("o"))
        assertEquals(listOf("x"), p.ok(AddClip("tt", tclip("x", 0, 3 * SEC))).clipIds("tt"))
        assertEquals(listOf("x"), p.ok(AddClip("au", aclip("x", 0, 3 * SEC))).clipIds("au"))
        assertEquals(listOf("x"), p.ok(AddClip("au", vclip("x", 0, 3 * SEC))).clipIds("au"))
    }

    @Test
    fun theSourceRangeMustFitTheMedia() {
        val p = project()
        assertTrue(p.rejection(AddClip(main, Clip("x", m30, 0, 28 * SEC, 33 * SEC))) is Rejection.OutOfSourceRange)
        assertTrue(p.rejection(AddClip(main, Clip("x", m30, 0, -1L, 5 * SEC))) is Rejection.OutOfSourceRange)
        assertTrue(p.rejection(AddClip(main, Clip("x", m30, 0, 5 * SEC, 5 * SEC))) is Rejection.OutOfSourceRange)
        assertTrue(p.ok(AddClip(main, Clip("x", m30, 0, 25 * SEC, 30 * SEC))).clip("x") != null)
    }

    @Test
    fun speedMustBeWithinTheSupportedRange() {
        val p = project()
        for (speed in listOf(0.1f, 5f, Float.NaN, 0f)) {
            assertTrue("speed $speed", p.rejection(AddClip(main, Clip("x", m30, 0, 0, 4 * SEC, speed))) is Rejection.InvalidArgument)
        }
        assertTrue(p.ok(AddClip(main, Clip("x", m30, 0, 0, 4 * SEC, 4f))).clip("x") != null)
    }

    @Test
    fun idsMustBeUniqueAndTracksUnlockedAndKnown() {
        val p = project(listOf(vclip("a", 0, 5 * SEC)), overlay("l", 1, locked = true))
        assertTrue(p.rejection(AddClip(main, vclip("a", 0, 5 * SEC))) is Rejection.InvalidArgument)
        assertEquals(Rejection.TrackLocked("Overlay 1"), p.rejection(AddClip("l", vclip("n", 0, 5 * SEC))))
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(AddClip("nope", vclip("n", 0, 5 * SEC))))
    }

    @Test
    fun aTextClipIsNormalisedWhenAdded() {
        val p = project(emptyList(), titles("tt", 1000))
        val raw = Clip("t", null, 1 * SEC, 500_000L, 3_500_000L, text = TextContent())
        val added = p.ok(AddClip("tt", raw)).clip("t")!!
        assertEquals(0L, added.sourceInUs)
        assertEquals(3 * SEC, added.sourceOutUs)
        assertEquals(1 * SEC, added.startInTimelineUs)
    }

    @Test
    fun fadesThatDoNotFitAreShortenedWhenAdded() {
        val faded = vclip("n", 0, 5 * SEC).copy(fadeInUs = 4 * SEC, fadeOutUs = 4 * SEC)
        val added = project().ok(AddClip(main, faded)).clip("n")!!
        assertEquals(4 * SEC, added.fadeInUs)
        assertEquals(1 * SEC, added.fadeOutUs)
    }

    // ---- DeleteClip ---------------------------------------------------------------------------------------

    @Test
    fun deletingFromTheMainTrackClosesTheGap() {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 5 * SEC), vclip("c", 15 * SEC, 5 * SEC)))
        val after = p.ok(DeleteClip("b"))
        assertEquals(listOf("a", "c"), after.clipIds(main))
        assertEquals(10 * SEC, after.start("c"))
        assertGapless(after)
    }

    @Test
    fun deletingFromAFreeTrackLeavesTheOtherClipsWhereTheyAre() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 0, 4 * SEC), vclip("o2", 6 * SEC, 4 * SEC), vclip("o3", 12 * SEC, 4 * SEC)))
        val after = p.ok(DeleteClip("o2"))
        assertEquals(listOf("o1", "o3"), after.clipIds("t"))
        assertEquals(12 * SEC, after.start("o3"))
        assertNull(after.clip("o2"))
    }

    @Test
    fun deletingFromALockedTrackOrAMissingClipIsRejected() {
        val p = project(emptyList(), overlay("l", 1, vclip("o", 0, 4 * SEC), locked = true))
        assertEquals(Rejection.TrackLocked("Overlay 1"), p.rejection(DeleteClip("o")))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(DeleteClip("nope")))
    }

    // ---- MoveClip -----------------------------------------------------------------------------------------

    private fun moveFixture(): Project = project(
        listOf(vclip("m", 0, 10 * SEC)),
        overlay("t1", 1, vclip("o1", 0, 4 * SEC), vclip("o2", 10 * SEC, 4 * SEC)),
        overlay("t2", 2, vclip("p1", 5 * SEC, 4 * SEC)),
        overlay("tl", 3, locked = true),
        audio("au", 0),
    )

    @Test
    fun aClipMovesWithinItsTrackIgnoringItself() {
        val p = moveFixture()
        assertEquals(6 * SEC, p.ok(MoveClip("o1", "t1", 6 * SEC)).start("o1"))
        assertEquals(1 * SEC, p.ok(MoveClip("o1", "t1", 1 * SEC)).start("o1"))
        assertTrue(p.rejection(MoveClip("o1", "t1", 8 * SEC)) is Rejection.Overlap)
        assertEquals(listOf("o1", "o2"), p.ok(MoveClip("o1", "t1", 6 * SEC)).clipIds("t1"))
        assertEquals(listOf("o2", "o1"), p.ok(MoveClip("o1", "t1", 20 * SEC)).clipIds("t1"))
    }

    @Test
    fun aClipMovesToAnotherTrackOfTheSameType() {
        val p = moveFixture()
        val after = p.ok(MoveClip("o1", "t2", 0))
        assertEquals(listOf("o2"), after.clipIds("t1"))
        assertEquals(listOf("o1", "p1"), after.clipIds("t2"))
        assertTrue(p.rejection(MoveClip("o1", "t2", 3 * SEC)) is Rejection.Overlap)
    }

    @Test
    fun movingToTheSamePlaceChangesNothing() {
        val p = moveFixture()
        assertEquals(p, p.ok(MoveClip("o1", "t1", 0)))
    }

    @Test
    fun movesAreCheckedAgainstTheTrackTheyComeFromAndGoTo() {
        val p = moveFixture()
        assertTrue(p.rejection(MoveClip("m", "t1", 0)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(MoveClip("o1", "t1", -1L)) is Rejection.InvalidArgument)
        assertEquals(Rejection.TrackLocked("Overlay 3"), p.rejection(MoveClip("o1", "tl", 0)))
        assertTrue(p.rejection(MoveClip("o1", "au", 0)) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(MoveClip("o1", main, 0)) is Rejection.TrackTypeMismatch)
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(MoveClip("o1", "nope", 0)))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(MoveClip("nope", "t1", 0)))
        val locked = project(emptyList(), overlay("l", 1, vclip("o", 0, 4 * SEC), locked = true), overlay("t", 2))
        assertEquals(Rejection.TrackLocked("Overlay 1"), locked.rejection(MoveClip("o", "t", 0)))
    }

    // ---- ReorderMainClip ----------------------------------------------------------------------------------

    private fun threeClips(): Project = project(
        listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 20 * SEC), vclip("c", 30 * SEC, 5 * SEC)),
    )

    @Test
    fun reorderingRepacksTheMainTrack() {
        val p = threeClips()
        val toEnd = p.ok(ReorderMainClip("a", 2))
        assertEquals(listOf("b", "c", "a"), toEnd.clipIds(main))
        assertEquals(listOf(0L, 20 * SEC, 25 * SEC), listOf("b", "c", "a").map { toEnd.start(it) })
        assertGapless(toEnd)

        val toStart = p.ok(ReorderMainClip("c", 0))
        assertEquals(listOf("c", "a", "b"), toStart.clipIds(main))
        assertGapless(toStart)
    }

    @Test
    fun theTargetIndexCountsAfterTheClipIsRemovedAndIsCoerced() {
        val p = threeClips()
        assertEquals(listOf("a", "c", "b"), p.ok(ReorderMainClip("b", 99)).clipIds(main))
        assertEquals(listOf("b", "a", "c"), p.ok(ReorderMainClip("b", -4)).clipIds(main))
        assertEquals(p, p.ok(ReorderMainClip("b", 1)))
    }

    @Test
    fun onlyMainTrackClipsCanBeReordered() {
        val p = project(emptyList(), overlay("t", 1, vclip("o", 0, 4 * SEC)))
        assertTrue(p.rejection(ReorderMainClip("o", 0)) is Rejection.InvalidArgument)
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(ReorderMainClip("nope", 0)))
    }

    // ---- DuplicateClip ------------------------------------------------------------------------------------

    @Test
    fun duplicatingOnTheMainTrackInsertsTheCopyRightAfterTheOriginal() {
        val original = vclip("a", 0, 10 * SEC, srcInUs = 2 * SEC, media = m30).copy(volume = 0.5f, label = "Beach")
        val p = project(listOf(original, vclip("b", 10 * SEC, 5 * SEC)))
        val after = p.ok(DuplicateClip("a", "a2"))

        assertEquals(listOf("a", "a2", "b"), after.clipIds(main))
        assertEquals(10 * SEC, after.start("a2"))
        assertEquals(20 * SEC, after.start("b"))
        assertEquals(original.copy(id = "a2", startInTimelineUs = 10 * SEC), after.clip("a2"))
        assertGapless(after)
    }

    @Test
    fun duplicatingOnAFreeTrackNeedsRoomRightAfterTheOriginal() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 0, 4 * SEC), vclip("o2", 6 * SEC, 4 * SEC)))
        assertTrue(p.rejection(DuplicateClip("o1", "x")) is Rejection.Overlap)
        val roomy = project(emptyList(), overlay("t", 1, vclip("o1", 0, 4 * SEC), vclip("o2", 8 * SEC, 4 * SEC)))
        val after = roomy.ok(DuplicateClip("o1", "x"))
        assertEquals(4 * SEC, after.start("x"))
        assertEquals(listOf("o1", "x", "o2"), after.clipIds("t"))
        assertEquals(12 * SEC, roomy.ok(DuplicateClip("o2", "y")).start("y"))
    }

    @Test
    fun duplicateIdsAndLockedTracksAreRejected() {
        val p = project(listOf(vclip("a", 0, 5 * SEC)), overlay("l", 1, vclip("o", 0, 4 * SEC), locked = true))
        assertTrue(p.rejection(DuplicateClip("a", "o")) is Rejection.InvalidArgument)
        assertEquals(Rejection.TrackLocked("Overlay 1"), p.rejection(DuplicateClip("o", "x")))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(DuplicateClip("nope", "x")))
    }

    // ---- ExtractAudio -------------------------------------------------------------------------------------

    private fun richVideo(): Clip = vclip("v", 0, 6 * SEC, srcInUs = 1 * SEC, speed = 2f, media = m30).copy(
        volume = 1.5f,
        fadeInUs = 1 * SEC,
        fadeOutUs = 1 * SEC,
        label = "Beach",
        transform = Transform(scale = 0.5f),
        effects = ClipEffects(adjustments = ColorAdjustments(brightness = 0.3f)),
    )

    @Test
    fun extractingCreatesAnAudioClipAndMutesTheOriginal() {
        val v = richVideo()
        val p = project(listOf(v, vclip("w", 6 * SEC, 4 * SEC)), audio("a", 0))
        val after = p.ok(ExtractAudio("v", "va", "a"))

        val extracted = after.clip("va")!!
        assertEquals(listOf("va"), after.clipIds("a"))
        assertEquals(v.media, extracted.media)
        assertEquals(v.startInTimelineUs, extracted.startInTimelineUs)
        assertEquals(v.sourceInUs to v.sourceOutUs, extracted.sourceInUs to extracted.sourceOutUs)
        assertEquals(v.speed, extracted.speed, 0f)
        assertEquals(v.volume, extracted.volume, 0f)
        assertEquals(v.fadeInUs to v.fadeOutUs, extracted.fadeInUs to extracted.fadeOutUs)
        assertFalse(extracted.muted)
        assertEquals(Transform(), extracted.transform)
        assertEquals(ClipEffects(), extracted.effects)
        assertEquals(BlendMode.NORMAL, extracted.blendMode)
        assertEquals("Beach", extracted.label)

        assertEquals(v.copy(muted = true), after.clip("v"))
        assertEquals(p.clip("w"), after.clip("w"))
        assertEquals(v.durationUs, extracted.durationUs)
    }

    @Test
    fun anAlreadyMutedVideoGivesAnAudibleExtractedClip() {
        val p = project(listOf(richVideo().copy(muted = true)), audio("a", 0))
        assertFalse(p.ok(ExtractAudio("v", "va", "a")).clip("va")!!.muted)
    }

    @Test
    fun extractionWorksFromOverlayClipsToo() {
        val p = project(emptyList(), overlay("o", 1, vclip("ov", 3 * SEC, 4 * SEC)), audio("a", 0))
        val after = p.ok(ExtractAudio("ov", "va", "a"))
        assertEquals(3 * SEC, after.start("va"))
        assertTrue(after.clip("ov")!!.muted)
    }

    @Test
    fun aBlankLabelFallsBackToTheFileName() {
        val p = project(listOf(vclip("v", 0, 4 * SEC).copy(label = "")), audio("a", 0))
        assertEquals("clip.mp4", p.ok(ExtractAudio("v", "va", "a")).clip("va")!!.label)
    }

    @Test
    fun extractionNeedsAVideoClipWithSound() {
        val p = project(
            listOf(vclip("silent", 0, 4 * SEC, media = media(hasAudio = false)), vclip("v", 4 * SEC, 4 * SEC)),
            audio("a", 0, aclip("song", 0, 4 * SEC)),
            titles("tt", 1000, tclip("t", 0, 3 * SEC)),
        )
        assertTrue(p.rejection(ExtractAudio("silent", "x", "a")) is Rejection.InvalidArgument)
        assertTrue(p.rejection(ExtractAudio("song", "x", "a")) is Rejection.InvalidArgument)
        assertTrue(p.rejection(ExtractAudio("t", "x", "a")) is Rejection.InvalidArgument)
        assertTrue(p.rejection(ExtractAudio("v", "song", "a")) is Rejection.InvalidArgument)
    }

    @Test
    fun theTargetMustBeAFreeUnlockedAudioTrack() {
        val p = project(
            listOf(vclip("v", 0, 4 * SEC)),
            audio("a", 0, aclip("busy", 2 * SEC, 4 * SEC)),
            audio("l", 1, locked = true),
            overlay("o", 1),
        )
        assertTrue(p.rejection(ExtractAudio("v", "x", "a")) is Rejection.Overlap)
        assertEquals(Rejection.TrackLocked("Audio 2"), p.rejection(ExtractAudio("v", "x", "l")))
        assertTrue(p.rejection(ExtractAudio("v", "x", "o")) is Rejection.TrackTypeMismatch)
        assertEquals(Rejection.TrackNotFound("nope"), p.rejection(ExtractAudio("v", "x", "nope")))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(ExtractAudio("nope", "x", "a")))
    }

    @Test
    fun theSourceTrackMustBeUnlocked() {
        val p = project(emptyList(), overlay("l", 1, vclip("ov", 0, 4 * SEC), locked = true), audio("a", 0))
        assertEquals(Rejection.TrackLocked("Overlay 1"), p.rejection(ExtractAudio("ov", "x", "a")))
    }
}
