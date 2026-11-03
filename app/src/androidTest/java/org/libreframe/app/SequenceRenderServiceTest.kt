package org.libreframe.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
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
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class SequenceRenderServiceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val journalNames = listOf(
        "editor-session.json", "editor-session.json.v1", "editor-session.json.v2", "editor-session.json.v3", "editor-session.json.v4",
        "export-job.json", "export-job.json.v1", "export-job.json.v2",
    )
    private var originalJournals = emptyMap<String, ByteArray?>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var project: EditProject
    private lateinit var owner: EditorViewModel
    private lateinit var documentId: String
    private lateinit var destination: Uri
    private var previousGrants = emptySet<Uri>()
    private val additionalSources = mutableListOf<ProjectSource>()

    @Before
    fun setUp() {
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        originalJournals = journalNames.associateWith { AtomicTextFile(File(context.filesDir, it)).readBytes() }
        val jobs = ExportJobs.get(context)
        check(!jobs.isBusy) { "A prior test left an active export." }
        ExportJobStore(context).save(ExportJobSnapshot())
        jobs.restore()
        EditorJournal(context).save(EditorSession())
        val a = SequenceRenderFixtures.source(context, 1)
        val b = SequenceRenderFixtures.source(context, 2)
        project = SequenceRenderFixtures.sequence(a, b)
        ProjectStore(context).create(project)
    }

    @After
    fun tearDown() {
        if (::documentId.isInitialized) admin("fixture-unblock")
        if (::owner.isInitialized && owner.exportJobs.isBusy) {
            owner.cancelExport()
            await { !owner.exportJobs.isBusy }
        }
        scenario?.close()
        val store = ProjectStore(context)
        if (::project.isInitialized && store.get(project.id) != null) store.delete(project.id)
        if (::documentId.isInitialized) admin("fixture-cleanup")
        for ((name, bytes) in originalJournals) {
            val file = File(context.filesDir, name)
            if (bytes == null) {
                if (file.exists()) check(file.delete())
            } else {
                AtomicTextFile(file).writeBytes(bytes)
            }
        }
        if (originalJournals.isNotEmpty()) ExportJobs.get(context).restore()
        val media = ProjectMedia(store, MediaAccess(context))
        if (::project.isInitialized) {
            for (uri in (project.sources + additionalSources).map { Uri.parse(it.uri) }.distinct()) {
                if (uri !in previousGrants) media.releaseUnused(uri)
            }
        }
        if (::destination.isInitialized && destination !in previousGrants) {
            val flags = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == destination }?.let {
                (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            } ?: 0
            if (flags != 0) context.contentResolver.releasePersistableUriPermission(destination, flags)
        }
    }

    @Test
    fun actualForegroundRenderCompletesAfterBackgroundingWithVerifiedFrames() {
        start(held = false)
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await { !owner.exportJobs.isBusy }
        val record = requireNotNull(owner.exportJobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(ExportMode.RENDER, record.approval.mode)
        assertNull(record.workspace)
        assertEquals(0, record.ownedDestinationFlags)
        val evidence = SequenceRenderOracle.decode(context, destination, 0)
        assertEquals(51, evidence.frames.size)
        project.sources.forEach { assertTrue(owner.media.access.hasReadGrant(Uri.parse(it.uri))) }
    }

    @Test
    fun actualForegroundStereoRenderCompletesWithVerifiedClockAndSourcePins() {
        val store = ProjectStore(context)
        val previous = project
        store.delete(previous.id)
        val media = ProjectMedia(store, MediaAccess(context))
        previous.sources.forEach { source ->
            val uri = Uri.parse(source.uri)
            if (uri !in previousGrants) media.releaseUnused(uri)
        }
        project = SequenceRenderFixtures.sequence(
            SequenceRenderFixtures.source(context, 1, channels = 2),
            SequenceRenderFixtures.source(context, 2, channels = 2),
        )
        store.create(project)
        val hashes = project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        start(held = false)
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await { !owner.exportJobs.isBusy }
        val record = requireNotNull(owner.exportJobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(ExportMode.RENDER, record.approval.mode)
        assertNull(record.workspace)
        assertEquals(0, record.ownedDestinationFlags)
        val evidence = SequenceRenderOracle.decode(context, destination, 2)
        assertEquals(51, evidence.frames.size)
        assertEquals(6, evidence.audioOffsetsUs.size)
        assertEquals(hashes, project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
        project.sources.forEach { assertTrue(owner.media.access.hasReadGrant(Uri.parse(it.uri))) }
    }

    @Test
    fun interruptedButLiveRenderPinsEverySourceUntilResourcesClose() {
        start(held = true)
        await { admin("fixture-opening").getBoolean("opening") }
        val jobs = owner.exportJobs
        val beforeHashes = project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        ProjectStore(context).delete(project.id)
        val id = requireNotNull(jobs.record.value).id
        jobs.interrupted(id, "Test-owned interruption while output admission is held.")
        assertEquals(ExportJobState.INTERRUPTED, requireNotNull(jobs.record.value).state)
        assertTrue("Worker/resource ownership ended before the provider returned.", jobs.isBusy)
        for (source in project.sources) {
            assertEquals(GrantCleanup.SHARED, owner.media.releaseUnused(Uri.parse(source.uri)))
            assertTrue(owner.media.access.hasReadGrant(Uri.parse(source.uri)))
        }
        admin("fixture-unblock")
        await { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.INTERRUPTED, record.state)
        assertNull(record.workspace)
        assertEquals(beforeHashes, project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
        for (source in project.sources) {
            assertEquals(SourceUsage.UNUSED, ProjectStore(context).sourceUsage(source.uri))
            owner.media.releaseUnused(Uri.parse(source.uri))
        }
    }

    @Test
    fun actualForegroundMusicRenderCompletesAfterBackgroundingWithAllThreeSources() {
        val music = MusicAudioFixtures.source(context, 2).also(additionalSources::add)
        project = ProjectStore(context).commit(project.id, 0, UUID.randomUUID().toString(),
            EditAction.SetAudio(AudioChange(music = MusicEdit.Put(music,
                MusicTrack(UUID.randomUUID().toString(), music.id, 0, 1_400_000, 200_000, -6000, 100_000, 100_000))))).project
        val before = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        val ledger = JSONObject().put("status", "running").put("sourceHashesBefore", JSONObject(before))
        try {
            start(held = false)
            scenario!!.moveToState(Lifecycle.State.CREATED)
            await { !owner.exportJobs.isBusy }
            val job = requireNotNull(owner.exportJobs.record.value)
            ledger.put("jobId", job.id).put("jobState", job.state.name).put("message", job.message)
            assertEquals(job.message, ExportJobState.COMPLETE, job.state)
            assertNull(job.workspace); assertEquals(0, job.ownedDestinationFlags)
            val plan = (job.approval as RenderApproval).plan
            assertEquals(3, plan.allSources.size); assertEquals(2, plan.videoSources.size); assertEquals(2, plan.outputAudioChannels)
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(context, destination, null)
                assertEquals(2, extractor.trackCount)
                val audio = (0 until extractor.trackCount).single {
                    extractor.getTrackFormat(it).getString("mime") == "audio/mp4a-latm"
                }
                assertEquals(48_000, extractor.getTrackFormat(audio).getInteger("sample-rate"))
                assertEquals(2, extractor.getTrackFormat(audio).getInteger("channel-count"))
            } finally { extractor.release() }
            val output = ProjectSource(UUID.randomUUID().toString(), destination.toString(), documentId, project.outputDurationUs)
            val pcm = MusicAudioFixtures.decode(context, output)
            assertTrue("Completed service output contains no decoded music.", pcm.any { kotlin.math.abs(it.toInt()) > 1000 })
            val after = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            assertEquals(before, after)
            ledger.put("sourceHashesAfter", JSONObject(after)).put("decodedPcmSamples", pcm.size)
                .put("durationUs", project.outputDurationUs).put("audioChannels", 2)
                .put("outputSha256", SequenceRenderFixtures.hash(context, destination))
                .put("workspaceCleanupVerified", true).put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("foreground-music-complete", ledger) }
    }

    @Test
    fun actualForegroundMusicAliasAndInterruptedLivePinsProtectAllThreeSources() {
        val store = ProjectStore(context)
        val original = project
        val music = MusicAudioFixtures.source(context, 2)
        additionalSources += original.sources + music
        store.delete(original.id)
        val access = MediaAccess(context)
        fun leased(source: ProjectSource): ProjectSource {
            val uri = MediaFixtures.grant("music-pin-${UUID.randomUUID()}/${Uri.parse(source.uri).lastPathSegment}")
            access.acquireRead(uri, MediaFixtures.flags)
            return source.copy(id = UUID.randomUUID().toString(), uri = uri.toString())
        }
        val a = leased(original.sources[0])
        val b = leased(original.sources[1])
        val selectedMusic = leased(music)
        project = SequenceRenderFixtures.sequence(a, b).withAudio(AudioChange(music = MusicEdit.Put(selectedMusic,
            MusicTrack(UUID.randomUUID().toString(), selectedMusic.id, 0, 1_400_000, 200_000, -6000))))
        project.sources.forEach { assertEquals("Pin fixture must have no unrelated project reference.", SourceUsage.UNUSED, store.sourceUsage(it.uri)) }
        store.create(project)
        val before = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        val ledger = JSONObject().put("status", "running").put("sourceHashesBefore", JSONObject(before))
        try {
            start(held = true, beforeStart = {
                val source = Uri.parse(selectedMusic.uri)
                val alias = Uri.parse(music.uri)
                assertNotEquals(source, alias)
                assertEquals(context.contentResolver.canonicalize(source), context.contentResolver.canonicalize(alias))
                val error = assertThrows(IllegalArgumentException::class.java) {
                    owner.startRenderExport(alias, Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                assertTrue(error.message.orEmpty().contains("original source"))
                assertFalse(owner.exportJobs.isBusy)
                assertNull(ExportJobStore(context).load().record)
                ledger.put("musicSourceUri", source.toString()).put("rejectedMusicAliasUri", alias.toString())
                    .put("aliasRejection", error.message).put("aliasRejectedBeforeQueue", true)
            })
            await { admin("fixture-opening").getBoolean("opening") }
            val jobs = owner.exportJobs
            val id = requireNotNull(jobs.record.value).id
            assertEquals(project.sources.map { it.id }, jobs.record.value!!.workspace!!.sourceIds)
            store.delete(project.id)
            jobs.interrupted(id, "Music acceptance: output admission is held after native PCM preparation.")
            assertTrue(jobs.isBusy)
            val jobStore = ExportJobStore(context)
            val durable = jobStore.load()
            val pins = JSONArray()
            store.withSourceReferenceLock {
                jobStore.save(ExportJobSnapshot())
                try {
                    for (source in project.sources) {
                        assertEquals(SourceUsage.USED, store.sourceUsage(source.uri))
                        assertEquals(GrantCleanup.SHARED, owner.media.releaseUnused(Uri.parse(source.uri)))
                        assertTrue(access.hasReadGrant(Uri.parse(source.uri)))
                        pins.put(JSONObject().put("sourceId", source.id).put("uri", source.uri)
                            .put("usageWithoutProjectHistoryOrDurableJob", "USED").put("grantCleanup", "SHARED"))
                    }
                } finally { jobStore.save(durable) }
            }
            ledger.put("liveSourcePins", pins).put("jobId", id).put("liveRegistryIsolated", true)
            admin("fixture-unblock")
            await { !jobs.isBusy }
            val finished = requireNotNull(jobs.record.value)
            assertEquals(ExportJobState.INTERRUPTED, finished.state)
            assertNull(finished.workspace)
            for (source in project.sources) assertEquals(SourceUsage.UNUSED, store.sourceUsage(source.uri))
            val after = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            assertEquals(before, after)
            ledger.put("sourceHashesAfter", JSONObject(after)).put("finalJobState", finished.state.name)
                .put("workspaceCleanupVerified", true).put("allLivePinsReleasedAfterWorkerClose", true).put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("foreground-music-alias-live-pins", ledger) }
    }

    private fun start(held: Boolean, beforeStart: (() -> Unit)? = null) {
        documentId = "${if (held) "held-" else ""}${UUID.randomUUID()}.mp4"
        destination = Uri.parse("content://${ServiceExportProvider.AUTHORITY}/document/$documentId")
        admin("fixture-create")
        grantOutput()
        scenario = ActivityScenario.launch(MainActivity::class.java).also {
            it.onActivity { screen -> owner = ViewModelProvider(screen)[EditorViewModel::class.java] }
        }
        instrumentation.waitForIdleSync()
        val approval = owner.prepareRenderExport(project)
        owner.confirmRenderExport(approval)
        beforeStart?.invoke()
        owner.startRenderExport(
            destination,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
    }

    private fun admin(method: String): Bundle {
        val done = CountDownLatch(1)
        var bridgeCode = Activity.RESULT_CANCELED
        var response: Bundle? = null
        context.sendOrderedBroadcast(
            Intent(ServiceExportAdminReceiver.ACTION).apply {
                component = ComponentName("org.libreframe.app.test", ServiceExportAdminReceiver::class.java.name)
                putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
                putExtra(ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID, documentId)
            },
            null,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    bridgeCode = resultCode
                    response = getResultExtras(false)
                    done.countDown()
                }
            },
            Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null,
        )
        check(done.await(10, TimeUnit.SECONDS)) { "Fixture owner bridge did not respond." }
        check(bridgeCode == Activity.RESULT_OK) {
            "Fixture owner rejected $method: ${response?.getString(ServiceExportAdminReceiver.EXTRA_ERROR)}"
        }
        return requireNotNull(response?.getBundle(ServiceExportAdminReceiver.EXTRA_RESULT))
    }

    private fun grantOutput() {
        val token = UUID.randomUUID().toString()
        val complete = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) complete.set(true)
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"), ContextCompat.RECEIVER_EXPORTED,
        )
        try {
            instrumentation.context.startActivity(
                Intent().setClassName("org.libreframe.app.test", FixtureGrantActivity::class.java.name)
                    .setData(destination).putExtra("write", true).putExtra("completionToken", token)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            val deadline = System.currentTimeMillis() + 10_000
            while (!complete.get() && System.currentTimeMillis() < deadline) Thread.sleep(50)
            check(complete.get()) { "Output grant fixture did not finish." }
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 120_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("Rendered job did not reach the required state: ${if (::owner.isInitialized) owner.exportJobs.record.value else null}", condition())
    }
}
