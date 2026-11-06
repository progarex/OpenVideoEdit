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
class SequenceMergeCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "sequence-merge-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = noMediaStore()
    }
    @After fun cleanup() { check(root.deleteRecursively()) }

    @Test fun failedSaveRecordSixteenContentEightRoundTripAndExactUndoRedoKeepGraphAndSelection() {
        val before = selected()
        val action = action(before)
        val bytes = record(before.project.id).readBytes()
        deniedWrite(before.project.id) {
            assertThrows(Exception::class.java) { store.commit(before.project.id, before.revision, "merge", action) }
        }
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        val saved = store.commit(before.project.id, before.revision, "merge", action)
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(16L, json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals("MERGE", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        val receipt = json.getJSONObject("lastOperation").getJSONObject("action")
        assertEquals("MERGE_NEXT_CLIP", receipt.stringValue("type"))
        assertEquals(action.clipId, receipt.stringValue("clipId"))
        assertEquals(action.rightClipId, receipt.stringValue("rightClipId"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(before.project.outputDurationUs, saved.project.outputDurationUs)
        assertEquals(before.referencedMedia, saved.referencedMedia)
        assertEquals(before.project.sequence.clips.last(), saved.project.sequence.clips.last())
        val navigation = store.selectClip(saved.project.id, saved.revision, "navigate", saved.project.sequence.clips.last().id)
        val undo = store.commit(saved.project.id, navigation.revision, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val redo = store.commit(saved.project.id, undo.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(redo, noMediaStore().readEditState(saved.project.id))
        redo.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun receiptFirstRetryDoesNotTouchMissingRightProviderCancellationOrCreateAnotherMerge() {
        val before = selected()
        val action = action(before)
        val saved = store.commit(before.project.id, before.revision, "merge", action)
        val bytes = record(before.project.id).readBytes()
        val retry = noMediaStore().reviewMergeNext(before.project.id, before.revision, "merge", action.clipId, action.rightClipId) {
            throw AssertionError("Receipt must precede cancellation and source access.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(saved, noMediaStore().commitMergeNext(retry))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewMergeNext(before.project.id, before.revision, "merge", action.clipId, saved.project.sequence.clips.last().id)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewMergeNext(before.project.id, saved.revision, "merge", action.clipId, action.rightClipId)
        }
    }

    @Test fun recordFifteenAppendAndItsRecordFourteenCopySurviveReviewUntilChangedSaveCreatesExactV15() {
        val initial = selected()
        val oldJson = JSONObject(ProjectEditStateJson.encode(initial)).put("schemaVersion", 14)
        val oldBytes = (" \n" + oldJson.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        val oldCopy = File(record(initial.project.id).parentFile, "${initial.project.id}.json.v14")
        oldCopy.writeBytes(oldBytes)
        val source = ProjectSource(id(), "content://merge/append", "second.mp4", 100_000)
        val appended = store.commit(initial.project.id, initial.revision, "append15", EditAction.AppendVideo(source, id()))
        val selected = store.selectClip(appended.project.id, appended.revision, "left", initial.selectedClipId!!)
        val bytes = (" \n" + JSONObject(ProjectEditStateJson.encode(selected)).put("schemaVersion", 15).toString(2) + "\n")
            .toByteArray(Charsets.UTF_8)
        record(initial.project.id).writeBytes(bytes)
        assertEquals(selected, store.readEditState(initial.project.id))
        assertArrayEquals(bytes, record(initial.project.id).readBytes())
        val action = action(selected)
        val blocked = unavailableStore().reviewMergeNext(initial.project.id, selected.revision, "review", action.clipId, action.rightClipId)
        assertFalse(blocked.canApply)
        assertNotNull(blocked.candidate)
        val migration = File(record(initial.project.id).parentFile, "${initial.project.id}.json.v15")
        assertFalse(migration.exists())
        assertArrayEquals(bytes, record(initial.project.id).readBytes())
        val saved = store.commit(initial.project.id, selected.revision, "merge", action)
        assertArrayEquals(bytes, migration.readBytes())
        assertArrayEquals(oldBytes, oldCopy.readBytes())
        assertEquals(selected.history, saved.history.dropLast(1))
        assertEquals(saved, noMediaStore().readEditState(saved.project.id))
    }

    @Test fun incompatibleSelectionRangesSettingsSourcesAndSpeedsRejectBeforeNativeAccess() {
        val base = selected()
        val clips = base.project.sequence.clips
        fun rejected(edit: ProjectEditState, left: String, right: String, reason: String) {
            val bytes = record(edit.project.id).readBytes()
            val review = noMediaStore().reviewMergeNext(edit.project.id, edit.revision, id(), left, right) {
                throw AssertionError("Structural rejection accessed native admission.")
            }
            assertFalse(review.canApply)
            assertTrue(review.diagnostics.toString(), review.diagnostics.single().contains(reason))
            assertThrows(IllegalArgumentException::class.java) { store.commitMergeNext(review) }
            assertArrayEquals(bytes, record(edit.project.id).readBytes())
        }
        rejected(base, clips[1].id, clips[2].id, "MERGE_SELECTION")
        rejected(base, clips[0].id, clips[2].id, "MERGE_ADJACENCY")
        val last = store.selectClip(base.project.id, base.revision, "last", clips.last().id)
        rejected(last, clips.last().id, clips.first().id, "MERGE_LAST")
        for (type in listOf("range", "source", "sound", "picture", "half", "double")) {
            val source = ProjectSource(id(), "content://merge/other-$type", "other.mp4", 1_000_000)
            val old = selected()
            val seq = old.project.sequence
            var startUs = 0L
            val changed = seq.clips.mapIndexed { index, clip ->
                val value = when {
                    type == "half" && index < 2 -> clip.copy(speed = ClipSpeed.HALF)
                    type == "double" && index < 2 -> clip.copy(speed = ClipSpeed.DOUBLE)
                    index != 1 -> clip
                    type == "range" -> clip.copy(sourceStartUs = 200_000, sourceEndUs = 300_000)
                    type == "source" -> clip.copy(sourceId = source.id)
                    type == "sound" -> clip.copy(audio = ClipAudio(true))
                    else -> clip.copy(visual = ClipVisual(mirrorX = true))
                }
                value.copy(projectStartUs = startUs).also { startUs = it.projectEndUs }
            }
            val project = EditProject(id(), "Incompatible $type", EditSequence(id(),
                seq.sources + if (type == "source") listOf(source) else emptyList(), changed, CanvasVisual()))
            val edit = store.create(project)
            rejected(edit, changed[0].id, changed[1].id, when (type) {
                "range" -> "MERGE_RANGE"; "source" -> "MERGE_SOURCE"
                "half", "double" -> "MERGE_SPEED"; else -> "MERGE_SETTINGS"
            })
        }
    }

    @Test fun unavailableCancelledOrStaleCompleteCandidateNeverWritesOrPermitsCommit() {
        val before = selected()
        val action = action(before)
        val bytes = record(before.project.id).readBytes()
        val review = unavailableStore().reviewMergeNext(before.project.id, before.revision, "unavailable", action.clipId, action.rightClipId)
        assertFalse(review.canApply)
        assertEquals(mergeNextProject(before.project, action.clipId, action.rightClipId), review.candidate)
        assertTrue(review.diagnostics.single().startsWith("MERGE_RENDER_UNAVAILABLE:"))
        assertNull(review.plan)
        assertThrows(IllegalArgumentException::class.java) { store.commitMergeNext(review) }
        assertThrows(CancellationException::class.java) {
            ProjectStore(context).reviewMergeNext(before.project.id, before.revision, "cancel", action.clipId, action.rightClipId) { true }
        }
        assertThrows(IllegalStateException::class.java) {
            store.reviewMergeNext(before.project.id, before.revision + 1, "stale", action.clipId, action.rightClipId)
        }
        assertEquals(before, store.readEditState(before.project.id))
        assertArrayEquals(bytes, record(before.project.id).readBytes())
    }

    @Test fun downgradedUnknownNewerOrForgedMergeRecordsRemainByteExactAndFrameMustShowMergedLeft() {
        val before = selected()
        val action = action(before)
        val saved = store.commit(before.project.id, before.revision, "merge", action)
        val valid = ProjectEditStateJson.encode(saved)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", 15) },
            { it.put("schemaVersion", 17) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("rightClipId", saved.project.sequence.clips.last().id) },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("ripple", true) },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "UNKNOWN_MERGE") },
            { it.getJSONArray("history").getJSONObject(0).put("beforeSelection", action.rightClipId) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("name", "Forged") },
        )
        for (mutate in mutations) {
            val bytes = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            record(before.project.id).writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(before.project.id) }
            assertThrows(Exception::class.java) { store.commit(before.project.id, saved.revision, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(bytes, record(before.project.id).readBytes())
        }
        val seq = saved.project.sequence
        val plain = saved.project.copy(sequence = EditSequence(seq.id, seq.sources.filter { it.id != seq.musicTrack?.sourceId },
            seq.clips, seq.canvas))
        val source = plain.videoSources.single()
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val plan = SequenceRenderPlan(plain, saved.revision, visualRenderProfile(plain), listOf(proof))
        assertEquals(0, requireSequenceMergeFrame(plan, action.clipId))
        SequenceMergeReview(before.project.id, before.revision, "frame", action.clipId, action.rightClipId,
            plain, plan, 0, emptyList(), true, "Reviewed full graph.")
        assertThrows(IllegalArgumentException::class.java) {
            SequenceMergeReview(before.project.id, before.revision, "wrong-frame", action.clipId, action.rightClipId,
                plain, plan, 6, emptyList(), true, "Unchanged third segment cannot gate the merge.")
        }
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(), "content://merge/video", "v.mp4", 1_000_000)
        val music = ProjectSource(id(), "content://merge/music", "m.m4a", 1_000_000)
        val clips = listOf(SequenceClip(id(), video.id, 0, 100_000, 0),
            SequenceClip(id(), video.id, 100_000, 200_000, 100_000),
            SequenceClip(id(), video.id, 500_000, 600_000, 200_000))
        val asset = GraphicAsset(id(), "content://merge/png", "g.png", 4, 4, 100, "a".repeat(64))
        return store.create(EditProject(id(), "Merge metadata", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 300_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 300_000))), 7, 11))
    }
    private fun action(edit: ProjectEditState) = EditAction.MergeNextClip(edit.selectedClipId!!, edit.project.sequence.clips[1].id)
    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("A metadata-only merge accessed a provider.")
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
    private fun id() = UUID.randomUUID().toString()
}
