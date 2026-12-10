package org.libreframe.app.studio.domain.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.aclip
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType

class ClipPropertyCommandsTest {
    @Test
    fun videoStylesAreStoredAtomicallyWithExistingColorAndUndoRedo() {
        val p = base()
        val effects = ClipEffects(
            adjustments = ColorAdjustments(contrast = 0.2f),
            filter = FilterSelection("vivid", 0.5f),
            videoEffect = VideoEffectSelection(VideoEffectType.BLUR_FOCUS, 0.6f),
        )
        val editor = TimelineEditor(p)
        assertTrue(editor.execute(SetClipEffects("a", effects)) is EditOutcome.Applied)
        assertEquals(effects, editor.project.clip("a")!!.effects)
        editor.undo()
        assertEquals(p, editor.project)
        editor.redo()
        assertEquals(effects, editor.project.clip("a")!!.effects)
        for (bad in listOf(effects.videoEffect.copy(version = 99), effects.videoEffect.copy(intensity = Float.NaN))) {
            assertTrue(editor.execute(SetClipEffects("a", effects.copy(videoEffect = bad))) is EditOutcome.Rejected)
            assertEquals(effects, editor.project.clip("a")!!.effects)
        }
    }

    private fun base(): Project = project(
        listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)),
        overlay("o", 1, vclip("ov", 0, 5 * SEC)),
        titles("tt", 1000, tclip("t", 0, 3 * SEC)),
        audio("au", 0, aclip("ac", 0, 4 * SEC)),
    )

    private fun lockedBase(): Project = project(emptyList(), overlay("l", 1, vclip("lc", 0, 5 * SEC), locked = true))

    // ---- SetClipTransform ---------------------------------------------------------------------------------

    @Test
    fun aTransformIsStoredAndOutOfRangeValuesAreClamped() {
        val wild = Transform(
            x = 0.2f, y = -0.3f, scale = 100f, rotationDegrees = 45f, opacity = 3f, flipHorizontal = true,
            crop = CropRect(-0.5f, 0.1f, 1.5f, 0.9f),
        )
        val stored = base().ok(SetClipTransform("ov", wild)).clip("ov")!!.transform
        assertEquals(0.2f, stored.x, 0f)
        assertEquals(-0.3f, stored.y, 0f)
        assertEquals(Transform.MAX_SCALE, stored.scale, 0f)
        assertEquals(45f, stored.rotationDegrees, 0f)
        assertEquals(1f, stored.opacity, 0f)
        assertTrue(stored.flipHorizontal)
        assertEquals(CropRect(0f, 0.1f, 1f, 0.9f), stored.crop)

        val tiny = base().ok(SetClipTransform("ov", Transform(scale = 0.01f, opacity = -1f))).clip("ov")!!.transform
        assertEquals(Transform.MIN_SCALE, tiny.scale, 0f)
        assertEquals(0f, tiny.opacity, 0f)
    }

    @Test
    fun anEmptyCropOrNonFiniteNumbersAreRejected() {
        val p = base()
        val bad = listOf(
            Transform(crop = CropRect(left = 0.6f, right = 0.4f)),
            Transform(crop = CropRect(top = 0.5f, bottom = 0.5f)),
            Transform(x = Float.NaN),
            Transform(rotationDegrees = Float.POSITIVE_INFINITY),
            Transform(scale = Float.NaN),
            Transform(crop = CropRect(left = Float.NaN)),
        )
        for (transform in bad) {
            assertTrue("$transform", p.rejection(SetClipTransform("ov", transform)) is Rejection.InvalidArgument)
        }
    }

    @Test
    fun picturesCanBeTransformedButAudioCannot() {
        val p = base()
        val t = Transform(x = 0.1f)
        assertEquals(t, p.ok(SetClipTransform("a", t)).clip("a")!!.transform)
        assertEquals(t, p.ok(SetClipTransform("t", t)).clip("t")!!.transform)
        assertTrue(p.rejection(SetClipTransform("ac", t)) is Rejection.InvalidArgument)
    }

    @Test
    fun propertyCommandsRefuseLockedTracksAndMissingClips() {
        val p = lockedBase()
        val locked = Rejection.TrackLocked("Overlay 1")
        assertEquals(locked, p.rejection(SetClipTransform("lc", Transform())))
        assertEquals(locked, p.rejection(SetClipVolume("lc", 1f)))
        assertEquals(locked, p.rejection(SetClipFades("lc", 0, 0)))
        assertEquals(locked, p.rejection(SetClipMuted("lc", true)))
        assertEquals(locked, p.rejection(SetClipSpeed("lc", 2f)))
        assertEquals(locked, p.rejection(SetClipEffects("lc", ClipEffects())))
        assertEquals(locked, p.rejection(SetClipBlendMode("lc", BlendMode.NORMAL)))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(SetClipVolume("nope", 1f)))
        assertEquals(Rejection.ClipNotFound("nope"), p.rejection(SetTextContent("nope", TextContent())))
    }

    // ---- SetClipVolume / SetClipMuted ---------------------------------------------------------------------

    @Test
    fun clipVolumeIsClampedToZeroThroughTwo() {
        val p = base()
        assertEquals(0.5f, p.ok(SetClipVolume("a", 0.5f)).clip("a")!!.volume, 0f)
        assertEquals(StudioLimits.MAX_VOLUME, p.ok(SetClipVolume("a", 3f)).clip("a")!!.volume, 0f)
        assertEquals(0f, p.ok(SetClipVolume("ac", -1f)).clip("ac")!!.volume, 0f)
        assertTrue(p.rejection(SetClipVolume("a", Float.NaN)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetClipVolume("a", Float.NEGATIVE_INFINITY)) is Rejection.InvalidArgument)
    }

    @Test
    fun muteAndUnmuteCarryTheirOwnLabels() {
        val p = base()
        assertEquals("Mute clip", SetClipMuted("a", true).label)
        assertEquals("Unmute clip", SetClipMuted("a", false).label)
        val muted = p.ok(SetClipMuted("a", true))
        assertTrue(muted.clip("a")!!.muted)
        assertFalse(muted.ok(SetClipMuted("a", false)).clip("a")!!.muted)
    }

    // ---- SetClipFades -------------------------------------------------------------------------------------

    private fun fadedClip(): Project =
        project(listOf(vclip("a", 0, 10 * SEC).copy(fadeInUs = 3 * SEC, fadeOutUs = 3 * SEC)))

    @Test
    fun fadesAreStoredAndNeverNegative() {
        val p = fadedClip()
        val after = p.ok(SetClipFades("a", 1 * SEC, 2 * SEC)).clip("a")!!
        assertEquals(1 * SEC to 2 * SEC, after.fadeInUs to after.fadeOutUs)
        val cleared = p.ok(SetClipFades("a", -5L, -1L)).clip("a")!!
        assertEquals(0L to 0L, cleared.fadeInUs to cleared.fadeOutUs)
    }

    @Test
    fun theFadeBeingDraggedGivesWayToTheOneThatWasNotTouched() {
        val p = fadedClip()
        val dragIn = p.ok(SetClipFades("a", 8 * SEC, 3 * SEC)).clip("a")!!
        assertEquals(7 * SEC to 3 * SEC, dragIn.fadeInUs to dragIn.fadeOutUs)
        val dragOut = p.ok(SetClipFades("a", 3 * SEC, 9 * SEC)).clip("a")!!
        assertEquals(3 * SEC to 7 * SEC, dragOut.fadeInUs to dragOut.fadeOutUs)
    }

    @Test
    fun whenBothFadesChangeTheFadeInHasPriority() {
        val both = fadedClip().ok(SetClipFades("a", 8 * SEC, 8 * SEC)).clip("a")!!
        assertEquals(8 * SEC to 2 * SEC, both.fadeInUs to both.fadeOutUs)
        val huge = fadedClip().ok(SetClipFades("a", 20 * SEC, 0)).clip("a")!!
        assertEquals(10 * SEC to 0L, huge.fadeInUs to huge.fadeOutUs)
    }

    @Test
    fun theSameFadesChangeNothing() {
        val p = fadedClip()
        assertEquals(p, p.ok(SetClipFades("a", 3 * SEC, 3 * SEC)))
    }

    // ---- SetClipSpeed -------------------------------------------------------------------------------------

    @Test
    fun speedingUpTheMainTrackRipplesTheClipsAfterIt() {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)))
        val after = p.ok(SetClipSpeed("a", 2f))
        val a = after.clip("a")!!
        assertEquals(5 * SEC, a.durationUs)
        assertEquals(p.clip("a")!!.sourceInUs to p.clip("a")!!.sourceOutUs, a.sourceInUs to a.sourceOutUs)
        assertEquals(5 * SEC, after.clip("b")!!.startInTimelineUs)
        assertEquals(2f, a.speed, 0f)
    }

    @Test
    fun slowingDownTheMainTrackPushesTheClipsAfterItLater() {
        val p = project(listOf(vclip("a", 0, 10 * SEC), vclip("b", 10 * SEC, 10 * SEC)))
        val after = p.ok(SetClipSpeed("a", 0.5f))
        assertEquals(20 * SEC, after.clip("a")!!.durationUs)
        assertEquals(20 * SEC, after.clip("b")!!.startInTimelineUs)
    }

    @Test
    fun fadesAreClampedNotScaledWhenTheClipGetsShorter() {
        val p = project(listOf(vclip("a", 0, 10 * SEC).copy(fadeInUs = 3 * SEC, fadeOutUs = 3 * SEC)))
        val a = p.ok(SetClipSpeed("a", 2f)).clip("a")!!
        assertEquals(5 * SEC, a.durationUs)
        assertEquals(3 * SEC to 2 * SEC, a.fadeInUs to a.fadeOutUs)
    }

    @Test
    fun onAFreeTrackASlowdownThatReachesTheNextClipIsRejected() {
        val p = project(emptyList(), overlay("t", 1, vclip("o1", 0, 4 * SEC), vclip("o2", 5 * SEC, 4 * SEC)))
        assertTrue(p.rejection(SetClipSpeed("o1", 0.5f)) is Rejection.Overlap)
        assertEquals(5 * SEC, p.ok(SetClipSpeed("o1", 0.8f)).clip("o1")!!.endInTimelineUs)
        assertEquals(2 * SEC, p.ok(SetClipSpeed("o1", 2f)).clip("o1")!!.durationUs)
        assertEquals(5 * SEC, p.ok(SetClipSpeed("o1", 2f)).clip("o2")!!.startInTimelineUs)
    }

    @Test
    fun speedMustBeWithinTheSupportedRange() {
        val p = project(listOf(vclip("a", 0, 10 * SEC)))
        for (speed in listOf(0.2f, 4.5f, Float.NaN, Float.POSITIVE_INFINITY, 0f, -1f)) {
            assertTrue("speed $speed", p.rejection(SetClipSpeed("a", speed)) is Rejection.InvalidArgument)
        }
        assertEquals(2_500_000L, p.ok(SetClipSpeed("a", 4f)).clip("a")!!.durationUs)
        assertEquals(40 * SEC, p.ok(SetClipSpeed("a", 0.25f)).clip("a")!!.durationUs)
    }

    @Test
    fun theSameSpeedChangesNothingAndTextHasNoSpeed() {
        val p = base()
        assertEquals(p, p.ok(SetClipSpeed("a", 1f)))
        assertTrue(p.rejection(SetClipSpeed("t", 2f)) is Rejection.InvalidArgument)
    }

    @Test
    fun aSpeedThatWouldMakeTheClipShorterThanTheMinimumIsRejected() {
        val p = project(listOf(vclip("a", 0, 150_000L)))
        assertEquals(Rejection.MinDuration(StudioLimits.MIN_CLIP_DURATION_US), p.rejection(SetClipSpeed("a", 2f)))
    }

    // ---- SetClipEffects / SetClipBlendMode ----------------------------------------------------------------

    @Test
    fun effectsAreClampedAndKeepTheirFilter() {
        val wild = ClipEffects(ColorAdjustments(brightness = 5f, sharpness = -1f, vignette = 2f), FilterSelection("vivid", 3f))
        val stored = base().ok(SetClipEffects("a", wild)).clip("a")!!.effects
        assertEquals(1f, stored.adjustments.brightness, 0f)
        assertEquals(0f, stored.adjustments.sharpness, 0f)
        assertEquals(1f, stored.adjustments.vignette, 0f)
        assertEquals("vivid", stored.filter.presetId)
        assertEquals(1f, stored.filter.intensity, 0f)
    }

    @Test
    fun effectsRejectNonNumbersAndAudioClips() {
        val p = base()
        assertTrue(p.rejection(SetClipEffects("a", ClipEffects(ColorAdjustments(contrast = Float.NaN)))) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetClipEffects("a", ClipEffects(filter = FilterSelection("vivid", Float.POSITIVE_INFINITY)))) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetClipEffects("ac", ClipEffects())) is Rejection.InvalidArgument)
    }

    @Test
    fun onlyNormalBlendingIsAcceptedBecauseTheCompositorCannotRenderTheOthers() {
        val p = base()
        assertEquals(p, p.ok(SetClipBlendMode("a", BlendMode.NORMAL)))
        for (mode in listOf(BlendMode.SCREEN, BlendMode.MULTIPLY)) {
            val rejection = p.rejection(SetClipBlendMode("a", mode))
            assertEquals(Rejection.InvalidArgument("${mode.label} blending isn't supported yet."), rejection)
        }
        assertTrue(p.rejection(SetClipBlendMode("ac", BlendMode.NORMAL)) is Rejection.InvalidArgument)
    }

    // ---- SetTextContent -----------------------------------------------------------------------------------

    @Test
    fun textContentIsStoredAndTheChipLabelFollowsTheText() {
        val content = TextContent(text = "  Hello   world  ", bold = true, sizeFraction = 0.1f)
        val clip = base().ok(SetTextContent("t", content)).clip("t")!!
        assertEquals(content, clip.text)
        assertEquals("Hello world", clip.label)
    }

    @Test
    fun theChipLabelIsShortenedAndNeverBlank() {
        val p = base()
        assertEquals("abcdefghijklmnopqrstuvw\u2026", p.ok(SetTextContent("t", TextContent(text = "abcdefghijklmnopqrstuvwxyz0123"))).clip("t")!!.label)
        assertEquals("Text", p.ok(SetTextContent("t", TextContent(text = "  \n "))).clip("t")!!.label)
    }

    @Test
    fun onlyTitlesHaveTextAndTheStyleMustBeValid() {
        val p = base()
        assertTrue(p.rejection(SetTextContent("a", TextContent())) is Rejection.InvalidArgument)
        val bad = listOf(
            TextContent(sizeFraction = 0f),
            TextContent(sizeFraction = -0.1f),
            TextContent(sizeFraction = Float.NaN),
            TextContent(strokeWidthFraction = -0.01f),
            TextContent(strokeWidthFraction = Float.POSITIVE_INFINITY),
            TextContent(animationDurationUs = -1L),
        )
        for (content in bad) assertTrue("$content", p.rejection(SetTextContent("t", content)) is Rejection.InvalidArgument)
    }

    // ---- project ------------------------------------------------------------------------------------------

    @Test
    fun theCanvasAndBackgroundAreSetDirectly() {
        val p = base().ok(SetAspectRatio(AspectRatio.R9_16)).ok(SetBackgroundColor(0xFF123456.toInt()))
        assertEquals(AspectRatio.R9_16, p.aspectRatio)
        assertEquals(0xFF123456.toInt(), p.backgroundColorArgb)
        assertEquals(base().tracks, p.tracks)
    }

    @Test
    fun renamingTrimsAndBoundsTheName() {
        val p = base()
        assertEquals("My trip", p.ok(RenameProject("  My trip  ")).name)
        assertEquals(80, p.ok(RenameProject("x".repeat(100))).name.length)
        assertTrue(p.rejection(RenameProject("   ")) is Rejection.InvalidArgument)
        assertTrue(p.rejection(RenameProject("")) is Rejection.InvalidArgument)
    }

    @Test
    fun renamingNeverSplitsASurrogatePair() {
        val name = "a".repeat(79) + "\uD83D\uDE00"
        assertEquals("a".repeat(79), base().ok(RenameProject(name)).name)
    }

    // ---- CompositeCommand ---------------------------------------------------------------------------------

    @Test
    fun aCompositeRunsInOrderAndLaterCommandsSeeEarlierResults() {
        val p = project(listOf(vclip("a", 0, 10 * SEC)))
        val after = p.ok(CompositeCommand("Edit", listOf(SplitClip("a", 4 * SEC, "a2"), SetClipVolume("a2", 0.5f))))
        assertEquals(0.5f, after.clip("a2")!!.volume, 0f)
        assertEquals(1f, after.clip("a")!!.volume, 0f)
    }

    @Test
    fun aCompositeIsOneUndoStepWithItsOwnLabel() {
        val editor = TimelineEditor(project())
        val add = CompositeCommand(
            "Add overlay",
            listOf(AddTrack("t", TrackType.OVERLAY_VIDEO), AddClip("t", vclip("o", 0, 4 * SEC))),
        )
        assertTrue(editor.execute(add) is EditOutcome.Applied)
        assertEquals("Add overlay", editor.undoLabel)
        assertEquals(listOf("o"), editor.project.track("t")!!.clips.map { it.id })

        editor.undo()
        assertEquals(null, editor.project.track("t"))
        assertFalse(editor.canUndo)
    }

    @Test
    fun theFirstRejectionAbortsTheWholeComposite() {
        val p = project(listOf(vclip("a", 0, 10 * SEC)))
        val composite = CompositeCommand(
            "Edit",
            listOf(SetClipVolume("a", 0.5f), SplitClip("a", 0, "a2"), SetClipVolume("a", 0.1f)),
        )
        assertEquals(Rejection.SplitOutsideClip, p.rejection(composite))

        val editor = TimelineEditor(p)
        assertTrue(editor.execute(composite) is EditOutcome.Rejected)
        assertEquals(p, editor.project)
        assertFalse(editor.canUndo)
    }

    @Test
    fun anEmptyCompositeChangesNothingAndKeepsItsLabelAndMergeKey() {
        val p = base()
        val composite = CompositeCommand("Nothing", emptyList(), mergeKey = "k")
        assertEquals(p, p.ok(composite))
        assertEquals("Nothing", composite.label)
        assertEquals("k", composite.mergeKey)
    }
}
