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

@RunWith(AndroidJUnit4::class)
class ManualCaptionsRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "caption-recovery-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.create("Manual captions", "content://missing/original", "original.mp4", 1_000_000)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun contentNineAndRecordSeventeenRoundTripExactUnicodeHistoryAndNullLegacyFields() {
        val change = change()
        val saved = EditCommands.apply(ProjectEditState(project), 0, "captions", EditAction.SetCaptions(change))
        val text = ProjectEditStateJson.encode(saved)
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(text).longValue("schemaVersion"))
        assertEquals(13L, JSONObject(text).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(12L, JSONObject(text).getJSONObject("project").getJSONObject("project").longValue("schemaVersion"))
        assertEquals(saved, ProjectEditStateJson.decode(text))
        assertEquals(change.track, CaptionProjectJson.decode(CaptionProjectJson.encode(saved.project)).sequence.captionTrack)
        val undone = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(undone, ProjectEditStateJson.decode(ProjectEditStateJson.encode(undone)))
        assertNull(CaptionProjectJson.decode(CaptionProjectJson.encode(project)).sequence.captionTrack)
        val frozen = listOf(
            ProjectJson.encodeObject(project), VisualProjectJson.encodeObject(project), TitleProjectJson.encodeObject(project),
            AudioProjectJson.encodeObject(project), RetimeProjectJson.encodeObject(project), GraphicProjectJson.encodeObject(project),
        )
        frozen.forEach { legacy ->
            val original = legacy.toString()
            val decoded = CaptionProjectJson.decode(JSONObject(original))
            assertNull(decoded.sequence.captionTrack)
            assertEquals(project, decoded)
            assertEquals(original, legacy.toString())
        }
        for (version in 4..16) {
            val legacyRecord = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project)))
                .put("schemaVersion", version).put("project", ProjectJson.encodeObject(project))
            val original = legacyRecord.toString()
            val decoded = ProjectEditStateJson.decode(original)
            assertNull(decoded.project.sequence.captionTrack)
            assertEquals(ProjectEditState(project), decoded)
            assertEquals(original, legacyRecord.toString())
        }
        listOf<(EditProject) -> JSONObject>(
            ProjectJson::encodeObject, VisualProjectJson::encodeObject, TitleProjectJson::encodeObject,
            AudioProjectJson::encodeObject, RetimeProjectJson::encodeObject, GraphicProjectJson::encodeObject,
        ).forEach { encoder ->
            assertThrows(IllegalArgumentException::class.java) { encoder(saved.project) }
        }
        val legacyWithNewContent = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project))).put("schemaVersion", 16)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(legacyWithNewContent.toString()) }
        val unknown = JSONObject(text)
        unknown.getJSONObject("project").getJSONObject("project").getJSONObject("project").getJSONObject("sequence").getJSONObject("captionTrack").put("future", true)
        assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(unknown.toString()) }
    }

    @Test fun changedSixteenMigrationPreservesExactOriginalAndEveryCaptionThroughOldCommands() {
        val initial = ProjectEditState(project)
        val old = JSONObject(ProjectEditStateJson.encode(initial)).put("schemaVersion", 16)
            .put("project", GraphicProjectJson.encodeObject(project))
        val original = (" \n" + old.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().writeBytes(original)
        assertEquals(initial, store.readEditState(project.id))
        assertArrayEquals(original, file().readBytes())
        assertFalse(File(file().parentFile, "${file().name}.v16").exists())
        val saved = store.commit(project.id, 0, "captions", EditAction.SetCaptions(change()))
        assertArrayEquals(original, File(file().parentFile, "${file().name}.v16").readBytes())
        assertEquals(saved, ProjectStore(context).readEditState(project.id))
        val split = store.commit(project.id, 1, "split", EditAction.SplitClip(saved.selectedClipId!!, 500_000, id()))
        assertEquals(saved.project.sequence.captionTrack, split.project.sequence.captionTrack)
        val undone = store.commit(project.id, 2, "undo", EditAction.Undo)
        assertEquals(saved.project, undone.project)
        assertEquals(undone, ProjectStore(context).readEditState(project.id))
        assertArrayEquals(original, File(file().parentFile, "${file().name}.v16").readBytes())
    }

    @Test fun fullNativeReviewFailedSaveThenExactReceiptRetryNeedsNoSourceOrDuplicateHistory() {
        val source = realSource()
        store.create(project)
        val change = change()
        val review = store.reviewCaptions(project.id, 0, "captions", change)
        assertTrue(review.diagnostics.joinToString(), review.canApply)
        assertNotNull(review.plan!!.captionProof)
        assertEquals(0, review.frameIndex)
        val bytes = file().readBytes()
        val directory = requireNotNull(file().parentFile)
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file().path, 0x100)
            assertThrows(Exception::class.java) { AtomicTextFile(file()).writeBytes(bytes) }
            assertThrows(Exception::class.java) { store.commitCaptions(review) }
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
        assertArrayEquals(bytes, file().readBytes())
        assertNull(store.readEditState(project.id)!!.project.sequence.captionTrack)
        val saved = store.commitCaptions(review)
        val savedBytes = file().readBytes()
        assertEquals(1, saved.history.size)
        assertTrue(source.delete())
        val guarded = noMediaStore()
        val repeated = guarded.reviewCaptions(project.id, 0, "captions", change)
        assertTrue(repeated.alreadyAccepted)
        assertTrue(repeated.canApply)
        assertNull(repeated.plan)
        assertEquals(saved, guarded.commitCaptions(repeated))
        assertArrayEquals(savedBytes, file().readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            guarded.reviewCaptions(project.id, 0, "captions", CaptionChange(null))
        }
        assertFalse(store.reviewCaptions(project.id, saved.revision, "remove", CaptionChange(null)).canApply)
        assertArrayEquals(savedBytes, file().readBytes())
    }

    @Test fun invalidIntervalsStaleRevisionAndChangedSourceNeverAcknowledgeAProposal() {
        val source = realSource()
        store.create(project)
        val bytes = file().readBytes()
        val missingConsent = store.reviewCaptions(project.id, 0, "missing-consent", change().copy(adoptCanvas = null))
        assertFalse(missingConsent.canApply)
        val noFrame = CaptionTrack(id(), listOf(CaptionCue(id(), "Manual", 1, 2)))
        val rejected = store.reviewCaptions(project.id, 0, "no-frame", CaptionChange(noFrame, CanvasVisual()))
        assertFalse(rejected.canApply)
        assertTrue(rejected.diagnostics.any { it.contains("output frame") })
        assertThrows(IllegalArgumentException::class.java) { store.commitCaptions(rejected) }
        assertArrayEquals(bytes, file().readBytes())
        val review = store.reviewCaptions(project.id, 0, "stale", change())
        assertTrue(review.canApply)
        store.commit(project.id, 0, "reset", EditAction.ResetHistory)
        assertThrows(IllegalStateException::class.java) { store.commitCaptions(review) }
        val fresh = store.reviewCaptions(project.id, 1, "changed-source", change())
        assertTrue(fresh.canApply)
        val currentBytes = file().readBytes()
        source.appendBytes(byteArrayOf(1))
        assertThrows(Exception::class.java) { store.commitCaptions(fresh) }
        assertArrayEquals(currentBytes, file().readBytes())
    }

    @Test fun unknownNewerAndCorruptRecordsRemainByteExactAfterRejectedWrites() {
        val current = JSONObject(ProjectEditStateJson.encode(ProjectEditState(project)))
        for (text in listOf(current.put("schemaVersion", ProjectEditStateJson.VERSION + 1).toString(), "{broken caption record")) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(project.id) }
            assertThrows(Exception::class.java) { store.commit(project.id, 0, "captions", EditAction.SetCaptions(change())) }
            assertArrayEquals(bytes, file().readBytes())
        }
    }

    private fun realSource(): File = File(root, "source.mp4").also {
        VisualRenderFixtures.write(it)
        project = project.withSource(Uri.fromFile(it).toString(), it.name, 1_000_000)
    }

    private fun change() = CaptionChange(CaptionTrack(id(), listOf(
        CaptionCue(id(), "Manual e\u0301 עברית", 0, 100_000),
        CaptionCue(id(), "Second", 100_000, 300_000),
    )), CanvasVisual())
    private fun noMediaStore() = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("Caption receipt retry touched media.")
    })
    private fun file() = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "${project.id}.json")
    private fun id() = UUID.randomUUID().toString()
}
