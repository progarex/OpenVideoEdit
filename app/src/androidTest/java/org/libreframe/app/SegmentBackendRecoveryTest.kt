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
class SegmentBackendRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "segment-backend-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.singleSource(id(), "Segments", "content://missing/source", "v.mp4", 1_000_000,
            createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun navigationReopensWithRedoAndExactRetryWithoutAnyMediaAccess() {
        val guarded = noMediaStore()
        guarded.create(project)
        val leftId = project.sequence.clips.single().id
        val rightId = id()
        val split = guarded.commit(project.id, 0, "split", EditAction.SplitClip(leftId, 500_000, rightId))
        val selected = guarded.selectClip(project.id, 1, "select-left", leftId)
        assertEquals(split.project, selected.project)
        assertEquals(split.history, selected.history)
        val undo = guarded.commit(project.id, 2, "undo", EditAction.Undo)
        val navigation = guarded.selectClip(project.id, 3, "navigate-undone", leftId)
        assertEquals(undo.history, navigation.history)
        assertEquals(undo.cursor, navigation.cursor)
        val bytes = file().readBytes()
        val modified = file().lastModified()
        val reopened = noMediaStore()
        assertEquals(navigation, reopened.readEditState(project.id))
        assertEquals(navigation, reopened.selectClip(project.id, 3, "navigate-undone", leftId))
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(modified, file().lastModified())
        val redo = reopened.commit(project.id, 4, "redo", EditAction.Redo)
        assertEquals(split.project, redo.project)
        assertEquals(rightId, redo.selectedClipId)
        assertEquals(11L, redo.project.updatedAtEpochMillis)
        assertEquals(1, redo.history.size)
    }

    @Test fun changedRecordNineSavesPreserveExactVersionsOneThroughEightAndContentSeven() {
        for (version in 1..8) {
            val text = when (version) {
                1, 2 -> legacyProjectJson(project, version)
                3 -> ProjectJson.encode(project)
                else -> legacyRecord(ProjectEditState(project), version).toString(2)
            }
            val original = (" \n$text\n").toByteArray(Charsets.UTF_8)
            file().writeBytes(original)
            val before = store.readEditState(project.id)!!
            assertArrayEquals(original, file().readBytes())
            val selection = store.selectClip(project.id, before.revision, "migrate-$version", before.selectedClipId!!)
            val copy = File(file().parentFile, "${file().name}.v$version")
            assertArrayEquals(original, copy.readBytes())
            assertEquals(9L, JSONObject(file().readText()).longValue("schemaVersion"))
            assertEquals(7L, JSONObject(file().readText()).getJSONObject("project").longValue("schemaVersion"))
            assertEquals(before.project, selection.project)
            assertEquals(selection, ProjectStore(context).readEditState(project.id))
            assertEquals(selection, store.selectClip(project.id, before.revision, "migrate-$version", before.selectedClipId!!))
            assertArrayEquals(original, copy.readBytes())
        }
    }

    @Test fun legacyDecodersRemainStrictWhileRecordEightAllowsNavigationBetweenEntries() {
        val initial = ProjectEditState(project)
        val left = initial.selectedClipId!!
        val first = EditCommands.apply(initial, 0, "first", EditAction.SplitClip(left, 300_000, id()))
        val right = first.selectedClipId!!
        val strict = EditCommands.apply(first, 1, "second", EditAction.SplitClip(right, 600_000, id()))
        for (version in 4..7) {
            val old = legacyRecord(strict, version)
            assertEquals(strict, ProjectEditStateJson.decode(old.toString()))
            old.getJSONArray("history").getJSONObject(1).put("beforeSelection", left)
            assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(old.toString()) }
        }
        val navigated = ProjectEditState(strict.project, strict.revision,
            listOf(strict.history.first(), strict.history.last().copy(beforeSelection = left)),
            strict.cursor, strict.selectedClipId, strict.lastOperation)
        assertEquals(navigated, ProjectEditStateJson.decode(ProjectEditStateJson.encode(navigated)))
        val selected = EditCommands.apply(strict, 2, "selection", EditAction.SelectClip(left))
        assertEquals(selected, ProjectEditStateJson.decode(ProjectEditStateJson.encode(selected)))
        for (version in 4..7) {
            val old = legacyRecord(selected, version)
            assertThrows(IllegalArgumentException::class.java) { ProjectEditStateJson.decode(old.toString()) }
        }
    }

    @Test fun failedNavigationAndNewerOrCorruptRecordsNeverAcknowledgeOrOverwrite() {
        store.create(project)
        val bytes = file().readBytes()
        val directory = file().parentFile!!
        val directoryMode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file().path, 0x100)
            assertThrows(Exception::class.java) { store.selectClip(project.id, 0, "denied", project.sequence.clips.single().id) }
        } finally {
            Os.chmod(directory.path, directoryMode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(0L, store.readEditState(project.id)!!.revision)
        for (text in listOf("{broken", JSONObject(String(bytes, Charsets.UTF_8)).put("schemaVersion", 99).toString())) {
            val protected = text.toByteArray(Charsets.UTF_8)
            file().writeBytes(protected)
            assertThrows(Exception::class.java) { store.selectClip(project.id, 0, "unknown", project.sequence.clips.single().id) }
            assertArrayEquals(protected, file().readBytes())
        }
    }

    @Test fun splitReviewAndCommitReproveFullCandidateThenRetryWithoutCurrentSelectionOrMedia() {
        val source = realSource()
        store.create(project)
        val initial = store.readEditState(project.id)!!
        val native = SequenceRenderPlanner(context).plan(project, 0)
        val time = native.schedule.frame(9).projectTimeUs
        val right = id()
        val original = source.readBytes()
        val review = store.reviewSplit(project.id, 0, "reviewed-split", right, time)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertFalse(review.alreadyAccepted)
        val plan = review.plan!!
        assertEquals(initial.selectedClipId, review.clipId)
        assertEquals(1L, plan.projectRevision)
        assertEquals(30, plan.schedule.frameCount)
        assertEquals(9, review.frameIndex)
        assertEquals(native.schedule.frame(9).sourceTimeUs, review.sourceSplitUs)
        assertEquals(project.outputDurationUs, review.candidate!!.outputDurationUs)
        assertNull(review.candidate.sequence.canvas)
        assertTrue(review.candidate.requiresRenderedExport)
        val saved = store.commitSplit(review)
        assertEquals(right, saved.selectedClipId)
        assertEquals(1, saved.history.size)
        assertEquals(initial.project, saved.history.single().before)
        assertArrayEquals(original, source.readBytes())
        val acceptedBytes = file().readBytes()
        assertTrue(source.delete())
        val guarded = noMediaStore()
        val retry = guarded.reviewSplit(project.id, 0, "reviewed-split", right, time) { throw AssertionError("Retry analyzed media.") }
        assertTrue(retry.canApply); assertTrue(retry.alreadyAccepted)
        assertEquals(initial.selectedClipId, retry.clipId)
        assertNull(retry.plan); assertNull(retry.frameIndex)
        assertEquals(saved, guarded.commitSplit(retry))
        assertEquals(saved, guarded.commitSplit(review))
        assertArrayEquals(acceptedBytes, file().readBytes())
        assertThrows(IllegalArgumentException::class.java) { guarded.reviewSplit(project.id, 0, "reviewed-split", right, time + 1) }
        assertThrows(IllegalArgumentException::class.java) { guarded.reviewSplit(project.id, 0, "reviewed-split", id(), time) }
    }

    @Test fun splitSaveFailureKeepsIdsAndSourceMutationOrNavigationInvalidatesNativeReview() {
        val source = realSource()
        store.create(project)
        val before = file().readBytes()
        val right = id()
        val review = store.reviewSplit(project.id, 0, "retained-split", right, 300_000)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val directory = file().parentFile!!
        val mode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140); Os.chmod(file().path, 0x100)
            assertThrows(Exception::class.java) { store.commitSplit(review) }
        } finally {
            Os.chmod(directory.path, mode)
            if (file().exists()) Os.chmod(file().path, fileMode)
        }
        assertArrayEquals(before, file().readBytes())
        val repeated = store.reviewSplit(project.id, 0, "retained-split", right, 300_000)
        assertEquals(review.rightClipId, repeated.rightClipId)
        assertEquals(review.operationId, repeated.operationId)
        assertEquals(review.plan, repeated.plan)
        java.io.DataOutputStream(java.io.FileOutputStream(source, true)).use {
            it.writeInt(12); it.writeBytes("free"); it.writeInt(0x434f5254)
        }
        assertThrows(IllegalArgumentException::class.java) { store.commitSplit(review) }
        assertArrayEquals(before, file().readBytes())
        store.selectClip(project.id, 0, "navigation", project.sequence.clips.single().id)
        val navigated = file().readBytes()
        assertThrows(IllegalStateException::class.java) { store.commitSplit(review) }
        assertArrayEquals(navigated, file().readBytes())
    }

    @Test fun completeSplitProofRetainsProjectClockTitleCanvasAndInheritedPictureSettings() {
        realSource()
        val clip = project.sequence.clips.single()
        val canvas = CanvasVisual(CanvasAspect.SQUARE, 0x101010)
        project = project.withVisuals(VisualChange(canvas, mapOf(clip.id to
            ClipVisual(rotationDegrees = 90, mirrorX = true, positionX = .1, scale = .8, exposureEv = .2))))
            .withTitle(TitleChange(StaticTitle(id(), "Manual", 100_001, 800_000)))
        store.create(project)
        val before = SequenceRenderPlanner(context).plan(project, 0)
        val review = store.reviewSplit(project.id, 0, "inherited-title", id(), 300_000)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        val candidate = review.candidate!!
        val plan = review.plan!!
        assertEquals(before.profile, plan.profile)
        assertEquals(SequenceRenderProfile.SQUARE720P30_V1, plan.profile)
        assertEquals(before.titleProof, plan.titleProof)
        assertEquals(project.sequence.staticTitle, candidate.sequence.staticTitle)
        assertEquals(project.sequence.canvas, candidate.sequence.canvas)
        assertTrue(candidate.sequence.clips.all { it.visual == project.sequence.clips.single().visual })
        assertEquals(before.schedule.frameCount, plan.schedule.frameCount)
        val saved = store.commitSplit(review)
        assertEquals(candidate, saved.project)
        assertEquals(project, saved.history.single().before)
    }

    @Test fun durableSelectionTargetsNonzeroSegmentClockAndLeavesDownstreamPlacementExact() {
        realSource()
        val sourceId = project.sources.single().id
        val first = SequenceClip(id(), sourceId, 100_000, 400_000, 0)
        val second = SequenceClip(id(), sourceId, 500_000, 900_000, 300_000)
        val third = SequenceClip(id(), sourceId, 0, 300_000, 700_000)
        project = project.copy(sequence = EditSequence(project.sequence.id, project.sources, listOf(first, second, third)))
        store.create(project)
        val selected = store.selectClip(project.id, 0, "select-second", second.id)
        assertTrue(selected.history.isEmpty())
        val review = store.reviewSplit(project.id, 1, "split-second", id(), 500_000)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertEquals(second.id, review.clipId)
        assertEquals(700_000L, review.sourceSplitUs)
        assertEquals(15, review.frameIndex)
        assertEquals(third, review.candidate!!.sequence.clips.last())
        assertEquals(1_000_000L, review.candidate.outputDurationUs)
        val saved = store.commitSplit(review)
        assertEquals(2L, saved.revision)
        assertEquals(second.id, saved.history.single().beforeSelection)
        assertEquals(review.rightClipId, saved.selectedClipId)
        assertEquals(third, saved.project.sequence.clips.last())
    }

    @Test fun splitRejectsEndpointsOffGridMissingOtherSourcesAndClipElevenWithoutAcknowledgement() {
        realSource()
        store.create(project)
        val before = file().readBytes()
        for (time in listOf(0L, 1L, 1_000_000L)) {
            val review = store.reviewSplit(project.id, 0, "invalid-$time", id(), time)
            assertFalse(review.canApply)
            assertArrayEquals(before, file().readBytes())
        }
        assertThrows(CancellationException::class.java) {
            store.reviewSplit(project.id, 0, "cancelled", id(), 300_000) { true }
        }
        assertArrayEquals(before, file().readBytes())
        val first = project.sequence.clips.single()
        val missing = ProjectSource(id(), "content://missing/other", "other.mp4", 1_000_000)
        val incomplete = project.copy(sequence = EditSequence(project.sequence.id, project.sources + missing, listOf(
            first.copy(sourceEndUs = 500_000),
            SequenceClip(id(), missing.id, 0, 500_000, 500_000),
        )))
        file().writeText(ProjectEditStateJson.encode(ProjectEditState(incomplete)))
        assertFalse(store.reviewSplit(project.id, 0, "missing-full-source", id(), 300_000).canApply)
        val ten = project.copy(sequence = EditSequence(project.sequence.id, project.sources,
            (0 until 10).map { SequenceClip(id(), first.sourceId, it * 100_000L, (it + 1) * 100_000L, it * 100_000L) }))
        file().writeText(ProjectEditStateJson.encode(ProjectEditState(ten)))
        val tenBytes = file().readBytes()
        val review = noMediaStore().reviewSplit(project.id, 0, "eleven", id(), 33_333)
        assertFalse(review.canApply)
        assertTrue(review.diagnostics.joinToString().contains("clip eleven"))
        assertArrayEquals(tenBytes, file().readBytes())
    }

    @Test fun plainMulticlipCopyIsRejectedBeforeProviderOrDestinationAccess() {
        val clip = project.sequence.clips.single()
        val multiple = project.copy(sequence = EditSequence(project.sequence.id, project.sources, listOf(
            clip.copy(sourceEndUs = 500_000),
            clip.copy(id = id(), sourceStartUs = 500_000, projectStartUs = 500_000),
        )))
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw AssertionError("COPY opened a provider.")
        }
        assertTrue(multiple.requiresRenderedExport)
        assertEquals(multiple, ProjectJson.decode(ProjectJson.encode(multiple)))
        assertEquals(multiple, AudioProjectJson.decode(AudioProjectJson.encode(multiple)))
        assertThrows(IllegalArgumentException::class.java) { ExportPlanner(guarded).plan(multiple) }
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(multiple, 0, 1_000_000, "unused", true) }
        val destination = File(root, "protected.mp4").apply { writeText("kept") }
        assertThrows(IllegalArgumentException::class.java) {
            TrimExporter(guarded).export(multiple, Uri.fromFile(destination), { false })
        }
        assertEquals("kept", destination.readText())
    }

    private fun noMediaStore(): ProjectStore = ProjectStore(object : ContextWrapper(context) {
        override fun getContentResolver(): ContentResolver = throw AssertionError("Metadata path touched a provider.")
    })

    private fun realSource(): File = File(root, "source.mp4").also {
        VisualRenderFixtures.write(it)
        project = project.withSource(Uri.fromFile(it).toString(), it.name, 1_000_000)
    }

    private fun legacyRecord(state: ProjectEditState, version: Int): JSONObject {
        fun snapshot(project: EditProject): JSONObject = when (version) {
            4 -> JSONObject(ProjectJson.encode(project))
            5 -> VisualProjectJson.encodeObject(project)
            6 -> TitleProjectJson.encodeObject(project)
            else -> AudioProjectJson.encodeObject(project)
        }
        return JSONObject(ProjectEditStateJson.encode(state)).put("schemaVersion", version)
            .put("project", snapshot(state.project)).also { json ->
                val history = json.getJSONArray("history")
                state.history.forEachIndexed { index, entry ->
                    history.getJSONObject(index).put("before", snapshot(entry.before)).put("after", snapshot(entry.after))
                }
            }
    }

    private fun file() = File(File(root, "projects").apply { check(isDirectory || mkdirs()) }, "${project.id}.json")
    private fun id() = UUID.randomUUID().toString()
}
