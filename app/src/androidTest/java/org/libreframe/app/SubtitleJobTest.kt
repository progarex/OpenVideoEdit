package org.libreframe.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class SubtitleJobTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private lateinit var approval: SubtitleApproval
    private var starts = 0
    private val outputs = mutableListOf<Uri>()

    @Before fun setUp() {
        root = File(context.cacheDir, "subtitle-jobs-${id()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
            override fun startForegroundService(service: Intent): ComponentName {
                val durable = requireNotNull(ExportJobStore(this).load().record)
                assertEquals(ExportMode.SIDECAR, durable.approval.mode)
                assertEquals(durable.id, service.getStringExtra(ExportService.EXTRA_JOB_ID))
                assertNull(durable.workspace)
                assertEquals(approval.text, (durable.approval as SubtitleApproval).text)
                starts++
                return ComponentName(context, ExportService::class.java)
            }
        }
        val base = EditProject.create("Subtitle metadata", "content://unavailable/video", "offline.mp4", 1_000_000)
        val track = CaptionTrack(id(), listOf(CaptionCue(id(), "עברית 中文 😃", 33_500, 100_500)),
            CaptionStyle(bold = true, rgb = 0xff0000))
        val project = base.withCaptions(CaptionChange(track, CanvasVisual()))
        ProjectStore(isolated).create(project)
        approval = SubtitleApproval(project, 0, SubtitleFormat.SRT, true)
    }

    @After fun tearDown() {
        outputs.forEach {
            admin("fixture-cleanup", DocumentsContract.getDocumentId(it))
            val held = context.contentResolver.persistedUriPermissions.firstOrNull { permission -> permission.uri == it }
            val flags = (if (held?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (held?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            if (flags != 0) context.contentResolver.releasePersistableUriPermission(it, flags)
        }
        check(root.deleteRecursively())
    }

    @Test fun completeContentNineAndExactBytesAndReceiptsRoundTripBothFormats() {
        for (format in SubtitleFormat.entries) {
            val approved = approval.copy(format = format)
            val encoded = SubtitleApprovalJson.encodeObject(approved)
            assertEquals(1L, encoded.longValue("schemaVersion"))
            assertEquals(9L, encoded.getJSONObject("project").longValue("schemaVersion"))
            val loaded = SubtitleApprovalJson.decode(encoded)
            assertEquals(approved, loaded)
            assertEquals(approved.project, loaded.project)
            assertEquals(approved.text, loaded.text)
            assertEquals(approved.sha256, subtitleSha256(loaded.text.toByteArray(Charsets.UTF_8)))
            assertEquals(1, loaded.serialization.roundedCueCount)
            assertEquals(500L, loaded.serialization.maxRoundingUs)
            assertTrue(loaded.serialization.styleLossText.isNotBlank())
            assertEquals(33_500L, loaded.project.sequence.captionTrack!!.cues.single().startUs)
        }
    }

    @Test fun approvalTamperMissingReceiptsUnknownSchemasAndTypesNeverDefault() {
        val original = SubtitleApprovalJson.encode(approval)
        val corruptions: List<(JSONObject) -> Unit> = listOf(
            { it.put("text", approval.text + "changed") },
            { it.put("sha256", "0".repeat(64)) },
            { it.put("roundedCueCount", 0) },
            { it.put("maxRoundingUs", 499) },
            { it.put("styleLossText", "") },
            { it.remove("styleLossText") },
            { it.put("confirmed", "true") },
            { it.put("projectRevision", 0.0) },
            { it.put("schemaVersion", 2) },
            { it.put("mode", "COPY") },
            { it.put("format", "ASS") },
            { it.put("future", true) },
            { it.getJSONObject("project").put("schemaVersion", 8) },
        )
        corruptions.forEach { corrupt ->
            val json = JSONObject(original).also(corrupt)
            assertThrows(Exception::class.java) { SubtitleApprovalJson.decode(json) }
        }
    }

    @Test fun approvalRetainsFullCueLedgerAndUnrenderedMusicTitleRetimeAndHiddenGraphicGraph() {
        val source = ProjectSource(id(), "content://unavailable/music", "offline.m4a", 100_000)
        val asset = GraphicAsset(id(), "content://unavailable/graphic", "offline.png", 1, 1, 1, "b".repeat(64))
        val before = approval.project.sequence
        val originalTrack = requireNotNull(before.captionTrack)
        val track = CaptionTrack(originalTrack.id, originalTrack.cues +
            CaptionCue(id(), "Second cue", 133_500, 200_500), originalTrack.style)
        val project = approval.project.copy(sequence = EditSequence(before.id, before.sources + source,
            before.clips.map { it.copy(audio = ClipAudio(muted = true), speed = ClipSpeed.HALF) }, before.canvas,
            StaticTitle(id(), "Keep title", 0, 100_000), MusicTrack(id(), source.id, 0, 100_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 100_000, visible = false)), track))
        val loaded = SubtitleApprovalJson.decode(SubtitleApprovalJson.encode(approval.copy(project = project)))
        assertEquals(project, loaded.project)
        assertEquals(2, loaded.project.sequence.captionTrack!!.cues.size)
        assertEquals(3, loaded.project.renderSourceUris.size)
        assertTrue(loaded.text.contains("Second cue"))
        assertFalse(loaded.project.sequence.graphicOverlays.single().visible)
    }

    @Test fun jobIsDurableBeforeGrantAndServiceAndExecutesWithoutNativeMediaOrWorkspace() {
        val jobs = ExportJobs(isolated, render = { _, _, _, _ -> fail("Sidecar entered the renderer.") },
            cleanupRender = { fail("Sidecar allocated render staging.") })
        val destination = output()
        val job = jobs.submit(approval, destination) {
            assertEquals(0, starts)
            assertEquals(approval, ExportJobStore(isolated).load().record!!.approval)
        }
        assertEquals(1, starts)
        assertEquals(SourceUsage.USED, ProjectStore(isolated).sourceUsage(approval.project.sources.single().uri))
        jobs.execute(job.id)
        val loaded = ExportJobStore(isolated).load().record!!
        assertEquals(ExportJobState.COMPLETE, loaded.state)
        assertNull(loaded.workspace)
        assertArrayEquals(approval.text.toByteArray(Charsets.UTF_8), read(destination))
        assertThrows(IllegalArgumentException::class.java) { jobs.submit(approval, destination) }
    }

    @Test fun staleUnconfirmedAndOriginalDestinationsCannotQueue() {
        val jobs = ExportJobs(isolated)
        val original = Uri.parse(approval.project.sources.single().uri)
        assertThrows(IllegalArgumentException::class.java) { jobs.submit(approval.copy(confirmed = false), output()) }
        assertThrows(IllegalArgumentException::class.java) { jobs.submit(approval, original) }
        val clip = approval.project.sequence.clips.single()
        ProjectStore(isolated).commit(approval.project.id, 0, id(), EditAction.SplitClip(clip.id, 500_000, id()))
        assertThrows(IllegalStateException::class.java) { jobs.submit(approval, output()) }
        assertEquals(0, starts)
        assertNull(ExportJobStore(isolated).load().record)
    }

    @Test fun pendingSubtitleAndHiddenGraphicDocumentAliasesAreProtectedEvenWhenEmpty() {
        val source = output()
        val alias = DocumentsContract.buildDocumentUriUsingTree(
            DocumentsContract.buildTreeDocumentUri(ServiceExportProvider.AUTHORITY, "root"),
            DocumentsContract.getDocumentId(source),
        )
        grant(alias)
        val picker = SubtitlePickerContext(approval.project.id, 0, id(), id(),
            approval.project.sequence.captionTrack!!.id, SubtitleFormat.SRT, List(CaptionTrack.MAX_CUES) { id() })
        val pending = PendingSubtitleImport(picker, source.toString(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION, false)
        EditorJournal(isolated).save(EditorSession(projectId = approval.project.id, pendingSubtitleImport = pending))
        val jobs = ExportJobs(isolated)
        assertThrows(IllegalArgumentException::class.java) { jobs.submit(approval, alias) }
        assertThrows(IllegalArgumentException::class.java) {
            SidecarWriter(isolated).write(approval, alias, { false }, setOf(source.toString()))
        }
        EditorJournal(isolated).save(EditorSession())
        val asset = GraphicAsset(id(), source.toString(), "hidden.png", 1, 1, 1, "a".repeat(64))
        val sequence = approval.project.sequence
        val project = approval.project.copy(id = id(), sequence = EditSequence(sequence.id, sequence.sources,
            sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 100_000, visible = false)), sequence.captionTrack))
        ProjectStore(isolated).create(project)
        val hiddenApproval = approval.copy(project = project)
        assertThrows(IllegalArgumentException::class.java) { jobs.submit(hiddenApproval, alias) }
        assertThrows(IllegalArgumentException::class.java) { SidecarWriter(isolated).write(hiddenApproval, alias, { false }) }
        assertEquals(0, starts)
        assertEquals(0, read(source).size)
    }

    @Test fun sidecarJobStatesKeepExactApprovalAndRejectTamperedOrLegacySidecarRecords() {
        val store = ExportJobStore(isolated)
        for (state in ExportJobState.entries) {
            val record = ExportJobRecord(id(), approval, "content://fixture/${id()}", state, "State $state")
            val snapshot = ExportJobSnapshot(record, setOf(record.destination))
            store.save(snapshot)
            assertEquals(snapshot, store.load())
            assertNull(store.load().record!!.workspace)
        }
        val file = File(root, "export-job.json")
        val original = file.readText()
        val corruptions: List<(JSONObject) -> Unit> = listOf(
            { it.getJSONObject("record").getJSONObject("approval").put("text", "Changed") },
            { it.put("schemaVersion", 3) },
            { it.getJSONObject("record").put("workspace", JSONObject().put("jobId", id())) },
        )
        corruptions.forEach { corrupt ->
            val bytes = JSONObject(original).also(corrupt).toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { store.load() }
            assertThrows(Exception::class.java) { store.save(ExportJobSnapshot()) }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun nonemptyDestinationNeverChangesAndCannotReportComplete() {
        val destination = output()
        context.contentResolver.openOutputStream(destination, "w")!!.use { it.write(byteArrayOf(7, 8, 9)) }
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, destination)
        jobs.execute(job.id)
        assertEquals(ExportJobState.FAILED, jobs.record.value!!.state)
        assertArrayEquals(byteArrayOf(7, 8, 9), read(destination))
        assertTrue(jobs.record.value!!.message.contains(destination.toString()))
    }

    @Test fun queuedCancellationIsDurableExplicitAndCannotBecomeCompleteOrOverlap() {
        val destination = output()
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, destination)
        assertThrows(IllegalStateException::class.java) { jobs.submit(approval, output()) }
        assertEquals(1, starts)
        assertTrue(jobs.cancel())
        assertEquals(ExportJobState.CANCELLING, ExportJobStore(isolated).load().record!!.state)
        jobs.execute(job.id)
        assertEquals(ExportJobState.CANCELLED, jobs.record.value!!.state)
        assertTrue(jobs.record.value!!.message.contains(destination.toString()))
        assertTrue(jobs.record.value!!.message.contains("empty document may remain"))
        assertEquals(0, read(destination).size)
        assertFalse(jobs.isBusy)
        assertThrows(IllegalStateException::class.java) { jobs.execute(job.id) }
    }

    @Test fun coldQueuedJobIsInterruptedWithoutResumingAndAllLegacyJobsMigrateByteExactly() {
        val jobs = ExportJobs(isolated)
        val job = jobs.submit(approval, output())
        val cold = ExportJobs(isolated)
        assertEquals(ExportJobState.INTERRUPTED, cold.record.value!!.state)
        assertThrows(IllegalStateException::class.java) { cold.execute(job.id) }
        assertEquals(1, starts)
        val file = File(root, "export-job.json")
        val copyProject = EditProject.create("Legacy", "content://fixture/source", "source.mp4", 1_000_000)
        val copy = ExportApproval(copyProject, 0, 1_000_000, "fingerprint", true)
        val store = ExportJobStore(isolated)
        for (version in 1..3) {
            val record = ExportJobRecord(id(), copy, "content://fixture/${id()}", ExportJobState.INTERRUPTED, "Legacy")
            store.save(ExportJobSnapshot(record, setOf(record.destination)))
            val legacy = JSONObject(file.readText()).put("schemaVersion", version).apply {
                if (version < 3) { getJSONObject("record").remove("mode"); getJSONObject("record").remove("workspace") }
                if (version == 1) getJSONObject("record").remove("ownedDestinationFlags")
            }.toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(legacy)
            val loaded = store.load()
            assertArrayEquals(legacy, file.readBytes())
            store.save(loaded)
            assertArrayEquals(legacy, File(root, "export-job.json.v$version").readBytes())
            assertEquals(5L, JSONObject(file.readText()).longValue("schemaVersion"))
            assertEquals(loaded, store.load())
        }
    }

    @Test fun cancellationAfterDestinationOpenVerifiesDeletionAndCleanupRefusalKeepsExactUri() {
        for (prefix in listOf("slow-", "slow-refuse-")) {
            val destination = output(prefix)
            val cancelled = AtomicBoolean(false)
            var failure: Throwable? = null
            val worker = thread {
                try { SidecarWriter(isolated).write(approval, destination, cancelled::get) }
                catch (error: Throwable) { failure = error }
            }
            try {
                awaitOpening(destination)
                cancelled.set(true)
                worker.join(10_000)
                assertFalse("Sidecar cancellation did not stop.", worker.isAlive)
                assertNotNull(failure)
                if (prefix.contains("refuse")) {
                    assertTrue(failure!!.message!!.contains(destination.toString()))
                    assertTrue(exists(destination))
                } else assertFalse(exists(destination))
            } finally {
                cancelled.set(true)
                worker.join(10_000)
            }
        }
    }

    private fun output(prefix: String = ""): Uri {
        val name = "$prefix${id()}.srt"
        admin("fixture-create", name)
        val uri = DocumentsContract.buildDocumentUri(ServiceExportProvider.AUTHORITY, name)
        outputs += uri
        grant(uri)
        return uri
    }

    private fun read(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun exists(uri: Uri): Boolean = instrumentation.context.contentResolver.query(uri,
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use { it.moveToFirst() }
    private fun awaitOpening(uri: Uri) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (admin("fixture-opening", DocumentsContract.getDocumentId(uri)).getBoolean("opening")) return
            Thread.sleep(25)
        }
        fail("Sidecar did not open the fixture destination.")
    }
    private fun grant(uri: Uri) {
        val token = id()
        val done = CountDownLatch(1)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) done.countDown()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            instrumentation.context.startActivity(Intent()
                .setClassName("org.libreframe.app.test", FixtureGrantActivity::class.java.name)
                .setData(uri).putExtra("write", true).putExtra("completionToken", token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            check(done.await(10, TimeUnit.SECONDS)) { "Owned subtitle output grant was not offered." }
        } finally { context.unregisterReceiver(receiver) }
    }
    private fun admin(method: String, documentId: String): Bundle {
        val done = CountDownLatch(1)
        var code = android.app.Activity.RESULT_CANCELED
        var response: Bundle? = null
        context.sendOrderedBroadcast(Intent(ServiceExportAdminReceiver.ACTION).apply {
            component = ComponentName("org.libreframe.app.test", ServiceExportAdminReceiver::class.java.name)
            putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
            putExtra(ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID, documentId)
        }, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                code = resultCode
                response = getResultExtras(false)
                done.countDown()
            }
        }, Handler(Looper.getMainLooper()), android.app.Activity.RESULT_CANCELED, null, null)
        check(done.await(10, TimeUnit.SECONDS) && code == android.app.Activity.RESULT_OK) {
            "Owned subtitle fixture rejected $method."
        }
        return requireNotNull(response?.getBundle(ServiceExportAdminReceiver.EXTRA_RESULT))
    }
    private fun id() = UUID.randomUUID().toString()
}
