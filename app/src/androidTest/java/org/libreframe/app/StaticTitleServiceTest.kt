package org.libreframe.app

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class StaticTitleServiceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val journalNames = listOf(
        "editor-session.json", "editor-session.json.v1", "editor-session.json.v2", "editor-session.json.v3",
        "export-job.json", "export-job.json.v1", "export-job.json.v2",
    )
    private var originalJournals = emptyMap<String, ByteArray?>()
    private var previousGrants = emptySet<Uri>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private var owner: EditorViewModel? = null
    private var project: EditProject? = null
    private var source: ProjectSource? = null
    private lateinit var root: File
    private val documents = mutableListOf<String>()
    private val outputFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

    @Before fun setUp() {
        check(!ExportJobs.get(context).isBusy) { "A prior export is active; this test cannot replace it." }
        originalJournals = journalNames.associateWith { AtomicTextFile(File(context.filesDir, it)).readBytes() }
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        ExportJobStore(context).save(ExportJobSnapshot())
        ExportJobs.get(context).restore()
        EditorJournal(context).save(EditorSession())
        root = File(context.cacheDir, "title-service-${id()}").apply { check(mkdirs()) }
    }

    @After fun tearDown() {
        documents.forEach { admin("fixture-unblock", it) }
        val jobs = ExportJobs.get(context)
        if (jobs.isBusy) {
            jobs.cancel()
            await { !jobs.isBusy }
        }
        scenario?.close()
        val store = ProjectStore(context)
        project?.let { if (store.get(it.id) != null) store.delete(it.id) }
        documents.forEach { admin("fixture-cleanup", it) }
        for ((name, bytes) in originalJournals) {
            val file = File(context.filesDir, name)
            if (bytes == null) {
                if (file.exists()) check(file.delete())
            } else AtomicTextFile(file).writeBytes(bytes)
        }
        if (originalJournals.isNotEmpty()) jobs.restore()
        source?.let {
            val uri = Uri.parse(it.uri)
            if (uri !in previousGrants) ProjectMedia(store, MediaAccess(context)).releaseUnused(uri)
        }
        context.contentResolver.persistedUriPermissions.filter {
            it.uri !in previousGrants && it.uri.authority == ServiceExportProvider.AUTHORITY
        }.forEach {
            val flags = (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            context.contentResolver.releasePersistableUriPermission(it.uri, flags)
        }
        if (::root.isInitialized) assertTrue(root.deleteRecursively())
    }

    @Test fun actualForegroundTitleApprovalCompletesDecodesExactIntervalAndCancellationCleansFreshOwnedOutput() {
        val originalSource = SequenceRenderFixtures.source(context, 1).also { source = it }
        val initial = EditProject(id(), "Service-owned manual title", EditSequence(id(), listOf(originalSource),
            listOf(SequenceClip(id(), originalSource.id, 0, 200_000, 0))))
        val store = ProjectStore(context)
        store.create(initial)
        project = initial
        val title = StaticTitle(id(), "HH", 33_334, 100_001, fontSize = .08, rgb = 0xffffff,
            alignment = TitleAlignment.START, box = TitleBox(.2, .1, .4, .2))
        val reviewed = store.reviewTitle(initial.id, 0, "title-service-apply", TitleChange(title, CanvasVisual()))
        assertTrue(reviewed.receiptText, reviewed.canApply)
        val saved = store.commitTitle(reviewed)
        project = saved.project
        val beforeHash = SequenceRenderFixtures.hash(context, Uri.parse(originalSource.uri))
        val completedId = createAndGrantOutput()
        scenario = ActivityScenario.launch(MainActivity::class.java).also {
            it.onActivity { screen -> owner = ViewModelProvider(screen)[EditorViewModel::class.java] }
        }
        instrumentation.waitForIdleSync()
        val editor = requireNotNull(owner)
        val approval = editor.prepareRenderExport(saved.project)
        assertEquals(saved.revision, approval.projectRevision)
        assertEquals(saved.project, approval.project)
        assertEquals(beforeHash, approval.plan.sources.single().sha256)
        assertEquals(3L, JSONObject(RenderApprovalJson.encode(approval)).longValue("schemaVersion"))
        editor.confirmRenderExport(approval)
        editor.startRenderExport(destination(completedId), outputFlags)
        await { admin("fixture-opening", completedId).getBoolean("opening") }
        assertTrue("Actual title export must be foreground-service owned.", isServiceForeground())
        val running = requireNotNull(ExportJobStore(context).load().record)
        assertEquals(ExportJobState.RUNNING, running.state)
        assertEquals(approval.copy(confirmed = true), running.approval)
        assertEquals(saved.revision, running.approval.projectRevision)
        val workspace = requireNotNull(running.workspace)
        assertEquals(saved.project.sources.map { it.id }, workspace.sourceIds)
        assertTrue(running.ownedDestinationFlags != 0)
        scenario!!.moveToState(Lifecycle.State.CREATED)
        admin("fixture-unblock", completedId)
        await { !editor.exportJobs.isBusy }
        val completed = requireNotNull(editor.exportJobs.record.value)
        assertEquals(completed.message, ExportJobState.COMPLETE, completed.state)
        assertEquals(completed, ExportJobStore(context).load().record)
        assertEquals(running.approval, completed.approval)
        assertNull(completed.workspace)
        assertEquals(0, completed.ownedDestinationFlags)
        assertFalse(RenderWorkspaceFiles(context, workspace).directory.exists())
        assertFalse(context.contentResolver.persistedUriPermissions.any { it.uri == destination(completedId) })
        val output = File(root, "independent-service-output.mp4")
        requireNotNull(instrumentation.context.contentResolver.openInputStream(destination(completedId))).use { input ->
            output.outputStream().use { input.copyTo(it) }
        }
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 6)
        try {
            StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
                val point = opaquePoint(raster.bitmap)
                // This source fixture has constant limited-range Y=110 beneath the declared title box.
                assertTrue(point.first in 128..500 && point.second in 65..230)
                decoded.forEachIndexed { index, bitmap ->
                    val expected = if (index in 2..3) 255 else ((110 - 16) * 255.0 / 219).toInt()
                    for (shift in listOf(16, 8, 0)) {
                        val actual = bitmap.getPixel(point.first, point.second) shr shift and 255
                        assertTrue("Service-decoded title interval frame=$index expected=$expected actual=$actual",
                            abs(expected - actual) <= 14)
                    }
                }
            }
        } finally { decoded.forEach { it.recycle() } }
        assertEquals(beforeHash, SequenceRenderFixtures.hash(context, Uri.parse(originalSource.uri)))
        assertThrows(IllegalArgumentException::class.java) {
            editor.exportJobs.submit(approval.copy(confirmed = true), destination(completedId))
        }

        val cancelledId = createAndGrantOutput()
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        instrumentation.waitForIdleSync()
        val retry = editor.prepareRenderExport(saved.project)
        assertEquals(approval.plan, retry.plan)
        editor.confirmRenderExport(retry)
        editor.startRenderExport(destination(cancelledId), outputFlags)
        await { admin("fixture-opening", cancelledId).getBoolean("opening") }
        val cancelledWorkspace = requireNotNull(editor.exportJobs.record.value?.workspace)
        context.startService(Intent(context, ExportService::class.java).setAction(ExportService.ACTION_CANCEL))
        await { editor.exportJobs.record.value?.state == ExportJobState.CANCELLING }
        admin("fixture-unblock", cancelledId)
        await { !editor.exportJobs.isBusy }
        val cancelled = requireNotNull(editor.exportJobs.record.value)
        assertEquals(cancelled.message, ExportJobState.CANCELLED, cancelled.state)
        assertNull(cancelled.workspace)
        assertEquals(0, cancelled.ownedDestinationFlags)
        assertFalse(RenderWorkspaceFiles(context, cancelledWorkspace).directory.exists())
        instrumentation.context.contentResolver.query(destination(cancelledId),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use { assertFalse(it.moveToFirst()) }
        assertFalse(context.contentResolver.persistedUriPermissions.any { it.uri == destination(cancelledId) })
        assertEquals(beforeHash, SequenceRenderFixtures.hash(context, Uri.parse(originalSource.uri)))
    }

    private fun createAndGrantOutput(): String {
        val document = "held-${id()}.mp4"
        documents += document
        admin("fixture-create", document)
        val token = id()
        val complete = AtomicBoolean()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) complete.set(true)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            instrumentation.context.startActivity(Intent().setClassName("org.libreframe.app.test", FixtureGrantActivity::class.java.name)
                .setData(destination(document)).putExtra("write", true).putExtra("completionToken", token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val deadline = System.currentTimeMillis() + 10_000
            while (!complete.get() && System.currentTimeMillis() < deadline) Thread.sleep(25)
            check(complete.get()) { "Title output grant fixture did not finish." }
        } finally { context.unregisterReceiver(receiver) }
        return document
    }

    private fun admin(method: String, document: String): Bundle {
        val done = CountDownLatch(1)
        var code = Activity.RESULT_CANCELED
        var response: Bundle? = null
        context.sendOrderedBroadcast(Intent(ServiceExportAdminReceiver.ACTION).apply {
            component = ComponentName("org.libreframe.app.test", ServiceExportAdminReceiver::class.java.name)
            putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
            putExtra(ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID, document)
        }, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                code = resultCode; response = getResultExtras(false); done.countDown()
            }
        }, Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
        check(done.await(10, TimeUnit.SECONDS)) { "Title service provider bridge did not respond." }
        check(code == Activity.RESULT_OK) { "Title service provider rejected $method: $response" }
        return requireNotNull(response?.getBundle(ServiceExportAdminReceiver.EXTRA_RESULT))
    }

    private fun opaquePoint(bitmap: android.graphics.Bitmap): Pair<Int, Int> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (y in 1 until bitmap.height - 1) for (x in 1 until bitmap.width - 1)
            if ((-1..1).all { dy -> (-1..1).all { dx -> pixels[(y + dy) * bitmap.width + x + dx] ushr 24 == 255 } })
                return x to y
        throw AssertionError("Title service fixture has no opaque glyph interior.")
    }

    @Suppress("DEPRECATION")
    private fun isServiceForeground() = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(Int.MAX_VALUE).any { it.service.className == ExportService::class.java.name && it.foreground }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 120_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("Title service did not reach expected state: ${ExportJobs.get(context).record.value}", condition())
    }
    private fun destination(document: String) = Uri.parse("content://${ServiceExportProvider.AUTHORITY}/document/$document")
    private fun id() = UUID.randomUUID().toString()
}
