package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.content.Intent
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
class FourAudioDataTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "four-audio-data-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun getContentResolver(): ContentResolver = throw IOException("Media deliberately unavailable.")
        }
        store = ProjectStore(context)
    }

    @After fun cleanup() { assertTrue(root.deleteRecursively()) }

    @Test fun currentRecordAndContentRetainCompleteGraphHistoryReceiptsAndSidecar() {
        val initial = store.create(project())
        val second = source("second")
        val change = AudioChange(overlayAudio = ClipAudio(false, -3500),
            secondMusic = MusicEdit.Put(second, track(second)))
        val saved = store.commit(initial.project.id, 0, "four", EditAction.SetAudio(change))
        val json = JSONObject(ProjectEditStateJson.encode(saved))
        assertEquals(21L, json.longValue("schemaVersion"))
        val content = json.getJSONObject("project")
        assertEquals(13L, content.longValue("schemaVersion"))
        assertEquals(12L, content.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(11L, content.getJSONObject("project").getJSONObject("project").longValue("schemaVersion"))
        assertEquals(saved, ProjectEditStateJson.decode(json.toString()))
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(initial.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(initial.project.sequence.captionTrack, saved.project.sequence.captionTrack)
        assertEquals(initial.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(initial.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(initial.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(initial.project.sequence.videoOverlay!!.copy(audio = change.overlayAudio!!), saved.project.sequence.videoOverlay)
        val approval = SubtitleApproval(saved.project, saved.revision, SubtitleFormat.SRT, true)
        assertEquals(12L, SubtitleApprovalJson.encodeObject(approval).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(approval, SubtitleApprovalJson.decode(SubtitleApprovalJson.encode(approval)))
        assertEquals(initial.project, store.commit(saved.project.id, 1, "undo", EditAction.Undo).project)
        assertEquals(saved.project, store.commit(saved.project.id, 2, "redo", EditAction.Redo).project)
        assertEquals(SourceUsage.USED, store.sourceUsage(second.uri))
    }

    @Test fun exactRecordNineteenContentElevenMigratesOnlyAfterDurableChangedSave() {
        val original = project()
        val priorChange = VideoOverlayChange(original.sequence.videoOverlay!!.copy(opacity = .5))
        val prior = EditCommands.apply(ProjectEditState(original), 0, "old-pip", EditAction.SetVideoOverlay(priorChange))
        val project = prior.project
        val old = JSONObject(ProjectEditStateJson.encode(prior))
            .put("schemaVersion", 19).put("project", VideoOverlayProjectJson.encodeObject(project)).also { json ->
                json.getJSONArray("history").getJSONObject(0)
                    .put("before", VideoOverlayProjectJson.encodeObject(original))
                    .put("after", VideoOverlayProjectJson.encodeObject(project))
                json.getJSONObject("lastOperation").getJSONObject("action").put("change", VideoOverlayProjectJson.change(priorChange))
            }
        val bytes = (" \n" + old.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file(project.id).writeBytes(bytes)
        assertEquals(prior, store.readEditState(project.id))
        assertArrayEquals(bytes, file(project.id).readBytes())
        val second = source("second")
        val action = EditAction.SetAudio(AudioChange(secondMusic = MusicEdit.Put(second, track(second))))
        deniedWrite(file(project.id)) {
            assertThrows(Exception::class.java) { store.commit(project.id, 1, "second", action) }
        }
        assertArrayEquals(bytes, file(project.id).readBytes())
        assertNull(store.readEditState(project.id)!!.project.sequence.secondMusicTrack)
        val saved = store.commit(project.id, 1, "second", action)
        assertArrayEquals(bytes, File(file(project.id).parentFile, "${project.id}.json.v19").readBytes())
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        assertEquals(21L, JSONObject(file(project.id).readText()).longValue("schemaVersion"))
        assertEquals(prior.history.single(), saved.history.first())
    }

    @Test fun secondOnlyContentRoundTripAndRemovalNeverPromoteOrLoseAnUnrelatedSource() {
        val original = EditProject.singleSource(id(), "Second only", "content://four/base", "base.mp4", 2_000_000,
            createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
        val source = source("second")
        val track = track(source)
        val secondOnly = original.withAudio(AudioChange(secondMusic = MusicEdit.Put(source, track)))
        val restored = FourLaneAudioProjectJson.decode(FourLaneAudioProjectJson.encode(secondOnly))
        assertEquals(secondOnly, restored)
        assertNull(restored.sequence.musicTrack)
        assertNull(restored.sequence.videoOverlay)
        assertEquals(track, restored.sequence.secondMusicTrack)
        assertEquals(original.videoSources, restored.videoSources)
        store.create(restored)
        val noChange = store.reviewAudio(restored.id, 0, "remove-empty", AudioChange(music = MusicEdit.Remove))
        assertFalse(noChange.canApply)
        assertEquals(restored, store.get(restored.id))
        val review = store.reviewSequenceMusic(restored.id, 0, "remove-second", AudioChange(secondMusic = MusicEdit.Remove))
        assertTrue(review.canApply)
        assertEquals(original, store.commitSequenceMusic(review).project)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
    }

    @Test fun olderContentDefaultsAndFrozenCodecsNeverDropNewAudio() {
        val original = project()
        val old = VideoOverlayProjectJson.encode(original)
        val restored = FourLaneAudioProjectJson.decode(old)
        assertEquals(original, restored)
        assertEquals(ClipAudio(muted = true), restored.sequence.videoOverlay!!.audio)
        assertNull(restored.sequence.secondMusicTrack)
        assertEquals(old, VideoOverlayProjectJson.encode(restored))
        val simple = EditProject.singleSource(id(), "Legacy", "content://four/legacy", "legacy.mp4", 2_000_000,
            createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
        assertNull(FourLaneAudioProjectJson.decode(ProjectJson.encode(simple)).sequence.secondMusicTrack)
        val second = source("second")
        val proposals = listOf(original.withAudio(AudioChange(overlayAudio = ClipAudio(false))),
            simple.withAudio(AudioChange(secondMusic = MusicEdit.Put(second, track(second)))))
        val encoders = listOf<(EditProject) -> JSONObject>(
            ProjectJson::encodeObject, VisualProjectJson::encodeObject, TitleProjectJson::encodeObject,
            AudioProjectJson::encodeObject, RetimeProjectJson::encodeObject, GraphicProjectJson::encodeObject,
            CaptionProjectJson::encodeObject, TransitionProjectJson::encodeObject, VideoOverlayProjectJson::encodeObject)
        proposals.forEach { proposal ->
            encoders.forEach { encoder -> assertThrows(IllegalArgumentException::class.java) { encoder(proposal) } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioProjectJson.change(AudioChange(secondMusic = MusicEdit.Remove))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VideoOverlayProjectJson.change(VideoOverlayChange(original.sequence.videoOverlay!!.copy(audio = ClipAudio())))
        }
    }

    @Test fun malformedAudioWrapperAndForgedHistoryLeaveAcceptedBytesUntouched() {
        val initial = ProjectEditState(project())
        val second = source("second")
        val saved = EditCommands.apply(initial, 0, "four",
            EditAction.SetAudio(AudioChange(overlayAudio = ClipAudio(false),
                secondMusic = MusicEdit.Put(second, track(second)))))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", 22) },
            { it.put("schemaVersion", 19) },
            { it.getJSONObject("project").put("future", true) },
            { it.getJSONObject("project").getJSONObject("overlayAudio").put("muted", "false") },
            { it.getJSONObject("project").getJSONObject("project").getJSONObject("secondMusicTrack").put("sourceId", id()) },
            { it.getJSONObject("project").getJSONObject("project").getJSONArray("sources").getJSONObject(0).put("uri", "content://changed/base") },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after")
                .getJSONObject("videoOverlay").put("centerX", .65) },
            { it.getJSONObject("lastOperation").getJSONObject("action").getJSONObject("change")
                .getJSONObject("overlayAudio").put("gainMilliDb", 1.5) },
        )
        mutations.forEach { mutate ->
            val bytes = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            file(saved.project.id).writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(saved.project.id) }
            assertThrows(Exception::class.java) { store.commit(saved.project.id, 1, "reset", EditAction.ResetHistory) }
            assertArrayEquals(bytes, file(saved.project.id).readBytes())
        }
    }

    @Test fun receiptFirstRetryIncludesBothNewFieldsWithoutMediaAndSaveFailureKeepsProposal() {
        val initial = store.create(project())
        val second = source("second")
        val change = AudioChange(overlayAudio = ClipAudio(false, -1500),
            secondMusic = MusicEdit.Put(second, track(second)))
        val saved = store.commit(initial.project.id, 0, "four", EditAction.SetAudio(change))
        val retry = store.reviewAudio(saved.project.id, 0, "four", change) {
            throw AssertionError("An accepted audio retry must not re-open media.")
        }
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, store.commitAudio(retry))
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewAudio(saved.project.id, 0, "four", AudioChange(secondMusic = change.secondMusic))
        }
        val removal = store.reviewAudio(saved.project.id, 1, "remove", AudioChange(secondMusic = MusicEdit.Remove))
        assertTrue(removal.canApply)
        assertNull(removal.plan)
        val bytes = file(saved.project.id).readBytes()
        deniedWrite(file(saved.project.id)) { assertThrows(Exception::class.java) { store.commitAudio(removal) } }
        assertArrayEquals(bytes, file(saved.project.id).readBytes())
        assertEquals(saved, store.readEditState(saved.project.id))
        val removed = store.commitAudio(removal)
        assertNull(removed.project.sequence.secondMusicTrack)
        assertEquals(saved.project.sequence.musicTrack, removed.project.sequence.musicTrack)
        assertEquals(saved.project.sequence.videoOverlay, removed.project.sequence.videoOverlay)
        assertEquals(removed, store.commitAudio(removal))
        assertEquals(SourceUsage.USED, store.sourceUsage(second.uri))
    }

    @Test fun sharedMusicHistoryAndApprovalReferencesRemainOwnedAcrossIndependentRemoval() {
        val original = project()
        val firstTrack = original.sequence.musicTrack!!
        val source = original.sources.single { it.id == firstTrack.sourceId }
        val both = original.withAudio(AudioChange(secondMusic = MusicEdit.Put(source, track(source))))
        store.create(both)
        val journal = EditorJournal(context)
        journal.save(EditorSession(projectId = both.id,
            subtitleApproval = SubtitleApproval(both, 0, SubtitleFormat.WEBVTT, true)))
        val removedFirst = store.commit(both.id, 0, "remove-first", EditAction.SetAudio(AudioChange(music = MusicEdit.Remove)))
        assertEquals(source, removedFirst.project.sources.single { it.id == source.id })
        assertNotNull(removedFirst.project.sequence.secondMusicTrack)
        val removedBoth = store.commit(both.id, 1, "remove-second", EditAction.SetAudio(AudioChange(secondMusic = MusicEdit.Remove)))
        assertFalse(removedBoth.project.sources.any { it.id == source.id })
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        store.commit(both.id, 2, "history-reset", EditAction.ResetHistory)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        journal.save(EditorSession(projectId = both.id))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(source.uri))
        assertEquals(SourceUsage.USED, store.sourceUsage(original.sequence.videoOverlay!!.let { node ->
            original.sources.single { it.id == node.sourceId }.uri
        }))
    }

    @Test fun journalTwelveSlotRecoveryPreservesExactElevenAndUnprobedUriOwnership() {
        val journal = EditorJournal(context)
        val original = pending(0)
        journal.save(EditorSession(projectId = original.context.projectId, pendingMusic = original))
        val journalFile = File(root, "editor-session.json")
        val legacy = JSONObject(journalFile.readText()).put("schemaVersion", 11).also {
            it.getJSONObject("pendingMusic").getJSONObject("context").remove("slot")
        }
        val bytes = (" \n" + legacy.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        journalFile.writeBytes(bytes)
        assertEquals(original, journal.load().pendingMusic)
        assertArrayEquals(bytes, journalFile.readBytes())
        val secondary = original.copy(context = original.context.copy(slot = 1))
        val session = EditorSession(projectId = secondary.context.projectId, pendingMusic = secondary)
        journal.save(session)
        assertEquals(session, EditorJournal(context).load())
        assertEquals(1, journal.load().pendingMusic!!.context.slot)
        assertNull(journal.load().pendingMusic!!.source)
        assertArrayEquals(bytes, File(root, "editor-session.json.v11").readBytes())
        assertEquals(12L, JSONObject(journalFile.readText()).longValue("schemaVersion"))
        assertEquals(SourceUsage.USED, store.sourceUsage(original.uri))
        val checked = secondary.copy(source = SourceMedia(secondary.uri, "second.m4a", 900_000, 100))
        journal.save(session.copy(pendingMusic = checked))
        assertEquals(checked, journal.load().pendingMusic)
    }

    @Test fun invalidSlotAndPiPAudioRecoveryDataFailClosedWithoutResettingGeometry() {
        val journal = EditorJournal(context)
        val pending = pending(1)
        journal.save(EditorSession(projectId = pending.context.projectId, pendingMusic = pending))
        val file = File(root, "editor-session.json")
        val valid = file.readText()
        for (slot in listOf<Any>(-1, 2, 1.5, "1")) {
            val bytes = JSONObject(valid).also { it.getJSONObject("pendingMusic").getJSONObject("context").put("slot", slot) }
                .toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file.readBytes())
        }
        file.writeText(valid)
        val project = project()
        val node = project.sequence.videoOverlay!!.copy(audio = ClipAudio(false, -7500))
        val source = project.sources.single { it.id == node.sourceId }
        val request = VideoOverlayPickerContext(project.id, 4, id(), id(), node.id, source.id,
            project.sequence.clips.single().id, node.sourceStartUs, node.sourceEndUs, node.projectStartUs,
            node.centerX, node.centerY, node.sizeFraction, node.opacity, node.visible, node.audio)
        val selection = PendingVideoOverlaySelection(request, source.uri, FLAGS, false, source)
        val edit = PendingVideoOverlayEdit(project.id, 4, request.operationId, VideoOverlayChange(request.overlay(), source))
        val state = EditorSession(projectId = project.id, pendingVideoOverlaySelection = selection, pendingVideoOverlayEdit = edit)
        journal.save(state)
        assertEquals(state, journal.load())
        assertEquals(node, journal.load().pendingVideoOverlaySelection!!.context.overlay())
        assertEquals(node, journal.load().pendingVideoOverlayEdit!!.change.overlay)
    }

    private fun project(): EditProject {
        val base = source("base")
        val pip = source("pip")
        val music = source("primary")
        val graphic = GraphicAsset(id(), "content://four/hidden.png", "hidden.png", 4, 4, 100, "a".repeat(64))
        return EditProject(id(), "Four-lane durable graph",
            EditSequence(id(), listOf(base, pip, music),
                listOf(SequenceClip(id(), base.id, 0, 2_000_000, 0)), CanvasVisual(),
                StaticTitle(id(), "Manual title", 0, 100_000), track(music),
                listOf(graphic), listOf(GraphicOverlay(id(), graphic.id, 0, 100_000, opacity = 0.0, visible = false)),
                CaptionTrack(id(), listOf(CaptionCue(id(), "Manual caption", 100_000, 200_000))),
                videoOverlay = VideoOverlay(id(), pip.id, 0, 1_000_000, 200_000, visible = false)), 7, 11)
    }
    private fun pending(slot: Int): PendingMusicSelection {
        val request = MusicPickerContext(id(), 7, id(), MusicPickerPurpose.ADD, slot = slot)
        return PendingMusicSelection(request, id(), id(), "content://four/pending", FLAGS, false)
    }
    private fun source(name: String) = ProjectSource(id(), "content://four/$name", "$name.mp4", 2_000_000)
    private fun track(source: ProjectSource) = MusicTrack(id(), source.id, 0, 300_000, 100_000, -3000, 100_000, 100_000)
    private fun file(projectId: String) = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "$projectId.json")
    private fun deniedWrite(file: File, action: () -> Unit) {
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
    companion object {
        private val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
