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
        replaceWithChannels(2)
        val ledger = SequenceStereoQualificationLedger(UUID.randomUUID().toString(), 0, "legacy-stereo-control", 2,
            SequenceStereoQualificationLedger.provenance())
        verifyClockedForegroundCase(2, ledger)
    }

    @Test
    fun predeclaredMonoWarmupThreeStereoRepetitionsAndMonoControlRetainEveryCase() {
        val arguments = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue("Explicit bounded reproduction only.", arguments.getString("audioForensics") == "true")
        val sourceInputsHash = requireNotNull(arguments.getString("audioSourceInputsSha256"))
        require(sourceInputsHash.matches(Regex("[A-Fa-f0-9]{64}"))) { "Declare the exact new source-input manifest SHA-256." }
        val backend = requireNotNull(arguments.getString("audioBackendProfile"))
        require(backend.isNotBlank() && backend.length <= 160) { "Declare the actual backend/load profile, bounded to 160 characters." }
        val runId = UUID.randomUUID().toString()
        val provenance = SequenceStereoQualificationLedger.provenance()
            .put("sourceInputsSha256", sourceInputsHash.lowercase()).put("backendProfile", backend)
        // Fixed before execution: one mono warmup, exactly three stereo cases, then one mono control.
        // No adaptive retry, changed clocks, source regeneration between repetitions or pass-only retention.
        val schedule = listOf(1, 2, 2, 2, 1)
        val names = listOf("mono-warmup", "stereo-1", "stereo-2", "stereo-3", "mono-final-control")
        val cases = JSONArray(schedule.mapIndexed { index, channels ->
            JSONObject().put("index", index).put("name", names[index]).put("channels", channels)
        })
        val ledgers = schedule.mapIndexed { index, channels ->
            SequenceStereoQualificationLedger(runId, index, names[index], channels, provenance).also {
                it.data.put("predeclaredCases", cases).put("status", "declared")
                    .put("renderPath", "NORMAL/no-edit/native-audio; no retime PCM")
                it.write()
            }
        }
        val fixtures: Map<Int, List<ProjectSource>>
        val originalHashes: Map<String, String>
        try {
            fixtures = schedule.distinct().associateWith { channels ->
                (1..2).map { source ->
                    SequenceRenderFixtures.source(context, source, channels = channels).also(additionalSources::add)
                }
            }
            originalHashes = fixtures.values.flatten().associate {
                it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
            }
        } catch (error: Throwable) {
            ledgers.forEach { it.data.put("execution", "not-run-fixture-preparation-failed"); it.finish(error) }
            throw error
        }
        val failures = mutableListOf<Throwable>()
        var cleanupUncertain = false
        for ((index, channels) in schedule.withIndex()) {
            val ledger = ledgers[index]
            ledger.data.put("allFixtureHashes", JSONObject(originalHashes))
            ledger.write()
            if (cleanupUncertain || ExportJobs.get(context).isBusy || SequenceRenderSession.isPoisoned()) {
                val blocked = IllegalStateException("Predeclared case not executed: previous owner did not settle; no unsafe retry.")
                ledger.data.put("execution", "not-run-owner-unsettled")
                ledger.finish(blocked)
                failures += blocked
                continue
            }
            ledger.data.put("status", "running").put("caseStartedElapsedMs", android.os.SystemClock.elapsedRealtime())
            ledger.write()
            android.util.Log.i("CortoStereoStability", "CASE_START index=$index channels=$channels ledger=${ledger.file.name}")
            val store = ProjectStore(context)
            additionalSources += project.sources
            store.delete(project.id)
            project = SequenceRenderFixtures.sequence(fixtures.getValue(channels)[0], fixtures.getValue(channels)[1])
            store.create(project)
            try {
                verifyClockedForegroundCase(channels, ledger)
                assertEquals(originalHashes, fixtures.values.flatten().associate {
                    it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
                })
            } catch (error: Throwable) {
                failures += error
                if (ledger.data.optString("status") == "passed") ledger.finish(error)
            } finally {
                try {
                    if (!ExportJobs.get(context).isBusy) {
                        scenario?.close()
                        scenario = null
                        if (::documentId.isInitialized) {
                            admin("fixture-cleanup")
                            releaseOwnedOutputGrant()
                        }
                        ledger.data.put("caseProviderCleanupVerified", true)
                        ledger.write()
                    }
                } catch (cleanup: Throwable) {
                    cleanupUncertain = true
                    failures += cleanup
                    ledger.data.put("caseCleanupFailure", ExportFailureDiagnostics.describe(cleanup))
                    ledger.finish(cleanup)
                }
            }
        }
        if (failures.isNotEmpty()) throw AssertionError(
            "Predeclared stereo stability had ${failures.size}/${schedule.size} failed/not-run cases; retain all receipts for run $runId.",
        ).also { aggregate -> failures.forEach(aggregate::addSuppressed) }
    }

    @Test
    fun actualForegroundStereoRejectsNonemptyDestinationWithDurableCauseAndNoComplete() {
        replaceWithChannels(2)
        val ledger = SequenceStereoQualificationLedger(UUID.randomUUID().toString(), 0, "stereo-nonempty-admission-failure", 2,
            SequenceStereoQualificationLedger.provenance())
        val originalHashes = project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        ledger.data.put("sourceHashesBefore", JSONArray(originalHashes))
        ledger.write()
        var failure: Throwable? = null
        try {
            val sentinel = byteArrayOf(7, 6, 5, 4)
            start(held = false, beforeStart = {
                requireNotNull(context.contentResolver.openOutputStream(destination, "w")).use { it.write(sentinel) }
            })
            scenario!!.moveToState(Lifecycle.State.CREATED)
            awaitWithLedger(ledger)
            val record = requireNotNull(owner.exportJobs.record.value)
            ledger.job(record)
            assertEquals(record, ExportJobStore(context).load().record)
            assertEquals(record.message, ExportJobState.FAILED, record.state)
            assertTrue(record.message, record.message.contains("ROOT: java.lang.IllegalArgumentException: Destination must be fresh and empty."))
            assertTrue(record.message, record.message.contains("stage=DESTINATION_ADMISSION"))
            assertNull(record.workspace)
            assertEquals(0, record.ownedDestinationFlags)
            assertFalse(SequenceRenderSession.isPinned(record.id))
            assertArrayEquals(sentinel, requireNotNull(context.contentResolver.openInputStream(destination)).use { it.readBytes() })
            assertEquals(originalHashes, project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
            project.sources.forEach { assertTrue(owner.media.access.hasReadGrant(Uri.parse(it.uri))) }
            ledger.data.put("unownedDestinationBytesPreserved", true).put("sourceHashesAfter", JSONArray(originalHashes))
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            finishClockedLedger(ledger, failure, originalHashes = project.sources.mapIndexed { index, source ->
                source.id to originalHashes[index]
            }.toMap())
        }
    }

    private fun replaceWithChannels(channels: Int) {
        val store = ProjectStore(context)
        val previous = project
        store.delete(previous.id)
        val media = ProjectMedia(store, MediaAccess(context))
        previous.sources.forEach { source ->
            val uri = Uri.parse(source.uri)
            if (uri !in previousGrants) media.releaseUnused(uri)
        }
        project = SequenceRenderFixtures.sequence(
            SequenceRenderFixtures.source(context, 1, channels = channels),
            SequenceRenderFixtures.source(context, 2, channels = channels),
        )
        store.create(project)
    }

    private fun verifyClockedForegroundCase(channels: Int, ledger: SequenceStereoQualificationLedger) {
        val hashes = project.sources.associate { it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        ledger.data.put("sourceHashesBefore", JSONObject(hashes))
        ledger.write()
        var failure: Throwable? = null
        try {
            assertFalse("The legacy native reproduction must not enter retime/mix PCM.", project.requiresPcmPreparation)
            start(held = false)
            scenario!!.moveToState(Lifecycle.State.CREATED)
            awaitWithLedger(ledger)
            val record = requireNotNull(owner.exportJobs.record.value)
            ledger.job(record)
            ledger.write()
            assertEquals(record, ExportJobStore(context).load().record)
            assertEquals(record.message, ExportJobState.COMPLETE, record.state)
            assertEquals(ExportMode.RENDER, record.approval.mode)
            assertNull(record.workspace)
            assertEquals(0, record.ownedDestinationFlags)
            assertFalse(SequenceRenderSession.isPinned(record.id))
            assertFalse(SequenceRenderSession.isPoisoned())
            val workspace = File(File(context.cacheDir, "sequence-render-v1"), record.id)
            assertFalse(workspace.exists())
            val evidence = SequenceRenderOracle.decode(context, destination, channels, assertFrames = { frames ->
                ledger.data.put("decodedVideoFrames", JSONArray(frames.map {
                    JSONObject().put("ptsUs", it.timeUs).put("source", it.source).put("sourceFrame", it.sourceFrame)
                }))
                ledger.write()
                SequenceRenderOracle.assertPrimaryFrames(frames)
                frames.forEachIndexed { index, frame ->
                    assertTrue("Strict CFR grid departed at frame $index: $frame",
                        kotlin.math.abs(frame.timeUs - index * 1_000_000L / 30) <= 1)
                }
            })
            assertEquals(51, evidence.frames.size)
            assertEquals(3 * channels, evidence.audioOffsetsUs.size)
            assertTrue(evidence.audioOffsetsUs.all { kotlin.math.abs(it) <= 50_000 })
            ledger.data.put("commonAvOffsetsUs", JSONArray(evidence.audioOffsetsUs))
            encodedClockReceipt(ledger)
            val after = project.sources.associate { it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            ledger.data.put("sourceHashesAfter", JSONObject(after)).put("workspaceCleanupVerified", true)
                .put("outputSha256", SequenceRenderFixtures.hash(context, destination))
            assertEquals(hashes, after)
            project.sources.forEach { assertTrue(owner.media.access.hasReadGrant(Uri.parse(it.uri))) }
        } catch (error: Throwable) {
            failure = error
            if (::owner.isInitialized) ledger.job(owner.exportJobs.record.value)
            throw error
        } finally {
            finishClockedLedger(ledger, failure, hashes)
        }
    }

    private fun finishClockedLedger(
        ledger: SequenceStereoQualificationLedger, failure: Throwable?, originalHashes: Map<String, String>,
    ) {
        var primary = failure
        try {
            if (::owner.isInitialized) ledger.job(owner.exportJobs.record.value)
            val after = project.sources.associate { it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            ledger.data.put("sourceHashesAfter", JSONObject(after)).put("sourceGrantsAfter", JSONArray(project.sources.map {
                JSONObject().put("sourceId", it.id).put("readGrant", MediaAccess(context).hasReadGrant(Uri.parse(it.uri)))
            }))
            assertEquals(originalHashes, after)
        } catch (check: Throwable) {
            if (primary == null) primary = check else primary.addSuppressed(check)
        }
        finishLedger(ledger, primary)
        if (failure == null && primary != null) throw primary
    }

    private fun encodedClockReceipt(ledger: SequenceStereoQualificationLedger) {
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(context, destination, null)
            val tracks = JSONArray()
            for (track in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(track)
                val mime = format.getString("mime")
                val pts = JSONArray()
                extractor.selectTrack(track)
                extractor.seekTo(0, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (extractor.sampleTrackIndex >= 0) {
                    check(pts.length() < 96) { "The unchanged 1.7-second fixture exceeded its declared 96-packet per-track ledger." }
                    pts.put(extractor.sampleTime)
                    if (!extractor.advance()) break
                }
                extractor.unselectTrack(track)
                val row = JSONObject().put("mime", mime).put("samplePtsUs", pts)
                    .put("durationUs", format.getLong("durationUs"))
                if (mime == "audio/mp4a-latm") row.put("sampleRate", format.getInteger("sample-rate"))
                    .put("channels", format.getInteger("channel-count"))
                tracks.put(row)
            }
            ledger.data.put("encodedTracks", tracks)
            ledger.write()
        } finally { extractor.release() }
    }

    private fun awaitWithLedger(ledger: SequenceStereoQualificationLedger) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 120_000
        var nextReceipt = 0L
        var receipts = 0
        while (owner.exportJobs.isBusy && android.os.SystemClock.elapsedRealtime() < deadline) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= nextReceipt && receipts < 120) {
                ledger.job(owner.exportJobs.record.value)
                ledger.data.put("liveReceiptCount", ++receipts)
                ledger.write()
                nextReceipt = now + 1_000
            }
            Thread.sleep(50)
        }
        ledger.job(owner.exportJobs.record.value)
        ledger.write()
        assertFalse("Rendered job did not settle within the unchanged 120-second test bound.", owner.exportJobs.isBusy)
    }

    private fun finishLedger(ledger: SequenceStereoQualificationLedger, failure: Throwable?) {
        try { ledger.finish(failure) } catch (save: Throwable) {
            if (failure == null) throw save else failure.addSuppressed(save)
        }
    }

    private fun releaseOwnedOutputGrant() {
        if (destination in previousGrants) return
        val held = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == destination } ?: return
        val flags = (if (held.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (held.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        if (flags != 0) context.contentResolver.releasePersistableUriPermission(destination, flags)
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
