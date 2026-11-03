package org.libreframe.app

import android.content.ContextWrapper
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class MusicExportAcceptanceTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private val workspaces = mutableListOf<RenderWorkspace>()
    private val granted = mutableListOf<ProjectSource>()
    private var previousGrants = emptySet<Uri>()

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        previousGrants = base.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        root = File(base.cacheDir, "music-acceptance-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }

    @After fun tearDown() {
        workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
        assertTrue(root.deleteRecursively())
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val media = ProjectMedia(ProjectStore(base), MediaAccess(base))
        granted.map { Uri.parse(it.uri) }.distinct().filter { it !in previousGrants }.forEach { media.releaseUnused(it) }
    }

    @Test fun simultaneousSourceMusicTitleAba51MatchesIndependentPcmAndDecodedMarkers() {
        val ledger = JSONObject().put("status", "running")
            .put("codecGainFadeToleranceDb", CODEC_DB_TOLERANCE)
            .put("markerPlacementToleranceUs", 33_334).put("commonAvToleranceUs", 50_000)
            .put("videoPtsToleranceUs", 1).put("audioSampleRate", RATE)
            .put("onsetWindowFrames", 384).put("onsetHopFrames", 48).put("onsetThresholdFraction", .20)
            .put("javaHeapLimitBytes", Runtime.getRuntime().maxMemory())
            .put("alignmentPolicy", "native container presentation edit only; no alignment search or sample shift")
        try {
            val a = SequenceRenderFixtures.source(context, 1, channels = 1).also(granted::add)
            val b = SequenceRenderFixtures.source(context, 2, channels = 1).also(granted::add)
            val music = MusicAudioFixtures.acceptanceSource(context).also(granted::add)
            val original = SequenceRenderFixtures.sequence(a, b)
            val gains = intArrayOf(-6000, -9000, -3000)
            val track = MusicTrack(id(), music.id, 0, 1_350_000, 350_000, -6000, 600_000, 300_000)
            val title = StaticTitle(id(), "HH", 100_000, 1_600_000, fontSize = .08,
                alignment = TitleAlignment.START, box = TitleBox(.1, .1, .35, .15))
            val project = original.withTitle(TitleChange(title, CanvasVisual())).withAudio(AudioChange(
                original.sequence.clips.mapIndexed { index, clip -> clip.id to ClipAudio(false, gains[index]) }.toMap(),
                MusicEdit.Put(music, track)))
            val hashes = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            ledger.put("sourceHashesBefore", JSONObject(hashes)).put("project", AudioProjectJson.encodeObject(project))
            val oracle = buildIndependentOracle(project, original, title, track, gains, a, b)
            ledger.put("former990HzFixtureDiscriminator", oracle.formerFixture)
                .put("independentPcmSha256", oracle.pcmSha256).put("oracleMemory", oracle.memory)
                .put("productionPlanningStarted", true)
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            val audioProof = requireNotNull(plan.audioMixProof)
            assertEquals(51, plan.schedule.frameCount)
            assertEquals(2, plan.outputAudioChannels)
            assertEquals("Native mix must match the independent PCM oracle before lossy encoding.",
                oracle.pcmSha256, audioProof.analysis.pcmSha256)
            ledger.put("planFingerprint", plan.fingerprint).put("audioProof", AudioProofJson.encode(audioProof))
            val output = render(plan)
            ledger.put("outputBytes", output.length()).put("outputSha256", MusicAcceptanceLedger.hash(output))
            val titlePoint = StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
                assertTrue(raster.proof.inkLeft > 96 && raster.proof.inkRight < 1184 &&
                    raster.proof.inkTop > 64 && raster.proof.inkBottom < 240)
                opaquePoint(raster.bitmap)
            }
            val video = JSONArray()
            ledger.put("video", video)
            decodeVideo(output, plan, 2, titlePoint, video)
            val audio = decodeAudio(output, 81_600, ledger)
            val markerRows = JSONArray()
            ledger.put("markers", markerRows)
            for (marker in oracle.markers) {
                val observed = onsetAtThreshold(audio, marker.channel, marker.hz, marker.nominalUs, marker.threshold)
                    ?: throw AssertionError("Missing decoded ${marker.hz} Hz marker near ${marker.nominalUs} us.")
                val placement = observed - marker.expectedUs
                val frameIndex = ((marker.nominalUs * 30 + 500_000) / 1_000_000).toInt()
                val videoTime = plan.schedule.frame(frameIndex).projectTimeUs
                val av = observed - videoTime
                markerRows.put(JSONObject().put("name", marker.name).put("channel", marker.channel).put("frequencyHz", marker.hz)
                    .put("nominalUs", marker.nominalUs).put("independentComponentUs", marker.componentUs)
                    .put("independentExpectedUs", marker.expectedUs).put("independentSourceOnlyUs", marker.sourceOnlyUs ?: JSONObject.NULL)
                    .put("independentDetectionThreshold", marker.threshold)
                    .put("decodedUs", observed).put("placementOffsetUs", placement)
                    .put("videoFrameIndex", frameIndex).put("videoFrameUs", videoTime).put("commonAvOffsetUs", av))
                assertTrue("${marker.name}: fixture marker is ambiguous before output encoding.", abs(marker.expectedUs - marker.componentUs) <= 1000)
                if (marker.name.startsWith("music-")) assertNull("${marker.name}: source sound alone falsely identifies music.", marker.sourceOnlyUs)
                assertTrue("${marker.name}: placement offset $placement us exceeds one frame.", abs(placement) <= 33_334)
                assertTrue("${marker.name}: common A/V offset $av us exceeds 50 ms.", abs(av) <= 50_000)
            }
            val windowRows = JSONArray()
            ledger.put("gainFadeWindows", windowRows)
            for (window in oracle.windows) {
                val actual = amplitude(audio, window.channel, window.hz, window.startUs, window.endUs)
                val expectedDb = 20 * log10(window.expectedAmplitude / window.baselineAmplitude)
                val observedDb = 20 * log10(actual / window.baselineAmplitude)
                val errorDb = observedDb - expectedDb
                windowRows.put(JSONObject().put("name", window.name).put("channel", window.channel)
                    .put("frequencyHz", window.hz).put("startUs", window.startUs).put("endUs", window.endUs)
                    .put("requestedPlateauGainDb", window.requestedDb ?: JSONObject.NULL)
                    .put("independentCarrierAmplitude", window.baselineAmplitude).put("independentMixedAmplitude", window.expectedAmplitude)
                    .put("decodedAmplitude", actual).put("independentEffectiveGainDb", expectedDb)
                    .put("decodedEffectiveGainDb", observedDb).put("codecErrorDb", errorDb))
                assertTrue("${window.name}: decoded codec gain/fade error $errorDb dB exceeds fixed $CODEC_DB_TOLERANCE dB.",
                    errorDb.isFinite() && abs(errorDb) <= CODEC_DB_TOLERANCE)
            }
            val after = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            ledger.put("sourceHashesAfter", JSONObject(after))
            assertEquals(hashes, after)
            workspaces.forEach { workspace ->
                Media3SequenceRenderer(context).cleanup(workspace)
                assertFalse(RenderWorkspaceFiles(context, workspace).directory.exists())
            }
            ledger.put("durationUs", plan.schedule.durationUs).put("workspaceCleanupVerified", true).put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("simultaneous-aba51-title", ledger) }
    }

    @Test fun actualAllMutedWithoutMusicExportsVideoOnlyAndRetainsEveryVideoIdentity() {
        val ledger = JSONObject().put("status", "running")
        try {
            val a = SequenceRenderFixtures.source(context, 1, channels = 1).also(granted::add)
            val b = SequenceRenderFixtures.source(context, 2, channels = 1).also(granted::add)
            val original = SequenceRenderFixtures.sequence(a, b)
            val project = original.withAudio(AudioChange(original.sequence.clips.associate { it.id to ClipAudio(true, 0) }))
            val before = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            assertEquals(0, plan.outputAudioChannels)
            val output = render(plan)
            val video = JSONArray()
            ledger.put("video", video)
            decodeVideo(output, plan, 0, null, video)
            ledger.put("outputBytes", output.length())
                .put("outputSha256", MusicAcceptanceLedger.hash(output)).put("durationUs", plan.schedule.durationUs)
                .put("audioTrackCount", 0).put("sourceHashesBefore", JSONObject(before))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(output.path)
                assertEquals(1, extractor.trackCount)
                assertEquals(0, (0 until extractor.trackCount).count {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                })
            } finally { extractor.release() }
            val after = project.sources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            ledger.put("sourceHashesAfter", JSONObject(after))
            assertEquals(before, after)
            workspaces.forEach { workspace ->
                Media3SequenceRenderer(context).cleanup(workspace)
                assertFalse(RenderWorkspaceFiles(context, workspace).directory.exists())
            }
            ledger.put("workspaceCleanupVerified", true).put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("all-muted-no-audio", ledger) }
    }

    @Test fun legacySourceAacKeepsDecodedHeadAndTailWithCompletePreroll() {
        val ledger = JSONObject().put("status", "running").put("codecGainToleranceDb", CODEC_DB_TOLERANCE)
            .put("alignmentPolicy", "fresh extraction preserves every preroll access unit; original metadata and PTS unchanged")
        try {
            val source = SequenceRenderFixtures.source(context, 1, channels = 1).also(granted::add)
            val oracle = buildLegacyOracle(source)
            val before = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
            val project = EditProject.singleSource(id(), "Legacy AAC head and tail", source.uri, source.displayName,
                source.durationUs, 333_333, 1_433_333, 1, 1)
            assertFalse(project.hasAudioEdits)
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            assertNull(plan.audioMixProof)
            val output = render(plan)
            val decoded = decodeAudio(output, 52_800, ledger, expectedDurationUs = 1_100_000, expectedChannels = 1)
            ledger.put("formerHeadFixture", JSONObject().put("sourceTrimStartUs", 300_000)
                .put("windowStartUs", 25_000).put("windowEndUs", 40_000)
                .put("independentAmplitude", oracle.formerHeadAmplitude))
                .put("sourceTrimStartUs", 333_333).put("sourceTrimEndUs", 1_433_333).put("sourceStartPcmFrame", 16_000)
                .put("firstIndependentSampleAbove1500Us", oracle.firstNonzeroUs)
                .put("retainedIndependentPcmBytesDuringProduction", 0)
            val windows = JSONArray()
            ledger.put("headTailWindows", windows)
            for (window in oracle.windows) {
                val actual = amplitude(decoded, 0, 550, window.startUs, window.endUs)
                assertTrue("${window.name}: the independent source must really be audible.", window.expectedAmplitude > .01)
                val delta = 20 * log10(actual / window.expectedAmplitude)
                windows.put(JSONObject().put("name", window.name).put("startUs", window.startUs).put("endUs", window.endUs)
                    .put("independentAmplitude", window.expectedAmplitude).put("decodedAmplitude", actual).put("codecErrorDb", delta))
                assertTrue("${window.name}: native decoded gain differs by $delta dB.", delta.isFinite() && abs(delta) <= CODEC_DB_TOLERANCE)
            }
            assertEquals(before, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
            workspaces.forEach { workspace ->
                Media3SequenceRenderer(context).cleanup(workspace)
                assertFalse(RenderWorkspaceFiles(context, workspace).directory.exists())
            }
            ledger.put("sourceHashBefore", before).put("sourceHashAfter", before)
                .put("durationUs", 1_100_000).put("expectedFrames", 52_800)
                .put("outputSha256", MusicAcceptanceLedger.hash(output)).put("outputBytes", output.length())
                .put("legacySourceAudioComposition", true).put("workspaceCleanupVerified", true).put("status", "passed")
        } catch (error: Throwable) {
            ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
            throw error
        } finally { MusicAcceptanceLedger.write("legacy-aac-head-tail", ledger) }
    }

    private data class ExpectedMarker(
        val name: String, val channel: Int, val hz: Int, val nominalUs: Long,
        val componentUs: Long, val expectedUs: Long, val sourceOnlyUs: Long?, val threshold: Double,
    )
    private data class ExpectedWindow(
        val name: String, val channel: Int, val hz: Int, val startUs: Long, val endUs: Long,
        val requestedDb: Double?, val baselineAmplitude: Double, val expectedAmplitude: Double,
    )
    private data class OracleReceipt(
        val pcmSha256: String, val markers: List<ExpectedMarker>, val windows: List<ExpectedWindow>,
        val formerFixture: JSONObject, val memory: JSONObject,
    )
    private data class LegacyReceipt(val formerHeadAmplitude: Double, val firstNonzeroUs: Long, val windows: List<ExpectedWindow>)
    private fun buildLegacyOracle(source: ProjectSource): LegacyReceipt {
        val input = MusicAudioFixtures.decode(context, source)
        val expected = PcmSignal { frame, _ -> input[16_000 + frame] / 32768.0 }
        val oldHead = PcmSignal { frame, _ -> input[14_400 + frame] / 32768.0 }
        val windows = listOf(
            "nonzero-head-inside-formerly-dropped-2048-frames" to (25_000L to 40_000L),
            "steady-head-regression" to (60_000L to 100_000L),
            "nonzero-tail-through-final-source-range" to (1_060_000L to 1_090_000L),
        ).map { (name, range) ->
            val value = amplitude(expected, 0, 550, range.first, range.second)
            assertTrue("$name: the independent source must really be audible.", value > .01)
            ExpectedWindow(name, 0, 550, range.first, range.second, 0.0, value, value)
        }
        val first = (0 until 52_800).first { abs(expected.sample(it, 0)) >= 1500.0 / 32768 } * 1_000_000L / RATE
        return LegacyReceipt(amplitude(oldHead, 0, 550, 25_000, 40_000), first, windows)
    }
    private fun buildIndependentOracle(
        project: EditProject, original: EditProject, title: StaticTitle, track: MusicTrack, gains: IntArray,
        a: ProjectSource, b: ProjectSource,
    ): OracleReceipt {
        val inputs = project.sources.associate { it.id to MusicAudioFixtures.decode(context, it) }
        val reference = independentMix(project, inputs)
        val former = formerFixtureDiscriminator(original, title, track, gains, a, b, inputs)
        val markers = listOf(
            Marker("source-A-first", 1, 550, 200_000, reference.sourceScaled),
            Marker("source-B", 1, 660, 800_000, reference.sourceScaled),
            Marker("source-A-last", 1, 550, 1_500_000, reference.sourceScaled),
            Marker("music-left-first", 0, 2350, 550_000, reference.musicScaled),
            Marker("music-left-last", 0, 2350, 1_250_000, reference.musicScaled),
            Marker("music-right-first", 1, 3125, 800_000, reference.musicScaled),
            Marker("music-right-last", 1, 3125, 1_550_000, reference.musicScaled),
        ).map { marker ->
            val threshold = markerThreshold(marker.reference, marker.channel, marker.hz, marker.nominalUs)
            val component = requireNotNull(onsetAtThreshold(marker.reference, marker.channel, marker.hz, marker.nominalUs, threshold))
            val mixed = requireNotNull(onsetAtThreshold(reference.quantized, marker.channel, marker.hz, marker.nominalUs, threshold))
            val sourceOnly = if (marker.name.startsWith("music-"))
                onsetAtThreshold(reference.sourceScaled, marker.channel, marker.hz, marker.nominalUs, threshold) else null
            assertTrue("${marker.name}: fixture marker is ambiguous before output encoding.", abs(mixed - component) <= 1000)
            if (marker.name.startsWith("music-")) assertNull("${marker.name}: source sound alone falsely identifies music.", sourceOnly)
            ExpectedMarker(marker.name, marker.channel, marker.hz, marker.nominalUs, component, mixed, sourceOnly, threshold)
        }
        val windows = listOf(
            Window("source-A-gain", 1, 550, 270_000, 310_000, reference.sourceBase, -6.0),
            Window("source-B-gain-simultaneous-music", 1, 660, 870_000, 910_000, reference.sourceBase, -9.0),
            Window("source-A-last-gain", 1, 550, 1_570_000, 1_610_000, reference.sourceBase, -3.0),
            Window("music-plateau", 0, 2350, 1_330_000, 1_370_000, reference.musicBase, -6.0),
            Window("music-fade-in-early", 0, 2350, 620_000, 650_000, reference.musicBase, null),
            Window("music-fade-in-late", 0, 2350, 680_000, 710_000, reference.musicBase, null),
            Window("music-fade-out-early", 1, 3125, 1_620_000, 1_650_000, reference.musicBase, null),
            Window("music-fade-out-late", 1, 3125, 1_660_000, 1_690_000, reference.musicBase, null),
        ).map { window ->
            val baseline = amplitude(window.base, window.channel, window.hz, window.startUs, window.endUs)
            assertTrue("${window.name}: independent carrier is missing.", baseline > .0001)
            ExpectedWindow(window.name, window.channel, window.hz, window.startUs, window.endUs, window.requestedDb,
                baseline, amplitude(reference.quantized, window.channel, window.hz, window.startUs, window.endUs))
        }
        val memory = JSONObject().put("componentStorage", "lazy independent PCM16 source views in oracle helper only")
            .put("inputPcmBytesWhileBuilding", inputs.values.sumOf { it.size.toLong() * 2 })
            .put("quantizedMixPcmBytesWhileBuilding", 81_600 * 2 * 2).put("hashBlockBytes", 4096 * 2 * 2)
            .put("retainedInputPcmBytesDuringProduction", 0).put("retainedReferencePcmBytesDuringProduction", 0)
            .put("decodedResultPcmBytesAfterProduction", 81_600 * 2 * 2).put("fullLengthDoubleArrays", 0)
            .put("returnedOraclePayload", "hash, seven scalar marker expectations, eight scalar window expectations, JSON diagnostics")
        return OracleReceipt(reference.pcmSha256, markers, windows, former, memory)
    }

    private fun interface PcmSignal { fun sample(frame: Int, channel: Int): Double }
    private class QuantizedSignal(private val samples: ShortArray, private val channels: Int = 2) : PcmSignal {
        override fun sample(frame: Int, channel: Int): Double =
            samples[frame * channels + (if (channels == 1) 0 else channel)] / 32768.0
    }
    private data class Reference(
        val pcmSha256: String, val quantized: PcmSignal,
        val sourceBase: PcmSignal, val musicBase: PcmSignal,
        val sourceScaled: PcmSignal, val musicScaled: PcmSignal,
    )
    private data class SourceSpan(val first: Int, val end: Int, val sourceFirst: Int, val gain: Double, val pcm: ShortArray)
    private fun independentMix(project: EditProject, inputs: Map<String, ShortArray>): Reference {
        val count = 81_600
        fun ceil(us: Long): Int = ((us * 48_000 + 999_999) / 1_000_000).toInt()
        val spans = project.sequence.clips.map {
            SourceSpan(ceil(it.projectStartUs), ceil(it.projectEndUs), ceil(it.sourceStartUs),
                StrictMath.pow(10.0, it.audio.gainMilliDb / 20_000.0), inputs.getValue(it.sourceId))
        }
        fun source(frame: Int): SourceSpan {
            var index = 0
            while (index < spans.size) {
                val span = spans[index++]
                if (frame >= span.first && frame < span.end) return span
            }
            throw AssertionError("Independent source mapping is missing at frame $frame.")
        }
        val sourceBase = PcmSignal { frame, _ ->
            val span = source(frame)
            span.pcm[span.sourceFirst + frame - span.first] / 32768.0
        }
        val sourceScaled = PcmSignal { frame, _ ->
            val span = source(frame)
            (span.pcm[span.sourceFirst + frame - span.first] / 32768.0) * span.gain
        }
        val music = requireNotNull(project.sequence.musicTrack)
        val musicFirst = ceil(music.projectStartUs)
        val musicSourceFirst = ceil(music.sourceStartUs)
        val musicCount = ceil(music.sourceEndUs) - ceil(music.sourceStartUs)
        val inFrames = ceil(music.fadeInUs)
        val outFrames = ceil(music.fadeOutUs)
        val musicGain = StrictMath.pow(10.0, music.gainMilliDb / 20_000.0)
        val musicPcm = inputs.getValue(music.sourceId)
        val musicBase = PcmSignal { frame, channel ->
            val local = frame - musicFirst
            if (local in 0 until musicCount) musicPcm[(musicSourceFirst + local) * 2 + channel] / 32768.0 else 0.0
        }
        val musicScaled = PcmSignal { frame, channel ->
            val local = frame - musicFirst
            val envelope = when {
                local !in 0 until musicCount -> 0.0
                local < inFrames -> local.toDouble() / (inFrames - 1)
                local >= musicCount - outFrames -> (musicCount - 1 - local).toDouble() / (outFrames - 1)
                else -> 1.0
            }
            musicBase.sample(frame, channel) * (musicGain * envelope)
        }
        val quantized = ShortArray(count * 2)
        val block = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val digest = MessageDigest.getInstance("SHA-256")
        for (frame in 0 until count) {
            for (channel in 0..1) {
                val index = frame * 2 + channel
                val sample = sourceScaled.sample(frame, channel) + musicScaled.sample(frame, channel)
                if (sample !in -1.0..(32767.0 / 32768))
                    fail("Independent oracle clips at frame=$frame channel=$channel.")
                val value = StrictMath.rint(sample * 32768).toInt()
                quantized[index] = value.toShort()
                block.putShort(value.toShort())
                if (!block.hasRemaining()) { block.flip(); digest.update(block); block.clear() }
            }
        }
        block.flip(); digest.update(block)
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        return Reference(hash, QuantizedSignal(quantized), sourceBase, musicBase, sourceScaled, musicScaled)
    }

    private fun formerFixtureDiscriminator(
        original: EditProject, title: StaticTitle, track: MusicTrack, gains: IntArray,
        a: ProjectSource, b: ProjectSource, inputs: Map<String, ShortArray>,
    ): JSONObject {
        val oldMusic = MusicAudioFixtures.source(context, 2).also(granted::add)
        val oldTrack = track.copy(sourceId = oldMusic.id, fadeOutUs = 400_000)
        val oldProject = original.withTitle(TitleChange(title, CanvasVisual())).withAudio(AudioChange(
            original.sequence.clips.mapIndexed { index, clip -> clip.id to ClipAudio(false, gains[index]) }.toMap(),
            MusicEdit.Put(oldMusic, oldTrack)))
        val oldReference = independentMix(oldProject, mapOf(a.id to inputs.getValue(a.id),
            b.id to inputs.getValue(b.id), oldMusic.id to MusicAudioFixtures.decode(context, oldMusic)))
        return JSONObject().put("independentMusicComponentOnsetUs", onset(oldReference.musicScaled, 1, 990, 1_550_000))
            .put("independentCompleteMixOnsetUs", onsetOrNull(oldReference.quantized, 1, 990, 1_550_000, oldReference.musicScaled) ?: JSONObject.NULL)
            .put("independentSourceOnlyOnsetUs", onsetOrNull(oldReference.sourceScaled, 1, 990, 1_550_000, oldReference.musicScaled) ?: JSONObject.NULL)
            .put("newMusicLeftHz", 2350).put("newMusicRightHz", 3125)
            .put("newFixturePolicy", "distinct carriers; full mixed/component onset agreement and source-only rejection required")
    }

    private fun decodeVideo(
        output: File, plan: SequenceRenderPlan, audioChannels: Int, titlePoint: Pair<Int, Int>?, rows: JSONArray,
    ): JSONArray {
        val extractor = MediaExtractor()
        val frames = mutableListOf<ObservedSequenceFrame>()
        try {
            extractor.setDataSource(output.path)
            assertEquals(if (audioChannels == 0) 1 else 2, extractor.trackCount)
            val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc" }
            val format = extractor.getTrackFormat(track)
            assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH)); assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - 1_700_000) <= 1)
            extractor.selectTrack(track)
            val count = decodeSamples(extractor, format) { codec, index, info ->
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val plane = image.planes[0]; val crop = image.cropRect
                    val base = plane.buffer.position()
                    fun y(x: Int, y: Int): Int = plane.buffer.get(base + (crop.top + y) * plane.rowStride +
                        (crop.left + x) * plane.pixelStride).toInt() and 255
                    listOf(30, 80, 170, 230).zip(listOf(y(48, 32), y(1232, 32), y(1232, 688), y(48, 688))).forEach {
                        assertTrue("Decoded source orientation/color patch differs.", abs(it.first - it.second) <= 10)
                    }
                    var bits = 0
                    for (bit in 0 until 10) if (y(178 + bit * 100, 312) > 120) bits = bits or (1 shl bit)
                    val observed = ObservedSequenceFrame(info.presentationTimeUs, bits ushr 8, bits and 255, y(640, 570) > 180)
                    val frame = frames.size
                    assertTrue(frame < 51)
                    assertTrue(abs(info.presentationTimeUs - plan.schedule.frame(frame).projectTimeUs) <= 1)
                    val row = JSONObject().put("frame", frame).put("ptsUs", info.presentationTimeUs)
                        .put("source", observed.source).put("sourceFrame", observed.sourceFrame).put("flash", observed.flash)
                    titlePoint?.let {
                        val visible = info.presentationTimeUs >= 100_000 && info.presentationTimeUs < 1_600_000
                        val luma = y(it.first, it.second)
                        row.put("titleVisible", visible).put("titleY", luma)
                        assertTrue("Title visibility changed at frame $frame.", abs(luma - if (visible) 235 else 110) <= 10)
                    }
                    rows.put(row); frames += observed
                } finally { image.close() }
            }
            assertEquals(51, count)
            SequenceRenderOracle.assertPrimaryFrames(frames)
            return rows
        } finally { extractor.release() }
    }

    private fun decodeAudio(
        output: File, frames: Int, ledger: JSONObject, expectedDurationUs: Long = 1_700_000,
        expectedChannels: Int = 2,
    ): PcmSignal {
        val clock = SequenceAacPresentationClock.inspect(output)
        clock.requireExpectedDuration(expectedDurationUs)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(output.path)
            val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" }
            val format = extractor.getTrackFormat(track)
            assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            assertEquals(expectedChannels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            extractor.selectTrack(track)
            var packets = 0; var firstPacket = Long.MIN_VALUE; var negativePackets = 0
            val packetPts = JSONArray()
            while (extractor.sampleTrackIndex >= 0) {
                if (packets == 0) firstPacket = extractor.sampleTime
                if (extractor.sampleTime < 0) negativePackets++
                packetPts.put(extractor.sampleTime)
                packets++
                if (!extractor.advance()) break
            }
            val seekProbe = MediaExtractor()
            val seekZeroFirst = try {
                seekProbe.setDataSource(output.path)
                seekProbe.selectTrack(track)
                seekProbe.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                seekProbe.sampleTime
            } finally { seekProbe.release() }
            val result = ShortArray(frames * expectedChannels)
            val covered = BooleanArray(frames)
            val rows = JSONArray()
            val clockRow = JSONObject().put("domain", domain.name).put("presentationDurationUs", clock.presentationDurationUs)
                .put("rawDurationUs", clock.rawDurationUs).put("mediaTimeTicks", clock.mediaTimeTicks).put("buffers", rows)
                .put("extractorFreshFirstPtsUs", firstPacket).put("extractorSeekZeroFirstPtsUs", seekZeroFirst)
                .put("negativePrerollPackets", negativePackets).put("encodedPacketPtsUs", packetPts)
                .put("configuredChannels", expectedChannels)
                .put("decodePolicy", "fresh extractor; no seek, no cleared delay metadata, no synthesized samples or altered PTS")
            ledger.put("audioClock", clockRow)
            var decoded = 0L; var firstDecoded = Long.MIN_VALUE
            val decoderInput = MediaExtractor()
            try {
            decoderInput.setDataSource(output.path)
            decoderInput.selectTrack(track)
            assertEquals("Counter and decoder must start at the same native access unit.", firstPacket, decoderInput.sampleTime)
            // Seeking to presentation zero can skip negative-PTS AAC preroll. The decoder
            // still consumes encoder-delay, so preserve the entire freshly selected stream.
            decodeSamples(decoderInput, format) { codec, slot, info ->
                if (decoded == 0L) firstDecoded = info.presentationTimeUs
                val buffer = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                buffer.position(info.offset); buffer.limit(info.offset + info.size)
                assertEquals(0, info.size % (expectedChannels * 2))
                val count = info.size / (expectedChannels * 2)
                val presentationUs = clock.projectTimeUs(info.presentationTimeUs, domain)
                val first = Math.floorDiv(presentationUs * 48_000 + 500_000, 1_000_000).toInt()
                assertTrue("Native PCM cannot be classified on the verified sample clock.",
                    abs(presentationUs - first * 1_000_000L / 48_000) <= 2)
                rows.put(JSONObject().put("nativePtsUs", info.presentationTimeUs).put("presentationUs", presentationUs)
                    .put("firstProjectFrame", first).put("frames", count))
                repeat(count) { offset ->
                    val frame = first + offset
                    val left = buffer.short
                    val right = if (expectedChannels == 2) buffer.short else left
                    if (frame in 0 until frames) {
                        if (covered[frame]) fail("Decoded PCM duplicated project sample $frame.")
                        covered[frame] = true
                        result[frame * expectedChannels] = left
                        if (expectedChannels == 2) result[frame * expectedChannels + 1] = right
                    }
                }
                decoded += count
            }
            } finally { decoderInput.release() }
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            clockRow.put("encoderDelayFrames", delay).put("encoderPaddingFrames", padding)
                .put("packets", packets).put("decodedFrames", decoded).put("coveredProjectFrames", covered.count { it })
                .put("firstCoveredProjectFrame", covered.indexOfFirst { it })
                .put("lastCoveredProjectFrame", covered.indexOfLast { it })
                .put("firstMissingProjectFrame", covered.indexOfFirst { !it })
            clock.requireNativeConsumption(domain, delay, padding, packets, decoded, firstPacket, firstDecoded)
            assertEquals("No decoder shortfall may be filled with silence.", frames, covered.count { it })
            return QuantizedSignal(result, expectedChannels)
        } finally { extractor.release() }
    }

    private data class Marker(val name: String, val channel: Int, val hz: Int, val nominalUs: Long, val reference: PcmSignal)
    private data class Window(val name: String, val channel: Int, val hz: Int, val startUs: Long, val endUs: Long,
        val base: PcmSignal, val requestedDb: Double?)
    private fun onset(samples: PcmSignal, channel: Int, hz: Int, nominalUs: Long,
        thresholdReference: PcmSignal = samples): Long =
        onsetOrNull(samples, channel, hz, nominalUs, thresholdReference)
            ?: throw AssertionError("Missing decoded $hz Hz marker near $nominalUs us.")
    private fun onsetOrNull(samples: PcmSignal, channel: Int, hz: Int, nominalUs: Long,
        thresholdReference: PcmSignal = samples): Long? =
        onsetAtThreshold(samples, channel, hz, nominalUs, markerThreshold(thresholdReference, channel, hz, nominalUs))
    private fun markerThreshold(reference: PcmSignal, channel: Int, hz: Int, nominalUs: Long): Double {
        val low = ((nominalUs - 100_000) * RATE / 1_000_000).toInt()
        val high = ((nominalUs + 100_000) * RATE / 1_000_000).toInt()
        val peak = (low until high - 384 step 48).maxOf { amplitudeFrames(reference, channel, hz, it, it + 384) }
        assertTrue("Missing independent $hz Hz marker.", peak > .0001)
        return peak * .20
    }
    private fun onsetAtThreshold(samples: PcmSignal, channel: Int, hz: Int, nominalUs: Long, threshold: Double): Long? {
        val low = ((nominalUs - 100_000) * RATE / 1_000_000).toInt()
        val high = ((nominalUs + 100_000) * RATE / 1_000_000).toInt()
        for (frame in low until high - 384 step 48) if (amplitudeFrames(samples, channel, hz, frame, frame + 384) >= threshold)
            return (frame + 192) * 1_000_000L / RATE
        return null
    }
    private fun amplitude(samples: PcmSignal, channel: Int, hz: Int, startUs: Long, endUs: Long): Double =
        amplitudeFrames(samples, channel, hz, (startUs * RATE / 1_000_000).toInt(), (endUs * RATE / 1_000_000).toInt())
    private fun amplitudeFrames(samples: PcmSignal, channel: Int, hz: Int, start: Int, end: Int): Double {
        var real = 0.0; var imaginary = 0.0; var weights = 0.0
        for (frame in start until end) {
            val weight = .5 - .5 * cos(2 * PI * (frame - start) / (end - start - 1))
            val phase = 2 * PI * hz * frame / RATE
            val sample = samples.sample(frame, channel)
            real += sample * weight * cos(phase); imaginary += sample * weight * sin(phase); weights += weight
        }
        return 2 * sqrt(real * real + imaginary * imaginary) / weights
    }
    private fun render(plan: SequenceRenderPlan): File {
        val output = File(root, "output-${id()}.mp4")
        val workspace = RenderWorkspace(id(), plan.project.sources.map { it.id }).also(workspaces::add)
        Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace) { false }
        return output
    }
    private fun opaquePoint(bitmap: android.graphics.Bitmap): Pair<Int, Int> {
        for (y in 1 until bitmap.height - 1) for (x in 1 until bitmap.width - 1) {
            if ((-1..1).all { dy -> (-1..1).all { dx -> bitmap.getPixel(x + dx, y + dy) ushr 24 == 255 } }) return x to y
        }
        throw AssertionError("No opaque title interior.")
    }
    private fun id(): String = UUID.randomUUID().toString()
    companion object {
        private const val RATE = 48_000
        private const val CODEC_DB_TOLERANCE = .5
    }
}
