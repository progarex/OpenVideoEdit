package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SelectedPictureCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "selected-picture-core-${UUID.randomUUID()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver =
                throw AssertionError("A metadata-only picture path attempted source/destination access.")
        }
        store = ProjectStore(context)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun recordTenContentEightRoundTripKeepsTheCompleteGraphAndExactUndoRedoSelection() {
        val initial = store.create(project())
        val target = initial.project.sequence.clips[1].id
        val selected = store.selectClip(initial.project.id, 0, "select-middle", target)
        val proposed = EditCommands.applySelectedPicture(selected, selected.revision, "picture", target, visual())
        val encoded = ProjectEditStateJson.encode(proposed)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(proposed, ProjectEditStateJson.decode(encoded))
        val action = proposed.lastOperation!!.action
        val saved = store.commit(initial.project.id, selected.revision, "picture", action)
        assertEquals(proposed, saved)
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(selected.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(selected.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(selected.project.renderSourceUris, saved.project.renderSourceUris)
        saved.project.sequence.graphicAssets.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate-after-picture", saved.project.sequence.clips.last().id)
        val undone = store.commit(saved.project.id, navigation.revision, "undo-picture", EditAction.Undo)
        assertEquals(selected.project, undone.project)
        assertEquals(target, undone.selectedClipId)
        assertEquals(undone, ProjectStore(context).readEditState(saved.project.id))
        val redone = store.commit(saved.project.id, undone.revision, "redo-picture", EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(target, redone.selectedClipId)
        assertEquals(redone, ProjectEditStateJson.decode(ProjectEditStateJson.encode(redone)))
    }

    @Test fun acceptedPictureReceiptRetriesWithoutNativeProofAndRejectsChangedPayloadWithoutWriting() {
        val initial = store.create(project())
        val target = initial.project.sequence.clips[1].id
        val selected = store.selectClip(initial.project.id, 0, "select", target)
        val proposed = EditCommands.applySelectedPicture(selected, selected.revision, "accepted", target, visual())
        val saved = store.commit(initial.project.id, selected.revision, "accepted", proposed.lastOperation!!.action)
        val bytes = record(saved.project.id).readBytes()
        val retry = store.reviewSelectedPicture(saved.project.id, selected.revision, "accepted", target, visual()) {
            throw AssertionError("Accepted receipt retry must not invoke cancellation or native work.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertFalse(retry.nativeSourceUnavailable)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(saved.project, retry.candidate)
        assertEquals(saved, store.commitSelectedPicture(retry))
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedPicture(saved.project.id, selected.revision, "accepted", target, visual().copy(saturation = .5))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedPicture(saved.project.id, selected.revision, "accepted", saved.project.sequence.clips.first().id, visual())
        }
        val navigation = store.selectClip(saved.project.id, saved.revision, "other-selection", saved.project.sequence.clips.last().id)
        val afterNavigationBytes = record(saved.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSelectedPicture(retry) }
        assertEquals(navigation, store.readEditState(saved.project.id))
        assertArrayEquals(afterNavigationBytes, record(saved.project.id).readBytes())
        assertFalse(bytes.contentEquals(afterNavigationBytes))
    }

    @Test fun noOpWrongSelectionLegacyCanvasAndCopyBoundariesDoNotTouchMediaOrSavedBytes() {
        val initial = store.create(project())
        val target = initial.project.sequence.clips[1].id
        val wrongSelection = store.reviewSelectedPicture(initial.project.id, 0, "wrong", target, visual())
        assertFalse(wrongSelection.canApply)
        assertTrue(wrongSelection.diagnostics.single().startsWith("PICTURE_SELECTION:"))
        val selected = store.selectClip(initial.project.id, 0, "select", target)
        val bytes = record(selected.project.id).readBytes()
        val unchanged = store.reviewSelectedPicture(selected.project.id, selected.revision, "no-op", target,
            selected.project.sequence.clips[1].visual)
        assertFalse(unchanged.canApply)
        assertFalse(unchanged.alreadyAccepted)
        assertTrue(unchanged.diagnostics.single().startsWith("PICTURE_NO_CHANGE:"))
        assertThrows(IllegalArgumentException::class.java) { store.commitSelectedPicture(unchanged) }
        assertArrayEquals(bytes, record(selected.project.id).readBytes())
        val legacy = store.create(EditProject.create("Legacy", "content://picture/legacy", "legacy.mp4", 1_000_000))
        val legacyBytes = record(legacy.project.id).readBytes()
        val blocked = store.reviewSelectedPicture(legacy.project.id, 0, "needs-consent", legacy.selectedClipId!!, visual())
        assertFalse(blocked.canApply)
        assertTrue(blocked.diagnostics.single().startsWith("PICTURE_CANVAS_REQUIRED:"))
        assertThrows(IllegalArgumentException::class.java) { store.commitSelectedPicture(blocked) }
        assertArrayEquals(legacyBytes, record(legacy.project.id).readBytes())
        assertNull(store.readEditState(legacy.project.id)!!.project.sequence.canvas)
        val explicit = legacy.project.withVisuals(VisualChange(CanvasVisual()))
        val pictured = EditCommands.applySelectedPicture(ProjectEditState(explicit), 0, "pictured", explicit.sequence.clips.single().id, visual()).project
        for (project in listOf(explicit, pictured, selected.project)) {
            assertThrows(IllegalArgumentException::class.java) { ExportPlanner(context).plan(project) }
            assertThrows(IllegalArgumentException::class.java) {
                TrimExporter(context).export(project, Uri.parse("content://picture/destination"), { false })
            }
        }
        assertArrayEquals(bytes, record(selected.project.id).readBytes())
    }

    @Test fun consentedLegacyAdoptionRetainsExactIntentAcrossRecordRetryAndUndo() {
        val full = project()
        val sequence = full.sequence
        val legacy = full.copy(sequence = EditSequence(sequence.id, sequence.sources,
            sequence.clips.map { it.copy(visual = ClipVisual()) }, null, null, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays))
        val initial = store.create(legacy)
        val target = legacy.sequence.clips[1].id
        val before = store.selectClip(legacy.id, initial.revision, "select", target)
        val rejected = store.reviewSelectedPicture(legacy.id, before.revision, "unconfirmed", target, visual())
        assertFalse(rejected.canApply)
        assertFalse(rejected.adoptDefaultCanvas)
        assertTrue(rejected.diagnostics.single().startsWith("PICTURE_CANVAS_REQUIRED:"))
        val proposed = EditCommands.applySelectedPicture(before, before.revision, "consented", target, visual(), true)
        val saved = store.commit(legacy.id, before.revision, "consented", proposed.lastOperation!!.action)
        assertEquals(proposed, saved)
        assertEquals(CanvasVisual(), saved.project.sequence.canvas)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(saved, ProjectEditStateJson.decode(ProjectEditStateJson.encode(saved)))
        val bytes = record(legacy.id).readBytes()
        val retry = store.reviewSelectedPicture(legacy.id, before.revision, "consented", target, visual(), true) {
            throw AssertionError("Accepted canvas adoption must retry from its receipt before media work.")
        }
        assertTrue(retry.adoptDefaultCanvas)
        assertTrue(retry.alreadyAccepted)
        assertTrue(retry.canApply)
        assertNull(retry.plan)
        assertEquals(saved, store.commitSelectedPicture(retry))
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedPicture(legacy.id, before.revision, "consented", target, visual(), false)
        }
        val replace = store.reviewSelectedPicture(legacy.id, saved.revision, "replace-canvas", target, visual(), true)
        assertTrue(replace.adoptDefaultCanvas)
        assertFalse(replace.canApply)
        assertTrue(replace.diagnostics.single().startsWith("PICTURE_CANVAS_ALREADY_SET:"))
        assertThrows(IllegalArgumentException::class.java) { store.commitSelectedPicture(replace) }
        assertArrayEquals(bytes, record(legacy.id).readBytes())
        val undone = store.commit(legacy.id, saved.revision, "undo-consented", EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(target, undone.selectedClipId)
        assertNull(undone.project.sequence.canvas)
        assertEquals(undone, ProjectStore(context).readEditState(legacy.id))
    }

    private fun record(id: String) = File(File(root, "projects"), "$id.json")

    private fun project(): EditProject {
        val video = ProjectSource(id(), "content://picture/video", "video.mp4", 2_000_000)
        val musicSource = ProjectSource(id(), "content://picture/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorY = true)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000, audio = ClipAudio(true, -2000), speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 180)),
        )
        val assets = List(2) { index -> GraphicAsset(id(), "content://picture/png-$index", "$index.png", 4, 4, 100, "$index".repeat(64)) }
        val overlays = listOf(
            GraphicOverlay(id(), assets[0].id, 13, 799_999, visible = false),
            GraphicOverlay(id(), assets[1].id, 17, 799_997, opacity = 0.0),
        )
        return EditProject(id(), "Picture retention",
            EditSequence(id(), listOf(video, musicSource), clips, CanvasVisual(CanvasAspect.SQUARE, 0x123456),
                StaticTitle(id(), "Keep exact title", 21, 799_995),
                MusicTrack(id(), musicSource.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
                assets, overlays), 23, 31)
    }

    private fun visual() = ClipVisual(crop = NormalizedCrop(.1, .2, .8, .9), rotationDegrees = 270,
        mirrorX = true, mirrorY = true, positionX = .2, positionY = -.1, scale = 1.5,
        fitMode = VisualFitMode.FILL, exposureEv = .5, contrast = 1.25, saturation = .75)
    private fun id() = UUID.randomUUID().toString()
}
