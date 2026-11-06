package org.libreframe.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

/** Service coordination only: injected render/readback proofs are not rendered-media evidence. */
@RunWith(AndroidJUnit4::class)
class ExportCompletionReceiptTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var approval: RenderApproval
    private val proof = CompletedOutputBytes(8192, "c".repeat(64))

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(target.cacheDir, "completion-receipt-${UUID.randomUUID()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(target) {
            override fun getFilesDir() = root
            override fun startForegroundService(service: Intent) = ComponentName(target, ExportService::class.java)
        }
        val project = EditProject.create("Receipt lifecycle", "content://fixture/source", "source.mp4", 1_000_000)
        ProjectStore(context).create(project)
        val source = project.sources.single()
        val snapshot = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 4096,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 30).map { it * 1_000_000L / 30 }, 0, 0)
        approval = RenderApproval(SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(snapshot)), true)
    }

    @After
    fun tearDown() {
        check(root.deleteRecursively())
    }

    @Test
    fun servicePublishesExactReceiptAndCompleteInTheSameDurableRecordOnlyAfterReadback() {
        var read = false
        val jobs = ExportJobs(context, render = { _, _, _, _ -> }, cleanupRender = {},
            completedReadback = CompletedOutputReadback { uri, bytes, mime, cancelled ->
                assertEquals(ExportJobState.RUNNING, ExportJobStore(context).load().record!!.state)
                assertNull(ExportJobStore(context).load().record!!.completedOutput)
                assertEquals("content://fixture/completed", uri)
                assertNull(bytes)
                assertFalse(mime)
                assertFalse(cancelled())
                read = true
                proof
            })
        val queued = jobs.submit(approval, Uri.parse("content://fixture/completed"))
        assertNull(queued.completedOutput)
        jobs.execute(queued.id)
        assertTrue(read)
        val completed = ExportJobStore(context).load().record!!
        assertEquals(ExportJobState.COMPLETE, completed.state)
        assertEquals(CompletedOutputReceipt(queued.id, queued.destination, "video/mp4", proof.byteCount, proof.sha256),
            completed.completedOutput)
        assertEquals(completed, jobs.record.value)
    }

    @Test
    fun readbackFailureNeverCompletesOrFabricatesReceiptAndRetainsDestinationGuidance() {
        val jobs = ExportJobs(context, render = { _, _, _, _ -> }, cleanupRender = {},
            completedReadback = CompletedOutputReadback { _, _, _, _ -> throw IOException("Output readback denied.") })
        val queued = jobs.submit(approval, Uri.parse("content://fixture/unreadable"))
        jobs.execute(queued.id)
        val failed = ExportJobStore(context).load().record!!
        assertEquals(ExportJobState.FAILED, failed.state)
        assertNull(failed.completedOutput)
        assertTrue(failed.message.contains("readback denied"))
        assertTrue(failed.message.contains(queued.destination))
    }

    @Test
    fun cancellationDuringReadbackCannotPublishSuccessReceipt() {
        lateinit var jobs: ExportJobs
        jobs = ExportJobs(context, render = { _, _, _, _ -> }, cleanupRender = {},
            completedReadback = CompletedOutputReadback { _, _, _, _ ->
                assertTrue(jobs.cancel())
                proof
            })
        val queued = jobs.submit(approval, Uri.parse("content://fixture/cancelled"))
        jobs.execute(queued.id)
        val cancelled = ExportJobStore(context).load().record!!
        assertEquals(ExportJobState.CANCELLED, cancelled.state)
        assertNull(cancelled.completedOutput)
    }

    @Test
    fun queuedCancellationDoesNotInvokeOutputReaderOrCreateReceipt() {
        val jobs = ExportJobs(context, render = { _, _, _, _ -> fail("Cancelled job rendered.") }, cleanupRender = {},
            completedReadback = CompletedOutputReadback { _, _, _, _ -> fail("Cancelled job read output."); proof })
        val queued = jobs.submit(approval, Uri.parse("content://fixture/queued-cancel"))
        jobs.cancel()
        jobs.execute(queued.id)
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.completedOutput)
    }

    @Test
    fun completionSaveFailureRetainsRecoveryJournalAndOwnedGrantAccounting() {
        val original = "{completion-journal-unreadable}".toByteArray()
        val file = File(root, "export-job.json")
        val jobs = ExportJobs(context, render = { _, _, _, _ -> }, cleanupRender = {},
            completedReadback = CompletedOutputReadback { _, _, _, _ ->
                file.writeBytes(original)
                proof
            })
        val queued = jobs.submit(approval, Uri.parse("content://fixture/retained"), ownedDestinationFlags = 3)
        jobs.execute(queued.id)
        assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
        assertNull(jobs.record.value!!.completedOutput)
        assertEquals(3, jobs.record.value!!.ownedDestinationFlags)
        assertNotNull(jobs.recoveryError)
        assertTrue(jobs.record.value!!.message.contains(queued.destination))
        assertArrayEquals(original, file.readBytes())
    }
}
