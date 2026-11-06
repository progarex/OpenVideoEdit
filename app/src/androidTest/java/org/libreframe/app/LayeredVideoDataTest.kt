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
class LayeredVideoDataTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "layered-video-data-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun getContentResolver(): ContentResolver = throw IOException("Media deliberately offline.")
        }
        store = ProjectStore(context)
    }

    @After fun cleanup() { assertTrue(root.deleteRecursively()) }

    @Test fun recordTwentyOneContentThirteenRetainBothNodesAllM3AndFourCatalogSources() {
        val initial = store.create(project())
        val saved = store.commit(initial.project.id, 0, "pip", EditAction.SetVideoOverlay(change(initial.project)))
        val json = JSONObject(ProjectEditStateJson.encode(saved))
        assertEquals(21L, json.longValue("schemaVersion"))
        val content = json.getJSONObject("project")
        assertEquals(13L, content.longValue("schemaVersion"))
        assertEquals(12L, content.getJSONObject("project").longValue("schemaVersion"))
        assertEquals(11L, content.getJSONObject("project").getJSONObject("project").longValue("schemaVersion"))
        assertEquals(saved, ProjectEditStateJson.decode(json.toString()))
        assertEquals(saved, ProjectStore(context).readEditState(saved.project.id))
        assertEquals(initial.project.sources, saved.project.sources)
        assertEquals(4, saved.project.sources.size)
        assertEquals(3, saved.project.sequence.graphicAssets.size)
        assertEquals(initial.project.sequence.crossDissolve, saved.project.sequence.crossDissolve)
        assertEquals(initial.project.sequence.musicTracks, saved.project.sequence.musicTracks)
        assertEquals(initial.project.sequence.captionTrack, saved.project.sequence.captionTrack)
        assertEquals(initial.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(initial.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        val sidecar = SubtitleApproval(saved.project, saved.revision, SubtitleFormat.SRT, true)
        assertEquals(13L, SubtitleApprovalJson.encodeObject(sidecar).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(sidecar, SubtitleApprovalJson.decode(SubtitleApprovalJson.encode(sidecar)))
    }

    @Test fun exactRecordTwentyContentTwelveMigrationRetainsHistoricalSnapshotsAndOriginalBytes() {
        val initial = ProjectEditState(project())
        val old = EditCommands.apply(initial, 0, "old-audio", EditAction.SetAudio(
            AudioChange(mapOf(initial.selectedClipId!! to ClipAudio(true, -2000)))))
        val bytes = frozenTwenty(old)
        file(old.project.id).writeBytes(bytes)
        assertEquals(old, store.readEditState(old.project.id))
        assertArrayEquals(bytes, file(old.project.id).readBytes())
        val saved = store.commit(old.project.id, 1, "pip", EditAction.SetVideoOverlay(change(old.project)))
        assertArrayEquals(bytes, File(file(old.project.id).parentFile, "${old.project.id}.json.v20").readBytes())
        assertEquals(old.history.single(), saved.history.first())
        assertEquals(saved, ProjectStore(context).readEditState(old.project.id))
        assertEquals(21L, JSONObject(file(old.project.id).readText()).longValue("schemaVersion"))
        saved.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun migrationSaveFailureLeavesExactTwentyBytesAndNoAcknowledgedLayer() {
        val old = ProjectEditState(project())
        val bytes = frozenTwenty(old)
        file(old.project.id).writeBytes(bytes)
        val action = EditAction.SetVideoOverlay(change(old.project))
        deniedWrite(file(old.project.id)) {
            assertThrows(Exception::class.java) { store.commit(old.project.id, 0, "pip", action) }
        }
        assertArrayEquals(bytes, file(old.project.id).readBytes())
        assertEquals(old, store.readEditState(old.project.id))
        val saved = store.commit(old.project.id, 0, "pip", action)
        assertNotNull(saved.project.sequence.videoOverlay)
        assertArrayEquals(bytes, File(file(old.project.id).parentFile, "${old.project.id}.json.v20").readBytes())
    }

    @Test fun frozenReadersStrictlyRejectNewLayeredCombinationsButKeepExactOldProfiles() {
        val base = project()
        val layered = base.withVideoOverlay(change(base))
        for (p in listOf(layered, layered.withTransition(TransitionChange(null)))) {
            assertThrows(IllegalArgumentException::class.java) { FourLaneAudioProjectJson.encode(p) }
            assertThrows(IllegalArgumentException::class.java) { VideoOverlayProjectJson.encode(p) }
            assertThrows(IllegalArgumentException::class.java) { FourLaneAudioProjectJson.decode(LayeredVideoProjectJson.encode(p)) }
            val forged = FourLaneAudioProjectJson.encodeObject(base)
            forged.getJSONObject("project").getJSONObject("sequence")
                .put("videoOverlay", VideoOverlayProjectJson.overlay(p.sequence.videoOverlay!!.copy(audio = ClipAudio(true))))
            forged.put("overlayAudio", AudioProjectJson.audio(p.sequence.videoOverlay!!.audio))
            if (!p.hasTransition) forged.getJSONObject("project").getJSONObject("sequence").put("crossDissolve", JSONObject.NULL)
            assertThrows(IllegalArgumentException::class.java) { FourLaneAudioProjectJson.decode(forged) }
        }
        val oldText = FourLaneAudioProjectJson.encode(base)
        assertEquals(base, LayeredVideoProjectJson.decode(oldText))
        assertEquals(oldText, FourLaneAudioProjectJson.encode(LayeredVideoProjectJson.decode(oldText)))
        val one = EditProject.create("Old PiP", "content://layered/one", "one.mp4", 2_000_000)
        val oldPip = one.withVideoOverlay(VideoOverlayChange(VideoOverlay(id(), one.sources.single().id, 0, 1_000_000, 0)))
        val oldPipText = VideoOverlayProjectJson.encode(oldPip)
        assertEquals(oldPipText, VideoOverlayProjectJson.encode(LayeredVideoProjectJson.decode(oldPipText)))
    }

    @Test fun transitionRemovalKeepsMultiClipPipAndUndoRedoKeepBothAudioSlotsOffline() {
        val initial = store.create(project().let { it.withVideoOverlay(change(it)) })
        val removed = store.commit(initial.project.id, 0, "remove", EditAction.SetTransition(TransitionChange(null)))
        assertTrue(removed.project.requiresLayeredVideoRender)
        assertNull(removed.project.sequence.crossDissolve)
        assertEquals(initial.project.sequence.videoOverlay, removed.project.sequence.videoOverlay)
        assertEquals(initial.project.sequence.clips, removed.project.sequence.clips)
        assertEquals(initial.project.sources, removed.project.sources)
        assertEquals(initial.project.sequence.musicTracks, removed.project.sequence.musicTracks)
        assertEquals(initial.project, store.commit(initial.project.id, 1, "undo", EditAction.Undo).project)
        assertEquals(removed.project, store.commit(initial.project.id, 2, "redo", EditAction.Redo).project)
        assertEquals(removed.project, ProjectStore(context).get(initial.project.id))
        initial.referencedMedia.forEach { assertEquals(SourceUsage.USED, store.sourceUsage(it.uri)) }
    }

    @Test fun acceptedRetriesPrecedeMediaRevisionAndRemovedNodeValidation() {
        val initial = store.create(project().let { it.withVideoOverlay(change(it)) })
        val removed = store.commit(initial.project.id, 0, "transition", EditAction.SetTransition(TransitionChange(null)))
        val transitionReview = store.reviewTransition(initial.project.id, 0, "transition", TransitionChange(null)) {
            throw AssertionError("Accepted transition retry reopened media.")
        }
        assertTrue(transitionReview.alreadyAccepted)
        assertEquals(removed, store.commitTransition(transitionReview))
        val noPip = store.commit(initial.project.id, 1, "pip", EditAction.SetVideoOverlay(VideoOverlayChange(null)))
        val pipReview = store.reviewVideoOverlay(initial.project.id, 1, "pip", VideoOverlayChange(null)) {
            throw AssertionError("Accepted PiP retry reopened media.")
        }
        assertTrue(pipReview.alreadyAccepted)
        assertEquals(noPip, store.commitVideoOverlay(pipReview))
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewVideoOverlay(initial.project.id, 1, "pip", change(initial.project))
        }
    }

    @Test fun offlineReviewPreservesAcceptedBothNodeGraphAndRawProposalWithoutDroppingSources() {
        val initial = store.create(project().let { it.withVideoOverlay(change(it)) })
        val bytes = file(initial.project.id).readBytes()
        val proposal = VideoOverlayChange(initial.project.sequence.videoOverlay!!.copy(opacity = .5))
        val pip = store.reviewVideoOverlay(initial.project.id, 0, "edit", proposal)
        assertFalse(pip.canApply)
        assertEquals(proposal, pip.change)
        assertNotNull(pip.candidate)
        assertTrue(pip.diagnostics.single().startsWith("VIDEO_OVERLAY_RENDER_UNAVAILABLE:"))
        val seam = store.reviewTransition(initial.project.id, 0, "remove", TransitionChange(null))
        assertFalse(seam.canApply)
        assertNotNull(seam.candidate!!.sequence.videoOverlay)
        assertEquals(3, seam.candidate!!.sequence.clips.size)
        assertEquals(initial.project, store.get(initial.project.id))
        assertArrayEquals(bytes, file(initial.project.id).readBytes())
    }

    @Test fun newerCorruptUnknownAndForgedHistoryNeverOverwriteAcceptedBytes() {
        val original = ProjectEditState(project())
        val saved = EditCommands.apply(original, 0, "pip", EditAction.SetVideoOverlay(change(original.project)))
        val text = ProjectEditStateJson.encode(saved)
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", 22) },
            { it.put("schemaVersion", 20) },
            { it.getJSONObject("project").put("schemaVersion", 14) },
            { it.getJSONObject("project").put("unknownLayer", true) },
            { it.getJSONObject("project").getJSONObject("videoOverlay").put("sourceStartUs", .5) },
            { it.getJSONObject("project").getJSONObject("overlayAudio").put("muted", "false") },
            { it.getJSONArray("history").getJSONObject(0).getJSONObject("after").put("videoOverlay", JSONObject.NULL) },
        )
        val broken = mutations.map { mutate -> JSONObject(text).also(mutate).toString().toByteArray() } +
            listOf("{broken".toByteArray())
        broken.forEach { bytes ->
            file(saved.project.id).writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(saved.project.id) }
            assertThrows(Exception::class.java) { store.commit(saved.project.id, 1, "reset", EditAction.ResetHistory) }
            assertArrayEquals(bytes, file(saved.project.id).readBytes())
        }
    }

    private fun frozenTwenty(state: ProjectEditState): ByteArray {
        val json = JSONObject(ProjectEditStateJson.encode(state))
            .put("schemaVersion", 20).put("project", FourLaneAudioProjectJson.encodeObject(state.project))
        state.history.forEachIndexed { index, entry ->
            json.getJSONArray("history").getJSONObject(index)
                .put("before", FourLaneAudioProjectJson.encodeObject(entry.before))
                .put("after", FourLaneAudioProjectJson.encodeObject(entry.after))
        }
        return (" \n" + json.toString(2) + "\n").toByteArray(Charsets.UTF_8)
    }

    private fun project(): EditProject {
        val a = source("a")
        val b = source("b")
        val m0 = source("music0")
        val m1 = source("music1")
        val clips = listOf(SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 800_000, 600_000),
            SequenceClip(id(), a.id, 1_000_000, 1_600_000, 1_200_000))
        val graphics = (0..2).map { GraphicAsset(id(), "content://layered/$it.png", "$it.png", 4, 4, 100, "a".repeat(64)) }
        return EditProject(id(), "Complete layered graph", EditSequence(id(), listOf(a, b, m0, m1), clips,
            CanvasVisual(), StaticTitle(id(), "Manual title", 0, 100_000), MusicTrack(id(), m0.id, 0, 400_000, 0),
            graphics, graphics.map { GraphicOverlay(id(), it.id, 0, 100_000, visible = false) },
            CaptionTrack(id(), listOf(CaptionCue(id(), "مرحبا 👋", 100_000, 200_000))),
            CrossDissolveTransition(id(), clips[0].id, clips[1].id),
            secondMusicTrack = MusicTrack(id(), m1.id, 0, 500_000, 100_000)), 7, 11)
    }
    private fun change(p: EditProject) = VideoOverlayChange(VideoOverlay(id(), p.sequence.clips[1].sourceId,
        500_000, 1_300_000, 400_000, visible = false, audio = ClipAudio(false, -9000)))
    private fun source(name: String) = ProjectSource(id(), "content://layered/$name", "$name.mp4", 2_000_000)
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
}
