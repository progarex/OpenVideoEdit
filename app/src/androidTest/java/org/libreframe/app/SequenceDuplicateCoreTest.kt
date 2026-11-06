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
class SequenceDuplicateCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-duplicate-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun normalStructuralReviewRequiresFirstNewDuplicateFrameNotTheOriginalFrame() {
        val source = ProjectSource(id(), "content://duplicate/source", "source.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000),
            SequenceClip(id(), source.id, 500_000, 600_000, 200_000))
        val before = ProjectEditState(EditProject(id(), "Structural review frames", EditSequence(id(), listOf(source), clips)),
            selectedClipId = clips[1].id)
        val duplicate = id()
        val saved = EditCommands.apply(before, 0, "duplicate", EditAction.DuplicateClip(clips[1].id, duplicate))
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val plan = SequenceRenderPlan(saved.project, saved.revision, visualRenderProfile(saved.project), listOf(proof))
        assertEquals(6, requireSequenceDuplicateFrame(plan, duplicate))
        val review = SequenceDuplicateReview(before.project.id, 0, "review", clips[1].id, duplicate,
            saved.project, plan, 6, emptyList(), true, "Reviewed.")
        assertEquals(saved.project, review.candidate)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceDuplicateReview(before.project.id, 0, "wrong-frame", clips[1].id, duplicate,
                saved.project, plan, 3, emptyList(), true, "Original frame is not the duplicate.")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceDuplicateReview(before.project.id, 0, "wrong-original", clips[0].id, duplicate,
                saved.project, plan, 6, emptyList(), true, "Not immediately after this original.")
        }
    }

    @Test fun recordThirteenContentEightRoundTripFailedSaveRetryAndUndoRedoKeepSourcesAndSelection() {
        val before = selected()
        val duplicate = id()
        val action = EditAction.DuplicateClip(before.selectedClipId!!, duplicate)
        val bytes = record(before.project.id).readBytes()
        deniedWrite(before.project.id) {
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "duplicate", action) }
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "duplicate", action)
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("DUPLICATE", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        val receipt = json.getJSONObject("lastOperation").getJSONObject("action")
        assertEquals("DUPLICATE_CLIP", receipt.stringValue("type"))
        assertEquals(duplicate, receipt.stringValue("duplicateClipId"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(duplicate, saved.selectedClipId)
        assertEquals(before.project.outputDurationUs + before.project.sequence.clips[1].durationUs, saved.project.outputDurationUs)
        assertEquals(before.referencedMedia, saved.referencedMedia)
        assertEquals(before.project.sources, saved.project.sources)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.first().id)
        val undo = store.commit(saved.project.id, navigation.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(redo, noMediaStore().readEditState(saved.project.id))
    }

    @Test fun recordTwelveIsReadOnlyUntilChangedSavePreservesItsExactBytes() {
        val before = selected()
        val legacy = JSONObject(ProjectEditStateJson.encode(before)).put("schemaVersion", 12)
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        record(before.project.id).writeBytes(bytes)
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val duplicate = id()
        val blocked = unavailableStore().reviewDuplicate(before.project.id, before.revision, "review", before.selectedClipId!!, duplicate)
        assertFalse(blocked.canApply)
        assertNotNull(blocked.candidate)
        assertFalse(migration(before.project.id).exists())
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "duplicate", EditAction.DuplicateClip(before.selectedClipId, duplicate))
        assertArrayEquals(bytes, migration(before.project.id).readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(before.project.id).readText()).longValue("schemaVersion"))
        assertEquals(saved, noMediaStore().readEditState(before.project.id))
        before.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun exactReceiptPrecedesProviderCancellationChangedSelectionRevisionAndIdentityCollision() {
        val before = selected()
        val original = before.selectedClipId!!
        val duplicate = id()
        val saved = store.commit(before.project.id, before.revision, "duplicate", EditAction.DuplicateClip(original, duplicate))
        val bytes = record(before.project.id).readBytes()
        val retry = noMediaStore().reviewDuplicate(before.project.id, before.revision, "duplicate", original, duplicate) {
            throw AssertionError("Receipt must precede cancellation and source access.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(saved, noMediaStore().commitDuplicate(retry))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewDuplicate(before.project.id, before.revision, "duplicate", original, id())
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewDuplicate(before.project.id, before.revision, "duplicate", duplicate, id())
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewDuplicate(before.project.id, saved.revision, "duplicate", original, duplicate)
        }
    }

    @Test fun wrongMissingStaleActiveAndHistoricalCollisionRejectBeforeProviderOrSave() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        val clip = before.selectedClipId!!
        val collision = store.reviewDuplicate(before.project.id, before.revision, "collision", clip, before.project.sequence.clips.first().id)
        assertFalse(collision.canApply)
        assertTrue(collision.diagnostics.single().startsWith("DUPLICATE_STRUCTURE:"))
        val wrong = store.reviewDuplicate(before.project.id, before.revision, "wrong", before.project.sequence.clips.first().id, id())
        assertTrue(wrong.diagnostics.single().startsWith("DUPLICATE_SELECTION:"))
        val missing = store.reviewDuplicate(before.project.id, before.revision, "missing", id(), id())
        assertTrue(missing.diagnostics.single().startsWith("DUPLICATE_MISSING:"))
        assertThrows(IllegalStateException::class.java) { store.reviewDuplicate(before.project.id, 0, "stale", clip, id()) }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val duplicate = id()
        val saved = store.commit(before.project.id, before.revision, "duplicate", EditAction.DuplicateClip(clip, duplicate))
        val undo = store.commit(saved.project.id, saved.revision, "undo", EditAction.Undo)
        val historical = store.reviewDuplicate(undo.project.id, undo.revision, "collision-history", clip, duplicate)
        assertFalse(historical.canApply)
        assertTrue(historical.diagnostics.single().contains("retained history"))
        assertEquals(undo, store.readEditState(before.project.id))
    }

    @Test fun newerDowngradedUnknownOrForgedDuplicateRecordsFailClosedWithoutRewriting() {
        val before = selected()
        val saved = store.commit(before.project.id, before.revision, "duplicate", EditAction.DuplicateClip(before.selectedClipId!!, id()))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.put("schemaVersion", 12) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("duplicateClipId", id()) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("clipId", saved.selectedClipId) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("ripple", true) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("type", "UNKNOWN_DUPLICATE") },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "UNKNOWN_DUPLICATE") },
            { it.getJSONArray("history").getJSONObject(0).put("beforeSelection", before.project.sequence.clips.first().id) },
            { it.getJSONArray("history").getJSONObject(0).put("afterSelection", before.selectedClipId) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("name", "Forged") },
        )
        for (mutate in mutations) {
            val bytes = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            record(before.project.id).writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(before.project.id) }
            assertThrows(Exception::class.java) { store.commit(before.project.id, saved.revision, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(bytes, record(before.project.id).readBytes())
        }
        val undo = EditCommands.apply(saved, saved.revision, "undo", EditAction.Undo)
        val downgraded = JSONObject(ProjectEditStateJson.encode(undo)).put("schemaVersion", 12)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(downgraded.toString()) }
    }

    @Test fun unavailableCandidateOrCancellationDoesNotSaveAndKeepsTheWholeDuplicatedGraph() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        val duplicate = id()
        val review = unavailableStore().reviewDuplicate(before.project.id, before.revision, "unavailable", before.selectedClipId!!, duplicate)
        assertFalse(review.canApply)
        assertTrue(review.diagnostics.single().startsWith("DUPLICATE_RENDER_UNAVAILABLE:"))
        assertEquals(duplicateProject(before.project, before.selectedClipId, duplicate), review.candidate)
        assertNull(review.plan)
        assertThrows(IllegalArgumentException::class.java) { store.commitDuplicate(review) }
        assertThrows(CancellationException::class.java) {
            ProjectStore(context).reviewDuplicate(before.project.id, before.revision, "cancel", before.selectedClipId, duplicate) { true }
        }
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    @Test fun unchangedTenClipTenSecondAndTwoVideoSourceCapsRejectBeforeAnyProviderOrOutput() {
        fun capped(clips: Int, duration: Long, videoSources: Int, reason: String) {
            val sources = (0 until videoSources).map { ProjectSource(id(), "content://duplicate/source-$it", "v$it.mp4", 10_000_000) }
            val items = (0 until clips).map { index ->
                SequenceClip(id(), sources[index % videoSources].id, 0, duration, duration * index)
            }
            val project = EditProject(id(), "Unchanged bounds", EditSequence(id(), sources, items))
            val initial = store.create(project)
            val bytes = record(project.id).readBytes()
            val review = store.reviewDuplicate(project.id, 0, id(), initial.selectedClipId!!, id())
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.single(), review.diagnostics.single().contains(reason))
            assertThrows(IllegalArgumentException::class.java) { store.commitDuplicate(review) }
            assertArrayEquals(bytes, record(project.id).readBytes())
        }
        capped(10, 100_000, 1, "RENDER_GRAPH_CAP")
        capped(1, 6_000_000, 1, "RENDER_DURATION_CAP")
        capped(3, 100_000, 3, "RENDER_GRAPH_CAP")
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(), "content://duplicate/video", "v.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://duplicate/music", "m.m4a", 2_000_000)
        val clips = listOf(SequenceClip(id(), video.id, 0, 100_000, 0),
            SequenceClip(id(), video.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 500_000, 600_000, 300_000))
        val asset = GraphicAsset(id(), "content://duplicate/png", "g.png", 4, 4, 100, "a".repeat(64))
        val project = EditProject(id(), "Duplicate metadata", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 400_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 400_000))), 7, 11)
        store.create(project)
        return store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }

    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("A metadata-only duplicate accessed a provider.")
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
    private fun migration(projectId: String) = File(record(projectId).parentFile, "$projectId.json.v12")
    private fun id() = UUID.randomUUID().toString()
}
