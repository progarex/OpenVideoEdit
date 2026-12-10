package org.libreframe.app.studio.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.usecase.SkippedImport
import java.time.ZoneOffset

/** Pure helpers behind the ViewModel: fit/fill maths, copy tables, file naming, panel and selection rules. */
class EditorHelpersTest {

    private val landscape = 16f / 9f
    private val portrait = 9f / 16f

    // ---- fit and fill -----------------------------------------------------------------------------------------

    @Test
    fun `fit and fill are one when the clip already has the canvas shape`() {
        assertEquals(1f, FitFill.fit(landscape, landscape, 0f), 0.0001f)
        assertEquals(1f, FitFill.fill(landscape, landscape, 0f), 0.0001f)
    }

    @Test
    fun `a wide clip on a portrait canvas fits at one and needs about three times that to fill`() {
        assertEquals(1f, FitFill.fit(portrait, landscape, 0f), 0.0001f)
        assertEquals(3.1605f, FitFill.fill(portrait, landscape, 0f), 0.001f)
    }

    @Test
    fun `a tall clip on a landscape canvas fits at one and needs about three times that to fill`() {
        assertEquals(1f, FitFill.fit(landscape, portrait, 0f), 0.0001f)
        assertEquals(3.1605f, FitFill.fill(landscape, portrait, 0f), 0.001f)
    }

    @Test
    fun `a quarter turn swaps the width and the height`() {
        assertEquals(0.5625f, FitFill.fit(landscape, landscape, 90f), 0.001f)
        assertEquals(1.7778f, FitFill.fill(landscape, landscape, 90f), 0.001f)
        assertEquals(FitFill.fit(landscape, landscape, 90f), FitFill.fit(landscape, landscape, 270f), 0.0001f)
    }

    @Test
    fun `the scale never leaves the range a transform accepts`() {
        assertEquals(Transform.MAX_SCALE, FitFill.fill(landscape, 100f, 0f), 0f)
    }

    @Test
    fun `a shape that makes no sense leaves the scale at one`() {
        assertEquals(1f, FitFill.fit(0f, 1f, 0f), 0f)
        assertEquals(1f, FitFill.fit(Float.NaN, 1f, 0f), 0f)
        assertEquals(1f, FitFill.fill(1f, -1f, 0f), 0f)
        assertEquals(1f, FitFill.fill(1f, Float.POSITIVE_INFINITY, 0f), 0f)
    }

    private fun clipWith(rotation: Int, crop: CropRect = CropRect.FULL): Clip = Clip(
        id = "r",
        media = mediaInfo("file:///r.mp4", 4 * SEC, width = 1920, height = 1080, rotation = rotation),
        startInTimelineUs = 0L,
        sourceInUs = 0L,
        sourceOutUs = 4 * SEC,
        transform = Transform(crop = crop),
    )

    @Test
    fun `the content aspect follows the source rotation and the crop`() {
        assertEquals(landscape, FitFill.contentAspect(clipWith(rotation = 0))!!, 0.0001f)
        assertEquals(portrait, FitFill.contentAspect(clipWith(rotation = 90))!!, 0.0001f)
        assertEquals(0.8889f, FitFill.contentAspect(clipWith(rotation = 0, crop = CropRect(0f, 0f, 0.5f, 1f)))!!, 0.001f)
    }

    @Test
    fun `a clip without media has no content aspect`() {
        assertNull(FitFill.contentAspect(tclip("x", 0, 3 * SEC)))
    }

    // ---- rejection copy ---------------------------------------------------------------------------------------

    @Test
    fun `every rejection kind has plain language copy`() {
        val cases = listOf(
            Rejection.DurationCapExceeded(attemptedUs = 3_610 * SEC, currentUs = 3_590 * SEC) to
                "A project can be 60:00 long at most. 0:10 left, but this needs 0:20 more.",
            Rejection.TrackLocked("Overlay 1") to "\u201COverlay 1\u201D is locked. Unlock it to edit.",
            Rejection.ClipNotFound("x") to "That clip no longer exists.",
            Rejection.TrackNotFound("x") to "That track no longer exists.",
            Rejection.OutOfSourceRange("The video ends at 0:04.") to "That goes beyond the original media. The video ends at 0:04.",
            Rejection.OutOfSourceRange("") to "That goes beyond the original media.",
            Rejection.MinDuration(100_000L) to "Clips can't be shorter than 100 ms.",
            Rejection.SplitOutsideClip to "Move the playhead inside the clip, away from its edges, to split it.",
            Rejection.LayerLimit(TrackType.OVERLAY_VIDEO, 6) to "You can have up to 6 overlay layers.",
            Rejection.LayerLimit(TrackType.TEXT, 4) to "You can have up to 4 text tracks.",
            Rejection.LayerLimit(TrackType.AUDIO, 6) to "You can have up to 6 audio tracks.",
            Rejection.LayerLimit(TrackType.VIDEO, 1) to "There is only one main track.",
            Rejection.Overlap("Try a free spot.") to "Another clip is already there. Try a free spot.",
            Rejection.Overlap() to "Another clip is already there.",
            Rejection.TrackTypeMismatch("It can only stay on an overlay track.") to
                "That clip can't go on this kind of track. It can only stay on an overlay track.",
            Rejection.MainTrackProtected to "The main track can't be deleted.",
            Rejection.InvalidArgument("Speed must be between 0.25x and 4x.") to "Speed must be between 0.25x and 4x.",
            Rejection.InvalidArgument("  ") to "That change couldn't be made.",
        )
        cases.forEach { (rejection, copy) -> assertEquals(rejection.toString(), copy, RejectionCopy.message(rejection)) }
    }

    // ---- import report ----------------------------------------------------------------------------------------

    private val cap = Rejection.DurationCapExceeded(attemptedUs = 3_610 * SEC, currentUs = 3_590 * SEC)

    @Test
    fun `an import that added everything untouched has nothing to report`() {
        assertNull(ImportReport.message(requested = 3, added = 3, skipped = emptyList(), rejection = null))
    }

    @Test
    fun `a single skipped file is reported with its own reason`() {
        val skipped = listOf(SkippedImport("u", "It isn't a video."))
        assertEquals("It isn't a video.", ImportReport.message(1, 0, skipped, null))
    }

    @Test
    fun `several videos report how many were added`() {
        val skipped = listOf(SkippedImport("c", "It isn't a video."))
        assertEquals("Added 2 of 3 videos. It isn't a video.", ImportReport.message(3, 2, skipped, null))
    }

    @Test
    fun `skipped files with the same reason are grouped and a blank reason becomes the generic one`() {
        val skipped = listOf(
            SkippedImport("a", "Couldn't read this file."),
            SkippedImport("b", ""),
            SkippedImport("c", "It isn't a video."),
        )
        assertEquals(
            "Added 1 of 4 videos. Couldn't read this file (2 files). It isn't a video.",
            ImportReport.message(4, 1, skipped, null),
        )
    }

    @Test
    fun `nothing added says so`() {
        val skipped = listOf(SkippedImport("a", ""), SkippedImport("b", ""))
        assertEquals("Nothing was added. Couldn't read this file (2 files).", ImportReport.message(2, 0, skipped, null))
    }

    @Test
    fun `a rejection on its own is explained with the copy table`() {
        assertEquals(RejectionCopy.message(cap), ImportReport.message(1, 0, emptyList(), cap))
    }

    @Test
    fun `a cap rejection after something was added says it was shortened`() {
        assertEquals("Shortened to fit the 60:00 project limit.", ImportReport.message(1, 1, emptyList(), cap))
    }

    @Test
    fun `another kind of rejection is explained even when something was added`() {
        val limit = Rejection.LayerLimit(TrackType.OVERLAY_VIDEO, 6)
        assertEquals("You can have up to 6 overlay layers.", ImportReport.message(1, 1, emptyList(), limit))
    }

    @Test
    fun `when files were skipped the skipped list explains the limit instead of the rejection`() {
        val skipped = listOf(SkippedImport("c", "Not added: a project can't be longer than 60:00."))
        assertEquals(
            "Added 1 of 2 videos. Not added: a project can't be longer than 60:00.",
            ImportReport.message(2, 1, skipped, cap),
        )
    }

    // ---- export file names ------------------------------------------------------------------------------------

    private val moment = 1_700_000_000_000L

    @Test
    fun `the file name is the project name followed by the time stamp`() {
        assertEquals("My Trip_20231114_221320.mp4", ExportNaming.fileName("My Trip", moment, ZoneOffset.UTC))
    }

    @Test
    fun `the time stamp uses the zone it is given`() {
        assertEquals("My Trip_20231115_001320.mp4", ExportNaming.fileName("My Trip", moment, ZoneOffset.ofHours(2)))
    }

    @Test
    fun `an untitled or blank project is named Corto`() {
        listOf("Untitled", "", "   ").forEach { name ->
            assertEquals("Corto_20231114_221320.mp4", ExportNaming.fileName(name, moment, ZoneOffset.UTC))
        }
    }

    @Test
    fun `characters a file system refuses become single spaces`() {
        assertEquals("Trip Day 1 2_20231114_221320.mp4", ExportNaming.fileName("Trip: Day 1/2?", moment, ZoneOffset.UTC))
        assertEquals("Corto_20231114_221320.mp4", ExportNaming.fileName("???", moment, ZoneOffset.UTC))
    }

    @Test
    fun `long names are cut to sixty characters without a trailing space`() {
        assertEquals("${"x".repeat(60)}_20231114_221320.mp4", ExportNaming.fileName("x".repeat(80), moment, ZoneOffset.UTC))
        val cutAtASpace = "a".repeat(59) + " " + "b".repeat(10)
        assertEquals("${"a".repeat(59)}_20231114_221320.mp4", ExportNaming.fileName(cutAtASpace, moment, ZoneOffset.UTC))
    }

    // ---- panels and selection ---------------------------------------------------------------------------------

    @Test
    fun `every panel is owned by exactly one tool`() {
        val owners = mapOf(
            EditorPanel.TEXT_EDITOR to PrimaryTool.TEXT,
            EditorPanel.TEXT_ANIMATION to PrimaryTool.TEXT,
            EditorPanel.COLOR to PrimaryTool.ADJUST,
            EditorPanel.CROP to PrimaryTool.ADJUST,
            EditorPanel.CANVAS to PrimaryTool.ADJUST,
            EditorPanel.FILTERS to PrimaryTool.EFFECTS,
            EditorPanel.SPEED to PrimaryTool.SPEED,
            EditorPanel.VOLUME to PrimaryTool.AUDIO,
            EditorPanel.FADE to PrimaryTool.AUDIO,
            EditorPanel.OPACITY to PrimaryTool.OVERLAY,
            EditorPanel.BLEND to PrimaryTool.OVERLAY,
            EditorPanel.STICKER_LIBRARY to PrimaryTool.STICKER,
            EditorPanel.GRAPHIC_OPACITY to PrimaryTool.STICKER,
            EditorPanel.GRAPHIC_ANIMATION to PrimaryTool.STICKER,
            EditorPanel.TRANSITION to PrimaryTool.TRANSITIONS,
        )
        assertEquals("a new panel needs an owner here", EditorPanel.entries.toSet(), owners.keys)
        owners.forEach { (panel, tool) -> assertEquals(panel.toString(), tool, PanelRules.owner(panel)) }
    }

    @Test
    fun `canvas needs no clip while text panels need a text clip and the rest need any other clip`() {
        val video = vclip("a", 0, 4 * SEC)
        val text = tclip("x", 0, 3 * SEC)
        assertTrue(PanelRules.isValidFor(EditorPanel.CANVAS, null))
        assertTrue(PanelRules.isValidFor(EditorPanel.TEXT_EDITOR, text))
        assertTrue(PanelRules.isValidFor(EditorPanel.TEXT_ANIMATION, text))
        assertTrue(!PanelRules.isValidFor(EditorPanel.TEXT_EDITOR, video))
        assertTrue(!PanelRules.isValidFor(EditorPanel.TEXT_EDITOR, null))
        assertTrue(PanelRules.isValidFor(EditorPanel.COLOR, video))
        assertTrue(!PanelRules.isValidFor(EditorPanel.COLOR, text))
        assertTrue(!PanelRules.isValidFor(EditorPanel.COLOR, null))
    }

    @Test
    fun `a panel that no longer fits the selection is dropped`() {
        val video = vclip("a", 0, 4 * SEC)
        assertNull(PanelRules.reconcile(EditorPanel.COLOR, null))
        assertEquals(EditorPanel.COLOR, PanelRules.reconcile(EditorPanel.COLOR, video))
        assertEquals(EditorPanel.CANVAS, PanelRules.reconcile(EditorPanel.CANVAS, null))
        assertNull(PanelRules.reconcile(null, video))
    }

    private val timeline = projectOf(listOf(vclip("a", 0, 4 * SEC)), overlayTrack("ov", 1, vclip("o", 0, 2 * SEC)))

    @Test
    fun `a selection that still points at real things is kept`() {
        assertEquals(Selection("main", "a"), SelectionRules.reconcile(timeline, Selection("main", "a")))
        assertEquals(Selection("ov", null), SelectionRules.reconcile(timeline, Selection("ov", null)))
        assertEquals(Selection.None, SelectionRules.reconcile(timeline, Selection.None))
    }

    @Test
    fun `a clip selection is corrected to the track that really holds the clip`() {
        assertEquals(Selection("main", "a"), SelectionRules.reconcile(timeline, Selection("ov", "a")))
    }

    @Test
    fun `a selection of something that is gone is cleared`() {
        assertEquals(Selection.None, SelectionRules.reconcile(timeline, Selection("main", "ghost")))
        assertEquals(Selection.None, SelectionRules.reconcile(timeline, Selection("gone", null)))
    }

    // ---- referenced sources -----------------------------------------------------------------------------------

    @Test
    fun `referenced sources lists every media file once and ignores text`() {
        val project = projectOf(
            listOf(vclip("a", 0, 4 * SEC), vclip("a", 4 * SEC, 2 * SEC).copy(id = "a2")),
            overlayTrack("ov", 1, vclip("o", 0, 2 * SEC)),
            audioTrack("au", 0, aclip("m", 0, 3 * SEC)),
            textTrack("t", 1, tclip("x", 0, 3 * SEC)),
        )
        assertEquals(setOf("file:///a.mp4", "file:///o.mp4", "file:///m.m4a"), project.referencedSources())
        assertTrue(projectOf().referencedSources().isEmpty())
    }
}
