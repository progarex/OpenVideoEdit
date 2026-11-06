package org.libreframe.app

import android.app.Application
import android.app.Notification
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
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
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Coordinator proofs use synthetic immutable source proofs, not evidence that media was rendered. */
@RunWith(AndroidJUnit4::class)
class RenderJobLifecycleTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var projects: ProjectStore
    private lateinit var approval: RenderApproval
    private val starts = AtomicInteger()

    @Before
    fun setUp() {
        root = File(context.cacheDir, "render-lifecycle-${id()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun startForegroundService(service: Intent): ComponentName {
                starts.incrementAndGet()
                val durable = requireNotNull(ExportJobStore(this).load().record)
                assertEquals(durable.id, service.getStringExtra(ExportService.EXTRA_JOB_ID))
                assertNotNull(durable.workspace)
                return ComponentName(context, ExportService::class.java)
            }
        }
        projects = ProjectStore(isolated)
        val first = ProjectSource(id(), "content://fixture/render-a", "render-a.mp4", 1_000_000)
        val second = ProjectSource(id(), "content://fixture/render-b", "render-b.mp4", 1_000_000)
        val project = EditProject(id(), "Frozen render fixture", EditSequence(
            id(), listOf(first, second), listOf(
                SequenceClip(id(), first.id, 0, 300_000, 0),
                SequenceClip(id(), second.id, 0, 300_000, 300_000),
                SequenceClip(id(), first.id, 600_000, 900_000, 600_000),
            ),
        ))
        projects.create(project)
        val proofs = project.sources.map { source ->
            SequenceSourceSnapshot(
                source.id, source.uri, source.durationUs, 4096, "a".repeat(64), "b".repeat(64),
                1280, 720, 0, (0 until 30).map { it * 1_000_000L / 30 }, 0, 0,
            )
        }
        approval = RenderApproval(SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, proofs), true)
    }

    @After
    fun tearDown() {
        check(root.deleteRecursively()) { "Lifecycle fixture cleanup failed: $root" }
    }

    @Test
    fun renderStatesKeepTheirOwnApprovalWithoutDummyCopyBounds() {
        val store = ExportJobStore(isolated)
        for (state in ExportJobState.entries) {
            val job = record(state)
            val snapshot = ExportJobSnapshot(job, setOf(job.destination, "content://fixture/previous"))
            store.save(snapshot)
            val loaded = requireNotNull(store.load().record)
            assertEquals(ExportMode.RENDER, loaded.approval.mode)
            assertEquals(job.id, loaded.id)
            assertEquals(state, loaded.state)
            assertEquals(job.workspace, loaded.workspace)
            assertEquals(approval.project, loaded.approval.project)
            assertEquals(approval.plan.fingerprint, (loaded.approval as RenderApproval).plan.fingerprint)
            assertEquals(snapshot.usedDestinations, store.load().usedDestinations)
        }
        expectFailure { ExportApproval(approval.project, 0, 900_000, "not-a-copy") }
    }

    @Test
    fun ownershipAndFrozenRevisionAreDurableBeforeGrantAcquisitionOrServiceStart() {
        val jobs = ExportJobs(isolated, cleanupRender = {})
        val destination = output()
        val queued = jobs.submit(approval, destination) {
            val durable = requireNotNull(ExportJobStore(isolated).load().record)
            assertEquals(0, starts.get())
            assertEquals(ExportJobState.QUEUED, durable.state)
            assertEquals(durable.id, durable.workspace!!.jobId)
            assertEquals(approval.project.sources.map { it.id }, durable.workspace.sourceIds)
            assertEquals(approval.plan.fingerprint, (durable.approval as RenderApproval).plan.fingerprint)
        }
        assertEquals(1, starts.get())
        val clip = approval.project.sequence.clips.first()
        projects.commit(approval.project.id, 0, id(), EditAction.SplitClip(clip.id, 100_000, id()))
        assertEquals(0L, queued.approval.projectRevision)
        assertEquals(approval.project, ExportJobStore(isolated).load().record!!.approval.project)
        jobs.interrupted(queued.id, "Fixture shutdown")
    }

    @Test
    fun rejectedOrFailedQueueDoesNotAcquireAccessAllocateWorkspaceOrStartService() {
        val jobs = ExportJobs(isolated, cleanupRender = { fail("Rejected queue allocated staging.") })
        var acquired = false
        expectFailure { jobs.submit(approval.copy(confirmed = false), output()) { acquired = true } }
        expectFailure { jobs.submit(approval, Uri.parse(approval.project.sources.last().uri)) { acquired = true } }
        withDeniedWrite(File(root, "export-job.json")) {
            expectFailure { jobs.submit(approval, output()) { acquired = true } }
        }
        assertFalse(acquired)
        assertEquals(0, starts.get())
        assertNull(ExportJobStore(isolated).load().record)
    }

    @Test
    fun staleRevisionCannotQueueEvenWhenUndoRestoredTheSameProject() {
        val clip = approval.project.sequence.clips.first()
        val changed = projects.commit(approval.project.id, 0, id(), EditAction.SplitClip(clip.id, 100_000, id()))
        val undone = projects.commit(approval.project.id, changed.revision, id(), EditAction.Undo)
        assertEquals(approval.project, undone.project)
        expectFailure { ExportJobs(isolated).submit(approval, output()) }
        assertEquals(0, starts.get())
        assertNull(ExportJobStore(isolated).load().record)
    }

    @Test
    fun queuedJobsProtectEverySourceAfterProjectAndHistoryDeletion() {
        val jobs = ExportJobs(isolated, cleanupRender = {})
        val job = jobs.submit(approval, output())
        projects.delete(approval.project.id)
        val media = ProjectMedia(projects, MediaAccess(isolated))
        approval.project.sources.forEach { source ->
            assertEquals(SourceUsage.USED, projects.sourceUsage(source.uri))
            assertEquals(GrantCleanup.SHARED, media.releaseUnused(Uri.parse(source.uri)))
        }
        jobs.interrupted(job.id, "No worker started")
        approval.project.sources.forEach { assertEquals(SourceUsage.UNUSED, projects.sourceUsage(it.uri)) }
    }

    @Test
    fun sourceReferenceCriticalSectionSerializesDurableQueuePublication() {
        val jobs = ExportJobs(isolated, cleanupRender = {})
        val attempting = CountDownLatch(1)
        val published = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        var worker: Thread? = null
        try {
            projects.withSourceReferenceLock {
                worker = thread {
                    attempting.countDown()
                    try { jobs.submit(approval, output()) } catch (error: Throwable) { failure.set(error) }
                    finally { published.countDown() }
                }
                assertTrue(attempting.await(10, TimeUnit.SECONDS))
                assertFalse("Queue publication escaped the source-reference lock.",
                    published.await(100, TimeUnit.MILLISECONDS))
                assertNull(ExportJobStore(isolated).load().record)
            }
        } finally {
            worker?.join(10_000)
        }
        assertTrue(published.await(10, TimeUnit.SECONDS))
        assertFalse(requireNotNull(worker).isAlive)
        failure.get()?.let { throw AssertionError("Queue failed.", it) }
        assertEquals(1, starts.get())
        val job = requireNotNull(jobs.record.value)
        projects.delete(approval.project.id)
        approval.project.sources.forEach { assertEquals(SourceUsage.USED, projects.sourceUsage(it.uri)) }
        jobs.interrupted(job.id, "Fixture shutdown")
    }

    @Test
    fun cancellingWaitsForRendererAndVerifiedStagingCleanupBeforeTerminalState() {
        val entered = CountDownLatch(1)
        val observedCancellation = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        lateinit var jobs: ExportJobs
        val cleaned = AtomicInteger()
        jobs = ExportJobs(isolated, render = { _, _, _, cancelled ->
            entered.countDown()
            check(observedCancellation.await(10, TimeUnit.SECONDS))
            assertTrue(cancelled())
            check(releaseWorker.await(10, TimeUnit.SECONDS))
            throw CancellationException("Renderer stopped; output cleanup verified.")
        }, cleanupRender = {
            assertEquals(ExportJobState.CANCELLING, jobs.record.value!!.state)
            assertTrue(jobs.isBusy)
            assertNotNull(ExportJobStore(isolated).load().record!!.workspace)
            cleaned.incrementAndGet()
        })
        val job = jobs.submit(approval, output())
        val failure = AtomicReference<Throwable?>()
        val worker = thread {
            try { jobs.execute(job.id) } catch (error: Throwable) { failure.set(error) }
        }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            assertTrue(jobs.cancel())
            observedCancellation.countDown()
            assertEquals(ExportJobState.CANCELLING, ExportJobStore(isolated).load().record!!.state)
            assertTrue(jobs.isBusy)
            expectFailure { jobs.submit(approval, output()) }
        } finally {
            observedCancellation.countDown()
            releaseWorker.countDown()
            worker.join(10_000)
        }
        assertFalse(worker.isAlive)
        failure.get()?.let { throw AssertionError("Worker failed outside its durable lifecycle.", it) }
        assertEquals(1, cleaned.get())
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.workspace)
        assertFalse(jobs.isBusy)
        expectFailure { jobs.submit(approval, Uri.parse(job.destination)) }
    }

    @Test
    fun interruptedButLiveWorkerRetainsSourcesUntilItActuallyCloses() {
        val entered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val jobs = ExportJobs(isolated, render = { _, _, _, _ ->
            entered.countDown()
            check(releaseWorker.await(10, TimeUnit.SECONDS))
        }, cleanupRender = {})
        val job = jobs.submit(approval, output())
        val failure = AtomicReference<Throwable?>()
        val worker = thread {
            try { jobs.execute(job.id) } catch (error: Throwable) { failure.set(error) }
        }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            jobs.interrupted(job.id, "Android timeout")
            projects.delete(approval.project.id)
            assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
            assertTrue(jobs.isBusy)
            approval.project.sources.forEach { assertEquals(SourceUsage.USED, projects.sourceUsage(it.uri)) }
            expectFailure { jobs.submit(approval, output()) }
        } finally {
            releaseWorker.countDown()
            worker.join(10_000)
        }
        assertFalse(worker.isAlive)
        failure.get()?.let { throw AssertionError("Worker failed outside its durable lifecycle.", it) }
        assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.workspace)
        assertFalse(jobs.isBusy)
        approval.project.sources.forEach { assertEquals(SourceUsage.UNUSED, projects.sourceUsage(it.uri)) }
    }

    @Test
    fun queuedCancellationDoesNotInvokeRendererButStillCleansOwnedWorkspace() {
        val cleaned = AtomicInteger()
        val jobs = ExportJobs(isolated, render = { _, _, _, _ -> fail("Cancelled job reached renderer.") },
            cleanupRender = { cleaned.incrementAndGet() })
        val job = jobs.submit(approval, output())
        assertTrue(jobs.cancel())
        jobs.execute(job.id)
        assertEquals(1, cleaned.get())
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.workspace)
    }

    @Test
    fun coldInterruptionRetainsCleanupOwnershipAndExactPathUntilVerifiedRetry() {
        val job = record(ExportJobState.RUNNING, ownedFlags = 3)
        ExportJobStore(isolated).save(ExportJobSnapshot(job, setOf(job.destination, "content://fixture/old-output")))
        val survivor = File(File(File(isolated.cacheDir, "sequence-render-v1"), job.id), "encoded.mp4").absolutePath
        var refuse = true
        val jobs = ExportJobs(isolated, cleanupRender = {
            if (refuse) throw IOException("Cannot remove owned staging: $survivor")
        })
        assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
        assertEquals(job.workspace, jobs.record.value!!.workspace)
        assertEquals(3, jobs.record.value!!.ownedDestinationFlags)
        assertTrue(jobs.record.value!!.message.contains(survivor))
        assertNotNull(jobs.recoveryError)
        projects.delete(approval.project.id)
        approval.project.sources.forEach { assertEquals(SourceUsage.USED, projects.sourceUsage(it.uri)) }
        expectFailure { jobs.resetKeepingCopy() }
        expectFailure { jobs.submit(approval, output()) }
        refuse = false
        jobs.restore()
        assertNull(jobs.recoveryError)
        assertNull(jobs.record.value!!.workspace)
        assertEquals(0, jobs.record.value!!.ownedDestinationFlags)
        assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
        approval.project.sources.forEach { assertEquals(SourceUsage.UNUSED, projects.sourceUsage(it.uri)) }
        assertTrue(job.destination in ExportJobStore(isolated).load().usedDestinations)
        assertEquals(0, starts.get())
    }

    @Test
    fun cleanupRefusalOrUnknownResourceFailureCannotReportComplete() {
        val survivor = File(isolated.cacheDir, "owned-stage.mp4").absolutePath
        val jobs = ExportJobs(isolated, render = { _, _, _, _ -> }, cleanupRender = {
            throw IOException("Refused cleanup: $survivor")
        })
        val job = jobs.submit(approval, output())
        jobs.execute(job.id)
        assertEquals(ExportJobState.FAILED, jobs.record.value!!.state)
        assertEquals(job.workspace, jobs.record.value!!.workspace)
        assertTrue(jobs.record.value!!.message.contains(survivor))
        assertNotNull(jobs.recoveryError)
        val recovered = ExportJobs(isolated, render = { _, _, _, _ ->
            throw OutOfMemoryError("Injected encoder resource failure; no fallback.")
        }, cleanupRender = {})
        val next = recovered.submit(approval, output())
        recovered.execute(next.id)
        assertEquals(ExportJobState.FAILED, recovered.record.value!!.state)
        assertTrue(recovered.record.value!!.message.contains("resource failure"))
        assertNull(recovered.record.value!!.workspace)
        assertFalse(recovered.isBusy)
    }

    @Test
    fun copyJobMigrationKeepsOriginalBytesHistoryAndKnownGrantOwnership() {
        val copyProject = EditProject.create("Copy legacy", "content://fixture/copy", "copy.mp4", 1_000_000)
        val copyApproval = ExportApproval(copyProject, 0, 1_000_000, "copy-proof", true, 7)
        val store = ExportJobStore(isolated)
        for (version in 1..2) {
            val copy = ExportJobRecord(id(), copyApproval, output().toString(), ExportJobState.INTERRUPTED, "Legacy", 3)
            store.save(ExportJobSnapshot(copy, setOf(copy.destination, "content://fixture/previous")))
            val file = File(root, "export-job.json")
            val legacy = JSONObject(file.readText()).put("schemaVersion", version).apply {
                getJSONObject("record").remove("mode")
                getJSONObject("record").remove("workspace")
                if (version == 1) getJSONObject("record").remove("ownedDestinationFlags")
            }.toString().toByteArray()
            file.writeBytes(legacy)
            val loaded = store.load()
            assertEquals(ExportMode.COPY, loaded.record!!.approval.mode)
            assertEquals(if (version == 1) 0 else 3, loaded.record.ownedDestinationFlags)
            assertArrayEquals(legacy, file.readBytes())
            store.save(loaded)
            assertArrayEquals(legacy, File(root, "export-job.json.v$version").readBytes())
            assertEquals(5L, JSONObject(file.readText()).longValue("schemaVersion"))
            assertEquals(loaded.usedDestinations, store.load().usedDestinations)
        }
    }

    @Test
    fun editorLegacyMigrationAndRenderReviewPreserveSeparateModesAndBytes() {
        val journal = EditorJournal(isolated)
        for (version in 1..6) {
            journal.save(EditorSession(projectId = approval.project.id))
            val file = File(root, "editor-session.json")
            val legacy = JSONObject(file.readText()).put("schemaVersion", version).apply {
                remove("pendingSegmentSpeed")
                if (version < 6) remove("pendingSegmentSplit")
                if (version < 5) remove("musicPicker")
                if (version < 5) remove("pendingMusic")
                if (version < 4) remove("renderApproval")
                if (version < 3) remove("exportApproval")
                if (version < 2) remove("relink")
            }.toString().toByteArray()
            file.writeBytes(legacy)
            val loaded = journal.load()
            assertArrayEquals(legacy, file.readBytes())
            journal.save(loaded)
            assertArrayEquals(legacy, File(root, "editor-session.json.v$version").readBytes())
            assertEquals(7L, JSONObject(file.readText()).longValue("schemaVersion"))
        }
        journal.save(EditorSession(projectId = approval.project.id, renderApproval = approval))
        val restored = journal.load()
        assertNull(restored.exportApproval)
        assertNull(restored.musicPicker)
        assertNull(restored.pendingMusic)
        assertEquals(approval.plan.fingerprint, restored.renderApproval!!.plan.fingerprint)
        assertEquals(approval.project, restored.renderApproval.project)
    }

    @Test
    fun unknownModesFieldsSchemasAndInvalidUtf8BlockOrdinaryWritesWithoutByteLoss() {
        val store = ExportJobStore(isolated)
        val job = record(ExportJobState.INTERRUPTED)
        val valid = ExportJobSnapshot(job, setOf(job.destination))
        store.save(valid)
        val jobFile = File(root, "export-job.json")
        val original = jobFile.readText()
        val invalidJobs = listOf(
            JSONObject(original).put("schemaVersion", 999).toString().toByteArray(),
            JSONObject(original).put("unrecognized", true).toString().toByteArray(),
            JSONObject(original).apply { getJSONObject("record").put("mode", "FUTURE") }.toString().toByteArray(),
            JSONObject(original).apply {
                getJSONObject("record").getJSONObject("approval").put("profile", "FUTURE")
            }.toString().toByteArray(),
            JSONObject(original).apply {
                getJSONObject("record").getJSONObject("approval").put("fingerprint", "f".repeat(64))
            }.toString().toByteArray(),
            byteArrayOf(123, -1, 125),
        )
        for (bytes in invalidJobs) {
            jobFile.writeBytes(bytes)
            expectFailure { store.load() }
            expectFailure { store.save(valid) }
            assertArrayEquals(bytes, jobFile.readBytes())
            assertEquals(SourceUsage.UNCERTAIN, projects.sourceUsage("content://fixture/unrelated"))
            store.resetKeepingCopy()
            assertTrue(root.listFiles()!!.filter { it.name.endsWith(".recovery.json") }
                .any { it.readBytes().contentEquals(bytes) })
        }
        val journal = EditorJournal(isolated)
        journal.save(EditorSession())
        val editorFile = File(root, "editor-session.json")
        val editorOriginal = editorFile.readText()
        for (bytes in listOf(
            JSONObject(editorOriginal).put("schemaVersion", 999).toString().toByteArray(),
            JSONObject(editorOriginal).put("futureReview", true).toString().toByteArray(),
            byteArrayOf(123, -1, 125),
        )) {
            editorFile.writeBytes(bytes)
            expectFailure { journal.load() }
            expectFailure { journal.save(EditorSession()) }
            assertArrayEquals(bytes, editorFile.readBytes())
            journal.resetKeepingCopy()
            assertTrue(root.listFiles()!!.filter { it.name.endsWith(".recovery.json") }
                .any { it.readBytes().contentEquals(bytes) })
        }
    }

    @Test
    fun workspaceIdentityCannotBeDetachedFromItsFrozenJobAndOrderedSources() {
        val job = record(ExportJobState.QUEUED)
        expectFailure { job.copy(workspace = null) }
        expectFailure { job.copy(workspace = RenderWorkspace(id(), approval.project.sources.map { it.id })) }
        expectFailure { job.copy(workspace = RenderWorkspace(job.id, approval.project.sources.reversed().map { it.id })) }
        val store = ExportJobStore(isolated)
        store.save(ExportJobSnapshot(job, setOf(job.destination)))
        val file = File(root, "export-job.json")
        val malformed = JSONObject(file.readText()).apply {
            getJSONObject("record").put("workspace", JSONObject.NULL)
        }.toString()
        file.writeText(malformed)
        expectFailure { store.load() }
        assertEquals(malformed, file.readText())
    }

    @Test
    fun conflictingMigrationRecoveryCopyCannotBeOverwritten() {
        val journal = EditorJournal(isolated)
        journal.save(EditorSession())
        val file = File(root, "editor-session.json")
        val legacy = JSONObject(file.readText()).put("schemaVersion", 3).apply {
            remove("renderApproval")
            remove("musicPicker")
            remove("pendingMusic")
            remove("pendingSegmentSplit")
        }
            .toString().toByteArray()
        file.writeBytes(legacy)
        val recovery = File(root, "editor-session.json.v3").apply { writeText("different protected original") }
        expectFailure { journal.save(EditorSession(projectId = approval.project.id)) }
        assertArrayEquals(legacy, file.readBytes())
        assertEquals("different protected original", recovery.readText())
    }

    @Test
    fun notificationNamesTheActualModeAndRenderReviewDoesNotReviveAfterUndo() {
        val copyText = ExportService.notification(isolated).extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        val renderText = ExportService.notification(isolated, ExportMode.RENDER).extras
            .getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(copyText.contains("Sample-copy"))
        assertTrue(renderText.contains("Rendered"))
        assertFalse(renderText.contains("Sample-copy"))
        val app = object : Application() {
            override fun getFilesDir() = root
        }
        val owner = EditorViewModel(app)
        owner.updateSession(EditorSession(projectId = approval.project.id, renderApproval = approval.copy(confirmed = false)))
        val reviewed = requireNotNull(owner.session.renderApproval)
        owner.confirmRenderExport(reviewed)
        val clip = approval.project.sequence.clips.first()
        val split = projects.commit(approval.project.id, 0, id(), EditAction.SplitClip(clip.id, 100_000, id()))
        projects.commit(approval.project.id, split.revision, id(), EditAction.Undo)
        expectFailure { owner.requireCurrentApproval(requireNotNull(owner.session.renderApproval)) }
        expectFailure { owner.confirmRenderExport(requireNotNull(owner.session.renderApproval)) }
        owner.setForeground(true)
        expectFailure { owner.startRenderExport(output()) }
        assertNull(ExportJobStore(isolated).load().record)
    }

    private fun record(state: ExportJobState, ownedFlags: Int = 0): ExportJobRecord {
        val jobId = id()
        return ExportJobRecord(
            jobId, approval, output().toString(), state, "Render fixture", ownedFlags,
            if (state.active) RenderWorkspace(jobId, approval.project.sources.map { it.id }) else null,
        )
    }

    private fun output(): Uri = Uri.parse("content://fixture/output-${id()}")
    private fun id(): String = UUID.randomUUID().toString()

    private fun expectFailure(action: () -> Unit) {
        try { action() } catch (_: Exception) { return }
        fail("Expected an explicit lifecycle failure.")
    }
}
