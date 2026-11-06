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
class SequenceTrimCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-trim-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun failedSaveRoundTripReceiptFirstRetryAndUndoRedoKeepSourcesAndSelection() {
        val before = selected()
        val action = EditAction.TrimClip(before.selectedClipId!!, 300_000, 400_000)
        val bytes = record(before.project.id).readBytes()
        deniedWrite(before.project.id) {
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "trim", action) }
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "trim", action)
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("TRIM_CLIP", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        val receipt = json.getJSONObject("lastOperation").getJSONObject("action")
        assertEquals("TRIM_CLIP", receipt.stringValue("type"))
        assertEquals(300_000L, receipt.longValue("sourceStartUs"))
        assertEquals(400_000L, receipt.longValue("sourceEndUs"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(before.project.sources, saved.project.sources)
        assertEquals(before.referencedMedia, saved.referencedMedia)
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val retry = noMediaStore().reviewTrimClip(before.project.id, before.revision, "trim",
            before.selectedClipId, 300_000, 400_000) { throw AssertionError("Exact receipt must precede media/cancellation.") }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertEquals(saved, noMediaStore().commitTrimClip(retry))
        assertThrows(IllegalArgumentException::class.java) {
            noMediaStore().reviewTrimClip(before.project.id, before.revision, "trim", before.selectedClipId, 333_333, 400_000)
        }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.first().id)
        val undo = store.commit(saved.project.id, navigation.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(redo, noMediaStore().readEditState(saved.project.id))
        assertEquals(before.referencedMedia, redo.referencedMedia)
    }

    @Test fun recordThirteenRemainsReadOnlyUntilSaveAndItsExactMigrationCopyIsKept() {
        val before = selected()
        val legacy = JSONObject(ProjectEditStateJson.encode(before)).put("schemaVersion", 13)
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        record(before.project.id).writeBytes(bytes)
        assertEquals(before, store.readEditState(before.project.id))
        val review = unavailableStore().reviewTrimClip(before.project.id, before.revision, "review",
            before.selectedClipId!!, 300_000, 400_000)
        assertFalse(review.canApply)
        assertNotNull(review.candidate)
        assertFalse(migration(before.project.id).exists())
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "trim", EditAction.TrimClip(before.selectedClipId, 300_000, 400_000))
        assertArrayEquals(bytes, migration(before.project.id).readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(before.project.id).readText()).longValue("schemaVersion"))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        val forged = JSONObject(ProjectEditStateJson.encode(saved)).put("schemaVersion", 13)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(forged.toString()) }
        before.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun invalidNoOpSelectionAndFixedClocksRejectBeforeMediaWithoutAnySave() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        fun rejected(clip: String, start: Long, end: Long, code: String) {
            val review = noMediaStore().reviewTrimClip(before.project.id, before.revision, id(), clip, start, end)
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.single(), review.diagnostics.single().contains(code))
            assertThrows(IllegalArgumentException::class.java) { store.commitTrimClip(review) }
            assertEquals(before, store.readEditState(before.project.id))
            assertArrayEquals(bytes, record(before.project.id).readBytes())
        }
        rejected(before.selectedClipId!!, 200_000, 1_200_000, "TRIM_NO_CHANGE")
        rejected(before.selectedClipId, -1, 400_000, "TRIM_SOURCE_RANGE")
        rejected(before.selectedClipId, 300_000, 4_000_001, "TRIM_SOURCE_RANGE")
        rejected(before.project.sequence.clips.first().id, 0, 100_000, "TRIM_SELECTION")
        rejected(id(), 0, 100_000, "TRIM_MISSING")
        rejected(before.selectedClipId, 300_000, 333_333, "TRIM_MUSIC_RANGE")
        assertThrows(IllegalStateException::class.java) {
            noMediaStore().reviewTrimClip(before.project.id, 0, "stale", before.selectedClipId, 300_000, 400_000)
        }
    }

    @Test fun unavailableCancelledAndOutOfProfileReviewsCannotCommitOrTouchAcceptedBytes() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        val review = unavailableStore().reviewTrimClip(before.project.id, before.revision, "unavailable",
            before.selectedClipId!!, 300_000, 400_000)
        assertFalse(review.canApply)
        assertTrue(review.diagnostics.single().startsWith("TRIM_RENDER_UNAVAILABLE:"))
        assertEquals(trimClipProject(before.project, before.selectedClipId, 300_000, 400_000), review.candidate)
        assertThrows(IllegalArgumentException::class.java) { store.commitTrimClip(review) }
        assertThrows(CancellationException::class.java) {
            ProjectStore(context).reviewTrimClip(before.project.id, before.revision, "cancel", before.selectedClipId, 300_000, 400_000) { true }
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val source = ProjectSource(id(), "content://trim/cap", "cap.mp4", 10_000_000)
        val clip = SequenceClip(id(), source.id, 0, 1_000_000, 0, speed = ClipSpeed.HALF)
        val capped = store.create(EditProject(id(), "Cap", EditSequence(id(), listOf(source), listOf(clip))))
        val capBytes = record(capped.project.id).readBytes()
        val blocked = noMediaStore().reviewTrimClip(capped.project.id, 0, "cap", clip.id, 0, 6_000_000)
        assertFalse(blocked.canApply)
        assertTrue(blocked.diagnostics.single(), blocked.diagnostics.single().contains("RENDER_DURATION_CAP"))
        assertArrayEquals(capBytes, record(capped.project.id).readBytes())
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(), "content://trim/video", "v.mp4", 4_000_000)
        val music = ProjectSource(id(), "content://trim/music", "m.m4a", 4_000_000)
        val clips = listOf(SequenceClip(id(), video.id, 0, 100_000, 0),
            SequenceClip(id(), video.id, 200_000, 1_200_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 500_000, 600_000, 2_100_000))
        val asset = GraphicAsset(id(), "content://trim/png", "g.png", 4, 4, 100, "a".repeat(64))
        val project = EditProject(id(), "Trim metadata", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 400_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 300_000))), 7, 11)
        store.create(project)
        return store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }
    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("A metadata-only trim accessed a provider.")
    })
    private fun unavailableStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw IOException("Fixture media access is unavailable.")
    })
    private fun deniedWrite(projectId: String, action: () -> Unit) {
        val file = record(projectId)
        val directory = file.parentFile!!
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file.path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file.path, 0x100)
            action()
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file.exists()) Os.chmod(file.path, fileMode)
        }
    }
    private fun record(projectId: String) = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "$projectId.json")
    private fun migration(projectId: String) = File(record(projectId).parentFile, "$projectId.json.v13")
    private fun id() = UUID.randomUUID().toString()
}
