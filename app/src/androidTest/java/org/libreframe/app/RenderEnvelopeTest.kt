package org.libreframe.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class RenderEnvelopeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val jobs get() = ExportJobs.get(context)
    private lateinit var root: File
    private lateinit var isolated: ContextWrapper
    private var scenario: ActivityScenario<MainActivity>? = null
    private var previousGrants = emptySet<Uri>()
    private val outputs = mutableListOf<Uri>()
    private val projectIds = mutableSetOf<String>()
    private var originals = emptyMap<String, ByteArray?>()
    private var attachment: Closeable? = null
    private var releaseWorker: CountDownLatch? = null

    @Before fun setUp() {
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        root = File(context.cacheDir, "render-envelope-${id()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }

    @After fun tearDown() {
        releaseWorker?.countDown()
        if (originals.isNotEmpty() && jobs.isBusy) {
            jobs.cancel()
            await("A resource test left its worker live.") { !jobs.isBusy }
        }
        attachment?.close(); attachment = null
        scenario?.close()
        val store = ProjectStore(context)
        projectIds.forEach { if (store.get(it) != null) store.delete(it) }
        outputs.forEach { admin("fixture-cleanup", it) }
        if (originals.isNotEmpty()) {
            originals.forEach { (name, bytes) ->
                val file = File(context.filesDir, name)
                if (bytes == null) check(!file.exists() || file.delete()) else AtomicTextFile(file).writeBytes(bytes)
            }
            jobs.restore()
        }
        val media = ProjectMedia(store, MediaAccess(context))
        val owned = RenderEnvelopeFixtures.names.map { Uri.parse("content://org.libreframe.app.test.media/$it") } + outputs
        owned.distinct().filter { it !in previousGrants }.forEach { uri ->
            if (uri in outputs) {
                val flags = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }?.let {
                    (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                        (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                } ?: 0
                if (flags != 0) context.contentResolver.releasePersistableUriPermission(uri, flags)
            } else media.releaseUnused(uri)
        }
        assertTrue("Owned qualification workspace survives: $root", root.deleteRecursively())
    }

    @Test fun maximumWholeSourcesAndTenClipServiceOutputHaveCompleteIndependentCoverage() =
        recorded("maximum-source-output-envelope") { ledger ->
            captureServiceState()
            val corpus = RenderEnvelopeFixtures.create(context, root, ledger)
            val project = RenderEnvelopeFixtures.project(corpus)
            ledger.put("project", AudioProjectJson.encodeObject(project))
            val reference = RenderEnvelopeOracle.prepare(context, project, ledger)
            val planning = ResourceLedger()
            val plan = try {
                planning.sampled { SequenceRenderPlanner(context).plan(project, 0, trace = planning.trace) }
            } finally { ledger.put("planningResources", planning.json()) }
            assertSettled(planning.trace.snapshot())
            assertResourceBounds(planning.trace.snapshot())
            assertEquals(300, plan.schedule.frameCount)
            assertEquals(2, plan.outputAudioChannels)
            assertEquals(reference.pcmSha256, requireNotNull(plan.audioMixProof).analysis.pcmSha256)
            assertFalse("Clipping must be reported, not clamped or normalized.", plan.audioMixProof!!.analysis.hasClipping)
            val store = ProjectStore(context)
            store.create(project); projectIds += project.id
            val destination = output()
            openForeground()
            val resources = ResourceLedger()
            try {
                resources.sampled {
                    submit(RenderApproval(plan, true), destination, resources.trace)
                    scenario!!.moveToState(Lifecycle.State.CREATED)
                    await("Maximum graph service did not settle.") { !jobs.isBusy }
                }
                val finished = requireNotNull(jobs.record.value)
                ledger.put("jobId", finished.id).put("jobState", finished.state.name).put("message", finished.message)
                    .put("executionResources", resources.json())
                assertEquals(finished.message, ExportJobState.COMPLETE, finished.state)
                val completedApproval = finished.approval as RenderApproval
                assertEquals(project, completedApproval.project)
                assertEquals(0L, completedApproval.projectRevision)
                assertEquals(plan.fingerprint, completedApproval.plan.fingerprint)
                assertNull(finished.workspace); assertEquals(0, finished.ownedDestinationFlags)
                assertNull(jobs.recoveryError)
                assertSettled(resources.trace.snapshot())
                assertResourceBounds(resources.trace.snapshot())
                assertTrue(resources.trace.snapshot().peakResources.getValue("engineOwner") > 0)
                assertEquals(RenderEnvelopeOracle.size(context, destination), resources.trace.snapshot().destinationBytesWritten)
                assertFalse(workspace(finished.id, context).exists())
                RenderEnvelopeOracle.verify(context, destination, project, reference, ledger)
                ledger.put("outputBytes", RenderEnvelopeOracle.size(context, destination))
                    .put("outputSha256", SequenceRenderFixtures.hash(context, destination))
                    .put("workspaceCleanupVerified", true)
            } finally {
                if (jobs.isBusy) {
                    jobs.cancel()
                    await("Maximum graph finally could not settle its worker.") { !jobs.isBusy }
                }
                ledger.put("executionResources", resources.json())
                attachment?.close(); attachment = null
            }
        }

    @Test fun justOverIndividualAndAggregateSourceCapsRejectBeforeAnyPcmOrOutputWork() =
        recorded("just-over-source-byte-caps") { ledger ->
            val corpus = RenderEnvelopeFixtures.create(context, root, ledger)
            val before = RenderEnvelopeOracle.hashes(context, RenderEnvelopeFixtures.project(corpus))
            val rows = JSONArray().also { ledger.put("rejections", it) }
            fun rejected(case: String, replacement: RenderEnvelopeCorpus, code: String, expectedTotal: Long) {
                val project = RenderEnvelopeFixtures.project(replacement)
                val inputHashes = RenderEnvelopeOracle.hashes(context, project)
                val resources = ResourceLedger()
                val failure = assertThrows(IllegalArgumentException::class.java) {
                    SequenceRenderPlanner(isolated).plan(project, 0, trace = resources.trace)
                }
                assertTrue(failure.message.orEmpty(), failure.message.orEmpty().contains(code))
                val observed = resources.trace.snapshot()
                assertSettled(observed)
                assertEquals(0L, observed.peakPcmBytes)
                assertEquals(0, observed.peakResources.getValue("pcmDecoder"))
                assertEquals(0, observed.peakResources.getValue("engineOwner"))
                assertEquals(0, observed.peakResources.getValue("destinationDescriptor"))
                assertEquals(0L, observed.peakWorkspaceBytes)
                assertEquals(0L, observed.destinationBytesWritten)
                assertFalse(File(isolated.cacheDir, "sequence-render-v1").exists())
                val actual = project.sources.sumOf { RenderEnvelopeOracle.size(context, Uri.parse(it.uri)) }
                assertEquals(expectedTotal, actual)
                val row = JSONObject().put("case", case).put("error", failure.message).put("totalSourceBytes", actual)
                    .put("sourceHashesBefore", JSONObject(inputHashes))
                    .put("destinationDescriptorAcquisitions", observed.peakResources.getValue("destinationDescriptor"))
                    .put("workspaceNamespaceAbsent", true).put("resources", resources.json())
                rows.put(row)
                RenderEnvelopeOracle.assertOriginals(context, project, inputHashes, row)
            }
            val overSource = File(root, "source-16mib-plus-one.mp4")
            try {
                val padded = RenderEnvelopeFixtures.padded(context, corpus.a, overSource, RenderEnvelopeFixtures.SOURCE_CAP + 1)
                val total = overSource.length() + RenderEnvelopeOracle.size(context, Uri.parse(corpus.b.uri)) +
                    RenderEnvelopeOracle.size(context, Uri.parse(corpus.music.uri))
                rejected("source-16mib-plus-one", corpus.copy(a = padded), "RENDER_SOURCE_BYTES_CAP", total)
            } finally { assertTrue(!overSource.exists() || overSource.delete()) }
            val first = File(root, "aggregate-a.mp4")
            val second = File(root, "aggregate-b.mp4")
            try {
                val musicBytes = RenderEnvelopeOracle.size(context, Uri.parse(corpus.music.uri))
                val firstBytes = 14L * 1024 * 1024
                val secondBytes = RenderEnvelopeFixtures.AGGREGATE_CAP + 1 - firstBytes - musicBytes
                val a = RenderEnvelopeFixtures.padded(context, corpus.a, first, firstBytes)
                val b = RenderEnvelopeFixtures.padded(context, corpus.b, second, secondBytes)
                assertTrue(first.length() + second.length() <= 32L * 1024 * 1024)
                rejected("aggregate-28mib-plus-one", corpus.copy(a = a, b = b),
                    "RENDER_SNAPSHOT_BYTES_CAP", RenderEnvelopeFixtures.AGGREGATE_CAP + 1)
            } finally {
                listOf(first, second).forEach { assertTrue(!it.exists() || it.delete()) }
            }
            RenderEnvelopeOracle.assertOriginals(context, RenderEnvelopeFixtures.project(corpus), before, ledger)
            ledger.put("paddingPolicy", "sequentially bounded owned MP4 free boxes; individual16MiB+1 or aggregate28MiB+1; no shared storage fill")
        }

    @Test fun actualServiceCancelsLivePcmAndEncoderWithIndependentPinsAndOwnedCleanup() =
        recorded("in-flight-service-cancel-and-pins") { ledger ->
            captureServiceState()
            val corpus = RenderEnvelopeFixtures.create(context, root, ledger)
            val project = RenderEnvelopeFixtures.project(corpus)
            val before = RenderEnvelopeOracle.hashes(context, project)
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            assertFalse("Report preflight clipping; never normalize.", requireNotNull(plan.audioMixProof).analysis.hasClipping)
            val cases = JSONArray().also { ledger.put("cancellations", it) }
            for (phase in listOf(SequenceRenderPhase.PCM_DECODE, SequenceRenderPhase.ENCODE)) {
                val store = ProjectStore(context)
                store.create(project); projectIds += project.id
                val destination = output()
                openForeground()
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1).also { releaseWorker = it }
                val armed = AtomicBoolean(false)
                val live = AtomicReference<SequenceRenderResourceSnapshot>()
                val resources = ResourceLedger { snapshot ->
                    val ownsNative = if (phase == SequenceRenderPhase.PCM_DECODE)
                        snapshot.activeResources.getValue("pcmDecoder") > 0 && snapshot.pcmBytes > 0 &&
                            snapshot.maxPcmBlockFrames > 0
                    else snapshot.activeResources.getValue("engineOwner") > 0 &&
                        snapshot.activeResources.getValue("destinationDescriptor") > 0
                    if (snapshot.phase == phase && ownsNative && armed.compareAndSet(false, true)) {
                        live.set(snapshot); entered.countDown()
                        check(release.await(120, TimeUnit.SECONDS)) { "Coordinator did not release its owned native checkpoint." }
                    }
                }
                val row = JSONObject().put("phase", phase.name).put("destination", destination.toString()).also { cases.put(it) }
                try {
                    resources.sampled {
                        submit(RenderApproval(plan, true), destination, resources.trace)
                        assertTrue("Service never reached actual native $phase ownership.", entered.await(120, TimeUnit.SECONDS))
                        val running = requireNotNull(jobs.record.value)
                        row.put("jobId", running.id).put("blockedSnapshot", snapshotJson(requireNotNull(live.get())))
                        assertEquals(ExportJobState.RUNNING, running.state)
                        assertTrue(jobs.isBusy)
                        assertTrue(requireNotNull(live.get()).workspacePinned)
                        assertTrue(workspace(running.id, context).isDirectory)
                        store.delete(project.id)
                        val jobStore = ExportJobStore(context)
                        val pins = JSONArray()
                        store.withSourceReferenceLock {
                            val durable = jobStore.load()
                            jobStore.save(ExportJobSnapshot())
                            try {
                                for (source in project.sources) {
                                    assertEquals("Only the live worker may retain this isolated source.", SourceUsage.USED, store.sourceUsage(source.uri))
                                    assertEquals(GrantCleanup.SHARED, ProjectMedia(store, MediaAccess(context)).releaseUnused(Uri.parse(source.uri)))
                                    pins.put(JSONObject().put("uri", source.uri).put("usageWithNoProjectOrDurableJob", "USED")
                                        .put("releaseUnused", "SHARED"))
                                }
                            } finally { jobStore.save(durable) }
                        }
                        row.put("isolatedLiveSourcePins", pins)
                        context.startService(Intent(context, ExportService::class.java).setAction(ExportService.ACTION_CANCEL))
                        await("Service did not acknowledge cancellation during native ownership.") {
                            jobs.record.value?.state == ExportJobState.CANCELLING
                        }
                        assertTrue("Cancellation acknowledged before native worker closed.", jobs.isBusy)
                        release.countDown()
                        await("Cancelled native service did not release resources.") { !jobs.isBusy }
                    }
                    val finished = requireNotNull(jobs.record.value)
                    row.put("jobState", finished.state.name).put("message", finished.message)
                        .put("resources", resources.json())
                    assertEquals(finished.message, ExportJobState.CANCELLED, finished.state)
                    assertNull(finished.workspace); assertEquals(0, finished.ownedDestinationFlags)
                    assertNull(jobs.recoveryError)
                    assertSettled(resources.trace.snapshot())
                    assertResourceBounds(resources.trace.snapshot())
                    assertTrue(resources.trace.snapshot().cancelObserved)
                    assertFalse(workspace(finished.id, context).exists())
                    project.sources.forEach { assertEquals(SourceUsage.UNUSED, store.sourceUsage(it.uri)) }
                    if (phase == SequenceRenderPhase.ENCODE) {
                        assertFalse("Owned admitted output survived native encoder cancellation.", exists(destination))
                        row.put("admittedDestinationDeleted", true)
                    } else {
                        assertEquals(0, resources.trace.snapshot().peakResources.getValue("destinationDescriptor"))
                        assertEquals("Unadmitted output must remain untouched.", 0L, RenderEnvelopeOracle.size(context, destination))
                        row.put("unadmittedDestinationUntouchedBytes", 0)
                    }
                    RenderEnvelopeOracle.assertOriginals(context, project, before, row)
                    row.put("workerSettled", true).put("workspaceAbsent", true).put("liveSourcePinsReleased", true)
                } finally {
                    release.countDown()
                    if (jobs.isBusy) {
                        jobs.cancel()
                        await("Cancellation finally could not settle its worker.") { !jobs.isBusy }
                    }
                    row.put("resources", resources.json())
                    attachment?.close(); attachment = null
                    releaseWorker = null
                }
            }
        }

    private fun captureServiceState() {
        check(!jobs.isBusy) { "Do not interrupt an unrelated service job." }
        val old = ExportJobStore(context).load().record
        check(old?.state?.active != true && old?.workspace == null && (old?.ownedDestinationFlags ?: 0) == 0) {
            "Do not disturb a prior job's resource ownership."
        }
        val names = listOf("editor-session.json", "export-job.json") +
            (1..4).map { "editor-session.json.v$it" } + (1..2).map { "export-job.json.v$it" }
        originals = names.associateWith { AtomicTextFile(File(context.filesDir, it)).readBytes() }
        ExportJobStore(context).save(ExportJobSnapshot()); jobs.restore()
        EditorJournal(context).save(EditorSession())
    }

    private fun openForeground() {
        scenario?.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        instrumentation.waitForIdleSync()
    }

    private fun submit(approval: RenderApproval, destination: Uri, trace: SequenceRenderTrace) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        jobs.submit(approval, destination, flags) {
            val durable = requireNotNull(jobs.record.value)
            assertEquals(ExportJobState.QUEUED, durable.state)
            assertEquals(durable.id, ExportJobStore(context).load().record!!.id)
            attachment = SequenceRenderTrace.attach(durable.id, trace)
            assertTrue("The OS has not offered both destination access modes.", hasDestinationOffer(destination))
            context.contentResolver.takePersistableUriPermission(destination, flags)
            assertTrue("The offered destination grant was not actually persisted.",
                context.contentResolver.persistedUriPermissions.any {
                    it.uri == destination && it.isReadPermission && it.isWritePermission
                })
        }
    }

    private fun output(): Uri {
        val destination = DocumentsContract.buildDocumentUri(ServiceExportProvider.AUTHORITY, "${id()}.mp4")
        outputs += destination
        admin("fixture-create", destination)
        val token = id()
        val completed = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) completed.set(true)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            instrumentation.context.startActivity(Intent().setClassName("org.libreframe.app.test", FixtureGrantActivity::class.java.name)
                .setData(destination).putExtra("write", true).putExtra("completionToken", token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("Destination fixture did not offer actual OS read/write access.") {
                completed.get() && hasDestinationOffer(destination)
            }
        } finally { context.unregisterReceiver(receiver) }
        return destination
    }

    private fun hasDestinationOffer(destination: Uri) =
        listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION).all {
            context.checkUriPermission(destination, Process.myPid(), Process.myUid(), it) == PackageManager.PERMISSION_GRANTED
        }

    private fun admin(method: String, destination: Uri) {
        val done = CountDownLatch(1)
        var result = Activity.RESULT_CANCELED
        var response: Bundle? = null
        context.sendOrderedBroadcast(Intent(ServiceExportAdminReceiver.ACTION).apply {
            component = ComponentName("org.libreframe.app.test", ServiceExportAdminReceiver::class.java.name)
            putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
            putExtra(ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID, DocumentsContract.getDocumentId(destination))
        }, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                result = resultCode; response = getResultExtras(false); done.countDown()
            }
        }, Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
        check(done.await(10, TimeUnit.SECONDS)) { "Fixture administration did not respond." }
        check(result == Activity.RESULT_OK) { "Fixture $method failed: $response" }
    }

    private fun exists(uri: Uri) = context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
        null, null, null)?.use { it.moveToFirst() } == true

    private fun workspace(jobId: String, owner: Context) = File(File(owner.cacheDir, "sequence-render-v1"), jobId)

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 120_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(50)
        assertTrue(message, condition())
    }

    private fun assertSettled(snapshot: SequenceRenderResourceSnapshot) {
        assertTrue("Unclosed actual resources: ${snapshot.activeResources}", snapshot.activeResources.values.all { it == 0 })
        assertEquals(0L, snapshot.pcmBytes)
        assertFalse("Actual render-session workspace pin survives.", snapshot.workspacePinned)
        assertEquals(0L, snapshot.workspaceBytes); assertEquals(0L, snapshot.sourceSnapshotBytes); assertEquals(0L, snapshot.stageBytes)
    }

    private fun assertResourceBounds(snapshot: SequenceRenderResourceSnapshot) {
        assertTrue(snapshot.peakPcmBytes <= 7_811_072L)
        assertTrue(snapshot.maxPcmBlockFrames <= 4096)
        assertTrue(snapshot.peakSourceSnapshotBytes <= 28L * 1024 * 1024)
        assertTrue(snapshot.peakWorkspaceBytes <= 64L * 1024 * 1024)
        assertTrue(snapshot.peakStageBytes <= 32L * 1024 * 1024)
        for (key in listOf("session", "pcmDecoder", "pcmExtractor", "engineOwner", "destinationDescriptor"))
            assertTrue("$key concurrent ownership exceeds one: ${snapshot.peakResources}", snapshot.peakResources.getValue(key) <= 1)
        assertTrue(snapshot.peakResources.getValue("originalDescriptor") <= 3)
    }

    private fun recorded(case: String, body: (JSONObject) -> Unit) {
        val ledger = JSONObject().put("status", "running").put("scope", "Current bounded M3 resource envelope; not physical-device/ten-minute qualification")
            .put("outputDurationUs", 10_000_000).put("outputVideoFrames", 300).put("outputStereoPcmFrames", 480_000)
        try {
            body(ledger)
            ledger.put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally {
            MusicAcceptanceLedger.write("render-envelope-$case", ledger)
        }
    }

    private class ResourceLedger(private val checkpoint: ((SequenceRenderResourceSnapshot) -> Unit)? = null) {
        private val stages = linkedMapOf<String, JSONObject>()
        private var samples = 0
        private var peakHeap = 0L
        private var peakPss = 0
        private var samplerError: String? = null
        val trace = SequenceRenderTrace { snapshot ->
            synchronized(stages) {
                val stage = stages.getOrPut(snapshot.phase.name) {
                    JSONObject().put("checkpointCount", 0).put("maxObservedPcmBytes", 0)
                        .put("maxObservedWorkspaceBytes", 0).put("maxObservedSourceSnapshotBytes", 0)
                        .put("maxObservedStageBytes", 0).put("maxObservedActiveResources", JSONObject())
                }
                stage.put("checkpointCount", stage.getInt("checkpointCount") + 1)
                    .put("lastSnapshot", snapshotJson(snapshot))
                    .put("maxObservedPcmBytes", maxOf(stage.getLong("maxObservedPcmBytes"), snapshot.pcmBytes))
                    .put("maxObservedWorkspaceBytes", maxOf(stage.getLong("maxObservedWorkspaceBytes"), snapshot.workspaceBytes))
                    .put("maxObservedSourceSnapshotBytes", maxOf(stage.getLong("maxObservedSourceSnapshotBytes"), snapshot.sourceSnapshotBytes))
                    .put("maxObservedStageBytes", maxOf(stage.getLong("maxObservedStageBytes"), snapshot.stageBytes))
                val counts = stage.getJSONObject("maxObservedActiveResources")
                snapshot.activeResources.forEach { (key, value) -> counts.put(key, maxOf(counts.optInt(key), value)) }
            }
            checkpoint?.invoke(snapshot)
        }
        fun <T> sampled(body: () -> T): T {
            val done = AtomicBoolean(false)
            val sampler = thread(name = "CortoEnvelopeGuestSampler") {
                while (!done.get()) {
                    try {
                        val runtime = Runtime.getRuntime()
                        val memory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
                        synchronized(stages) {
                            samples++
                            peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
                            peakPss = maxOf(peakPss, memory.totalPss)
                        }
                    } catch (error: Throwable) { synchronized(stages) { samplerError = error.toString() } }
                    Thread.sleep(50)
                }
            }
            try { return body() } finally {
                done.set(true); sampler.join(10_000)
                check(!sampler.isAlive)
                check(samples > 0 && samplerError == null) { "Guest heap/PSS sampling failed: samples=$samples error=$samplerError" }
            }
        }
        fun json(): JSONObject = synchronized(stages) {
            JSONObject().put("final", snapshotJson(trace.snapshot())).put("phaseCheckpointObservations", JSONObject(stages))
                .put("guestProcessSampling", JSONObject().put("label", "sampled guest Java heap/PSS; neither native allocation accounting nor physical-device memory budget")
                    .put("samples", samples).put("intervalMs", 50).put("peakSampledJavaHeapBytes", peakHeap)
                    .put("peakSampledGuestPssKiB", peakPss).put("javaHeapLimitBytes", Runtime.getRuntime().maxMemory())
                    .put("samplingError", samplerError ?: JSONObject.NULL))
        }
    }

    companion object {
        private fun id() = UUID.randomUUID().toString()
        private fun snapshotJson(snapshot: SequenceRenderResourceSnapshot) = JSONObject()
            .put("phase", snapshot.phase.name).put("activeResources", JSONObject(snapshot.activeResources))
            .put("peakResources", JSONObject(snapshot.peakResources)).put("pcmBytes", snapshot.pcmBytes)
            .put("peakPcmBytes", snapshot.peakPcmBytes).put("maxPcmBlockFrames", snapshot.maxPcmBlockFrames)
            .put("sourceSnapshotBytes", snapshot.sourceSnapshotBytes).put("peakSourceSnapshotBytes", snapshot.peakSourceSnapshotBytes)
            .put("workspaceBytes", snapshot.workspaceBytes).put("peakWorkspaceBytes", snapshot.peakWorkspaceBytes)
            .put("stageBytes", snapshot.stageBytes).put("peakStageBytes", snapshot.peakStageBytes)
            .put("destinationBytesWritten", snapshot.destinationBytesWritten).put("cancelObserved", snapshot.cancelObserved)
            .put("workspacePinned", snapshot.workspacePinned)
    }
}
