package org.libreframe.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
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
class ExportDestinationAccessTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var approval: ExportApproval
    private var failStart = false
    private val outputs = mutableListOf<Uri>()

    @Before
    fun setUp() {
        root = File(context.cacheDir, "destination-access-${UUID.randomUUID()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
            override fun startForegroundService(service: Intent): ComponentName {
                if (failStart) throw IllegalStateException("Injected foreground-start failure.")
                return ComponentName(context, ExportService::class.java)
            }
        }
        val project = EditProject.create("Access fixture", "content://fixture/source", "source.mp4", 2_000_000)
        approval = ExportApproval(project, 0, 2_000_000, "access-fixture", true)
    }

    @After
    fun tearDown() {
        for (uri in outputs) {
            val flags = heldFlags(uri)
            if (flags != 0) context.contentResolver.releasePersistableUriPermission(uri, flags)
            instrumentation.context.contentResolver.call(
                ServiceExportProvider.AUTHORITY, "fixture-cleanup", DocumentsContract.getDocumentId(uri), null,
            )
        }
        check(root.deleteRecursively()) { "Destination-access test cleanup failed." }
    }

    @Test
    fun ownershipIsDurableBeforeAcquisitionAndCancellationReleasesIt() {
        val uri = output()
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, uri, readWrite) {
            assertEquals(readWrite, ExportJobStore(isolated).load().record!!.ownedDestinationFlags)
            context.contentResolver.takePersistableUriPermission(uri, readWrite)
        }
        assertEquals(readWrite, heldFlags(uri))
        assertTrue(jobs.cancel())
        jobs.execute(job.id)
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertEquals(0, jobs.record.value!!.ownedDestinationFlags)
        assertEquals(0, heldFlags(uri))
        assertFalse(jobs.isBusy)
        assertNull(jobs.recoveryError)
        assertTrue(uri.toString() in ExportJobStore(isolated).load().usedDestinations)
    }

    @Test
    fun serviceStartFailureReleasesOnlyAcquiredWriteAndPreservesExistingRead() {
        val uri = output()
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        failStart = true
        val jobs = ExportJobs(isolated)
        expectFailure {
            jobs.submit(approval, uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) {
                context.contentResolver.takePersistableUriPermission(uri, readWrite)
            }
        }
        assertEquals(ExportJobState.FAILED, jobs.record.value!!.state)
        assertEquals(0, jobs.record.value!!.ownedDestinationFlags)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, heldFlags(uri))
        assertFalse(jobs.isBusy)
        expectFailure { jobs.submit(approval, uri) }
    }

    @Test
    fun recoveredActiveAndAlreadyTerminalJobsReleaseOwnedGrantsWithoutDeletingOutput() {
        for (state in listOf(ExportJobState.QUEUED, ExportJobState.COMPLETE)) {
            val uri = output()
            context.contentResolver.takePersistableUriPermission(uri, readWrite)
            saveJob(uri, state)
            val recovered = ExportJobs(isolated)
            assertEquals(if (state.active) ExportJobState.INTERRUPTED else state, recovered.record.value!!.state)
            assertEquals(0, heldFlags(uri))
            assertEquals(0, ExportJobStore(isolated).load().record!!.ownedDestinationFlags)
            assertTrue(uri.toString() in ExportJobStore(isolated).load().usedDestinations)
            instrumentation.context.contentResolver.openFileDescriptor(uri, "r")!!.use {
                assertEquals(0L, it.statSize)
            }
        }
    }

    @Test
    fun savedPendingAndUncertainSourcesKeepReadAccessButNotExportWriteAccess() {
        for (reference in listOf("saved", "pending", "uncertain")) {
            val uri = output()
            val source = approval.project.withSource(uri.toString(), approval.project.sourceDisplayName, approval.project.sourceDurationUs)
            when (reference) {
                "saved" -> ProjectStore(isolated).save(source)
                "pending" -> EditorJournal(isolated).save(EditorSession(relink = PendingRelink(
                    source.id, SourceMedia(uri.toString(), "pending.mp4", 2_000_000, 0),
                )))
                "uncertain" -> File(File(root, "projects"), "broken.json").writeText("{broken")
            }
            context.contentResolver.takePersistableUriPermission(uri, readWrite)
            saveJob(uri, ExportJobState.COMPLETE)
            val recovered = ExportJobs(isolated)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, heldFlags(uri))
            assertEquals(0, recovered.record.value!!.ownedDestinationFlags)
            assertNull(recovered.recoveryError)
            if (reference == "saved") ProjectStore(isolated).delete(source.id)
            if (reference == "pending") EditorJournal(isolated).save(EditorSession())
        }
    }

    @Test
    fun unreadablePendingStateKeepsOwnershipAndBlocksNewJobsUntilCleanupRetry() {
        val uri = output()
        context.contentResolver.takePersistableUriPermission(uri, readWrite)
        saveJob(uri, ExportJobState.COMPLETE)
        File(root, "editor-session.json").writeText("{broken")
        val recovered = ExportJobs(isolated)
        assertEquals(readWrite, heldFlags(uri))
        assertEquals(readWrite, ExportJobStore(isolated).load().record!!.ownedDestinationFlags)
        assertNotNull(recovered.recoveryError)
        assertTrue(recovered.record.value!!.message.contains("permission cleanup failed"))
        expectFailure { recovered.submit(approval, Uri.parse("content://fixture/new-output")) }
        EditorJournal(isolated).resetKeepingCopy()
        recovered.restore()
        assertNull(recovered.recoveryError)
        assertEquals(0, heldFlags(uri))
        assertEquals(0, recovered.record.value!!.ownedDestinationFlags)
        assertFalse(recovered.record.value!!.message.contains("permission cleanup failed"))
    }

    @Test
    fun legacyJobsDoNotClaimUnknownGrantsAndMalformedOwnershipIsRejected() {
        val uri = output()
        context.contentResolver.takePersistableUriPermission(uri, readWrite)
        saveJob(uri, ExportJobState.COMPLETE)
        val file = File(root, "export-job.json")
        val versionTwo = file.readText()
        for (invalid in listOf<Any>(JSONObject.NULL, "3", 4)) {
            val malformed = JSONObject(versionTwo)
            malformed.getJSONObject("record").put("ownedDestinationFlags", invalid)
            file.writeText(malformed.toString())
            expectFailure { ExportJobStore(isolated).load() }
            assertEquals(malformed.toString(), file.readText())
        }
        val legacy = JSONObject(versionTwo).put("schemaVersion", 1)
        legacy.getJSONObject("record").remove("ownedDestinationFlags")
        file.writeText(legacy.toString())
        val recovered = ExportJobs(isolated)
        assertNull(recovered.recoveryError)
        assertEquals(0, recovered.record.value!!.ownedDestinationFlags)
        assertEquals(readWrite, heldFlags(uri))
    }

    private fun saveJob(uri: Uri, state: ExportJobState) {
        val record = ExportJobRecord(UUID.randomUUID().toString(), approval, uri.toString(), state, "Fixture $state", readWrite)
        ExportJobStore(isolated).save(ExportJobSnapshot(record, setOf(uri.toString())))
    }

    private fun output(): Uri {
        val name = "${UUID.randomUUID()}.mp4"
        val uri = DocumentsContract.buildDocumentUri(ServiceExportProvider.AUTHORITY, name)
        outputs += uri
        instrumentation.context.startActivity(
            Intent().setClassName("org.libreframe.app.test", "org.libreframe.app.FixtureGrantActivity")
                .setData(uri).putExtra("write", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (context.checkUriPermission(uri, Process.myPid(), Process.myUid(), readWrite) != PackageManager.PERMISSION_GRANTED) {
            check(SystemClock.elapsedRealtime() < deadline) { "Destination fixture grant timed out." }
            Thread.sleep(100)
        }
        instrumentation.context.contentResolver.call(ServiceExportProvider.AUTHORITY, "fixture-create", name, null)
        return uri
    }

    private fun heldFlags(uri: Uri): Int {
        val permission = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        return (if (permission?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (permission?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    }

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            return
        }
        fail("Expected an explicit failure.")
    }
}
