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
class SequenceDeleteCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-delete-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun currentRecordContentEightRoundTripsCompleteDeleteGraphAndHistoricalSelectionUndoRedo() {
        val before = selected()
        val action = EditAction.DeleteClip(before.selectedClipId!!)
        val saved = store.commit(before.project.id, before.revision, "delete", action)
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("DELETE", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        assertEquals("DELETE_CLIP", json.getJSONObject("lastOperation").getJSONObject("action").stringValue("type"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(before.project.sequence.sources, saved.project.sequence.sources)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.project.sequence.clips.last().id, saved.selectedClipId)
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.first().id)
        val undone = store.commit(saved.project.id, navigation.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(before.selectedClipId, undone.selectedClipId)
        assertEquals(undone, noMediaStore().readEditState(saved.project.id))
        val redone = store.commit(saved.project.id, undone.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(saved.selectedClipId, redone.selectedClipId)
        assertEquals(saved.history, redone.history)
        assertEquals(redone, ProjectEditStateJson.decode(ProjectEditStateJson.encode(redone)))
    }

    @Test fun receiptFirstRetryNeedsNeitherDeletedSelectionSourceAccessNorCancellationAndDoesNotWrite() {
        val before = selected()
        val target = before.selectedClipId!!
        val saved = store.commit(before.project.id, before.revision, "accepted", EditAction.DeleteClip(target))
        val bytes = record(saved.project.id).readBytes()
        val retry = noMediaStore().reviewDelete(saved.project.id, before.revision, "accepted", target) {
            throw AssertionError("Accepted delete reconciliation must precede cancellation and source validation.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(saved.project, retry.candidate)
        assertEquals(saved.selectedClipId, retry.selectedClipId)
        assertEquals(saved, noMediaStore().commitDelete(retry))
        assertArrayEquals(bytes, record(saved.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewDelete(saved.project.id, before.revision, "accepted", saved.selectedClipId!!)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewDelete(saved.project.id, saved.revision, "accepted", target)
        }
        val missing = store.reviewDelete(saved.project.id, saved.revision, "missing", target)
        assertFalse(missing.canApply)
        assertTrue(missing.diagnostics.single().startsWith("DELETE_MISSING:"))
        val navigation = store.selectClip(saved.project.id, saved.revision, "later", saved.selectedClipId!!)
        val laterBytes = record(saved.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { noMediaStore().commitDelete(retry) }
        assertEquals(navigation, store.readEditState(saved.project.id))
        assertArrayEquals(laterBytes, record(saved.project.id).readBytes())
    }

    @Test fun wrongMissingStaleFinalAndEveryProjectClockOverrunRejectBeforeSourceAccessOrSave() {
        val before = selected()
        val project = before.project
        val bytes = record(project.id).readBytes()
        val wrong = store.reviewDelete(project.id, before.revision, "wrong", project.sequence.clips.first().id)
        assertTrue(wrong.diagnostics.single().startsWith("DELETE_SELECTION:"))
        assertFalse(wrong.canApply)
        assertFalse(store.reviewDelete(project.id, before.revision, "missing", id()).canApply)
        assertThrows(IllegalStateException::class.java) {
            store.reviewDelete(project.id, 0, "stale", before.selectedClipId!!)
        }
        assertArrayEquals(bytes, record(project.id).readBytes())
        val first = project.sequence.clips.first()
        val lastOnly = project.copy(sequence = EditSequence(project.sequence.id, project.sources,
            listOf(first), project.sequence.canvas))
        record(project.id).writeText(ProjectEditStateJson.encode(ProjectEditState(lastOnly)))
        val finalBytes = record(project.id).readBytes()
        val final = store.reviewDelete(project.id, 0, "final", first.id)
        assertFalse(final.canApply)
        assertTrue(final.diagnostics.single().contains("DELETE_FINAL_CLIP"))
        assertArrayEquals(finalBytes, record(project.id).readBytes())
        val music = project.sequence.musicTrack!!
        val cases = listOf(
            project.withTitle(TitleChange(project.sequence.staticTitle!!.copy(endUs = 400_001))) to "DELETE_TITLE_RANGE",
            project.withAudio(AudioChange(music = MusicEdit.Put(project.sources.single { it.id == music.sourceId },
                music.copy(sourceEndUs = music.sourceEndUs + 1)))) to "DELETE_MUSIC_RANGE",
            project.withGraphics(GraphicChange(project.sequence.graphicAssets,
                project.sequence.graphicOverlays.map { it.copy(endUs = 400_001) })) to "DELETE_GRAPHIC_RANGE",
        )
        for ((candidate, diagnostic) in cases) {
            record(project.id).writeText(ProjectEditStateJson.encode(ProjectEditState(candidate, selectedClipId = before.selectedClipId)))
            val original = record(project.id).readBytes()
            val review = store.reviewDelete(project.id, 0, diagnostic, before.selectedClipId!!)
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.single(), review.diagnostics.single().contains(diagnostic))
            assertThrows(IllegalArgumentException::class.java) { store.commitDelete(review) }
            assertArrayEquals(original, record(project.id).readBytes())
            assertFalse(copy(project.id, 10).exists())
        }
    }

    @Test fun changedDeletePreservesExactV10IncludingHistoricalOnlyGraphicReferencesAfterHistoryReset() {
        val initial = selected()
        val removedGraphics = store.commit(initial.project.id, initial.revision, "remove-png",
            EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        val legacy = JSONObject(ProjectEditStateJson.encode(removedGraphics)).put("schemaVersion", 10)
        val original = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        record(initial.project.id).writeBytes(original)
        assertEquals(removedGraphics, store.readEditState(initial.project.id))
        assertArrayEquals(original, record(initial.project.id).readBytes())
        val unavailable = unavailableStore().reviewDelete(initial.project.id, removedGraphics.revision, "not-accepted",
            removedGraphics.selectedClipId!!)
        assertFalse(unavailable.canApply)
        assertNotNull(unavailable.candidate)
        assertFalse(copy(initial.project.id, 10).exists())
        assertArrayEquals(original, record(initial.project.id).readBytes())
        val saved = store.commit(initial.project.id, removedGraphics.revision, "delete", EditAction.DeleteClip(removedGraphics.selectedClipId))
        assertArrayEquals(original, copy(initial.project.id, 10).readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(initial.project.id).readText()).longValue("schemaVersion"))
        val reset = store.commit(initial.project.id, saved.revision, "reset", EditAction.ResetHistory)
        assertTrue(reset.history.isEmpty())
        initial.project.sequence.graphicAssets.forEach { asset ->
            assertFalse(reset.referencedMedia.any { it.uri == asset.uri })
            assertEquals(SourceUsage.USED, store.sourceUsage(asset.uri))
        }
        val references = store.delete(initial.project.id)
        assertEquals(initial.project.renderSourceUris, references)
        assertFalse(copy(initial.project.id, 10).exists())
        references.forEach { assertEquals(SourceUsage.UNUSED, store.sourceUsage(it)) }
    }

    @Test fun allPreviousRecordVersionsRemainReadableAndChangedSavesPreserveExactPriorBytes() {
        val pure = EditProject.singleSource(id(), "Legacy delete prerequisite", "content://delete/pure", "pure.mp4",
            1_000_000, createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
        for (version in 1..10) {
            val text = when (version) {
                1, 2 -> legacyProjectJson(pure, version)
                3 -> ProjectJson.encode(pure)
                else -> JSONObject(ProjectEditStateJson.encode(ProjectEditState(pure))).put("schemaVersion", version)
                    .put("project", JSONObject(ProjectJson.encode(pure))).toString(2)
            }
            val original = (" \n$text\n").toByteArray(Charsets.UTF_8)
            record(pure.id).writeBytes(original)
            val before = store.readEditState(pure.id)!!
            assertArrayEquals(original, record(pure.id).readBytes())
            val saved = store.commit(pure.id, before.revision, "migrate-$version", EditAction.ResetHistory)
            assertArrayEquals(original, copy(pure.id, version).readBytes())
            assertEquals(pure, saved.project)
            assertEquals(saved, noMediaStore().readEditState(pure.id))
            assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(record(pure.id).readText()).longValue("schemaVersion"))
            assertEquals(8L, JSONObject(record(pure.id).readText()).getJSONObject("project").longValue("schemaVersion"))
        }
    }

    @Test fun failedMetadataSaveKeepsLastAcceptedBytesAndSameOperationRetriesExactlyOnce() {
        val before = selected()
        val original = record(before.project.id).readBytes()
        val action = EditAction.DeleteClip(before.selectedClipId!!)
        deniedWrite(before.project.id) {
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "retry", action) }
        }
        assertArrayEquals(original, record(before.project.id).readBytes())
        assertEquals(before, noMediaStore().readEditState(before.project.id))
        val saved = store.commit(before.project.id, before.revision, "retry", action)
        assertEquals(1, saved.history.size)
        assertEquals(saved, noMediaStore().readEditState(before.project.id))
        val bytes = record(before.project.id).readBytes()
        val retry = store.reviewDelete(before.project.id, before.revision, "retry", action.clipId)
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, store.commitDelete(retry))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    @Test fun unknownNewerDowngradedDeleteAndForgedHistoryOrReceiptRecordsFailClosedWithoutRewriting() {
        val before = selected()
        val saved = store.commit(before.project.id, before.revision, "delete", EditAction.DeleteClip(before.selectedClipId!!))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.put("schemaVersion", 10) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("clipId", saved.selectedClipId) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("ripple", false) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("type", "UNKNOWN_DELETE") },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "UNKNOWN_DELETE") },
            { it.getJSONArray("history").getJSONObject(0).put("beforeSelection", before.project.sequence.clips.first().id) },
            { it.getJSONArray("history").getJSONObject(0).put("afterSelection", saved.project.sequence.clips.first().id) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("name", "Forged") },
        )
        for (mutate in mutations) {
            val original = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            record(before.project.id).writeBytes(original)
            assertThrows(Exception::class.java) { store.readEditState(before.project.id) }
            assertThrows(Exception::class.java) {
                store.commit(before.project.id, saved.revision, "overwrite", EditAction.ResetHistory)
            }
            assertArrayEquals(original, record(before.project.id).readBytes())
        }
        val undone = EditCommands.apply(saved, saved.revision, "undo", EditAction.Undo)
        val oldWithDeleteHistory = JSONObject(ProjectEditStateJson.encode(undone)).put("schemaVersion", 10)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(oldWithDeleteHistory.toString()) }
    }

    @Test fun unavailableCandidateAndCancellationKeepTheWholeGraphProposalAndNeverSave() {
        val before = selected()
        val original = record(before.project.id).readBytes()
        val blocked = unavailableStore().reviewDelete(before.project.id, before.revision, "unavailable", before.selectedClipId!!)
        assertFalse(blocked.canApply)
        assertTrue(blocked.diagnostics.single().startsWith("DELETE_RENDER_UNAVAILABLE:"))
        assertEquals(deleteProject(before.project, before.selectedClipId), blocked.candidate)
        assertEquals(before.project.sequence.clips.last().id, blocked.selectedClipId)
        assertNull(blocked.plan)
        assertThrows(IllegalArgumentException::class.java) { store.commitDelete(blocked) }
        assertThrows(CancellationException::class.java) {
            store.reviewDelete(before.project.id, before.revision, "cancel", before.selectedClipId) { true }
        }
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(original, record(before.project.id).readBytes())
    }

    @Test fun nativeCandidateReproofAndFailedSaveRetryBindExactFramesSelectionAndUnchangedOriginal() {
        val (source, before) = nativeSelected()
        val native = ProjectStore(context)
        val target = before.selectedClipId!!
        val originalSource = source.readBytes()
        val review = native.reviewDelete(before.project.id, before.revision, "native-delete", target)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertEquals(200_000L, review.candidate!!.outputDurationUs)
        assertEquals(before.project.sequence.clips.last().id, review.selectedClipId)
        val plan = review.plan!!
        assertEquals(before.revision + 1, plan.projectRevision)
        assertEquals(6, plan.schedule.frameCount)
        assertEquals(3, review.frameIndex)
        assertEquals(100_000L, plan.schedule.frame(review.frameIndex!!).projectTimeUs)
        assertEquals(listOf(0, 1, 2, 15, 16, 17), (0 until 6).map {
            plan.sources.single().videoPresentationTimesUs.indexOf(plan.schedule.frame(it).sourceTimeUs)
        })
        val original = record(before.project.id).readBytes()
        deniedWrite(before.project.id) { assertThrows(Exception::class.java) { native.commitDelete(review) } }
        assertArrayEquals(original, record(before.project.id).readBytes())
        assertEquals(before, store.readEditState(before.project.id))
        val saved = native.commitDelete(review)
        assertEquals(review.candidate, saved.project)
        assertEquals(review.selectedClipId, saved.selectedClipId)
        assertEquals(saved, noMediaStore().readEditState(before.project.id))
        assertEquals(saved, noMediaStore().commitDelete(review))
        assertEquals(1, saved.history.size)
        assertArrayEquals(originalSource, source.readBytes())
    }

    @Test fun selectionRevisionAndSourceChangesAfterNativeReviewRejectWithoutPersistingDelete() {
        val (source, before) = nativeSelected()
        val native = ProjectStore(context)
        val review = native.reviewDelete(before.project.id, before.revision, "stale", before.selectedClipId!!)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val navigation = store.selectClip(before.project.id, before.revision, "navigate", before.selectedClipId)
        val bytes = record(before.project.id).readBytes()
        assertThrows(IllegalStateException::class.java) { native.commitDelete(review) }
        assertEquals(navigation, noMediaStore().readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val changedSourceReview = native.reviewDelete(before.project.id, navigation.revision, "changed-source", before.selectedClipId)
        assertTrue(changedSourceReview.receiptText + changedSourceReview.diagnostics, changedSourceReview.canApply)
        val originalSource = source.readBytes()
        try {
            source.appendBytes(byteArrayOf(42))
            assertThrows(Exception::class.java) { native.commitDelete(changedSourceReview) }
            assertEquals(navigation, noMediaStore().readEditState(before.project.id))
            assertArrayEquals(bytes, record(before.project.id).readBytes())
        } finally { source.writeBytes(originalSource) }
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(), "content://delete/video", "v.mp4", 2_000_000)
        val other = ProjectSource(id(), "content://delete/other", "other.mp4", 2_000_000)
        val music = ProjectSource(id(), "content://delete/music", "m.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), other.id, 400_007, 600_007, 200_000, audio = ClipAudio(true, -1000), speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = listOf(
            GraphicAsset(id(), "content://delete/hidden", "hidden.png", 4, 4, 100, "a".repeat(64)),
            GraphicAsset(id(), "content://delete/transparent", "transparent.png", 4, 4, 100, "b".repeat(64)),
        )
        val layers = listOf(GraphicOverlay(id(), assets[0].id, 3, 400_000, visible = false),
            GraphicOverlay(id(), assets[1].id, 11, 399_999, opacity = 0.0))
        val project = EditProject(id(), "Delete metadata", EditSequence(id(), listOf(video, other, music), clips,
            CanvasVisual(CanvasAspect.PORTRAIT, 0x234567), StaticTitle(id(), "Exact\nالعربية", 17, 400_000),
            MusicTrack(id(), music.id, 100_019, 400_019, 100_000, -2500, 20_003, 30_007), assets, layers), 23, 31)
        store.create(project)
        return store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }

    private fun nativeSelected(): Pair<File, ProjectEditState> {
        val file = File(root, "source.mp4").also { VisualRenderFixtures.write(it) }
        val source = ProjectSource(id(), Uri.fromFile(file).toString(), file.name, 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val project = EditProject(id(), "Native delete candidate", EditSequence(id(), listOf(source), clips), 7, 11)
        store.create(project)
        return file to store.selectClip(project.id, 0, "select-middle", clips[1].id)
    }

    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("A metadata-only delete path accessed a provider.")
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
    private fun copy(projectId: String, version: Int) = File(record(projectId).parentFile, "$projectId.json.v$version")
    private fun id() = UUID.randomUUID().toString()
}
