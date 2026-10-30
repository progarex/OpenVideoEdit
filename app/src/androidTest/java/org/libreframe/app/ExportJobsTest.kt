package org.libreframe.app

import android.app.Application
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExportJobsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var project: EditProject
    private lateinit var approval: ExportApproval
    private var startCount = 0

    @Before
    fun setUp() {
        root = File(context.cacheDir, "export-jobs-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
            override fun startForegroundService(service: Intent): ComponentName {
                startCount++
                assertEquals(ExportService.ACTION_START, service.action)
                assertNotNull(service.getStringExtra(ExportService.EXTRA_JOB_ID))
                return ComponentName(context, ExportService::class.java)
            }
        }
        project = EditProject.create("Job fixture", "content://fixture/source", "source.mp4", 2_000_000)
            .withTrim(100_000, 900_000)
        approval = ExportApproval(project, 0, 1_000_000, "fixture-fingerprint", true)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun immutableApprovalJobAndDestinationHistoryRoundTripEveryState() {
        val store = ExportJobStore(isolated)
        for (state in ExportJobState.entries) {
            val job = ExportJobRecord(UUID.randomUUID().toString(), approval, "content://fixture/output", state, "State $state")
            val snapshot = ExportJobSnapshot(job, setOf(job.destination, "content://fixture/previous"))
            store.save(snapshot)
            assertEquals(snapshot, ExportJobStore(isolated).load())
        }
        assertEquals(100_000L, store.load().record!!.approval.project.trimStartUs)
        assertTrue(store.load().record!!.approval.boundsText.contains("0 - 1000000 us"))
    }

    @Test
    fun backupOnlyJobJournalIsRecovered() {
        val store = ExportJobStore(isolated)
        store.save(ExportJobSnapshot())
        val file = File(root, "export-job.json")
        check(file.renameTo(File(root, "export-job.json.bak")))
        assertEquals(ExportJobSnapshot(), store.load())
        assertTrue(file.exists())
    }

    @Test
    fun corruptAndFutureJobJournalsBlockStartsUntilByteExactReset() {
        val file = File(root, "export-job.json")
        val originals = listOf("{broken", """{"schemaVersion":999}""")
        for (original in originals) {
            file.writeText(original)
            val jobs = ExportJobs(isolated)
            assertNotNull(jobs.recoveryError)
            expectFailure { jobs.submit(approval, Uri.parse("content://fixture/new-output")) }
            assertEquals(original, file.readText())
            jobs.resetKeepingCopy()
            assertNull(jobs.recoveryError)
            assertTrue(root.listFiles()!!.filter { it.name.endsWith(".recovery.json") }.any { it.readText() == original })
        }
        assertEquals(0, startCount)
    }

    @Test
    fun invalidApprovalTypesAndMissingHistoryAreNotSilentlyDefaulted() {
        val store = ExportJobStore(isolated)
        val job = ExportJobRecord(UUID.randomUUID().toString(), approval, "content://fixture/output", ExportJobState.RUNNING, "Running")
        store.save(ExportJobSnapshot(job, setOf(job.destination)))
        val file = File(root, "export-job.json")
        val original = file.readText()
        val malformed = JSONObject(original)
        malformed.getJSONObject("record").getJSONObject("approval").put("confirmed", "true")
        file.writeText(malformed.toString())
        expectFailure { store.load() }
        val missing = JSONObject(original).put("usedDestinations", org.json.JSONArray())
        file.writeText(missing.toString())
        expectFailure { store.load() }
    }

    @Test
    fun resettingInvalidUtf8JobJournalPreservesOriginalBytes() {
        val original = byteArrayOf(123, -1, 125)
        File(root, "export-job.json").writeBytes(original)
        val jobs = ExportJobs(isolated)
        assertNotNull(jobs.recoveryError)
        jobs.resetKeepingCopy()
        val copy = root.listFiles()!!.single { it.name.endsWith(".recovery.json") }
        assertArrayEquals(original, copy.readBytes())
        assertEquals(ExportJobSnapshot(), ExportJobStore(isolated).load())
    }

    @Test
    fun freshProcessMarksQueuedJobInterruptedAndRequiresANewDestination() {
        val jobs = ExportJobs(isolated)
        val uri = Uri.parse("content://fixture/partial")
        jobs.submit(approval, uri)
        val fresh = ExportJobs(isolated)
        assertEquals(ExportJobState.INTERRUPTED, fresh.record.value!!.state)
        assertTrue(fresh.record.value!!.message.contains(uri.toString()))
        assertTrue(fresh.record.value!!.message.contains("new destination"))
        assertFalse(fresh.isBusy)
        expectFailure { fresh.submit(approval, uri) }
        assertEquals(ExportJobState.INTERRUPTED, ExportJobStore(isolated).load().record!!.state)
        fresh.submit(approval, Uri.parse("content://fixture/fresh"))
        assertEquals(2, startCount)
    }

    @Test
    fun liveJobIsSharedAcrossOwnersAndNotCancelledByBackgroundingOrRecreation() {
        ProjectStore(isolated).save(project)
        val jobs = ExportJobs.get(isolated)
        jobs.submit(approval, Uri.parse("content://fixture/background"))
        val app = object : Application() {
            override fun getFilesDir() = root
        }
        val first = EditorViewModel(app)
        first.setForeground(true)
        first.setForeground(false)
        val recreated = EditorViewModel(app)
        assertSame(jobs, recreated.exportJobs)
        assertTrue(first.isExporting)
        assertTrue(recreated.isExporting)
        assertEquals(ExportJobState.QUEUED, jobs.record.value!!.state)
        expectFailure { recreated.deleteProject(project.id) }
        expectFailure { recreated.resetSession() }
        expectFailure { jobs.submit(approval, Uri.parse("content://fixture/overlap")) }
        assertEquals(project, ProjectStore(isolated).get(project.id))
        assertEquals(1, startCount)
    }

    @Test
    fun queuedCancellationIsDurableAndNeverBecomesSuccessfulExport() {
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, Uri.parse("content://fixture/cancel"))
        assertTrue(jobs.cancel())
        assertEquals(ExportJobState.CANCELLING, ExportJobStore(isolated).load().record!!.state)
        jobs.execute(job.id)
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertTrue(jobs.record.value!!.message.contains("before writing"))
        assertFalse(jobs.isBusy)
        assertFalse(jobs.cancel())
        expectFailure { jobs.submit(approval, Uri.parse(job.destination)) }
    }

    @Test
    fun serviceInterruptionPersistsAnHonestPartialOutputStatus() {
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, Uri.parse("content://fixture/timeout"))
        jobs.interrupted(job.id, "Android time limit")
        assertEquals(ExportJobState.INTERRUPTED, jobs.record.value!!.state)
        assertTrue(jobs.record.value!!.message.contains("Partial output may remain"))
        expectFailure { jobs.execute(job.id) }
        assertEquals(ExportJobState.INTERRUPTED, ExportJobStore(isolated).load().record!!.state)
    }

    @Test
    fun unapprovedExportAndOriginalDestinationCannotStartAService() {
        val jobs = ExportJobs(isolated)
        expectFailure { jobs.submit(approval.copy(confirmed = false), Uri.parse("content://fixture/output")) }
        expectFailure { jobs.submit(approval, Uri.parse(project.sourceUri)) }
        assertEquals(0, startCount)
        assertNull(jobs.record.value)
    }

    @Test
    fun failedQueueWriteDoesNotAcknowledgeAJobOrStartAService() {
        val jobs = ExportJobs(isolated)
        withDeniedWrite(File(root, "export-job.json")) {
            expectFailure { jobs.submit(approval, Uri.parse("content://fixture/output")) }
        }
        assertNull(jobs.record.value)
        assertFalse(jobs.isBusy)
        assertEquals(0, startCount)
    }

    private fun expectFailure(action: () -> Unit) {
        try {
            action()
        } catch (_: Exception) {
            return
        }
        fail("Expected an explicit failure.")
    }
}
