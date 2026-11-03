package org.libreframe.app

import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExportServiceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var jobs: ExportJobs
    private lateinit var project: EditProject
    private lateinit var approval: ExportApproval
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var originalJob: ByteArray? = null
    private val outputs = mutableListOf<Uri>()
    private val outputFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

    @Before
    fun setUp() {
        jobs = ExportJobs.get(context.applicationContext)
        check(!jobs.isBusy) { "A pre-existing export is running; do not interrupt it." }
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        originalJob = AtomicTextFile(File(context.filesDir, "export-job.json")).readBytes()
        val source = MediaFixtures.grant("long.mp4")
        val media = ProjectMedia(ProjectStore(context), MediaAccess(context))
        project = media.import(media.select(source, MediaFixtures.flags)).withTrim(100_000, 900_000)
        val state = ProjectStore(context).commitFixture(project)
        project = state.project
        val plan = ExportPlanner(context).plan(project)
        approval = ExportApproval(
            project, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint, true,
            projectRevision = state.revision,
        )
        EditorJournal(context).save(EditorSession(projectId = project.id, exportApproval = approval))
    }

    @After
    fun tearDown() {
        if (::jobs.isInitialized && jobs.isBusy) {
            jobs.cancel()
            awaitCondition { !jobs.isBusy }
        }
        scenario?.close()
        if (::project.isInitialized) ProjectStore(context).delete(project.id)
        for (uri in outputs) {
            instrumentation.context.contentResolver.call(
                ServiceExportProvider.AUTHORITY, "fixture-cleanup", DocumentsContract.getDocumentId(uri), null,
            )
        }
        context.contentResolver.persistedUriPermissions.filter {
            it.uri.authority in setOf("org.libreframe.app.test.media", ServiceExportProvider.AUTHORITY)
        }.forEach {
            var flags = 0
            if (it.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (it.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(it.uri, flags)
        }
        restoreFile("editor-session.json", originalJournal)
        restoreFile("export-job.json", originalJob)
        jobs.restore()
    }

    @Test
    fun actualForegroundServiceCompletesAfterEditorBackgroundingAndPreservesSource() {
        val destination = output("slow-")
        val originalHash = hash(Uri.parse(project.sourceUri))
        val activity = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
        start(activity, destination)
        awaitCondition { isOpening(destination) }
        assertTrue(isServiceForeground())
        activity.moveToState(Lifecycle.State.CREATED)
        assertTrue(jobs.isBusy)
        assertNotEquals(ExportJobState.CANCELLING, jobs.record.value!!.state)
        awaitCondition { !jobs.isBusy }
        assertEquals(ExportJobState.COMPLETE, jobs.record.value!!.state)
        assertEquals(ExportJobState.COMPLETE, ExportJobStore(context).load().record!!.state)
        assertEquals(originalHash, hash(Uri.parse(project.sourceUri)))
        val extractor = MediaExtractor()
        try {
            instrumentation.context.contentResolver.openFileDescriptor(destination, "r")!!.use { extractor.setDataSource(it.fileDescriptor) }
            assertEquals(1, extractor.trackCount)
            val format = extractor.getTrackFormat(0)
            assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(0)
            assertEquals(0L, extractor.sampleTime)
            val delta = kotlin.math.abs(format.getLong(MediaFormat.KEY_DURATION) -
                (approval.effectiveEndUs - approval.effectiveStartUs))
            assertTrue("Output duration differs from approved range by $delta us.", delta <= 33_334)
        } finally {
            extractor.release()
        }
    }

    @Test
    fun actualServiceCancellationDeletesOutputAndCannotReuseItsDestination() {
        val destination = output("slow-")
        val activity = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
        start(activity, destination)
        awaitCondition { isOpening(destination) }
        context.startService(Intent(context, ExportService::class.java).setAction(ExportService.ACTION_CANCEL))
        awaitCondition { jobs.record.value?.state == ExportJobState.CANCELLING }
        awaitCondition { !jobs.isBusy }
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertFalse(exists(destination))
        try {
            jobs.submit(approval, destination)
            fail("A cancelled destination must not be reused.")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.contains("fresh document"))
        }
    }

    @Test
    fun cleanupRefusalRetainsExactPartialUriAndNeverReportsCompletion() {
        val destination = output("slow-refuse-")
        val activity = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
        start(activity, destination)
        awaitCondition { isOpening(destination) }
        assertTrue(jobs.cancel())
        awaitCondition { !jobs.isBusy }
        val terminal = jobs.record.value!!
        assertNotEquals(ExportJobState.COMPLETE, terminal.state)
        assertTrue(terminal.message, terminal.message.contains(destination.toString()))
        assertTrue(exists(destination))
        assertEquals(terminal, ExportJobStore(context).load().record)
    }

    @Test
    fun successiveFreshDestinationsDoNotLoseAJobDuringServiceShutdown() {
        val destinations = List(5) { output("") }
        val activity = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
        for (destination in destinations) {
            activity.onActivity {
                val owner = ViewModelProvider(it)[EditorViewModel::class.java]
                owner.updateSession(owner.session.copy(exportApproval = approval))
                owner.startExport(project, destination, outputFlags)
            }
            awaitCondition { !jobs.isBusy }
            assertEquals(destination.toString(), jobs.record.value!!.destination)
            assertEquals(jobs.record.value!!.message, ExportJobState.COMPLETE, jobs.record.value!!.state)
            assertEquals(0, jobs.record.value!!.ownedDestinationFlags)
            assertFalse("Completed output retained persisted access.",
                context.contentResolver.persistedUriPermissions.any { it.uri == destination })
            assertTrue(MediaAccess(context).hasReadGrant(Uri.parse(project.sourceUri)))
        }
    }

    private fun start(activity: ActivityScenario<MainActivity>, destination: Uri) {
        activity.onActivity {
            val owner = ViewModelProvider(it)[EditorViewModel::class.java]
            owner.startExport(project, destination, outputFlags)
        }
    }

    private fun output(prefix: String): Uri {
        val name = "$prefix${UUID.randomUUID()}.mp4"
        val uri = DocumentsContract.buildDocumentUri(ServiceExportProvider.AUTHORITY, name)
        outputs += uri
        instrumentation.context.startActivity(
            Intent().setClassName("org.libreframe.app.test", "org.libreframe.app.FixtureGrantActivity")
                .setData(uri).putExtra("write", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        awaitCondition {
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        }
        instrumentation.context.contentResolver.call(ServiceExportProvider.AUTHORITY, "fixture-create", name, null)
        return uri
    }

    private fun exists(uri: Uri): Boolean = instrumentation.context.contentResolver.query(
        uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null,
    )?.use { it.moveToFirst() } == true

    private fun isOpening(uri: Uri): Boolean = instrumentation.context.contentResolver.call(
        ServiceExportProvider.AUTHORITY, "fixture-opening", DocumentsContract.getDocumentId(uri), null,
    )!!.getBoolean("opening")

    @Suppress("DEPRECATION")
    private fun isServiceForeground(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE).any {
            it.service.className == ExportService::class.java.name && it.foreground
        }

    private fun hash(uri: Uri): String = context.contentResolver.openInputStream(uri)!!.use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun restoreFile(name: String, bytes: ByteArray?) {
        val file = File(context.filesDir, name)
        if (bytes != null) AtomicTextFile(file).writeBytes(bytes) else file.delete()
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            assertTrue("Service condition did not become true: ${jobs.record.value}", System.currentTimeMillis() < deadline)
            Thread.sleep(25)
        }
    }
}
