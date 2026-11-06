package org.libreframe.app.studio.presentation

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.SetGraphicContent
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.TrackType

/** Corto stickers, imported sticker files and pictures: added like text, on their own lanes, one undo step each. */
class EditorViewModelStickerTest : ViewModelTestBase() {

    private val pic = "content://media/picture/1"
    private val png = "content://docs/sticker.png"

    private fun tenSeconds() = projectOf(listOf(vclip("a", 0, 10 * SEC)))

    private fun Session.graphics(): List<Clip> = project.tracksOf(TrackType.GRAPHIC).flatMap { it.clips }

    @Test
    fun `the Corto chip opens the library and a tile adds a selected sticker at the playhead`() = draftTest(tenSeconds()) {
        seek(2 * SEC)
        chip(SubAction.STICKER_LIBRARY)
        assertEquals(EditorPanel.STICKER_LIBRARY, state.panel)
        assertEquals(PrimaryTool.STICKER, state.expandedTool)

        send(EditorIntent.AddSticker("party"))

        val added = graphics().single()
        assertEquals("party", added.graphic!!.stickerId)
        assertEquals(GraphicKind.STICKER, added.graphic!!.kind)
        assertEquals(2 * SEC, added.startInTimelineUs)
        assertEquals(StudioLimits.DEFAULT_GRAPHIC_DURATION_US, added.durationUs)
        assertEquals(StudioLimits.DEFAULT_STICKER_SCALE, added.transform.scale)
        assertEquals("Party", added.label)
        assertNull("a sticker has no source file", added.sourceUri)
        assertEquals(added.id, state.selection.clipId)
        assertEquals("the library stays open for the next sticker", EditorPanel.STICKER_LIBRARY, state.panel)

        send(EditorIntent.Undo)
        assertTrue("the sticker and its new lane are one undo step", project.tracksOf(TrackType.GRAPHIC).isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun `an unknown sticker is refused with a message`() = draftTest(tenSeconds()) {
        send(EditorIntent.AddSticker("not-a-sticker"))
        assertTrue(graphics().isEmpty())
        assertEquals("That sticker isn't available.", lastMessage())
    }

    @Test
    fun `stickers at one moment stack on new lanes until every sticker lane is busy`() = draftTest(tenSeconds()) {
        seek(1 * SEC)
        repeat(StudioLimits.MAX_GRAPHIC_TRACKS) { send(EditorIntent.AddSticker("hello")) }
        assertEquals(StudioLimits.MAX_GRAPHIC_TRACKS, project.tracksOf(TrackType.GRAPHIC).size)
        assertTrue(project.tracksOf(TrackType.GRAPHIC).all { it.clips.size == 1 })

        send(EditorIntent.AddSticker("love"))
        assertEquals(StudioLimits.MAX_GRAPHIC_TRACKS, graphics().size)
        assertEquals(ActionReasons.stickerLayersBusy(StudioLimits.MAX_GRAPHIC_TRACKS), lastMessage())

        seek(5 * SEC)
        send(EditorIntent.AddSticker("love"))
        assertEquals("a free moment reuses an existing lane", StudioLimits.MAX_GRAPHIC_TRACKS, project.tracksOf(TrackType.GRAPHIC).size)
        assertEquals(StudioLimits.MAX_GRAPHIC_TRACKS + 1, graphics().size)
    }

    @Test
    fun `import and picture chips launch the matching pickers`() = draftTest(tenSeconds()) {
        chip(SubAction.STICKER_IMPORT)
        chip(SubAction.STICKER_PICTURE)
        assertEquals(
            listOf(EditorEffect.LaunchPicker(PickerKind.STICKER_FILE), EditorEffect.LaunchPicker(PickerKind.PICTURE)),
            effects.filterIsInstance<EditorEffect.LaunchPicker>(),
        )
    }

    @Test
    fun `a picked picture becomes a picture clip with its probed size and name`() = draftTest(
        tenSeconds(),
        setup = { graphics.image(pic, 1200, 800, name = "Beach.jpg") },
    ) {
        seek(3 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.PICTURE, listOf(pic)))

        val added = graphics().single()
        val graphic = added.graphic!!
        assertEquals(GraphicKind.PICTURE, graphic.kind)
        assertEquals(pic, graphic.uri)
        assertEquals(pic, added.graphicUri)
        assertEquals(1200 to 800, graphic.widthPx to graphic.heightPx)
        assertEquals("Beach.jpg", added.label)
        assertEquals(3 * SEC, added.startInTimelineUs)
        assertEquals(StudioLimits.DEFAULT_PICTURE_SCALE, added.transform.scale)
        assertEquals(added.id, state.selection.clipId)
        assertEquals(listOf(pic), rig.grants)
        assertNull(state.busyMessage)
        assertTrue("nothing to report when it was added", messages().isEmpty())
    }

    @Test
    fun `an imported sticker file keeps the sticker kind and size`() = draftTest(
        tenSeconds(),
        setup = { graphics.image(png, 512, 512, name = "Cat.png") },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.STICKER_FILE, listOf(png)))
        val added = graphics().single()
        assertEquals(GraphicKind.STICKER, added.graphic!!.kind)
        assertNull("an imported sticker is not a built-in one", added.graphic!!.stickerId)
        assertEquals(StudioLimits.DEFAULT_STICKER_SCALE, added.transform.scale)
        assertEquals("Cat.png", added.label)
    }

    @Test
    fun `an image that can't be opened is skipped and explained`() = draftTest(tenSeconds()) {
        send(EditorIntent.MediaPicked(PickerKind.PICTURE, listOf("content://media/broken")))
        assertTrue(graphics().isEmpty())
        assertEquals("Couldn't open that image.", lastMessage())
        assertNull(state.busyMessage)
        assertFalse(state.canUndo)
    }

    @Test
    fun `a probe reason is shown as given`() = draftTest(
        tenSeconds(),
        setup = { graphics.results[pic] = org.libreframe.app.studio.domain.port.GraphicProbeResult.Failed("That image is too large.") },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.PICTURE, listOf(pic)))
        assertEquals("That image is too large.", lastMessage())
    }

    @Test
    fun `while a picture is being read other edits wait and the busy message names it`() = draftTest(
        tenSeconds(),
        setup = {
            graphics.image(pic, 640, 480)
            graphics.image(png, 256, 256)
            graphics.gate = CompletableDeferred()
        },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.PICTURE, listOf(pic)))
        assertEquals("Adding picture\u2026", state.busyMessage)
        send(EditorIntent.AddSticker("hello"))
        assertEquals("Please wait for the import to finish.", lastMessage())
        assertTrue(graphics().isEmpty())

        rig.graphics.gate!!.complete(Unit)
        settle()
        assertNull(state.busyMessage)
        assertEquals(1, graphics().size)

        rig.graphics.gate = CompletableDeferred()
        send(EditorIntent.MediaPicked(PickerKind.STICKER_FILE, listOf(png)))
        assertEquals("Adding sticker\u2026", state.busyMessage)
        rig.graphics.gate!!.complete(Unit)
        settle()
        assertNull(state.busyMessage)
    }

    @Test
    fun `a picture whose file is gone is flagged until it is removed`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), graphicTrack("g", 1, pictureClip("p", 0, 2 * SEC))),
        setup = { probe.unreadable += pic },
    ) {
        assertEquals(setOf(pic), state.missingSources)
        select("p")
        chip(SubAction.DELETE)
        assertTrue(state.missingSources.isEmpty())
    }

    @Test
    fun `opacity and animation chips open the sticker panels and selecting a video drops them`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), graphicTrack("g", 1, gclip("s", 0, 3 * SEC))),
    ) {
        select("s")
        chip(SubAction.STICKER_OPACITY)
        assertEquals(EditorPanel.GRAPHIC_OPACITY, state.panel)
        assertEquals(PrimaryTool.STICKER, state.expandedTool)
        chip(SubAction.STICKER_ANIMATION)
        assertEquals(EditorPanel.GRAPHIC_ANIMATION, state.panel)

        select("a")
        assertNull("a video has no sticker animation", state.panel)
    }

    @Test
    fun `sticker animation changes are one undo step and keep the image`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), graphicTrack("g", 1, gclip("s", 0, 3 * SEC))),
    ) {
        val before = project.clip("s")!!.graphic!!
        val animated = before.copy(animationIn = TextAnimation.POP, animationOut = TextAnimation.FADE)
        send(EditorIntent.Edit(SetGraphicContent("s", animated)))
        assertEquals(TextAnimation.POP, project.clip("s")!!.graphic!!.animationIn)
        assertEquals(before.stickerId, project.clip("s")!!.graphic!!.stickerId)

        send(EditorIntent.Undo)
        assertEquals(before, project.clip("s")!!.graphic)
    }

    @Test
    fun `splitting a sticker keeps its image, placement and animation on both halves`() = draftTest(
        projectOf(
            listOf(vclip("a", 0, 4 * SEC)),
            graphicTrack(
                "g", 1,
                gclip("s", 0, 4 * SEC).let { c ->
                    c.copy(
                        transform = Transform(x = 0.2f, y = -0.1f, scale = 0.5f, rotationDegrees = 15f, opacity = 0.7f),
                        graphic = c.graphic!!.copy(animationIn = TextAnimation.SLIDE),
                    )
                },
            ),
        ),
    ) {
        select("s")
        seek(2 * SEC)
        chip(SubAction.SPLIT_AT_PLAYHEAD)

        val halves = project.track("g")!!.clips
        assertEquals(2, halves.size)
        assertEquals(listOf(0L, 2 * SEC), halves.map { it.startInTimelineUs })
        assertEquals(1, halves.map { it.graphic }.distinct().size)
        assertEquals(1, halves.map { it.transform }.distinct().size)
        assertEquals(0.7f, halves[1].transform.opacity)
    }

    @Test
    fun `rotate and flip work on a sticker while speed is refused`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC)), graphicTrack("g", 1, gclip("s", 0, 3 * SEC))),
    ) {
        select("s")
        chip(SubAction.ADJUST_ROTATE)
        assertNotEquals(0f, project.clip("s")!!.transform.rotationDegrees)
        chip(SubAction.ADJUST_FLIP_H)
        assertTrue(project.clip("s")!!.transform.flipHorizontal)

        chip(SubAction.SPEED_DOUBLE)
        assertEquals(1f, project.clip("s")!!.speed)
    }

    private fun pictureClip(id: String, startUs: Long, lenUs: Long) = Clip(
        id = id,
        media = null,
        startInTimelineUs = startUs,
        sourceInUs = 0L,
        sourceOutUs = lenUs,
        transform = Transform(scale = StudioLimits.DEFAULT_PICTURE_SCALE),
        graphic = GraphicContent(kind = GraphicKind.PICTURE, uri = pic, widthPx = 800, heightPx = 600, sourceBytes = 10L),
        label = id,
    )
}
