package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.net.Uri
import android.os.ParcelFileDescriptor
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
class StaticTitleRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "title-recovery-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.create("Manual title", "content://owned/original", "original.mp4", 1_000_000)
    }
    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun everyCopyBoundaryAndFrozenCodecRejectTitleBeforeProviderAccess() {
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw AssertionError("COPY touched a provider.")
        }
        val titled = project.withTitle(TitleChange(title(), CanvasVisual()))
        val destination = File(root, "protected.mp4").apply { writeText("Existing output must not change") }
        val bytes = destination.readBytes()
        val copyPlan = ExportPlan(0, 1_000_000, 0, 1_000_000, "unused", project.sourceUri, 1_000_000)
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(titled, 0, 1_000_000, "unused", true) }
        assertThrows(IllegalArgumentException::class.java) { ExportPlanner(guarded).plan(titled) }
        assertThrows(IllegalArgumentException::class.java) { TrimExporter(guarded).export(titled, Uri.fromFile(destination), { false }) }
        assertThrows(IllegalArgumentException::class.java) { TrimExporter(guarded).export(titled, Uri.fromFile(destination), { false }, copyPlan) }
        ParcelFileDescriptor.open(destination, ParcelFileDescriptor.MODE_READ_ONLY).use {
            assertThrows(IllegalArgumentException::class.java) { ExportPlanner(guarded).inspect(it, titled, { false }) }
        }
        assertThrows(IllegalArgumentException::class.java) { ProjectJson.encode(titled) }
        assertThrows(IllegalArgumentException::class.java) { VisualProjectJson.encodeObject(titled) }
        assertArrayEquals(bytes, destination.readBytes())
    }

    @Test fun failedSaveRetryRecreationAndAlreadyAcceptedOperationNeverDuplicateOrReproof() {
        useRealSource()
        store.create(project)
        val change = TitleChange(title(), CanvasVisual())
        val review = store.reviewTitle(project.id, 0, "title", change)
        assertTrue(review.receiptText, review.canApply)
        val bytes = file().readBytes()
        val directory = requireNotNull(file().parentFile)
        val mode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140); Os.chmod(file().path, 0x100)
            assertThrows(Exception::class.java) { AtomicTextFile(file()).writeBytes(bytes) }
            assertThrows(Exception::class.java) { store.commitTitle(review) }
        } finally {
            Os.chmod(directory.path, mode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
        assertArrayEquals(bytes, file().readBytes())
        val saved = store.commitTitle(review)
        val savedBytes = file().readBytes()
        assertEquals(1, saved.history.size)
        val source = File(requireNotNull(Uri.parse(project.sourceUri).path))
        assertTrue(source.delete())
        val reopened = ProjectStore(context)
        val repeated = reopened.reviewTitle(project.id, 0, "title", change)
        assertTrue(repeated.canApply)
        assertEquals(saved, reopened.commitTitle(repeated))
        assertArrayEquals(savedBytes, file().readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            reopened.reviewTitle(project.id, 0, "title", change.copy(title = change.title!!.copy(text = "Different")))
        }
        val remove = reopened.reviewTitle(project.id, saved.revision, "remove", TitleChange(null))
        assertTrue(remove.canApply); assertNull(remove.plan); assertNull(remove.proof)
        assertNull(reopened.commitTitle(remove).project.sequence.staticTitle)
    }

    @Test fun adoptionMissingGlyphOverflowNoFrameAndStaleReviewNeverWrite() {
        useRealSource()
        store.create(project)
        val bytes = file().readBytes()
        val missingAdoption = store.reviewTitle(project.id, 0, "adopt", TitleChange(title()))
        assertFalse(missingAdoption.canApply); assertNull(missingAdoption.candidate)
        for (proposal in listOf(
            title().copy(text = "\uDBFF\uDFFF"),
            title().copy(text = "Too long ".repeat(300)),
            title().copy(startUs = 1, endUs = 2),
        )) {
            val review = store.reviewTitle(project.id, 0, "blocked-${id()}", TitleChange(proposal, CanvasVisual()))
            assertFalse(review.receiptText, review.canApply)
            assertTrue(review.diagnostics.isNotEmpty())
            assertThrows(IllegalArgumentException::class.java) { store.commitTitle(review) }
            assertEquals(proposal.text, review.change.title!!.text)
            assertArrayEquals(bytes, file().readBytes())
        }
        val review = store.reviewTitle(project.id, 0, "stale", TitleChange(title(), CanvasVisual()))
        store.commit(project.id, 0, "reset", EditAction.ResetHistory)
        val error = assertThrows(IllegalStateException::class.java) { store.commitTitle(review) }
        assertTrue(error.message.orEmpty().contains("Stale title commit"))
    }

    @Test fun legacyFiveMigrationPreservesExactBytesHistoriesAndEveryV1ThroughV5SourceReference() {
        useRealSource()
        val initial = project.withSource("content://history-only", "old.mp4", 1_000_000)
        val history = EditCommands.apply(ProjectEditState(initial), 0, "relink",
            EditAction.ReplaceProject(project, EditKind.RELINK))
        val original = (" \n" + oldRecord(history, 5).toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file().writeBytes(original)
        val recoveryUris = mutableSetOf(initial.sourceUri, project.sourceUri)
        for (version in 1..4) {
            val snapshot = project.withSource("content://migration-$version", "v$version.mp4", 1_000_000)
            recoveryUris += snapshot.sourceUri
            val text = when (version) {
                1, 2 -> legacyProjectJson(snapshot, version)
                3 -> ProjectJson.encode(snapshot)
                else -> oldRecord(ProjectEditState(snapshot), 4).toString()
            }
            File(file().parentFile, "${file().name}.v$version").writeText(text)
        }
        assertEquals(history, store.readEditState(project.id))
        store.save(project)
        assertArrayEquals(original, file().readBytes())
        assertFalse(File(file().parentFile, "${file().name}.v5").exists())
        val accepted = store.commitTitle(store.reviewTitle(project.id, 1, "title", TitleChange(title(), CanvasVisual())))
        assertArrayEquals(original, File(file().parentFile, "${file().name}.v5").readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(file().readText()).longValue("schemaVersion"))
        assertEquals(7L, JSONObject(file().readText()).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(accepted, ProjectStore(context).readEditState(project.id))
        val undone = store.commit(project.id, accepted.revision, "undo-title", EditAction.Undo)
        assertNull(ProjectStore(context).readEditState(project.id)!!.project.sequence.staticTitle)
        val redone = store.commit(project.id, undone.revision, "redo-title", EditAction.Redo)
        assertEquals(accepted.project, ProjectStore(context).readEditState(project.id)!!.project)
        store.commit(project.id, redone.revision, "reset", EditAction.ResetHistory)
        recoveryUris.forEach { assertEquals("$it remains referenced", SourceUsage.USED, store.sourceUsage(it)) }
        assertEquals(recoveryUris, store.delete(project.id))
    }

    @Test fun backupOnlyAndUnknownTitleDataRetainExactOriginals() {
        store.create(project.withTitle(TitleChange(title().copy(text = "e\u0301 עברית"), CanvasVisual())))
        val bytes = file().readBytes()
        assertTrue(file().renameTo(File(file().parentFile, "${file().name}.bak")))
        file().writeText("{interrupted")
        val saved = store.readEditState(project.id)!!
        assertEquals("e\u0301 עברית", saved.project.sequence.staticTitle!!.text)
        assertArrayEquals(bytes, file().readBytes())
        for (mutate in listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONObject("staticTitle").put("futureFont", "unknown") },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONObject("staticTitle").put("startUs", 1.5) },
            { it.getJSONObject("project").getJSONObject("sequence").put("canvas", JSONObject.NULL) },
        )) {
            val rejected = JSONObject(String(bytes, Charsets.UTF_8)).also(mutate).toString().toByteArray()
            file().writeBytes(rejected)
            assertThrows(Exception::class.java) { store.readEditState(project.id) }
            assertThrows(Exception::class.java) { store.commit(project.id, 0, "bad", EditAction.ResetHistory) }
            assertArrayEquals(rejected, file().readBytes())
        }
    }

    @Test fun changedSourceAfterTitleReviewCannotCommitOrChangeAcceptedBytes() {
        useRealSource()
        store.create(project)
        val review = store.reviewTitle(project.id, 0, "title", TitleChange(title(), CanvasVisual()))
        assertTrue(review.receiptText, review.canApply)
        val bytes = file().readBytes()
        java.io.DataOutputStream(java.io.FileOutputStream(File(requireNotNull(Uri.parse(project.sourceUri).path)), true)).use {
            it.writeInt(12); it.writeBytes("free"); it.writeInt(1234)
        }
        val error = assertThrows(IllegalArgumentException::class.java) { store.commitTitle(review) }
        assertTrue(error.message.orEmpty().contains("proof changed"))
        assertArrayEquals(bytes, file().readBytes())
        assertNull(store.readEditState(project.id)!!.project.sequence.staticTitle)
    }

    private fun useRealSource() {
        val source = File(root, "source.mp4")
        VisualRenderFixtures.write(source)
        project = project.withSource(Uri.fromFile(source).toString(), source.name, 1_000_000)
    }
    private fun title() = StaticTitle(id(), "Manual e\u0301", 0, 800_000)
    private fun file() = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "${project.id}.json")
    private fun id() = UUID.randomUUID().toString()

    private fun oldRecord(state: ProjectEditState, version: Int): JSONObject {
        fun snapshot(json: JSONObject) {
            json.put("schemaVersion", if (version == 4) 3 else 4)
            json.getJSONObject("sequence").remove("staticTitle")
            json.getJSONObject("sequence").remove("musicTrack")
            val audioClips = json.getJSONObject("sequence").getJSONArray("clips")
            repeat(audioClips.length()) {
                audioClips.getJSONObject(it).remove("audio")
                audioClips.getJSONObject(it).remove("speedNumerator")
                audioClips.getJSONObject(it).remove("speedDenominator")
            }
            if (version == 4) {
                json.getJSONObject("sequence").remove("canvas")
                val clips = json.getJSONObject("sequence").getJSONArray("clips")
                repeat(clips.length()) { clips.getJSONObject(it).remove("visual") }
            }
        }
        return JSONObject(ProjectEditStateJson.encode(state)).put("schemaVersion", version).also {
            snapshot(it.getJSONObject("project"))
            val history = it.getJSONArray("history")
            repeat(history.length()) { n ->
                snapshot(history.getJSONObject(n).getJSONObject("before")); snapshot(history.getJSONObject(n).getJSONObject("after"))
            }
            it.optJSONObject("lastOperation")?.optJSONObject("action")?.optJSONObject("project")?.let(::snapshot)
        }
    }
}
