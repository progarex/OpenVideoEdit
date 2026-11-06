package org.libreframe.app.studio.domain.usecase

import org.junit.Assert.assertEquals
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
import org.libreframe.app.studio.domain.edit.DuplicateClip
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.MoveClip
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.edit.SetClipSpeed
import org.libreframe.app.studio.domain.edit.SetGraphicContent
import org.libreframe.app.studio.domain.edit.SplitClip
import org.libreframe.app.studio.domain.edit.TimelineEditor
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.gclip
import org.libreframe.app.studio.domain.graphics
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.ok
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.picture
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.rejection
import org.libreframe.app.studio.domain.sticker
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip

class GraphicEditingTest {
    private fun planner() = MediaPlanner(FakeProbe(emptyMap()), SequentialIds())

    private fun EditPlan.clipStep(): AddClip = (command as CompositeCommand).commands.filterIsInstance<AddClip>().single()

    // ---- model ----------------------------------------------------------------------------------------------

    @Test
    fun everyBundledStickerIsValidAndIdsAreUnique() {
        assertEquals(CortoStickers.all.size, CortoStickers.all.map { it.id }.toSet().size)
        for (s in CortoStickers.all) assertTrue(s.id, CortoStickers.content(s.id)!!.isValid)
        assertNull(CortoStickers.content("not-a-sticker"))
    }

    @Test
    fun aGraphicNeedsExactlyOneKnownSourceAndAPositiveSize() {
        assertTrue(picture().isValid)
        assertEquals(false, GraphicContent(stickerId = null, uri = null).isValid)
        assertEquals(false, GraphicContent(stickerId = "hello", uri = "content://x").isValid)
        assertEquals(false, GraphicContent(stickerId = "nope").isValid)
        assertEquals(false, GraphicContent(kind = GraphicKind.PICTURE, uri = " ").isValid)
        assertEquals(false, picture(width = 0).isValid)
        assertEquals(4000f / 3000f, picture().aspect, 1e-6f)
    }

    // ---- addGraphic -----------------------------------------------------------------------------------------

    @Test
    fun aStickerIsThreeSecondsOnANewStickerLaneBetweenOverlaysAndText() {
        val p = project(listOf(vclip("a", 0, 30 * SEC)), overlay("o", 1), titles("t", 1000))
        val plan = planner().addGraphic(p, sticker("party"), 2 * SEC)

        assertEquals("Add sticker", plan.command!!.label)
        val addTrack = (plan.command as CompositeCommand).commands[0] as AddTrack
        assertEquals(TrackType.GRAPHIC, addTrack.type)
        val clip = plan.clipStep().clip
        assertNull(clip.media)
        assertNull(clip.text)
        assertEquals(sticker("party"), clip.graphic)
        assertEquals("Party", clip.label)
        assertEquals(2 * SEC, clip.startInTimelineUs)
        assertEquals(StudioLimits.DEFAULT_GRAPHIC_DURATION_US, clip.durationUs)
        assertEquals(Transform(scale = StudioLimits.DEFAULT_STICKER_SCALE), clip.transform)
        assertEquals(listOf(clip.id), plan.addedClipIds)

        val after = p.ok(plan.command!!)
        val lane = after.track(addTrack.trackId)!!
        assertEquals(StudioLimits.GRAPHIC_Z_BASE, lane.zIndex)
        assertEquals("Sticker 1", lane.name)
        assertTrue(after.track("o")!!.zIndex < lane.zIndex && lane.zIndex < after.track("t")!!.zIndex)
    }

    @Test
    fun aPictureUsesItsFileNameAndTheLargerDefaultScale() {
        val plan = planner().addGraphic(project(), picture(), 0L, label = "  Beach.jpg ")
        assertEquals("Add picture", plan.command!!.label)
        val clip = plan.clipStep().clip
        assertEquals("Beach.jpg", clip.label)
        assertEquals(StudioLimits.DEFAULT_PICTURE_SCALE, clip.transform.scale)
        assertTrue(clip.isGraphic)
        assertEquals("content://media/picture/1", clip.graphicUri)
    }

    @Test
    fun theTopmostFreeStickerLaneIsReusedAndHiddenOrLockedOnesAreSkipped() {
        val p = project(
            emptyList(),
            graphics("lo", 500),
            graphics("mid", 501, gclip("x", 0, 5 * SEC)),
            graphics("hi", 502, locked = true),
        )
        val plan = planner().addGraphic(p, sticker(), 1 * SEC)
        assertEquals("lo", plan.clipStep().trackId)
        assertEquals(1, (plan.command as CompositeCommand).commands.size)
    }

    @Test
    fun noStickerIsPlannedOnceAllStickerLanesAreBusy() {
        val busy = (0 until StudioLimits.MAX_GRAPHIC_TRACKS)
            .map { graphics("g$it", 500 + it, gclip("x$it", 0, 5 * SEC)) }
            .toTypedArray()
        val plan = planner().addGraphic(project(emptyList(), *busy), sticker(), 1 * SEC)
        assertNull(plan.command)
        assertEquals(Rejection.LayerLimit(TrackType.GRAPHIC, StudioLimits.MAX_GRAPHIC_TRACKS), plan.rejection)
    }

    @Test
    fun aStickerNearTheCapIsShortenedAndPastItRefused() {
        val cap = StudioLimits.MAX_PROJECT_DURATION_US
        val near = planner().addGraphic(project(), sticker(), cap - 1 * SEC)
        assertEquals(1 * SEC, near.clipStep().clip.durationUs)
        assertTrue(near.rejection is Rejection.DurationCapExceeded)
        assertTrue(TimelineEditor(project()).execute(near.command!!) is EditOutcome.Applied)

        val none = planner().addGraphic(project(), sticker(), cap - 10_000L)
        assertNull(none.command)
        assertTrue(none.rejection is Rejection.DurationCapExceeded)
    }

    @Test
    fun anInvalidGraphicIsRefusedWithoutACommand() {
        val plan = planner().addGraphic(project(), GraphicContent(stickerId = "nope"), 0L)
        assertNull(plan.command)
        assertTrue(plan.rejection is Rejection.InvalidArgument)
    }

    // ---- commands on graphic clips --------------------------------------------------------------------------

    private fun withSticker() = project(
        listOf(vclip("a", 0, 30 * SEC)),
        graphics("g", 500, gclip("s", 2 * SEC, 4 * SEC).copy(transform = Transform(x = 0.1f, scale = 0.35f, rotationDegrees = 15f))),
        graphics("g2", 501),
    )

    @Test
    fun splittingAStickerKeepsTheImageAndTransformOnBothHalves() {
        val after = withSticker().ok(SplitClip("s", 3 * SEC, "s2"))
        val (left, right) = after.track("g")!!.clips
        assertEquals(2 * SEC to 3 * SEC, left.startInTimelineUs to left.endInTimelineUs)
        assertEquals(3 * SEC to 6 * SEC, right.startInTimelineUs to right.endInTimelineUs)
        assertEquals(left.graphic, right.graphic)
        assertEquals(left.transform, right.transform)
        assertNull(right.media)
    }

    @Test
    fun aStickerTrimsFreelyBecauseItHasNoSourceLength() {
        val longer = withSticker().ok(TrimClip("s", TrimEdge.END, 20 * SEC))
        assertEquals(20 * SEC, longer.clip("s")!!.durationUs)
        val earlier = withSticker().ok(TrimClip("s", TrimEdge.START, -2 * SEC))
        assertEquals(0L to 6 * SEC, earlier.clip("s")!!.startInTimelineUs to earlier.clip("s")!!.endInTimelineUs)
        assertEquals(0L, earlier.clip("s")!!.sourceInUs)
    }

    @Test
    fun stickersMoveBetweenStickerLanesOnlyAndDuplicateWithTheirImage() {
        val moved = withSticker().ok(MoveClip("s", "g2", 10 * SEC))
        assertEquals(listOf("s"), moved.clipIds("g2"))

        val main = withSticker().rejection(MoveClip("s", "main", 10 * SEC))
        assertTrue(main.toString(), main is Rejection.TrackTypeMismatch || main is Rejection.InvalidArgument)

        val copy = withSticker().ok(DuplicateClip("s", "copy"))
        assertEquals(withSticker().clip("s")!!.graphic, copy.clip("copy")!!.graphic)
    }

    @Test
    fun onlyGraphicsGoOnStickerLanesAndGraphicsGoNowhereElse() {
        val p = project(listOf(vclip("a", 0, 10 * SEC)), graphics("g", 500), titles("t", 1000), audio("au", 0))
        assertTrue(p.rejection(AddClip("g", vclip("v", 0, 1 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("g", tclip("x", 0, 1 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("t", gclip("x", 0, 1 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("main", gclip("x", 20 * SEC, 1 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("au", gclip("x", 0, 1 * SEC))) is Rejection.TrackTypeMismatch)
        assertTrue(p.rejection(AddClip("g", gclip("x", 0, 1 * SEC, GraphicContent(stickerId = "nope")))) is Rejection.InvalidArgument)
        assertEquals(listOf("x"), p.ok(AddClip("g", gclip("x", 0, 1 * SEC))).clipIds("g"))
        assertTrue(p.ok(AddClip("au", aclip("snd", 0, 1 * SEC))).clip("snd") != null)
    }

    @Test
    fun stickersHaveNoSpeed() {
        val rejection = withSticker().rejection(SetClipSpeed("s", 2f))
        assertTrue(rejection.message, rejection.message.contains("stickers"))
    }

    @Test
    fun setGraphicContentChangesTheAnimationButNeverTheImage() {
        val p = withSticker()
        val animated = sticker().copy(animationIn = TextAnimation.POP, animationOut = TextAnimation.FADE, animationDurationUs = 600_000L)
        assertEquals(animated, p.ok(SetGraphicContent("s", animated)).clip("s")!!.graphic)

        assertTrue(p.rejection(SetGraphicContent("s", sticker("love"))) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetGraphicContent("a", animated)) is Rejection.InvalidArgument)
        assertTrue(p.rejection(SetGraphicContent("s", animated.copy(animationDurationUs = -1L))) is Rejection.InvalidArgument)
    }

    @Test
    fun addingAndEditingAStickerUndoesAndRedoesExactly() {
        val start = project(listOf(vclip("a", 0, 30 * SEC)))
        val editor = TimelineEditor(start)
        val plan = planner().addGraphic(start, sticker(), 1 * SEC)
        assertTrue(editor.execute(plan.command!!) is EditOutcome.Applied)
        val added = editor.project
        val id = plan.addedClipIds.single()
        assertTrue(editor.execute(SetGraphicContent(id, sticker().copy(animationIn = TextAnimation.SLIDE))) is EditOutcome.Applied)

        editor.undo()
        assertEquals(added, editor.project)
        editor.undo()
        assertEquals(start, editor.project)
        editor.redo()
        assertEquals(added, editor.project)
    }
}
