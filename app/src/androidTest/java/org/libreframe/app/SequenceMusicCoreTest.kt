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
class SequenceMusicCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-music-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver =
                throw AssertionError("An accepted project-music retry accessed a provider.")
        }
        store = ProjectStore(context)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun exactAcceptedRetryPrecedesAllProviderCancellationAndProofAccessWithoutDuplicateHistory() {
        val before = store.create(project())
        val change = music()
        val saved = store.commit(before.project.id, 0, "music", EditAction.SetAudio(change))
        val bytes = record(saved.project.id).readBytes()
        val retry = store.reviewSequenceMusic(saved.project.id, 0, "music", change) {
            throw AssertionError("Accepted music receipt must precede cancellation/native review.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertFalse(retry.canAudition)
        assertNull(retry.plan)
        assertNull(retry.analysis)
        assertEquals(saved.project, retry.candidate)
        assertEquals(saved, ProjectStore(context).commitSequenceMusic(retry))
        assertEquals(1, saved.history.size)
        assertArrayEquals(bytes, record(saved.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceMusic(saved.project.id, 1, "music", change)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceMusic(saved.project.id, 0, "music", AudioChange(music = MusicEdit.Remove))
        }
        val navigated = store.selectClip(saved.project.id, 1, "navigate", saved.project.sequence.clips.last().id)
        val navigatedBytes = record(saved.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSequenceMusic(retry) }
        assertEquals(navigated, store.readEditState(saved.project.id))
        assertArrayEquals(navigatedBytes, record(saved.project.id).readBytes())
    }

    @Test fun roundTripUndoRedoAndRemovalRetainEveryClipTitlePngCanvasSelectionAndHistorySourceReference() {
        val initial = store.create(project())
        val before = store.selectClip(initial.project.id, 0, "select", initial.project.sequence.clips[1].id)
        val change = music()
        val saved = store.commit(before.project.id, before.revision, "add", EditAction.SetAudio(change))
        assertEquals(saved, ProjectEditStateJson.decode(ProjectEditStateJson.encode(saved)))
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(before.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        saved.project.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val undo = store.commit(saved.project.id, saved.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        val removed = store.commit(saved.project.id, redo.revision, "remove", EditAction.SetAudio(AudioChange(music = MusicEdit.Remove)))
        assertNull(removed.project.sequence.musicTrack)
        assertEquals(before.project, removed.project)
        val source = (change.music as MusicEdit.Put).source
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        val retry = store.reviewSequenceMusic(saved.project.id, redo.revision, "remove", AudioChange(music = MusicEdit.Remove)) {
            throw AssertionError("Accepted removal must not reopen sources.")
        }
        assertTrue(retry.alreadyAccepted)
        assertEquals(removed, store.commitSequenceMusic(retry))
        assertEquals(saved.project, store.commit(saved.project.id, removed.revision, "undo-remove", EditAction.Undo).project)
    }

    @Test fun missingGraphCancellationStaleAndUnprovedAddOrRemovalCannotWriteOrOmitContent() {
        val before = store.create(project())
        val bytes = record(before.project.id).readBytes()
        val unavailable = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture originals are unavailable.")
        })
        val change = music()
        val blocked = unavailable.reviewSequenceMusic(before.project.id, 0, "missing", change)
        assertFalse(blocked.canApply)
        assertFalse(blocked.canAudition)
        assertFalse(blocked.canExport)
        assertEquals(audioProject(before.project, change), blocked.candidate)
        assertTrue(blocked.diagnostics.single().startsWith("AUDIO_REVIEW_UNAVAILABLE:"))
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceMusic(blocked) }
        assertThrows(CancellationException::class.java) {
            unavailable.reviewSequenceMusic(before.project.id, 0, "cancel", change) { true }
        }
        assertThrows(IllegalStateException::class.java) {
            unavailable.reviewSequenceMusic(before.project.id, 1, "stale", change)
        }
        val forged = AudioReview(before.project.id, 0, "unproved", change, blocked.candidate,
            null, null, emptyList(), true, false, false, "No native graph proof")
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceMusic(forged) }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, 0, "create", EditAction.SetAudio(change))
        val savedBytes = record(saved.project.id).readBytes()
        val removal = unavailable.reviewSequenceMusic(saved.project.id, 1, "remove", AudioChange(music = MusicEdit.Remove))
        assertFalse(removal.canApply)
        assertNull(removal.candidate!!.sequence.musicTrack)
        assertEquals(saved.project.sequence.clips, removal.candidate!!.sequence.clips)
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSequenceMusic(removal) }
        assertArrayEquals(savedBytes, record(saved.project.id).readBytes())
    }

    @Test fun narrowMusicApiRejectsAnySourceSoundChangeKeepAndOutOfBoundsBeforeNativeAccess() {
        val before = store.create(project())
        val bytes = record(before.project.id).readBytes()
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceMusic(before.project.id, 0, "keep", AudioChange())
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSequenceMusic(before.project.id, 0, "source",
                AudioChange(mapOf(before.selectedClipId!! to ClipAudio(true)), music().music))
        }
        val put = music().music as MusicEdit.Put
        val bounds = store.reviewSequenceMusic(before.project.id, 0, "bounds",
            AudioChange(music = put.copy(track = put.track.copy(projectStartUs = 700_001))))
        assertFalse(bounds.canApply)
        assertTrue(bounds.diagnostics.single().startsWith("AUDIO_STRUCTURE:"))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    private fun record(projectId: String) = File(File(root, "projects"), "$projectId.json")
    private fun music(): AudioChange {
        val source = ProjectSource(id(), "content://music/local", "music.m4a", 900_000)
        return AudioChange(music = MusicEdit.Put(source, MusicTrack(id(), source.id,
            100_001, 600_001, 150_001, -12_345, 50_001, 60_001)))
    }
    private fun id() = UUID.randomUUID().toString()
    private fun project(): EditProject {
        val video = ProjectSource(id(), "content://music/video", "video.mp4", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, audio = ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000, ClipVisual(rotationDegrees = 90),
                ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(mirrorX = true)),
        )
        val asset = GraphicAsset(id(), "content://music/png", "overlay.png", 4, 4, 100, "a".repeat(64))
        return EditProject(id(), "Project music", EditSequence(id(), listOf(video), clips, CanvasVisual(),
            StaticTitle(id(), "H\u0301H", 100_001, 699_999),
            graphicAssets = listOf(asset), graphicOverlays = listOf(GraphicOverlay(id(), asset.id, 17, 799_997))))
    }
}
