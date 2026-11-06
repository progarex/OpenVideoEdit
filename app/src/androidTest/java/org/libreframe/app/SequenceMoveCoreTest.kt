package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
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
class SequenceMoveCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-move-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun admittedMoveReviewRequiresTheExactSelectedFrameAndTarget() {
        val source = ProjectSource(id(), "content://move/source", "source.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000),
            SequenceClip(id(), source.id, 500_000, 600_000, 200_000))
        val before = ProjectEditState(EditProject(id(), "Admitted review frames", EditSequence(id(), listOf(source), clips)),
            selectedClipId = clips[1].id)
        store.create(before.project)
        val selected = store.selectClip(before.project.id, 0, "select", clips[1].id)
        val saved = store.commit(before.project.id, selected.revision, "move", EditAction.MoveClip(clips[1].id, 2))
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val plan = SequenceRenderPlan(saved.project, saved.revision, visualRenderProfile(saved.project), listOf(proof))
        assertEquals(6, requireSequenceMoveFrame(plan, clips[1].id))
        val review = SequenceMoveReview(before.project.id, selected.revision, "review", clips[1].id, 2,
            saved.project, plan, 6, emptyList(), true, "Reviewed.")
        assertEquals(saved.project, review.candidate)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceMoveReview(before.project.id, selected.revision, "wrong-frame", clips[1].id, 2,
                saved.project, plan, 5, emptyList(), true, "Wrong selected frame.")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceMoveReview(before.project.id, selected.revision, "wrong-position", clips[1].id, 1,
                saved.project, plan, 6, emptyList(), true, "Wrong target.")
        }
    }

    @Test fun currentRecordContentEightRoundTripKeepsWholeGraphSourcesAndHistoricalUndoRedoSelection() {
        val before = selected()
        val saved = store.commit(before.project.id, before.revision, "move", EditAction.MoveClip(before.selectedClipId!!, 2))
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("MOVE", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        val action = json.getJSONObject("lastOperation").getJSONObject("action")
        assertEquals("MOVE_CLIP", action.stringValue("type"))
        assertEquals(2L, action.longValue("targetIndex"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(before.project.outputDurationUs, saved.project.outputDurationUs)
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
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(redo, noMediaStore().readEditState(saved.project.id))
    }

    @Test fun recordElevenIsReadOnlyUntilAChangedSavePreservesItsExactBytes() {
        val before = selected()
        val legacy = JSONObject(ProjectEditStateJson.encode(before)).put("schemaVersion", 11)
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        record(before.project.id).writeBytes(bytes)
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val blocked = unavailableStore().reviewMove(before.project.id, before.revision, "review", before.selectedClipId!!, 2)
        assertFalse(blocked.canApply)
        assertNotNull(blocked.candidate)
        assertFalse(migration(before.project.id).exists())
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "move", EditAction.MoveClip(before.selectedClipId, 2))
        assertArrayEquals(bytes, migration(before.project.id).readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(before.project.id).readText()).longValue("schemaVersion"))
        assertEquals(saved, noMediaStore().readEditState(before.project.id))
    }

    @Test fun exactReceiptRetryPrecedesAllProviderCancellationAndTargetNoOpChecksWithoutWriting() {
        val before = selected()
        val clip = before.selectedClipId!!
        val saved = store.commit(before.project.id, before.revision, "move", EditAction.MoveClip(clip, 2))
        val bytes = record(before.project.id).readBytes()
        val retry = noMediaStore().reviewMove(before.project.id, before.revision, "move", clip, 2) {
            throw AssertionError("Receipt reconciliation must precede cancellation and source access.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(saved, noMediaStore().commitMove(retry))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewMove(before.project.id, before.revision, "move", clip, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewMove(before.project.id, before.revision, "move", saved.project.sequence.clips.first().id, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewMove(before.project.id, saved.revision, "move", clip, 2)
        }
        val navigation = store.selectClip(saved.project.id, saved.revision, "later", clip)
        assertThrows(IllegalStateException::class.java) { noMediaStore().commitMove(retry) }
        assertEquals(navigation, store.readEditState(saved.project.id))
    }

    @Test fun noOpBoundaryWrongSelectionMissingAndStaleTargetsRejectBeforeProviderAccessOrSave() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        val clip = before.selectedClipId!!
        for ((target, reason) in listOf(-1 to "MOVE_BOUNDARY", 1 to "MOVE_NO_CHANGE", 3 to "MOVE_BOUNDARY")) {
            val review = store.reviewMove(before.project.id, before.revision, id(), clip, target)
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.single(), review.diagnostics.single().contains(reason))
            assertThrows(IllegalArgumentException::class.java) { store.commitMove(review) }
        }
        val wrong = store.reviewMove(before.project.id, before.revision, id(), before.project.sequence.clips.first().id, 2)
        assertTrue(wrong.diagnostics.single().startsWith("MOVE_SELECTION:"))
        val missing = store.reviewMove(before.project.id, before.revision, id(), id(), 2)
        assertTrue(missing.diagnostics.single().startsWith("MOVE_MISSING:"))
        assertThrows(IllegalStateException::class.java) { store.reviewMove(before.project.id, 0, id(), clip, 2) }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        assertEquals(before, store.readEditState(before.project.id))
    }

    @Test fun newerDowngradedUnknownOrForgedMoveHistoryAndReceiptFailClosedWithoutRewriting() {
        val before = selected()
        val saved = store.commit(before.project.id, before.revision, "move", EditAction.MoveClip(before.selectedClipId!!, 2))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.put("schemaVersion", 11) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("targetIndex", 0) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("targetIndex", 2.5) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("targetIndex", Long.MAX_VALUE) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("clipId", saved.project.sequence.clips.first().id) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("ripple", true) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("type", "UNKNOWN_MOVE") },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "UNKNOWN_MOVE") },
            { it.getJSONArray("history").getJSONObject(0).put("beforeSelection", before.project.sequence.clips.first().id) },
            { it.getJSONArray("history").getJSONObject(0).put("afterSelection", saved.project.sequence.clips.first().id) },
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
        val downgraded = JSONObject(ProjectEditStateJson.encode(undo)).put("schemaVersion", 11)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(downgraded.toString()) }
    }

    @Test fun unavailableCandidateOrCancellationDoesNotSaveAndKeepsTheWholeReorderedGraph() {
        val before = selected()
        val bytes = record(before.project.id).readBytes()
        val review = unavailableStore().reviewMove(before.project.id, before.revision, "unavailable", before.selectedClipId!!, 2)
        assertFalse(review.canApply)
        assertTrue(review.diagnostics.single().startsWith("MOVE_RENDER_UNAVAILABLE:"))
        assertEquals(moveProject(before.project, before.selectedClipId, 2), review.candidate)
        assertNull(review.plan)
        assertThrows(IllegalArgumentException::class.java) { store.commitMove(review) }
        assertThrows(CancellationException::class.java) {
            ProjectStore(context).reviewMove(before.project.id, before.revision, "cancel", before.selectedClipId, 2) { true }
        }
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    @Test fun nativeCandidateReproofAndFailedSaveRetryKeepExactFramesAndProtectedSourceBytes() {
        val (source, before) = nativeSelected()
        val originalSource = source.readBytes()
        val native = ProjectStore(context)
        val review = native.reviewMove(before.project.id, before.revision, "native-move", before.selectedClipId!!, 2)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val plan = review.plan!!
        assertEquals(6, review.frameIndex)
        assertEquals(listOf(0, 1, 2, 15, 16, 17, 6, 6, 7, 7, 8, 8), (0 until plan.schedule.frameCount).map {
            plan.sources.single().videoPresentationTimesUs.indexOf(plan.schedule.frame(it).sourceTimeUs)
        })
        val original = record(before.project.id).readBytes()
        deniedWrite(before.project.id) { assertThrows(Exception::class.java) { native.commitMove(review) } }
        assertArrayEquals(original, record(before.project.id).readBytes())
        assertEquals(before, noMediaStore().readEditState(before.project.id))
        val saved = native.commitMove(review)
        assertEquals(review.candidate, saved.project)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(saved, noMediaStore().readEditState(before.project.id))
        assertEquals(saved, noMediaStore().commitMove(review))
        assertEquals(1, saved.history.size)
        assertArrayEquals(originalSource, source.readBytes())
    }

    @Test fun selectionRevisionAndSourceChangesAfterNativeReviewRejectWithoutPersistingTheMove() {
        val (source, before) = nativeSelected()
        val native = ProjectStore(context)
        val review = native.reviewMove(before.project.id, before.revision, "stale", before.selectedClipId!!, 2)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val navigation = store.selectClip(before.project.id, before.revision, "navigate", before.selectedClipId)
        val bytes = record(before.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { native.commitMove(review) }
        val fresh = native.reviewMove(before.project.id, navigation.revision, "changed-source", before.selectedClipId, 2)
        assertTrue(fresh.receiptText + fresh.diagnostics, fresh.canApply)
        val sourceBytes = source.readBytes()
        try {
            source.appendBytes(byteArrayOf(42))
            assertThrows(Exception::class.java) { native.commitMove(fresh) }
            assertEquals(navigation, noMediaStore().readEditState(before.project.id))
            assertArrayEquals(bytes, record(before.project.id).readBytes())
        } finally { source.writeBytes(sourceBytes) }
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(), "content://move/video", "v.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://move/music", "m.m4a", 2_000_000)
        val clips = listOf(SequenceClip(id(), video.id, 0, 100_000, 0),
            SequenceClip(id(), video.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 500_000, 600_000, 300_000))
        val assets = listOf(GraphicAsset(id(), "content://move/png", "g.png", 4, 4, 100, "a".repeat(64)))
        val project = EditProject(id(), "Move metadata", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 400_000, 0),
            assets, listOf(GraphicOverlay(id(), assets.single().id, 0, 400_000))), 7, 11)
        store.create(project)
        return store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }

    private fun nativeSelected(): Pair<File, ProjectEditState> {
        val file = File(root, "source.mp4").also { VisualRenderFixtures.write(it) }
        val source = ProjectSource(id(), Uri.fromFile(file).toString(), file.name, 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000))
        val project = EditProject(id(), "Native move candidate", EditSequence(id(), listOf(source), clips), 7, 11)
        store.create(project)
        return file to store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }

    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("A metadata-only move accessed a provider.")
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
    private fun migration(projectId: String) = File(record(projectId).parentFile, "$projectId.json.v11")
    private fun id() = UUID.randomUUID().toString()
}
