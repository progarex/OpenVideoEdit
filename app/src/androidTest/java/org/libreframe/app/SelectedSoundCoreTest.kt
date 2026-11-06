package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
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
class SelectedSoundCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "selected-sound-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getContentResolver(): ContentResolver =
                throw AssertionError("A metadata-only selected-sound path accessed a provider.")
        }
        store = ProjectStore(context)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun recordTenContentEightRetainsMusicPngOrderAndExactSelectedOnlyUndoRedo() {
        val before = selected()
        val proposed = proposal(before)
        val encoded = ProjectEditStateJson.encode(proposed)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(proposed, ProjectEditStateJson.decode(encoded))
        val saved = store.commit(before.project.id, before.revision, "sound", proposed.lastOperation!!.action)
        assertEquals(proposed, saved)
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.project.sequence.clips, saved.project.sequence.clips.map {
            if (it.id == before.selectedClipId) it.copy(audio = before.project.sequence.clips[1].audio) else it
        })
        assertEquals(before.project.renderSourceUris, saved.project.renderSourceUris)
        saved.project.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.last().id)
        val undone = store.commit(saved.project.id, navigation.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(before.selectedClipId, undone.selectedClipId)
        val redone = store.commit(saved.project.id, undone.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(before.selectedClipId, redone.selectedClipId)
        assertEquals(redone, ProjectStore(context).readEditState(saved.project.id))
    }

    @Test fun exactAcceptedReceiptRetriesWithoutNativeProofAndRejectsChangedPayloadOrLaterSelection() {
        val before = selected()
        val proposed = proposal(before)
        val saved = store.commit(before.project.id, before.revision, "sound", proposed.lastOperation!!.action)
        val bytes = record(saved.project.id).readBytes()
        val retry = store.reviewSelectedSound(saved.project.id, before.revision, "sound", before.selectedClipId!!, audio()) {
            throw AssertionError("An exact accepted receipt must precede new cancellation/native/source checks.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertFalse(retry.canAudition)
        assertFalse(retry.canExport)
        assertNull(retry.plan)
        assertNull(retry.analysis)
        assertEquals(saved.project, retry.candidate)
        assertEquals(saved, ProjectStore(context).commitSelectedSound(retry))
        assertArrayEquals(bytes, record(saved.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedSound(saved.project.id, before.revision, "sound", before.selectedClipId!!, audio().copy(muted = true))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedSound(saved.project.id, before.revision, "sound", before.selectedClipId!!, audio().copy(gainMilliDb = -3501))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedSound(saved.project.id, before.revision, "sound", saved.project.sequence.clips.first().id, audio())
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewSelectedSound(saved.project.id, saved.revision, "sound", before.selectedClipId!!, audio())
        }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.last().id)
        val navigationBytes = record(saved.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSelectedSound(retry) }
        assertEquals(navigation, store.readEditState(saved.project.id))
        assertArrayEquals(navigationBytes, record(saved.project.id).readBytes())
    }

    @Test fun wrongSelectionStaleNoOpCancellationAndMissingMediaDoNotWriteOrOmitTheCandidateGraph() {
        val initial = store.create(project())
        val target = initial.project.sequence.clips[1].id
        val wrong = store.reviewSelectedSound(initial.project.id, 0, "wrong", target, audio())
        assertFalse(wrong.canApply)
        assertTrue(wrong.diagnostics.single().startsWith("AUDIO_SELECTION:"))
        val before = store.selectClip(initial.project.id, 0, "select", target)
        val bytes = record(before.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) {
            store.reviewSelectedSound(before.project.id, 0, "stale", target, audio())
        }
        val unavailable = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture source access is unavailable.")
        })
        val unchanged = unavailable.reviewSelectedSound(before.project.id, before.revision, "no-op", target,
            before.project.sequence.clips[1].audio)
        assertTrue(unchanged.diagnostics.any { it.startsWith("AUDIO_NO_CHANGE:") })
        assertFalse(unchanged.canApply)
        assertFalse(unchanged.canAudition)
        assertFalse(unchanged.canExport)
        assertEquals(before.project, unchanged.candidate)
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSelectedSound(unchanged) }
        val blocked = unavailable.reviewSelectedSound(before.project.id, before.revision, "missing", target, audio())
        assertFalse(blocked.canApply)
        assertFalse(blocked.canAudition)
        assertFalse(blocked.canExport)
        assertTrue(blocked.diagnostics.single().startsWith("AUDIO_REVIEW_UNAVAILABLE:"))
        assertEquals(proposal(before).project, blocked.candidate)
        assertThrows(IllegalArgumentException::class.java) { unavailable.commitSelectedSound(blocked) }
        assertThrows(CancellationException::class.java) {
            store.reviewSelectedSound(before.project.id, before.revision, "cancel", target, audio()) { true }
        }
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    @Test fun failedAtomicSaveRetainsExactAcceptedGraphAndRetryReceiptAfterReopen() {
        val before = selected()
        val action = proposal(before).lastOperation!!.action
        val file = record(before.project.id)
        val bytes = file.readBytes()
        val directory = file.parentFile!!
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file.path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file.path, 0x100)
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "sound", action) }
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file.exists()) Os.chmod(file.path, fileMode)
        }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(before, store.readEditState(before.project.id))
        val saved = store.commit(before.project.id, before.revision, "sound", action)
        val savedBytes = file.readBytes()
        val reopened = ProjectStore(context)
        val retry = reopened.reviewSelectedSound(saved.project.id, before.revision, "sound", before.selectedClipId!!, audio())
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, reopened.commitSelectedSound(retry))
        assertEquals(1, saved.history.size)
        assertArrayEquals(savedBytes, file.readBytes())
        assertEquals(before.project, store.commit(saved.project.id, saved.revision, "undo", EditAction.Undo).project)
    }

    @Test fun selectedCommitRejectsUnprovedMultiClipOrMusicChangesAndLeavesLegacyRemovalUntouched() {
        val before = selected()
        val target = before.selectedClipId!!
        val changes = listOf(
            AudioChange(),
            AudioChange(mapOf(target to audio(), before.project.sequence.clips.first().id to audio())),
            AudioChange(mapOf(target to audio()), MusicEdit.Remove),
            AudioChange(mapOf(target to audio()), MusicEdit.Put(
                before.project.sources.single { it.id == before.project.sequence.musicTrack!!.sourceId },
                before.project.sequence.musicTrack!!)),
            AudioChange(mapOf(target to audio())),
        )
        val bytes = record(before.project.id).readBytes()
        changes.forEach { change ->
            val unproved = AudioReview(before.project.id, before.revision, "unproved", change, before.project,
                null, null, emptyList(), true, false, false, "Not a native review.")
            assertThrows(IllegalArgumentException::class.java) { store.commitSelectedSound(unproved) }
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val legacy = EditProject.create("Legacy", "content://sound/legacy", "legacy.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://sound/legacy-music", "legacy.m4a", 1_000_000)
        val withMusic = legacy.withAudio(AudioChange(music = MusicEdit.Put(music, MusicTrack(id(), music.id, 0, 500_000, 0))))
        store.create(withMusic)
        val removal = store.reviewAudio(legacy.id, 0, "legacy-remove", AudioChange(music = MusicEdit.Remove))
        assertTrue(removal.canApply)
        assertNull(removal.plan)
        val removed = store.commitAudio(removal)
        assertNull(removed.project.sequence.musicTrack)
        assertThrows(IllegalArgumentException::class.java) { store.commitSelectedSound(removal) }
        assertEquals(removed, store.commitAudio(removal))
    }

    private fun selected(): ProjectEditState {
        val initial = store.create(project())
        return store.selectClip(initial.project.id, 0, "select", initial.project.sequence.clips[1].id)
    }
    private fun proposal(state: ProjectEditState) =
        EditCommands.applySelectedSound(state, state.revision, "sound", state.selectedClipId!!, audio())
    private fun record(projectId: String) = File(File(root, "projects"), "$projectId.json")
    private fun audio() = ClipAudio(false, -3500)
    private fun id() = UUID.randomUUID().toString()

    private fun project(): EditProject {
        val video = ProjectSource(id(), "content://sound/video", "video.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://sound/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorY = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000,
                ClipVisual(rotationDegrees = 90, scale = 1.5, exposureEv = .5), ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = List(2) { index -> GraphicAsset(id(), "content://sound/png-$index", "$index.png", 4, 4, 100, "$index".repeat(64)) }
        val overlays = listOf(
            GraphicOverlay(id(), assets[1].id, 13, 799_999, visible = false),
            GraphicOverlay(id(), assets[0].id, 17, 799_997, opacity = 0.0),
        )
        return EditProject(id(), "Sound retention",
            EditSequence(id(), listOf(video, music), clips, CanvasVisual(CanvasAspect.SQUARE, 0x123456),
                StaticTitle(id(), "Keep exact title", 21, 799_995),
                MusicTrack(id(), music.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
                assets, overlays), 23, 31)
    }
}
