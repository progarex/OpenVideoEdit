package org.libreframe.app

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
class SequenceRecoveryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before
    fun setUp() {
        root = File(context.cacheDir, "sequence-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = root
        }
        store = ProjectStore(isolated)
        project = EditProject.create("Draft", "content://fixture/source", "clip.mp4", 10_000_123)
            .withTrim(123, 9_000_456)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun bothLegacyVersionsMigrateWithExactTimingIdentityAndOriginalBytes() {
        for (version in 1..2) {
            val file = projectFile()
            val original = legacyProjectJson(project, version).toByteArray(Charsets.UTF_8)
            file.writeBytes(original)
            val first = requireNotNull(store.get(project.id))
            assertEquals(project, first)
            assertEquals(first, ProjectStore(isolated).get(project.id))
            assertArrayEquals(original, file.readBytes())
            val updated = first.withTrim(456, 8_000_789)
            store.commitFixture(updated)
            val recovery = File(file.parentFile, "${file.name}.v$version")
            assertArrayEquals(original, recovery.readBytes())
            assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(file.readText()).longValue("schemaVersion"))
            assertEquals(updated, ProjectStore(isolated).get(project.id))
            store.commitFixture(updated.withTrim(789, 8_000_789))
            assertArrayEquals(original, recovery.readBytes())
        }
        assertTrue(File(projectFile().parentFile, "${project.id}.json.v1").isFile)
        assertTrue(File(projectFile().parentFile, "${project.id}.json.v2").isFile)
    }

    @Test
    fun legacyEmptyDisplayNamesRemainLosslessRatherThanBecomingUnreadable() {
        for (version in 1..2) {
            val original = JSONObject(legacyProjectJson(project, version)).put("sourceDisplayName", "").toString()
            projectFile().writeText(original)
            val loaded = requireNotNull(store.get(project.id))
            assertEquals("", loaded.sourceDisplayName)
            assertEquals(project.sequence.clips, loaded.sequence.clips)
            assertEquals(original, projectFile().readText())
            store.save(loaded)
            assertEquals(loaded, ProjectStore(isolated).get(project.id))
            assertFalse(File(projectFile().parentFile, "${project.id}.json.v$version").exists())
            store.commitFixture(loaded.withTrim(456, 8_000_789))
            assertEquals(original, File(projectFile().parentFile, "${project.id}.json.v$version").readText())
        }
    }

    @Test
    fun migratedProjectExpandsToTenClipsAndRoundTripsExactly() {
        projectFile().writeText(legacyProjectJson(project, 2))
        val migrated = requireNotNull(store.get(project.id))
        val sequence = tenClips(migrated)
        store.commitFixture(migrated.withTrim(456, 8_000_789))
        writeProjectFixture(isolated, sequence)
        val reopened = requireNotNull(ProjectStore(isolated).get(project.id))
        assertEquals(sequence, reopened)
        assertEquals(migrated.sequence.id, reopened.sequence.id)
        assertEquals(migrated.sequence.clips.single().id, reopened.sequence.clips.first().id)
        assertEquals(10, reopened.sequence.clips.size)
        assertEquals(sequence, store.list().projects.single())
        assertEquals(ProjectJson.encode(sequence), ProjectJson.encode(reopened))
        reopened.sequence.clips.forEach {
            assertEquals(it.sourceStartUs, it.sourceTimeUs(it.projectStartUs))
            assertEquals(it.projectEndUs - 1, it.projectTimeUs(it.sourceEndUs - 1))
        }
    }

    @Test
    fun failedMigrationCopyCannotReplaceTheLegacyProject() {
        val file = projectFile()
        val original = legacyProjectJson(project, 2)
        file.writeText(original)
        withDeniedWrite(file) { expectFailure { store.commitFixture(project.withTrim(456, 8_000_789)) } }
        assertEquals(original, file.readText())
        assertEquals(project, ProjectStore(isolated).get(project.id))
        assertFalse(File(file.parentFile, "${file.name}.v2").exists())
    }

    @Test
    fun failedSaveAfterRecoveryCopyKeepsBothOriginalAndRecovery() {
        val file = projectFile()
        val original = legacyProjectJson(project, 2)
        file.writeText(original)
        val recovery = File(file.parentFile, "${file.name}.v2").apply { writeText(original) }
        val proposal = project.withTrim(456, 8_000_789)
        withDeniedWrite(file) { expectFailure { store.commitFixture(proposal) } }
        assertEquals(original, file.readText())
        assertEquals(original, recovery.readText())
        assertEquals(project, ProjectStore(isolated).get(project.id))
        store.commitFixture(proposal)
        assertEquals(proposal, store.get(project.id))
        assertEquals(original, recovery.readText())
    }

    @Test
    fun conflictingRecoveryCopyFailsWithoutOverwritingEitherFile() {
        val file = projectFile()
        val original = legacyProjectJson(project, 2)
        file.writeText(original)
        val recovery = File(file.parentFile, "${file.name}.v2").apply { writeText("different recovery bytes") }
        expectFailure { store.commitFixture(project.withTrim(456, 8_000_789)) }
        assertEquals(original, file.readText())
        assertEquals("different recovery bytes", recovery.readText())
    }

    @Test
    fun failedSequenceSaveAndInterruptedWriteKeepTheExactAcceptedGraph() {
        val accepted = tenClips(project)
        store.save(accepted)
        val file = projectFile()
        val split = EditAction.SplitClip(accepted.sequence.clips.first().id, 1_000, UUID.randomUUID().toString())
        withDeniedWrite(file) {
            expectFailure { store.commit(accepted.id, 0, "denied-sequence-split", split) }
        }
        assertEquals(accepted, ProjectStore(isolated).get(project.id))
        check(file.renameTo(File(file.parentFile, "${file.name}.bak")))
        file.writeText("{interrupted sequence")
        assertEquals(accepted, ProjectStore(isolated).list().projects.single())
        assertEquals(accepted, ProjectStore(isolated).get(project.id))
    }

    @Test
    fun malformedAndUnknownGraphDataAreNotDroppedOrOverwritten() {
        val valid = ProjectJson.encode(tenClips(project))
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("sourceId", UUID.randomUUID().toString()) },
            { it.getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("sourceEndUs", 1.5) },
            { it.getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("sourceEndUs", 123) },
            { it.getJSONObject("sequence").getJSONArray("clips").getJSONObject(0).put("sourceEndUs", Long.MAX_VALUE) },
            { it.getJSONObject("sequence").getJSONArray("clips").getJSONObject(1).put("projectStartUs", 0) },
            { it.getJSONObject("sequence").getJSONArray("sources").getJSONObject(0).put("effect", "unknown") },
            { it.getJSONObject("sequence").put("layers", org.json.JSONArray()) },
            { it.put("futureData", true) },
            { it.put("schemaVersion", 4) },
        )
        for (mutate in mutations) {
            val original = JSONObject(valid).also(mutate).toString()
            projectFile().writeText(original)
            assertEquals(1, store.list().failures.size)
            expectFailure { store.save(project) }
            assertEquals(original, projectFile().readText())
        }
        val legacy = JSONObject(legacyProjectJson(project, 2)).put("futureData", true).toString()
        projectFile().writeText(legacy)
        expectFailure { store.save(project) }
        assertEquals(legacy, projectFile().readText())
        val wrongTimeBase = JSONObject(legacyProjectJson(project, 1)).put("timeBase", "milliseconds").toString()
        projectFile().writeText(wrongTimeBase)
        expectFailure("time base") { store.save(project) }
        assertEquals(wrongTimeBase, projectFile().readText())
    }

    @Test
    fun everySourceAndBothMigrationVersionsParticipateInReferenceAccounting() {
        val old = project
        val other = project.withSource("content://fixture/second", "second.mp4", project.sourceDurationUs)
        projectFile().writeText(legacyProjectJson(old, 1))
        store.commitFixture(other, EditKind.RELINK)
        projectFile().writeText(legacyProjectJson(other, 2))
        val second = ProjectSource(UUID.randomUUID().toString(), "content://fixture/third", "third.mp4", 20_000_000)
        val current = tenClips(other)
        val withExtraSource = current.copy(sequence = EditSequence(
            current.sequence.id, current.sources + second,
            current.sequence.clips.mapIndexed { index, clip -> if (index == 9) clip.copy(sourceId = second.id) else clip },
        ))
        store.commitFixture(other.withTrim(456, 8_000_789))
        writeProjectFixture(isolated, withExtraSource)
        assertEquals(SourceUsage.USED, store.sourceUsage(old.sourceUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(other.sourceUri))
        assertEquals(SourceUsage.USED, store.sourceUsage(second.uri))
        assertEquals(setOf(old.sourceUri, other.sourceUri, second.uri), store.delete(project.id))
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(old.sourceUri))
        assertTrue(requireNotNull(projectFile().parentFile!!.listFiles()).isEmpty())
    }

    @Test
    fun backupOnlyAndUnreadableVersionTwoRecoveryRetainSourceReferences() {
        val copy = File(projectFile().parentFile, "${project.id}.json.v2.bak")
        copy.writeText(legacyProjectJson(project, 2))
        assertEquals(SourceUsage.USED, store.sourceUsage(project.sourceUri))
        val restored = File(projectFile().parentFile, "${project.id}.json.v2")
        assertTrue(restored.isFile)
        restored.writeText("{corrupt recovery")
        assertEquals(SourceUsage.UNCERTAIN, store.sourceUsage(project.sourceUri))
        store.save(project)
        expectFailure { store.delete(project.id) }
        assertEquals(project, store.get(project.id))
    }

    @Test
    fun oldApprovalsInEditorAndJobJournalsKeepTheirExactSingleClipMeaning() {
        val approval = ExportApproval(project, 0, project.sourceDurationUs, "fixture", true)
        for (version in 1..2) {
            val encoded = ExportApprovalJson.encode(approval)
                .put("project", JSONObject(legacyProjectJson(project, version)))
            assertEquals(approval, ExportApprovalJson.decode(encoded))
            val journal = EditorJournal(isolated)
            journal.save(EditorSession(projectId = project.id, exportApproval = approval))
            val editorFile = File(root, "editor-session.json")
            val legacyEditor = JSONObject(editorFile.readText()).put("exportApproval", encoded).toString()
            editorFile.writeText(legacyEditor)
            assertEquals(approval, EditorJournal(isolated).load().exportApproval)
            assertEquals(legacyEditor, editorFile.readText())
            val jobs = ExportJobStore(isolated)
            val destination = "content://fixture/output"
            val record = ExportJobRecord(UUID.randomUUID().toString(), approval, destination, ExportJobState.INTERRUPTED, "Interrupted")
            jobs.save(ExportJobSnapshot(record, setOf(destination)))
            val jobFile = File(root, "export-job.json")
            val legacyJob = JSONObject(jobFile.readText()).apply { getJSONObject("record").put("approval", encoded) }.toString()
            jobFile.writeText(legacyJob)
            assertEquals(record, ExportJobStore(isolated).load().record)
            assertEquals(legacyJob, jobFile.readText())
        }
    }

    @Test
    fun multiClipPreviewApprovalAndExportFailBeforeTouchingDestination() {
        val sequence = tenClips(project)
        val destination = File(root, "untouched.mp4").apply { writeText("sentinel") }
        expectFailure("qualified sequence") { MediaAccess(context).preflight(sequence) }
        expectFailure("qualified sequence") { ExportPlanner(context).plan(sequence) }
        expectFailure("qualified sequence") { ExportApproval(sequence, 0, sequence.outputDurationUs, "fixture", true) }
        expectFailure("qualified sequence") { TrimExporter(context).export(sequence, Uri.fromFile(destination), { false }) }
        val plan = ExportPlan(0, 1, 0, 1, "fixture", project.sourceUri, 1)
        expectFailure("qualified sequence") { TrimExporter(context).export(sequence, Uri.fromFile(destination), { false }, plan) }
        assertEquals("sentinel", destination.readText())
        assertEquals(10, sequence.sequence.clips.size)
    }

    private fun tenClips(base: EditProject): EditProject {
        val first = base.sequence.clips.single()
        val clips = (0 until 10).map {
            first.copy(
                id = if (it == 0) first.id else UUID.randomUUID().toString(),
                projectStartUs = it.toLong() * first.durationUs,
            )
        }
        return base.copy(sequence = EditSequence(base.sequence.id, base.sources, clips))
    }

    private fun projectFile(): File = File(root, "projects").apply { check(isDirectory || mkdirs()) }
        .resolve("${project.id}.json")

    private fun expectFailure(message: String? = null, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            if (message != null) assertTrue(error.toString(), error.message.orEmpty().contains(message))
            return
        }
        fail("Expected an explicit failure.")
    }
}
