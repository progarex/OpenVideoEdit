package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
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

@RunWith(AndroidJUnit4::class)
class AudioRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject
    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "audio-recovery-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.singleSource(id(), "Audio recovery", "content://missing/video", "v.mp4", 2_000_000,
            createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    }
    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun protectedSchemaSixMigrationPreservesExactOriginalAndCompleteAudioHistory() {
        val old = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project)))
            .put("schemaVersion", 6).put("project", TitleProjectJson.encodeObject(project))
        val original = (" \n" + old.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().parentFile!!.mkdirs(); file().writeBytes(original)
        val source = ProjectSource(id(), "content://missing/music", "music.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 100_001, 900_001, 100_001, -6000, 100_000, 100_000)
        val change = AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(true)), MusicEdit.Put(source, track))
        val saved = store.commit(project.id, 0, id(), EditAction.SetAudio(change))
        assertArrayEquals(original, File(file().parentFile, "${file().name}.v6").readBytes())
        assertEquals(ProjectEditStateJson.VERSION, JSONObject(file().readText()).getInt("schemaVersion"))
        assertEquals(7, JSONObject(file().readText()).getJSONObject("project").getInt("schemaVersion"))
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        val undone = store.commit(project.id, 1, id(), EditAction.Undo)
        assertEquals(project, undone.project)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        val redone = store.commit(project.id, 2, id(), EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(saved.project, AudioProjectJson.decode(AudioProjectJson.encode(saved.project)))
    }

    @Test fun schemaSevenNavigationMigrationPreservesCompleteAudioAndExactRecoveryBytes() {
        val source = ProjectSource(id(), "content://missing/music", "music.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 100_001, 900_001, 100_001, -6000, 100_000, 100_000)
        val change = AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(true)),
            MusicEdit.Put(source, track))
        val initial = ProjectEditState(project)
        val audio = EditCommands.apply(initial, 0, "old-audio", EditAction.SetAudio(change))
        val old = JSONObject(ProjectEditStateJson.encode(audio)).put("schemaVersion", 7)
            .put("project", AudioProjectJson.encodeObject(audio.project)).also { json ->
                audio.history.forEachIndexed { index, entry ->
                    json.getJSONArray("history").getJSONObject(index)
                        .put("before", AudioProjectJson.encodeObject(entry.before))
                        .put("after", AudioProjectJson.encodeObject(entry.after))
                }
            }
        val original = (" \n" + old.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().parentFile!!.mkdirs(); file().writeBytes(original)
        val saved = store.selectClip(project.id, 1, "navigate-audio", audio.selectedClipId!!)
        assertEquals(9, JSONObject(file().readText()).getInt("schemaVersion"))
        assertEquals(7, JSONObject(file().readText()).getJSONObject("project").getInt("schemaVersion"))
        assertArrayEquals(original, File(file().parentFile, "${file().name}.v7").readBytes())
        assertEquals(audio.project, saved.project)
        assertEquals(audio.history, saved.history)
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        val undone = store.commit(project.id, 2, "undo-audio-after-nav", EditAction.Undo)
        assertEquals(project, undone.project)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
    }

    @Test fun frozenCodecsAndEveryCopyEntryRejectAudioBeforeOpeningAnyProvider() {
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw AssertionError("COPY accessed an audio source.")
        }
        val edited = project.withAudio(AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(true))))
        assertFalse(edited.hasVisualEdits); assertTrue(edited.requiresRenderedExport)
        assertThrows(IllegalArgumentException::class.java) { ProjectJson.encode(edited) }
        assertThrows(IllegalArgumentException::class.java) { VisualProjectJson.encodeObject(edited) }
        assertThrows(IllegalArgumentException::class.java) { TitleProjectJson.encodeObject(edited) }
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(edited, 0, edited.outputDurationUs, "unused", true) }
        assertThrows(IllegalArgumentException::class.java) { ExportPlanner(guarded).plan(edited) }
        val destination = File(root, "protected.mp4").apply { writeText("protected") }
        assertThrows(IllegalArgumentException::class.java) {
            TrimExporter(guarded).export(edited, Uri.fromFile(destination), { false })
        }
        assertEquals("protected", destination.readText())
    }

    @Test fun metadataRemovalNeedsNoMediaAndRetainsHistoryReferencesAndExactRetry() {
        val source = ProjectSource(id(), "content://missing/music", "music.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 0, 1_000_000, 0)
        val edited = project.withAudio(AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(true)), MusicEdit.Put(source, track)))
        store.create(edited)
        val operation = id()
        val review = store.reviewAudio(project.id, 0, operation, AudioChange(music = MusicEdit.Remove))
        assertTrue(review.receiptText, review.canApply); assertNotNull(review.candidate)
        assertFalse(review.canAudition); assertNull(review.plan); assertNull(review.analysis)
        val saved = store.commitAudio(review)
        assertNull(saved.project.sequence.musicTrack)
        assertTrue(saved.project.sequence.clips.single().audio.muted)
        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
        val retry = store.reviewAudio(project.id, 0, operation, AudioChange(music = MusicEdit.Remove))
        assertTrue(retry.alreadyAccepted)
        assertEquals(saved, store.commitAudio(retry))
        assertEquals(1, saved.history.size)
        assertThrows(IllegalArgumentException::class.java) {
            store.reviewAudio(project.id, 0, operation, AudioChange())
        }
    }

    @Test fun futureAndUnknownAudioRecordsAreNeverRewritten() {
        val future = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project))).put("schemaVersion", 99).toString().toByteArray()
        file().parentFile!!.mkdirs(); file().writeBytes(future)
        assertEquals(1, store.list().failures.size)
        assertThrows(Exception::class.java) { store.commit(project.id, 0, id(), EditAction.ResetHistory) }
        assertArrayEquals(future, file().readBytes())
        val invalid = AudioProjectJson.encodeObject(project)
        invalid.getJSONObject("sequence").put("unreviewedMixer", true)
        assertThrows(IllegalArgumentException::class.java) { AudioProjectJson.decode(invalid) }
    }

    @Test fun sharedLiveSourceLeaseAndUnknownRecoveryDataConservativelyRetainAccess() {
        store.create(project)
        val jobs = ExportJobStore(context)
        val owner = "audition-${id()}"
        val uri = "content://pending/music"
        jobs.pinSourceUris(owner, setOf(uri))
        assertEquals(SourceUsage.USED, store.sourceUsage(uri))
        jobs.unpinSources(owner)
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(uri))
        File(file().parentFile, "${file().name}.v6").writeText("unreadable protected recovery")
        assertEquals(SourceUsage.UNCERTAIN, store.sourceUsage(uri))
    }

    private fun file(): File = File(File(context.filesDir, "projects"), "${project.id}.json")
    private fun id(): String = UUID.randomUUID().toString()
}
