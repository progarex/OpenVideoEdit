package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AssetLoader
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExoPlayerAssetLoader
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Explicit opt-in; observation changes scheduling, and an observed success is never a runtime fix. */
@RunWith(AndroidJUnit4::class)
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
class NormalRotationExportForensicTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun rotation270RecordsDecoderGlAndEncodedIdentitiesWithoutChangingTheApplication() {
        runProtocol("rotation270-off-timestamps-pixels-off-v1", listOf(
            SequenceVideoDiagnosticCase("control", 0, 270, SequenceVideoDiagnosticMode.OFF),
            SequenceVideoDiagnosticCase("control", 0, 270, SequenceVideoDiagnosticMode.TIMESTAMPS),
            SequenceVideoDiagnosticCase("control", 0, 270, SequenceVideoDiagnosticMode.PIXELS),
            SequenceVideoDiagnosticCase("control", 1, 270, SequenceVideoDiagnosticMode.OFF),
        ))
    }

    @Test fun predeclaredWarmupAndStressRotationsCompareTracingOffTimestampsAndPixels() {
        runProtocol(SequenceVideoDiagnosticProtocol.ID, SequenceVideoDiagnosticProtocol.cases())
    }

    private fun runProtocol(protocol: String, cases: List<SequenceVideoDiagnosticCase>) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit video forensic selector/arguments required.", args.getString("videoForensics") == "true")
        val inputHash = requireNotNull(args.getString("videoSourceInputsSha256"))
        require(inputHash.matches(Regex("[0-9a-fA-F]{64}"))) { "Bind the exact new host source-input manifest, not the old 285-input manifest." }
        val backend = requireNotNull(args.getString("videoBackendProfile"))
        require(backend.isNotBlank() && backend.length <= 160)
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val sources = mutableListOf<ProjectSource>()
        val root = File(context.filesDir, "normal-rotation-forensics/${UUID.randomUUID()}").apply { check(mkdirs()) }
        val results = JSONArray()
        val sourceReports = JSONArray()
        val manifest = JSONObject().put("protocol", protocol).put("status", "PREDECLARED")
            .put("sourceInputsSha256", inputHash).put("backendProfileDeclaredByHost", backend)
            .put("buildFingerprint", Build.FINGERPRINT).put("sdk", Build.VERSION.SDK_INT)
            .put("hardware", Build.HARDWARE).put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("applicationApks", apkHashes(context))
            .put("testApks", apkHashes(InstrumentationRegistry.getInstrumentation().context))
            .put("media3", "1.11.1").put("pipeline", "NORMAL_SDR_SURFACE; original Presentation; no speed/YUV sampler")
            .put("observationPolicy", "OFF is the unwrapped existing decoder/processor factory. TIMESTAMPS observes callbacks. " +
                "PIXELS additionally inserts first/last transparent GL effects with synchronous readback. Every enabled hook " +
                "can perturb timing; success under any observation is NOT a fix. First tap is post-Surface sampling, not raw decoder YUV.")
            .put("fixturePolicy", "Original rights-cleared synthetic SequenceRenderFixtures, generated once per angle; exact bytes reused for every paired run.")
            .put("load", JSONObject().put("parallelExports", 1).put("backgroundStressWorkers", 0)
                .put("interCaseSleepMs", 0).put("processRestarts", 0).put("regenerateSourcesBetweenCases", false)
                .put("perExportTimeoutMs", SequenceRenderLimits.SESSION_TIMEOUT_MS))
            .put("gates", JSONObject().put("frames", 51).put("frameToleranceUs", SequenceVideoDiagnosticProtocol.FRAME_TOLERANCE_US)
                .put("avToleranceUs", SequenceVideoDiagnosticProtocol.AV_TOLERANCE_US)
                .put("avGateStatus", "NOT_EXERCISED_VIDEO_ONLY; unchanged audio qualification belongs to the audio harness"))
            .put("budgets", JSONObject().put("rowsPerStagePerCase", 512).put("artifactBytes", SequenceVideoDiagnosticProtocol.ARTIFACT_BYTES)
                .put("singleFileBytes", SequenceVideoDiagnosticProtocol.FILE_BYTES).put("retainedInputTextures", 0))
            .put("declaredCases", JSONArray(cases.map(::caseJson))).put("sources", sourceReports).put("cases", results)
        val report = File(root, "manifest.json")
        writeJson(root, report, manifest)
        var terminal: Throwable? = null
        try {
            val plans = cases.map { it.rotation }.distinct().associateWith { rotation ->
                val pair = (1..2).map { source ->
                    SequenceRenderFixtures.source(context, source, rotation = rotation).also { original ->
                        sources += original
                        val uri = Uri.parse(original.uri)
                        val hash = SequenceRenderFixtures.hash(context, uri)
                        val retained = File(root, "source-$source-r$rotation.mp4")
                        retain(root, requireNotNull(context.contentResolver.openInputStream(uri)), retained)
                        assertEquals(hash, fileHash(retained))
                        sourceReports.put(JSONObject().put("sourceId", original.id).put("source", source)
                            .put("rotationDegrees", rotation).put("sha256", hash).put("snapshot", retained.name)
                            .put("independentlyDecodedFrames", sourceFrames(uri, source, rotation)))
                        writeJson(root, report, manifest)
                    }
                }
                val project = SequenceRenderFixtures.sequence(pair[0], pair[1])
                assertFalse(project.hasVisualEdits)
                assertFalse(project.hasRetime)
                SequenceRenderPlanner(context).plan(project, 0)
            }
            manifest.put("status", "RUNNING")
            writeJson(root, report, manifest)
            for ((index, case) in cases.withIndex()) {
                val result = caseJson(case).put("index", index).put("status", "STARTED")
                val summary = caseJson(case).put("index", index).put("status", "STARTED")
                results.put(summary)
                writeJson(root, report, manifest)
                try {
                    runCase(root, index, plans.getValue(case.rotation), case, result)
                } finally {
                    for (key in listOf("status", "failure", "ledgerArtifact", "encodedArtifact", "encodedSha256",
                        "encodedBytes", "elapsedMs", "sourcesUnchanged", "nativeOwnershipUncertain")) {
                        if (result.has(key)) summary.put(key, result.get(key))
                    }
                    writeJson(root, report, manifest)
                }
                check(!SequenceRenderSession.isPoisoned()) { "Native ownership uncertain; further cases forbidden." }
            }
            val failed = (0 until results.length()).map(results::getJSONObject).filter { it.getString("status") != "PASS" }
            manifest.put("status", when {
                failed.isEmpty() -> "NOT_REPRODUCED_WITH_OR_WITHOUT_OBSERVATION"
                failed.any { it.getString("mode") == "OFF" } -> "REPRODUCED_WITH_TRACING_OFF"
                failed.any { it.getString("mode") == "TIMESTAMPS" } -> "FAILURE_OBSERVED_WITH_TIMESTAMP_TRACING"
                else -> "FAILURE_OBSERVED_ONLY_UNDER_PIXEL_READBACK"
            })
            assertTrue("Fidelity failure retained at ${report.absolutePath}; status=${manifest.getString("status")}", failed.isEmpty())
        } catch (error: Throwable) {
            terminal = error
            if (manifest.getString("status") in setOf("PREDECLARED", "RUNNING")) manifest.put("status", "ABORTED_NOT_A_FIDELITY_RESULT")
            manifest.put("failure", error.toString().take(2048))
            throw error
        } finally {
            try {
                if (!SequenceRenderSession.isPoisoned()) {
                    for (source in sources) if (Uri.parse(source.uri) !in previous) MediaAccess(context).releaseRead(Uri.parse(source.uri))
                }
                manifest.put("nativeOwnershipUncertain", SequenceRenderSession.isPoisoned())
                writeJson(root, report, manifest)
                Log.i("CortoRotationForensic", "REPORT path=${report.absolutePath} status=${manifest.getString("status")}")
            } catch (cleanup: Throwable) {
                if (terminal == null) throw cleanup else terminal.addSuppressed(cleanup)
            }
        }
    }

    private fun runCase(
        root: File, index: Int, plan: SequenceRenderPlan, case: SequenceVideoDiagnosticCase, result: JSONObject,
    ) {
        val directory = File(root, "case-${index.toString().padStart(2, '0')}-${case.rotation}-${case.mode}")
            .apply { check(mkdirs()) }
        result.put("ledgerArtifact", "${directory.name}/ledger.json")
        val trace = SequenceVideoDiagnostic(case.mode)
        val hashes = plan.project.sources.associate { it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        result.put("planFingerprint", plan.fingerprint).put("sourceHashesBefore", JSONObject(hashes))
        val started = SystemClock.elapsedRealtime()
        var terminal: Throwable? = null
        try {
            encode(plan, trace) { stage ->
                val encoded = File(directory, "encoded.mp4")
                retain(root, stage.inputStream(), encoded)
                result.put("encodedSha256", fileHash(encoded)).put("encodedBytes", encoded.length())
                    .put("encodedArtifact", "${directory.name}/${encoded.name}")
                SequenceRenderOracle.decode(context, Uri.fromFile(encoded), 0, assertFrames = { frames ->
                    result.put("independentlyDecodedOutput", JSONArray(frames.map(::frameJson)))
                    writeJson(root, File(directory, "ledger.json"), result)
                    SequenceRenderOracle.assertPrimaryFrames(frames)
                    requireExactFrames(frames.map(::event))
                })
                val snapshot = trace.snapshot()
                if (case.mode == SequenceVideoDiagnosticMode.PIXELS) {
                    for (stageKind in listOf(SequenceVideoDiagnosticStage.SURFACE_SAMPLED_PIXELS,
                        SequenceVideoDiagnosticStage.PRE_ENCODER_PIXELS)) {
                        assertEquals("Pixel ledger truncated at $stageKind", 0L, snapshot.dropped.getValue(stageKind))
                        requireExactFrames(snapshot.rows.filter { it.event.stage == stageKind }.map { it.event })
                    }
                }
                if (case.mode != SequenceVideoDiagnosticMode.OFF) {
                    assertEquals(0L, snapshot.dropped.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASE))
                    assertEquals(0L, snapshot.dropped.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASED))
                    assertTrue(snapshot.counts.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASED) > 0)
                    assertTrue(snapshot.counts.getValue(SequenceVideoDiagnosticStage.INPUT_ADMISSION) > 0)
                    assertEquals(0L, snapshot.counts.getValue(SequenceVideoDiagnosticStage.PROBE_ERROR))
                }
            }
            result.put("status", "PASS")
        } catch (error: Throwable) {
            result.put("status", if (error is AssertionError) "FIDELITY_ASSERTION_FAILED" else "EXPORT_OR_DIAGNOSTIC_FAILED")
                .put("failure", error.toString().take(2048))
            if (error !is AssertionError) terminal = error
        } finally {
            try {
                val after = plan.project.sources.associate { it.id to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
                result.put("sourceHashesAfter", JSONObject(after)).put("sourcesUnchanged", hashes == after)
                assertEquals("Diagnostic must never modify fixture originals.", hashes, after)
            } catch (error: Throwable) {
                result.put("status", "SOURCE_PRESERVATION_FAILED").put("sourceFailure", error.toString())
                if (terminal == null) terminal = error else terminal.addSuppressed(error)
            }
            result.put("elapsedMs", SystemClock.elapsedRealtime() - started)
                .put("diagnostic", snapshotJson(trace.snapshot()))
                .put("nativeOwnershipUncertain", SequenceRenderSession.isPoisoned())
            writeJson(root, File(directory, "ledger.json"), result)
        }
        terminal?.let { throw it }
    }

    private fun encode(plan: SequenceRenderPlan, diagnostic: SequenceVideoDiagnostic, inspect: (File) -> Unit) {
        val workspace = RenderWorkspace(UUID.randomUUID().toString(), plan.project.sources.map { it.id })
        val files = RenderWorkspaceFiles(context, workspace)
        val pins = ExportJobStore(context)
        val pinId = "video-diagnostic-${workspace.jobId}"
        SequenceRenderSession.acquire().use { lease ->
            lease.withOwner {
                SequenceRenderSession.pin(workspace.jobId)
                var prepared: PreparedRenderSources? = null
                try {
                    pins.pinSourceUris(pinId, plan.project.sources.map { it.uri }.toSet())
                    val inputs = files.prepare(RenderApproval(plan, true), { false }).also { prepared = it }
                    val decoderIds = AtomicInteger()
                    val loader = AssetLoader.Factory { item, looper, listener, settings ->
                        val uri = requireNotNull(item.mediaItem.localConfiguration).uri
                        val sourceId = inputs.files.entries.single { Uri.fromFile(it.value) == uri }.key
                        val delegate = SequenceDecoderFactory(context)
                        val decoderFactory = if (diagnostic.mode == SequenceVideoDiagnosticMode.OFF) delegate else
                            object : Codec.DecoderFactory {
                                override fun createForAudioDecoding(format: Format, logSessionId: LogSessionId?): Codec =
                                    delegate.createForAudioDecoding(format, logSessionId)
                                override fun createForVideoDecoding(
                                    format: Format, outputSurface: Surface, requestSdrToneMapping: Boolean, logSessionId: LogSessionId?,
                                ): Codec = sequenceObserveVideoDecoder(
                                    delegate.createForVideoDecoding(format, outputSurface, requestSdrToneMapping, logSessionId),
                                    sourceId, decoderIds.getAndIncrement(), diagnostic)
                            }
                        ExoPlayerAssetLoader.Factory(context, decoderFactory, Clock.DEFAULT,
                            sequenceLocalMediaSourceFactory(inputs, plan), null, null, sequenceLoadControl())
                            .createAssetLoader(item, looper, listener, settings)
                    }
                    SequenceEngineThread("CortoRotationForensic").use { engine ->
                        val done = CountDownLatch(1)
                        val failure = AtomicReference<Throwable?>()
                        var transformer: Transformer? = null
                        try {
                            engine.call {
                                transformer = Transformer.Builder(context).setLooper(engine.looper)
                                    .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                                    .setPortraitEncodingEnabled(true)
                                    .experimentalSetTrimOptimizationEnabled(false).experimentalSetMaxFramesInEncoder(1)
                                    .setVideoFrameProcessorFactory(sequenceVideoDiagnosticProcessorFactory(plan, diagnostic))
                                    .setEncoderFactory(StrictSequenceEncoderFactory(context, plan.outputAudioChannels, plan.profile))
                                    .setMuxerFactory(SequenceCappedMuxerFactory(files, plan)).setAssetLoaderFactory(loader)
                                    .addListener(object : Transformer.Listener {
                                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                            failure.compareAndSet(null, exportException); done.countDown()
                                        }
                                        override fun onFallbackApplied(
                                            composition: Composition,
                                            originalTransformationRequest: androidx.media3.transformer.TransformationRequest,
                                            fallbackTransformationRequest: androidx.media3.transformer.TransformationRequest,
                                        ) {
                                            failure.compareAndSet(null, AssertionError("Forensic export requested fallback."))
                                            transformer?.cancel(); done.countDown()
                                        }
                                    }).build()
                                transformer!!.start(sequenceComposition(plan, inputs), files.stage.absolutePath)
                            }
                            engine.await(done) { false }
                            failure.get()?.let { throw it }
                        } finally {
                            engine.call { transformer?.cancel() }
                        }
                    }
                    inspect(files.stage)
                } finally {
                    if (SequenceRenderSession.isPoisoned()) {
                        prepared?.let { synchronized(retainedNativeInputs) { retainedNativeInputs += it } }
                    } else {
                        prepared?.close()
                        check(!SequenceRenderSession.isPoisoned()) { "Native/input release was not acknowledged; source leases remain pinned." }
                        pins.unpinSources(pinId)
                        SequenceRenderSession.unpin(workspace.jobId)
                        check(!SequenceRenderSession.isPinned(workspace.jobId)) { "Native workspace owner remains live; cleanup is forbidden." }
                        Media3SequenceRenderer(context).cleanup(workspace)
                    }
                }
            }
        }
    }

    private fun sourceFrames(uri: Uri, source: Int, rotation: Int): JSONArray {
        val extractor = MediaExtractor()
        val rows = JSONArray()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val format = extractor.getTrackFormat(track)
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            extractor.selectTrack(track)
            decodeSamples(extractor, format) { codec, index, info ->
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val plane = image.planes[0]
                    val bytes = plane.buffer
                    val base = bytes.position()
                    val crop = image.cropRect
                    fun luma(nx: Int, ny: Int): Int {
                        val (x, y) = when (rotation) {
                            0 -> nx to ny
                            90 -> ny to height - 1 - nx
                            180 -> width - 1 - nx to height - 1 - ny
                            270 -> width - 1 - ny to nx
                            else -> error("Unqualified fixture rotation.")
                        }
                        return bytes.get(base + (crop.top + y) * plane.rowStride + (crop.left + x) * plane.pixelStride).toInt() and 255
                    }
                    var bits = 0
                    for (bit in 0 until 10) if (luma(178 + bit * 100, 312) > 120) bits = bits or (1 shl bit)
                    val observed = ObservedSequenceFrame(info.presentationTimeUs, bits ushr 8, bits and 255, luma(640, 570) > 180)
                    assertEquals(source, observed.source)
                    assertEquals(rows.length(), observed.sourceFrame)
                    assertTrue(abs(info.presentationTimeUs - rows.length() * 1_000_000L / 30) <= 1)
                    check(rows.length() < 120)
                    rows.put(frameJson(observed))
                } finally {
                    image.close()
                }
            }
            assertEquals(120, rows.length())
        } finally {
            extractor.release()
        }
        return rows
    }

    private fun requireExactFrames(frames: List<SequenceVideoDiagnosticEvent>) {
        val errors = SequenceVideoDiagnosticProtocol.primaryFrameErrors(frames)
        assertTrue("Unchanged identity / +/-1us frame gate: ${errors.joinToString()}", errors.isEmpty())
    }

    private fun event(frame: ObservedSequenceFrame) = SequenceVideoDiagnosticEvent(
        SequenceVideoDiagnosticStage.PRE_ENCODER_PIXELS, timeUs = frame.timeUs, source = frame.source,
        sourceFrame = frame.sourceFrame, flash = frame.flash)

    private fun frameJson(frame: ObservedSequenceFrame): JSONObject = JSONObject().put("timeUs", frame.timeUs)
        .put("source", frame.source).put("sourceFrame", frame.sourceFrame).put("flash", frame.flash)

    private fun caseJson(case: SequenceVideoDiagnosticCase): JSONObject = JSONObject().put("phase", case.phase)
        .put("round", case.round).put("rotationDegrees", case.rotation).put("mode", case.mode.name)

    private fun snapshotJson(snapshot: SequenceVideoDiagnosticSnapshot): JSONObject = JSONObject()
        .put("counts", JSONObject(snapshot.counts.mapKeys { it.key.name }))
        .put("dropped", JSONObject(snapshot.dropped.mapKeys { it.key.name }))
        .put("rows", JSONArray(snapshot.rows.map { row ->
            val e = row.event
            JSONObject().put("sequence", row.sequence).put("elapsedNs", row.elapsedNs).put("threadId", row.threadId)
                .put("stage", e.stage.name).put("timeUs", e.timeUs ?: JSONObject.NULL)
                .put("requestedTimeUs", e.requestedTimeUs ?: JSONObject.NULL).put("sourceId", e.sourceId ?: JSONObject.NULL)
                .put("stream", e.stream ?: JSONObject.NULL).put("source", e.source ?: JSONObject.NULL)
                .put("sourceFrame", e.sourceFrame ?: JSONObject.NULL).put("flash", e.flash ?: JSONObject.NULL)
                .put("render", e.render ?: JSONObject.NULL).put("pendingFrames", e.pendingFrames ?: JSONObject.NULL)
                .put("accepted", e.accepted ?: JSONObject.NULL).put("note", e.note ?: JSONObject.NULL)
        }))

    private fun apkHashes(apkContext: Context): JSONArray = JSONArray(
        (listOf(apkContext.applicationInfo.sourceDir) + apkContext.applicationInfo.splitSourceDirs.orEmpty()).map {
            val file = File(it)
            JSONObject().put("name", file.name).put("bytes", file.length()).put("sha256", fileHash(file))
        })

    private fun fileHash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun retain(root: File, input: InputStream, output: File) {
        input.use { source ->
            check(!output.exists())
            val remaining = SequenceVideoDiagnosticProtocol.ARTIFACT_BYTES - root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val limit = minOf(remaining, SequenceVideoDiagnosticProtocol.FILE_BYTES)
            var written = 0L
            output.outputStream().use { destination ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    check(written + count <= limit) { "Diagnostic artifact budget reached; no renderer cap changed." }
                    destination.write(buffer, 0, count)
                    written += count
                }
                destination.fd.sync()
            }
        }
    }

    private fun writeJson(root: File, file: File, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        check(bytes.size <= SequenceVideoDiagnosticProtocol.FILE_BYTES)
        val existing = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        check(existing + bytes.size <= SequenceVideoDiagnosticProtocol.ARTIFACT_BYTES) { "Diagnostic report budget reached." }
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    companion object {
        private val retainedNativeInputs = mutableListOf<PreparedRenderSources>()
    }
}
