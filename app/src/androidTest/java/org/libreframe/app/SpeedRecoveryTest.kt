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
import java.util.UUID
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class SpeedRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "speed-recovery-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.singleSource(id(), "Speed recovery", "content://missing/video", "v.mp4", 2_000_000,
            createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun contentSevenRoundTripsTheCompleteGraphAndExactSpeedHistory() {
        val musicSource = ProjectSource(id(), "content://missing/music", "m.m4a", 2_000_000)
        val title = StaticTitle(id(), "Exact e\u0301", 100_000, 900_000)
        val track = MusicTrack(id(), musicSource.id, 100_000, 800_000, 200_000, -6000, 100_000, 100_000)
        project = project.withTitle(TitleChange(title, CanvasVisual())).withAudio(
            AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(true)),
                MusicEdit.Put(musicSource, track)))
        var state = store.create(project)
        state = store.commit(project.id, state.revision, "speed", EditAction.SetSpeed(state.selectedClipId!!, ClipSpeed.DOUBLE))
        val encoded = RetimeProjectJson.encode(state.project)
        assertEquals(state.project, RetimeProjectJson.decode(encoded))
        assertEquals(title, state.project.sequence.staticTitle)
        assertEquals(track, state.project.sequence.musicTrack)
        assertEquals(7L, JSONObject(encoded).longValue("schemaVersion"))
        assertEquals(state, ProjectEditStateJson.decode(ProjectEditStateJson.encode(state)))
        assertEquals(state, ProjectStore(context).readEditState(project.id))
        val changed = state
        state = store.commit(project.id, state.revision, "undo", EditAction.Undo)
        assertEquals(project, state.project)
        state = store.commit(project.id, state.revision, "redo", EditAction.Redo)
        assertEquals(changed.project, state.project)
        assertEquals(changed.selectedClipId, state.selectedClipId)
    }

    @Test fun legacyCodecsAndCopyEntriesCannotDropSpeedOrTouchProvidersOrSources() {
        val fast = speedProject(project, project.sequence.clips.single().id, ClipSpeed.DOUBLE)
        assertThrows(IllegalArgumentException::class.java) { ProjectJson.encode(fast) }
        assertThrows(IllegalArgumentException::class.java) { VisualProjectJson.encodeObject(fast) }
        assertThrows(IllegalArgumentException::class.java) { TitleProjectJson.encodeObject(fast) }
        assertThrows(IllegalArgumentException::class.java) { AudioProjectJson.encode(fast) }
        assertEquals(project, RetimeProjectJson.decode(AudioProjectJson.encode(project)))
        assertEquals(ClipSpeed.NORMAL, RetimeProjectJson.decode(ProjectJson.encode(project)).sequence.clips.single().speed)
        val guarded = noMediaContext()
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(fast, 0, 2_000_000, "unused", true) }
        assertThrows(IllegalArgumentException::class.java) { ExportPlanner(guarded).plan(fast) }
        val destination = File(root, "protected.mp4").apply { writeText("protected") }
        assertThrows(IllegalArgumentException::class.java) {
            TrimExporter(guarded).export(fast, Uri.fromFile(destination), { false })
        }
        assertEquals("protected", destination.readText())
    }

    @Test fun strictRatiosContentAndLegacyRecordsRejectWithoutRewritingBytes() {
        val initial = ProjectEditState(project)
        val state = EditCommands.apply(initial, 0, "speed", EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.HALF))
        val valid = ProjectEditStateJson.encode(state)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", 8) },
            { it.put("schemaVersion", 10) },
            { it.getJSONObject("project").put("schemaVersion", 8) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("speedNumerator", 2) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("speedNumerator", 0) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("speedNumerator", 1.5) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("speedDenominator", "2") },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("pitch", "preserve") },
            { it.getJSONObject("lastOperation").getJSONObject("action").put("speedDenominator", 1) },
            { it.getJSONArray("history").getJSONObject(0).put("kind", "UNKNOWN_SPEED") },
        )
        for (mutate in mutations) {
            val bytes = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(project.id) }
            assertThrows(Exception::class.java) { store.commit(project.id, state.revision, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(bytes, file().readBytes())
            assertEquals(1, store.list().failures.size)
        }
        for (version in 4..8) {
            val old = JSONObject(valid).put("schemaVersion", version)
                .put("project", AudioProjectJson.encodeObject(project))
            old.getJSONArray("history").getJSONObject(0)
                .put("before", AudioProjectJson.encodeObject(project)).put("after", AudioProjectJson.encodeObject(project))
            assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(old.toString()) }
        }
    }

    @Test fun schemaEightNoopsStayByteExactAndChangedSpeedPreservesV8() {
        val original = (" \n" + legacyEight(ProjectEditState(project)).toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().writeBytes(original)
        val guarded = ProjectStore(noMediaContext())
        val noChange = guarded.reviewSpeed(project.id, 0, "noop", project.sequence.clips.single().id, ClipSpeed.NORMAL)
        assertFalse(noChange.canApply)
        assertTrue(noChange.diagnostics.single().contains("SPEED_NO_CHANGE"))
        assertArrayEquals(original, file().readBytes())
        assertFalse(copy(8).exists())
        val saved = guarded.commit(project.id, 0, "speed", EditAction.SetSpeed(project.sequence.clips.single().id, ClipSpeed.HALF))
        assertEquals(9L, JSONObject(file().readText()).longValue("schemaVersion"))
        assertArrayEquals(original, copy(8).readBytes())
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        val savedBytes = file().readBytes()
        val retry = guarded.reviewSpeed(project.id, 0, "speed", project.sequence.clips.single().id, ClipSpeed.HALF)
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertEquals(saved, guarded.commitSpeed(retry))
        assertArrayEquals(savedBytes, file().readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            guarded.reviewSpeed(project.id, 0, "speed", project.sequence.clips.single().id, ClipSpeed.DOUBLE)
        }
        assertThrows(IllegalStateException::class.java) {
            guarded.reviewSpeed(project.id, 0, "stale", project.sequence.clips.single().id, ClipSpeed.HALF)
        }
    }

    @Test fun failedSpeedSaveAndBackupRecoveryRetainExactCompleteStateForRetry() {
        val initial = store.create(project)
        val action = EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.HALF)
        val bytes = file().readBytes()
        deniedWrite {
            assertThrows(Exception::class.java) { store.commit(project.id, 0, "speed", action) }
        }
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(initial, store.readEditState(project.id))
        val saved = store.commit(project.id, 0, "speed", action)
        val savedBytes = file().readBytes()
        check(file().renameTo(File(file().parentFile, "${file().name}.bak")))
        file().writeText("{interrupted")
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        assertArrayEquals(savedBytes, file().readBytes())
        val guarded = ProjectStore(noMediaContext())
        val retry = guarded.reviewSpeed(project.id, 0, "speed", action.clipId, action.speed)
        assertEquals(saved, guarded.commitSpeed(retry))
        val undo = guarded.commit(project.id, saved.revision, "undo", EditAction.Undo)
        assertEquals(project, undo.project)
        assertEquals(saved.history, undo.history)
        assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
    }

    @Test fun migrationCopiesKeepHistoricalMusicReferencesAfterResetAndDeleteOnlyMetadata() {
        val source = ProjectSource(id(), "content://missing/music", "m.m4a", 2_000_000)
        val withMusic = project.withAudio(AudioChange(music = MusicEdit.Put(source, MusicTrack(id(), source.id, 0, 500_000, 0))))
        val audio = ProjectEditState(withMusic)
        val removed = EditCommands.apply(audio, 0, "remove", EditAction.SetAudio(AudioChange(music = MusicEdit.Remove)))
        val original = legacyEight(removed).toString(2).toByteArray(Charsets.UTF_8)
        file().writeBytes(original)
        val migrated = store.selectClip(project.id, removed.revision, "migrate", removed.selectedClipId!!)
        val reset = store.commit(project.id, migrated.revision, "reset", EditAction.ResetHistory)
        assertTrue(reset.history.isEmpty())
        assertArrayEquals(original, copy(8).readBytes())
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        assertEquals(setOf(project.sourceUri, source.uri), store.delete(project.id))
        assertFalse(copy(8).exists())
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(source.uri))
    }

    @Test fun shortenedTitleAndMusicBoundsRejectBeforeSourceAccessOrAnySave() {
        val title = StaticTitle(id(), "Keep", 0, 1_500_000)
        val titled = project.withTitle(TitleChange(title, CanvasVisual()))
        store.create(titled)
        val original = file().readBytes()
        val guarded = ProjectStore(noMediaContext())
        val review = guarded.reviewSpeed(project.id, 0, "shorten", titled.sequence.clips.single().id, ClipSpeed.DOUBLE)
        assertFalse(review.canApply)
        assertTrue(review.diagnostics.single().contains("title"))
        assertArrayEquals(original, file().readBytes())
        assertEquals(titled, store.get(project.id))
        val source = ProjectSource(id(), "content://missing/music", "m.m4a", 2_000_000)
        val withMusic = project.withAudio(AudioChange(music = MusicEdit.Put(source, MusicTrack(id(), source.id, 0, 1_500_000, 0))))
        file().writeText(ProjectEditStateJson.encode(ProjectEditState(withMusic)))
        val musicBytes = file().readBytes()
        assertFalse(guarded.reviewSpeed(project.id, 0, "shorten-music", project.sequence.clips.single().id, ClipSpeed.DOUBLE).canApply)
        assertArrayEquals(musicBytes, file().readBytes())
        assertEquals(withMusic.sequence.musicTrack, store.get(project.id)!!.sequence.musicTrack)
    }

    @Test fun reviewedSpeedReprovesCandidateAndRejectsStaleOrFailedApplyThenRetriesWithoutMedia() {
        val source = File(root, "source.mp4").also { VisualRenderFixtures.write(it) }
        project = project.withSource(Uri.fromFile(source).toString(), source.name, 1_000_000)
        store.create(project)
        val originalSource = source.readBytes()
        val clipId = project.sequence.clips.single().id
        val review = store.reviewSpeed(project.id, 0, "reviewed", clipId, ClipSpeed.HALF)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertEquals(0, review.frameIndex)
        assertEquals(2_000_000L, review.candidate!!.outputDurationUs)
        val original = file().readBytes()
        deniedWrite { assertThrows(Exception::class.java) { store.commitSpeed(review) } }
        assertArrayEquals(original, file().readBytes())
        val saved = store.commitSpeed(review)
        assertEquals(review.candidate, saved.project)
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        assertArrayEquals(originalSource, source.readBytes())
        val retry = ProjectStore(noMediaContext()).reviewSpeed(project.id, 0, "reviewed", clipId, ClipSpeed.HALF)
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, ProjectStore(noMediaContext()).commitSpeed(retry))
        val reverse = store.reviewSpeed(project.id, saved.revision, "reverse", clipId, ClipSpeed.NORMAL)
        assertTrue(reverse.receiptText + reverse.diagnostics, reverse.canApply)
        store.selectClip(project.id, saved.revision, "navigation", clipId)
        val bytes = file().readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSpeed(reverse) }
        assertArrayEquals(bytes, file().readBytes())
    }

    @Test fun outputCapsOffGridAndCancellationNeverPersistCandidate() {
        val source = File(root, "source.mp4").also { VisualRenderFixtures.write(it) }
        project = project.withSource(Uri.fromFile(source).toString(), source.name, 1_000_000)
        val sourceClip = project.sequence.clips.single()
        val ten = project.copy(sequence = EditSequence(project.sequence.id, project.sources,
            (0 until 10).map { sourceClip.copy(id = id(), projectStartUs = it * 1_000_000L) }))
        store.create(ten)
        val bytes = file().readBytes()
        val capped = store.reviewSpeed(project.id, 0, "cap", ten.sequence.clips.first().id, ClipSpeed.HALF)
        assertFalse(capped.canApply)
        assertArrayEquals(bytes, file().readBytes())
        file().writeText(ProjectEditStateJson.encode(ProjectEditState(project.withTrim(0, 33_333))))
        val odd = file().readBytes()
        assertFalse(store.reviewSpeed(project.id, 0, "fraction", sourceClip.id, ClipSpeed.DOUBLE).canApply)
        assertArrayEquals(odd, file().readBytes())
        file().writeText(ProjectEditStateJson.encode(ProjectEditState(project)))
        val before = file().readBytes()
        assertThrows(CancellationException::class.java) {
            store.reviewSpeed(project.id, 0, "cancel", sourceClip.id, ClipSpeed.HALF) { true }
        }
        assertArrayEquals(before, file().readBytes())
    }

    private fun legacyEight(state: ProjectEditState): JSONObject =
        JSONObject(ProjectEditStateJson.encode(state)).put("schemaVersion", 8)
            .put("project", AudioProjectJson.encodeObject(state.project)).also { json ->
                state.history.forEachIndexed { index, entry ->
                    json.getJSONArray("history").getJSONObject(index)
                        .put("before", AudioProjectJson.encodeObject(entry.before))
                        .put("after", AudioProjectJson.encodeObject(entry.after))
                }
                (state.lastOperation?.action as? EditAction.ReplaceProject)?.let {
                    json.getJSONObject("lastOperation").getJSONObject("action")
                        .put("project", AudioProjectJson.encodeObject(it.project))
                }
            }

    private fun noMediaContext() = object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("Metadata-only path accessed a provider.")
    }

    private fun deniedWrite(action: () -> Unit) {
        val directory = file().parentFile!!
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file().path, 0x100)
            action()
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
    }

    private fun file(): File = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "${project.id}.json")
    private fun copy(version: Int) = File(file().parentFile, "${file().name}.v$version")
    private fun id(): String = UUID.randomUUID().toString()
}
