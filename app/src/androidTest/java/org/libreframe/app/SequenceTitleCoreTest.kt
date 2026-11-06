package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class SequenceTitleCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-title-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver =
                throw AssertionError("An accepted project-title retry accessed a provider.")
        }
        store = ProjectStore(context)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun exactAcceptedRetryPrecedesAllSourceAndCancellationAccessAndNeverDuplicatesHistory() {
        val before = store.create(project())
        val change = TitleChange(title())
        val saved = store.commit(before.project.id, before.revision, "title", EditAction.SetTitle(change))
        val bytes = record(saved.project.id).readBytes()
        val retry = store.reviewSequenceTitle(saved.project.id, before.revision, "title", change) {
            throw AssertionError("An accepted project-title receipt must precede cancellation/native review.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.proof)
        assertEquals(saved.project, retry.candidate)
        assertEquals(saved, ProjectStore(context).commitSequenceTitle(retry))
        assertEquals(1, saved.history.size)
        assertArrayEquals(bytes, record(saved.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceTitle(saved.project.id, before.revision, "title",
                change.copy(title = change.title!!.copy(text = "Different")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceTitle(saved.project.id, saved.revision, "title", change)
        }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.last().id)
        val selectedBytes = record(saved.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSequenceTitle(retry) }
        assertEquals(navigation, store.readEditState(saved.project.id))
        assertArrayEquals(selectedBytes, record(saved.project.id).readBytes())
    }

    @Test fun metadataRoundTripUndoRedoAndDeleteKeepClipsMusicPngCanvasAndSourceReferencesExact() {
        val initial = store.create(project())
        val before = store.selectClip(initial.project.id, 0, "select", initial.project.sequence.clips[1].id)
        val change = TitleChange(title())
        val saved = store.commit(before.project.id, before.revision, "title", EditAction.SetTitle(change))
        assertEquals(saved, ProjectEditStateJson.decode(ProjectEditStateJson.encode(saved)))
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(before.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.project.renderSourceUris, saved.project.renderSourceUris)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        saved.project.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val undo = store.commit(saved.project.id, saved.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        val removed = store.commit(saved.project.id, redo.revision, "remove", EditAction.SetTitle(TitleChange(null)))
        assertNull(removed.project.sequence.staticTitle)
        val retry = store.reviewSequenceTitle(saved.project.id, redo.revision, "remove", TitleChange(null)) {
            throw AssertionError("Accepted deletion must not reopen sources.")
        }
        assertTrue(retry.alreadyAccepted)
        assertEquals(removed, store.commitSequenceTitle(retry))
        assertEquals(saved.project, store.commit(saved.project.id, removed.revision, "undo-remove", EditAction.Undo).project)
    }

    @Test fun missingNativeGraphCancellationStaleAndUnprovedRemovalCannotWriteOrOmitContent() {
        val before = store.create(project())
        val bytes = record(before.project.id).readBytes()
        val unavailable = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture originals are unavailable.")
        })
        val change = TitleChange(title())
        val blocked = unavailable.reviewSequenceTitle(before.project.id, 0, "missing", change)
        assertFalse(blocked.canApply)
        assertFalse(blocked.alreadyAccepted)
        assertEquals(titleProject(before.project, change), blocked.candidate)
        assertTrue(blocked.diagnostics.single().startsWith("TITLE_RENDER_UNAVAILABLE:"))
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceTitle(blocked) }
        assertThrows(CancellationException::class.java) {
            unavailable.reviewSequenceTitle(before.project.id, 0, "cancel", change) { true }
        }
        assertThrows(IllegalStateException::class.java) {
            unavailable.reviewSequenceTitle(before.project.id, 1, "stale", change)
        }
        val forged = TitleReview(before.project.id, 0, "unproved", change, blocked.candidate,
            null, null, emptyList(), true, "No native proof")
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceTitle(forged) }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, 0, "create", EditAction.SetTitle(change))
        val savedBytes = record(saved.project.id).readBytes()
        val removal = unavailable.reviewSequenceTitle(saved.project.id, saved.revision, "remove", TitleChange(null))
        assertFalse(removal.canApply)
        assertNull(removal.candidate!!.sequence.staticTitle)
        assertEquals(saved.project.sequence.clips, removal.candidate!!.sequence.clips)
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceTitle(removal) }
        assertArrayEquals(savedBytes, record(saved.project.id).readBytes())
    }

    @Test fun structuralNoOpOutOfBoundsAndImplicitCanvasAreRejectedBeforeNativeSourceAccess() {
        val before = store.create(project())
        val bytes = record(before.project.id).readBytes()
        val noOp = store.reviewSequenceTitle(before.project.id, 0, "none", TitleChange(null))
        assertFalse(noOp.canApply)
        assertTrue(noOp.diagnostics.single().startsWith("TITLE_NO_CHANGE:"))
        val bounds = store.reviewSequenceTitle(before.project.id, 0, "bounds", TitleChange(title().copy(endUs = 800_001)))
        assertFalse(bounds.canApply)
        assertTrue(bounds.diagnostics.single().startsWith("TITLE_STRUCTURE:"))
        assertNull(bounds.candidate)
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val legacy = before.project.copy(id = id(), sequence = EditSequence(id(), before.project.sources,
            before.project.sequence.clips.map { it.copy(visual = ClipVisual()) }, musicTrack = before.project.sequence.musicTrack,
            graphicAssets = before.project.sequence.graphicAssets, graphicOverlays = before.project.sequence.graphicOverlays))
        store.create(legacy)
        val implicit = store.reviewSequenceTitle(legacy.id, 0, "implicit", TitleChange(title()))
        assertFalse(implicit.canApply)
        assertTrue(implicit.diagnostics.single().startsWith("TITLE_STRUCTURE:"))
        assertNull(store.readEditState(legacy.id)!!.project.sequence.canvas)
        assertThrows(IllegalArgumentException::class.java) { legacy.requireSingleClipWorkflow() }
    }

    private fun record(projectId: String) = File(File(root, "projects"), "$projectId.json")
    private fun title() = StaticTitle(id(), "H\u0301H עברית", 100_001, 699_999)
    private fun id() = UUID.randomUUID().toString()
    private fun project(): EditProject {
        val video = ProjectSource(id(), "content://title/video", "video.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://title/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, audio = ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000, ClipVisual(rotationDegrees = 90),
                ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(mirrorX = true)),
        )
        val asset = GraphicAsset(id(), "content://title/png", "overlay.png", 4, 4, 100, "a".repeat(64))
        return EditProject(id(), "Project title", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            musicTrack = MusicTrack(id(), music.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
            graphicAssets = listOf(asset), graphicOverlays = listOf(GraphicOverlay(id(), asset.id, 17, 799_997))))
    }
}
