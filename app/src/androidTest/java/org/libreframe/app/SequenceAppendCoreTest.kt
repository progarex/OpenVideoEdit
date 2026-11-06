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
class SequenceAppendCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-append-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }
    @After fun cleanup() { check(root.deleteRecursively()) }

    @Test fun failedSaveRoundTripReceiptFirstRetryAndUndoRedoKeepSourcesAndSelection() {
        val before = selected()
        val source = incoming()
        val clip = id()
        val action = EditAction.AppendVideo(source, clip)
        val original = record(before.project.id).readBytes()
        deniedWrite(before.project.id) {
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "append", action) }
        }
        assertArrayEquals(original, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "append", action)
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("APPEND_VIDEO", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        assertEquals("APPEND_VIDEO", json.getJSONObject("lastOperation").getJSONObject("action").stringValue("type"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        val retry = noMediaStore().reviewAppendVideo(before.project.id, before.revision, "append", source, clip) {
            throw AssertionError("Exact receipt must precede media/cancellation/collision/revision checks.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertEquals(saved, noMediaStore().commitAppendVideo(retry))
        assertThrows(IllegalArgumentException::class.java) {
            noMediaStore().reviewAppendVideo(before.project.id, before.revision, "append", source.copy(displayName = "changed.mp4"), clip)
        }
        val undo = store.commit(saved.project.id, saved.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(clip, redo.selectedClipId)
        assertEquals(redo, noMediaStore().readEditState(saved.project.id))
    }

    @Test fun recordFourteenTrimAndItsExactMigrationCopyRemainIntactUntilChangedSave() {
        val initial = selected()
        val trimmed = store.commit(initial.project.id, initial.revision, "trim14",
            EditAction.TrimClip(initial.selectedClipId!!, 200_000, 266_667))
        val json = JSONObject(ProjectEditStateJson.encode(trimmed)).put("schemaVersion", 14)
        val bytes = (" \n" + json.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        record(trimmed.project.id).writeBytes(bytes)
        assertEquals(trimmed, store.readEditState(trimmed.project.id))
        val source = incoming()
        val clip = id()
        val blocked = unavailableStore().reviewAppendVideo(trimmed.project.id, trimmed.revision, "review", source, clip)
        assertFalse(blocked.canApply)
        assertNotNull(blocked.candidate)
        assertArrayEquals(bytes, record(trimmed.project.id).readBytes())
        val migration = File(record(trimmed.project.id).parentFile, "${trimmed.project.id}.json.v14")
        assertFalse(migration.exists())
        val saved = store.commit(trimmed.project.id, trimmed.revision, "append", EditAction.AppendVideo(source, clip))
        assertArrayEquals(bytes, migration.readBytes())
        assertEquals(trimmed.history, saved.history.dropLast(1))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(saved.project.id).readText()).longValue("schemaVersion"))
        val forged = JSONObject(ProjectEditStateJson.encode(saved)).put("schemaVersion", 14)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(forged.toString()) }
    }

    @Test fun invalidUnavailableCancelledOrStaleReviewCannotCommitOrChangeAcceptedBytes() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        fun rejected(source: ProjectSource, clip: String = id()) {
            val review = noMediaStore().reviewAppendVideo(before.project.id, before.revision, id(), source, clip)
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.single().startsWith("APPEND_STRUCTURE:"))
            assertThrows(IllegalArgumentException::class.java) { store.commitAppendVideo(review) }
        }
        rejected(incoming().copy(uri = before.project.videoSources.single().uri))
        rejected(incoming().copy(durationUs = 10_000_001))
        rejected(incoming(), before.selectedClipId!!)
        val unavailable = unavailableStore().reviewAppendVideo(before.project.id, before.revision, "unavailable", incoming(), id())
        assertFalse(unavailable.canApply)
        assertNotNull(unavailable.candidate)
        assertTrue(unavailable.diagnostics.single().startsWith("APPEND_RENDER_UNAVAILABLE:"))
        assertThrows(IllegalArgumentException::class.java) { store.commitAppendVideo(unavailable) }
        assertThrows(CancellationException::class.java) {
            ProjectStore(context).reviewAppendVideo(before.project.id, before.revision, "cancel", incoming(), id()) { true }
        }
        assertThrows(IllegalStateException::class.java) {
            noMediaStore().reviewAppendVideo(before.project.id, before.revision + 1, "stale", incoming(), id())
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        assertEquals(before, store.readEditState(before.project.id))
    }

    @Test fun reviewRequiresNewSourceIdentityAndNewSegmentFrameAndRejectsMixedAudioLayouts() {
        val before = selected(title = false)
        val source = incoming()
        val clip = id()
        val saved = EditCommands.apply(before, before.revision, "append", EditAction.AppendVideo(source, clip))
        val old = before.project.videoSources.single()
        val proofs = listOf(proof(old), proof(source, 90))
        val plan = SequenceRenderPlan(saved.project, saved.revision, visualRenderProfile(saved.project), proofs)
        assertEquals(6, requireSequenceAppendFrame(plan, clip))
        val review = SequenceAppendReview(before.project.id, before.revision, "review", source, clip,
            saved.project, plan, 6, emptyList(), true, "Reviewed full graph.")
        assertEquals(source.id, review.plan!!.schedule.frame(6).sourceId)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAppendReview(before.project.id, before.revision, "wrong-frame", source, clip,
                saved.project, plan, 0, emptyList(), true, "Old source frame cannot gate append.")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAppendReview(before.project.id, before.revision, "wrong-source", source.copy(uri = "content://wrong"), clip,
                saved.project, plan, 6, emptyList(), true, "Source snapshots bind exact identity.")
        }
        val withAudio = proofs.last().let { SequenceSourceSnapshot(it.sourceId, it.uri, it.durationUs, it.byteCount,
            it.sha256, it.formatFingerprint, it.width, it.height, it.rotationDegrees, it.videoPresentationTimesUs, 1, 48_000) }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(saved.project, saved.revision, visualRenderProfile(saved.project), listOf(proofs.first(), withAudio))
        }
    }

    private fun selected(title: Boolean = true): ProjectEditState {
        val source = ProjectSource(id(), "content://append/a", "a.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000))
        val project = EditProject(id(), "Append metadata", EditSequence(id(), listOf(source), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000).takeIf { title }), 7, 11)
        store.create(project)
        return store.selectClip(project.id, 0, "select", clips.last().id)
    }
    private fun incoming() = ProjectSource(id(), "content://append/${id()}", "b.mp4", 1_000_000)
    private fun proof(source: ProjectSource, rotation: Int = 0) = SequenceSourceSnapshot(source.id, source.uri, source.durationUs,
        1024, "a".repeat(64), "b".repeat(64), 320, 180, rotation, (0 until 30).map(::renderFrameTimeUs), 0, 0)
    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("Metadata-only append accessed a provider.")
    })
    private fun unavailableStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw IOException("Fixture media unavailable.")
    })
    private fun deniedWrite(project: String, action: () -> Unit) {
        val file = record(project)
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
    private fun record(project: String) = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "$project.json")
    private fun id() = UUID.randomUUID().toString()
}
