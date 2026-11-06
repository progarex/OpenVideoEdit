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

@RunWith(AndroidJUnit4::class)
class TransitionCoreTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "transition-core-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun getContentResolver(): ContentResolver = throw AssertionError("Metadata transition path accessed media.")
        }
        store = ProjectStore(context)
    }

    @After fun cleanup() { assertTrue(root.deleteRecursively()) }

    @Test fun currentRecordRoundTripRetainsEveryNodeHistoryReceiptAndSelection() {
        val initial = store.create(project())
        val saved = store.commit(initial.project.id, 0, "transition", EditAction.SetTransition(change(initial.project)))
        val encoded = ProjectEditStateJson.encode(saved)
        val json = JSONObject(encoded)
        assertEquals(21L, json.longValue("schemaVersion"))
        assertEquals(13L, json.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(12L, json.getJSONObject("project").getJSONObject("project").longValue("schemaVersion"))
        val transition = json.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("crossDissolve")
        assertEquals(1L, transition.longValue("schemaVersion"))
        assertEquals("CROSS_DISSOLVE", transition.stringValue("type"))
        assertEquals(6L, transition.longValue("durationFrames"))
        assertEquals("TRANSITION", json.getJSONArray("history").getJSONObject(0).stringValue("kind"))
        assertEquals("SET_TRANSITION", json.getJSONObject("lastOperation").getJSONObject("action").stringValue("type"))
        assertEquals(saved, ProjectEditStateJson.decode(encoded))
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(initial.project, saved.project.withTransition(TransitionChange(null)))
        assertEquals(initial.selectedClipId, saved.selectedClipId)
        val navigated = store.selectClip(saved.project.id, 1, "navigate", saved.project.sequence.clips.last().id)
        val undone = store.commit(saved.project.id, navigated.revision, "undo", EditAction.Undo)
        assertEquals(initial.project, undone.project)
        assertEquals(initial.selectedClipId, undone.selectedClipId)
        val redone = store.commit(saved.project.id, undone.revision, "redo", EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(saved.selectedClipId, redone.selectedClipId)
        assertEquals(redone, ProjectEditStateJson.decode(ProjectEditStateJson.encode(redone)))
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun frozenReadersAndUnknownNodesRejectRatherThanDroppingTransitionOrPreviousGraph() {
        val original = project()
        val withTransition = original.withTransition(change(original))
        listOf<(EditProject) -> JSONObject>(
            ProjectJson::encodeObject, VisualProjectJson::encodeObject, TitleProjectJson::encodeObject,
            AudioProjectJson::encodeObject, RetimeProjectJson::encodeObject, GraphicProjectJson::encodeObject,
            CaptionProjectJson::encodeObject,
        ).forEach { encoder -> assertThrows(IllegalArgumentException::class.java) { encoder(withTransition) } }
        assertEquals(original, TransitionProjectJson.decode(CaptionProjectJson.encode(original)))
        assertNull(TransitionProjectJson.decode(CaptionProjectJson.encode(original)).sequence.crossDissolve)
        val saved = EditCommands.apply(ProjectEditState(original), 0, "transition", EditAction.SetTransition(change(original)))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", 17) },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("crossDissolve").put("schemaVersion", 2) },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("crossDissolve").put("type", "UNKNOWN") },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("crossDissolve").put("durationFrames", 5) },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("crossDissolve").put("future", true) },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").getJSONObject("project").getJSONObject("project").getJSONObject("sequence")
                .put("crossDissolve", JSONObject.NULL) },
            { it.getJSONObject("lastOperation").getJSONObject("action").getJSONObject("change")
                .put("transition", JSONObject.NULL) },
        )
        mutations.forEach { mutation ->
            val malformed = JSONObject(valid).also(mutation).toString().toByteArray(Charsets.UTF_8)
            file(original.id).writeBytes(malformed)
            assertThrows(Exception::class.java) { store.readEditState(original.id) }
            assertThrows(Exception::class.java) { store.commit(original.id, 1, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(malformed, file(original.id).readBytes())
        }
    }

    @Test fun exactV17MigrationFailedSaveAndRetryKeepSourceGrantsAndOriginalBytes() {
        val original = project()
        val initial = ProjectEditState(original)
        val legacy = JSONObject(ProjectEditStateJson.encode(initial)).put("schemaVersion", 17)
            .put("project", CaptionProjectJson.encodeObject(original))
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file(original.id).writeBytes(bytes)
        assertEquals(initial, store.readEditState(original.id))
        assertArrayEquals(bytes, file(original.id).readBytes())
        val unavailable = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture media unavailable.")
        })
        val review = unavailable.reviewTransition(original.id, 0, "transition", change(original))
        assertFalse(review.canApply)
        assertNotNull(review.candidate)
        assertTrue(review.diagnostics.single().startsWith("TRANSITION_RENDER_UNAVAILABLE:"))
        assertFalse(migration(original.id).exists())
        assertArrayEquals(bytes, file(original.id).readBytes())
        val action = EditAction.SetTransition(change(original))
        deniedWrite(original.id) {
            assertThrows(Exception::class.java) { store.commit(original.id, 0, "transition", action) }
        }
        assertArrayEquals(bytes, file(original.id).readBytes())
        assertEquals(initial, store.readEditState(original.id))
        val saved = store.commit(original.id, 0, "transition", action)
        assertArrayEquals(bytes, migration(original.id).readBytes())
        assertEquals(saved, ProjectStore(context).readEditState(original.id))
        val retry = store.reviewTransition(original.id, 0, "transition", change(original)) {
            throw AssertionError("Accepted receipt retry accessed cancellation/media.")
        }
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, store.commitTransition(retry))
        assertEquals(1, saved.history.size)
        original.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        assertArrayEquals(bytes, migration(original.id).readBytes())
    }

    @Test fun removedTransitionReceiptPrecedesMissingNodeSelectionMediaAndRevisionChecks() {
        val initial = store.create(project())
        val added = store.commit(initial.project.id, 0, "add", EditAction.SetTransition(change(initial.project)))
        val selected = store.selectClip(initial.project.id, added.revision, "incoming", initial.project.sequence.clips[1].id)
        val removed = store.commit(initial.project.id, selected.revision, "remove", EditAction.SetTransition(TransitionChange(null)))
        val bytes = file(initial.project.id).readBytes()
        val retry = store.reviewTransition(initial.project.id, selected.revision, "remove", TransitionChange(null)) {
            throw AssertionError("Removal receipt accessed a vanished transition or media.")
        }
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertNull(retry.frameIndex)
        assertEquals(selected.selectedClipId, removed.selectedClipId)
        assertEquals(removed, store.commitTransition(retry))
        assertArrayEquals(bytes, file(initial.project.id).readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewTransition(initial.project.id, selected.revision, "remove", change(initial.project))
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewTransition(initial.project.id, removed.revision, "remove", TransitionChange(null))
        }
        val noOp = store.reviewTransition(initial.project.id, removed.revision, "no-op", TransitionChange(null))
        assertFalse(noOp.canApply)
        assertTrue(noOp.diagnostics.single().startsWith("TRANSITION_NO_CHANGE:"))
        assertThrows(IllegalArgumentException::class.java) { store.commitTransition(noOp) }
        assertThrows(IllegalStateException::class.java) {
            store.reviewTransition(initial.project.id, selected.revision, "stale", TransitionChange(null))
        }
        assertArrayEquals(bytes, file(initial.project.id).readBytes())
    }

    @Test fun topologyRejectionsKeepBytesWhileSafeCaptionMusicAndGraphicCommandsPreserveTransition() {
        val initial = store.create(project())
        val saved = store.commit(initial.project.id, 0, "transition", EditAction.SetTransition(change(initial.project)))
        val clips = saved.project.sequence.clips
        val bytes = file(initial.project.id).readBytes()
        listOf<EditAction>(
            EditAction.DeleteClip(clips[0].id), EditAction.MoveClip(clips[0].id, 1),
            EditAction.DuplicateClip(clips[0].id, id()), EditAction.SplitClip(clips[0].id, 200_000, id()),
            EditAction.TrimClip(clips[0].id, 0, 950_000), EditAction.SetSpeed(clips[0].id, ClipSpeed.HALF),
        ).forEach { action ->
            assertThrows(IllegalArgumentException::class.java) { store.commit(initial.project.id, 1, id(), action) }
            assertArrayEquals(bytes, file(initial.project.id).readBytes())
        }
        var state = store.commit(initial.project.id, 1, "caption", EditAction.SetCaptions(CaptionChange(null)))
        state = store.commit(initial.project.id, state.revision, "music", EditAction.SetAudio(AudioChange(music = MusicEdit.Remove)))
        state = store.commit(initial.project.id, state.revision, "graphic", EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        assertEquals(saved.project.sequence.crossDissolve, state.project.sequence.crossDissolve)
        assertEquals(state, ProjectStore(context).readEditState(state.project.id))
        saved.project.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
        val wrongSelection = store.selectClip(initial.project.id, state.revision, "select", clips[1].id)
        val blocked = store.reviewTransition(initial.project.id, wrongSelection.revision, "wrong",
            TransitionChange(change(initial.project).transition!!.copy(id = id())))
        assertFalse(blocked.canApply)
        assertTrue(blocked.diagnostics.single().contains("TRANSITION_SELECTION"))
    }

    @Test fun sidecarApprovalMetadataDispatchRetainsCompleteContentTenWithoutMediaAccess() {
        val original = project()
        val transition = original.withTransition(change(original))
        val legacy = SubtitleApproval(original, 0, SubtitleFormat.SRT, true)
        val current = SubtitleApproval(transition, 1, SubtitleFormat.WEBVTT, true)
        val oldJson = SubtitleApprovalJson.encodeObject(legacy)
        val newJson = SubtitleApprovalJson.encodeObject(current)
        assertEquals(1L, newJson.longValue("schemaVersion"))
        assertEquals(9L, oldJson.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(10L, newJson.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(legacy, SubtitleApprovalJson.decode(oldJson))
        assertEquals(current, SubtitleApprovalJson.decode(newJson))
        assertEquals(transition, SubtitleApprovalJson.decode(newJson).project)
        val wrongVersion = JSONObject(newJson.toString())
        wrongVersion.getJSONObject("project").put("schemaVersion", 14)
        assertThrows(IllegalArgumentException::class.java) { SubtitleApprovalJson.decode(wrongVersion) }
    }

    @Test fun shortHandleReviewWithoutSourcesReportsMetadataLimitsWithoutInventingActualFrameAvailability() {
        val original = project()
        val short = trimClipProject(original, original.sequence.clips[1].id, 66_667, 400_000)
        store.create(short)
        val bytes = file(original.id).readBytes()
        val unavailable = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw IOException("Fixture media unavailable.")
        })
        val review = unavailable.reviewTransition(short.id, 0, "short", change(short))
        assertFalse(review.canApply)
        assertNull(review.candidate)
        assertTrue(review.diagnostics.single().contains("metadata maximumCenteredDurationUs=133334"))
        assertTrue(review.diagnostics.single().contains("TRANSITION_HANDLE_REVIEW_UNAVAILABLE"))
        assertFalse(review.diagnostics.single().contains("maximumCenteredFrames"))
        assertArrayEquals(bytes, file(original.id).readBytes())
    }

    private fun project(): EditProject {
        val a = ProjectSource(id(), "content://transition/a", "a.mp4", 1_000_000)
        val b = ProjectSource(id(), "content://transition/b", "b.mp4", 1_000_000)
        val music = ProjectSource(id(), "content://transition/music", "music.m4a", 1_000_000)
        val graphic = GraphicAsset(id(), "content://transition/png", "g.png", 4, 4, 100, "a".repeat(64))
        return EditProject(id(), "Durable transition", EditSequence(id(), listOf(a, b, music), listOf(
            SequenceClip(id(), a.id, 100_000, 400_000, 0),
            SequenceClip(id(), b.id, 100_000, 400_000, 300_000),
        ), CanvasVisual(), StaticTitle(id(), "Title", 0, 100_000), MusicTrack(id(), music.id, 0, 300_000, 0),
            listOf(graphic), listOf(GraphicOverlay(id(), graphic.id, 0, 100_000)),
            CaptionTrack(id(), listOf(CaptionCue(id(), "مرحبا 👋", 100_000, 200_000)))), 7, 11)
    }

    private fun change(project: EditProject) = TransitionChange(CrossDissolveTransition(
        UUID.nameUUIDFromBytes(project.id.toByteArray()).toString(), project.sequence.clips[0].id, project.sequence.clips[1].id))
    private fun file(projectId: String) = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "$projectId.json")
    private fun migration(projectId: String) = File(file(projectId).parentFile, "$projectId.json.v17")
    private fun deniedWrite(projectId: String, action: () -> Unit) {
        val file = file(projectId)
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
    private fun id() = UUID.randomUUID().toString()
}
