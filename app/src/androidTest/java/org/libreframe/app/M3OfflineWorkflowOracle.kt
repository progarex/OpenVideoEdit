package org.libreframe.app

import android.content.Context
import android.graphics.Rect
import android.media.Image
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.BitSet
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class M3OfflineWorkflowFixtures(
    val video: ProjectSource,
    val music: ProjectSource,
    val hashesByUri: Map<String, String>,
)

internal data class M3WorkflowMarker(
    val name: String, val channel: Int, val hz: Int, val nominalUs: Long,
    val componentUs: Long, val expectedUs: Long, val sourceOnlyUs: Long?, val threshold: Double,
)

internal data class M3WorkflowWindow(
    val name: String, val channel: Int, val hz: Int, val startUs: Long, val endUs: Long,
    val baselineAmplitude: Double, val expectedAmplitude: Double,
)

/** Only hashes and scalar expectations survive into production export. */
internal data class M3OfflineWorkflowReference(
    val projectSha256: String,
    val revision: Long,
    val hashesByUri: Map<String, String>,
    val pcmSha256: String,
    val markers: List<M3WorkflowMarker>,
    val windows: List<M3WorkflowWindow>,
    val sourceCornerRgb: List<Int>,
    val sourceBackgroundRgb: Int,
    val titleX: Int,
    val titleY: Int,
    val titleRasterSha256: String,
    val titleLayoutFingerprint: String,
)

internal object M3OfflineWorkflowOracle {
    private const val RATE = 48_000
    private const val FRAMES = 81_600
    private const val VIDEO_FRAMES = 51
    private const val DURATION_US = 1_700_000L
    private const val RGB_TOLERANCE = 8
    private const val TITLE_RGB_TOLERANCE = 14
    private const val TITLE_Y_TOLERANCE = 10
    private const val CODEC_DB_TOLERANCE = .5
    private val sourceCorners = listOf(48 to 32, 1232 to 32, 1232 to 688, 48 to 688)
    private val canonicalVisual = ClipVisual(
        crop = NormalizedCrop(.02, .02, .98, .98), rotationDegrees = 90, mirrorX = true,
        positionX = .05, positionY = -.025, scale = .8, fitMode = VisualFitMode.FIT,
        exposureEv = .5, contrast = .75, saturation = 1.0,
    )

    fun fixtures(context: Context): M3OfflineWorkflowFixtures {
        val video = SequenceRenderFixtures.source(context, 1, channels = 1)
        val music = MusicAudioFixtures.acceptanceSource(context)
        return M3OfflineWorkflowFixtures(video, music, listOf(video, music).associate {
            it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
        })
    }

    fun prepare(
        context: Context, saved: ProjectEditState, fixtures: M3OfflineWorkflowFixtures, ledger: JSONObject,
    ): M3OfflineWorkflowReference = recorded(ledger) {
        val project = saved.project
        assertGraph(project, fixtures)
        assertEquals(project.sequence.clips.single().id, saved.selectedClipId)
        ledger.put("status", "preparing-independent-reference").put("oracleVersion", 1)
            .put("project", AudioProjectJson.encodeObject(project)).put("projectRevision", saved.revision)
            .put("sourceHashesBefore", JSONObject(fixtures.hashesByUri))
            .put("tolerances", JSONObject().put("videoPtsUs", 1).put("geometryOutputPixels", 1)
                .put("rgbCodeValues", RGB_TOLERANCE).put("opaqueTitleRgbCodeValues", TITLE_RGB_TOLERANCE)
                .put("titleLumaCodeValues", TITLE_Y_TOLERANCE).put("codecGainFadeDb", CODEC_DB_TOLERANCE)
                .put("markerPlacementUs", 33_334).put("commonAvUs", 50_000)
                .put("independentComponentOnsetUs", 1_000))
            .put("qualificationScope", "One UI-authored single-clip portrait trim; exposure/contrast, not saturation or new glyph-shaping qualification.")
            .put("geometryReference", JSONObject().put("sourceToCanvasX", "396-(sourceY-360)*5/6")
                .put("sourceToCanvasY", "608-(sourceX-640)*5/6")
                .put("imageBounds", JSONArray(listOf(108, 96, 684, 1120)))
                .put("policy", "Closed-form F3 geometry; fixed edge brackets, no production matrix or image alignment."))
            .put("onsetWindowFrames", 384).put("onsetHopFrames", 48).put("onsetThresholdFraction", .20)
            .put("javaHeapLimitBytes", Runtime.getRuntime().maxMemory())
        assertOriginalHashes(context, project, fixtures.hashesByUri)
        val video = project.videoSources.single()
        val music = project.sources.single { it.id == project.sequence.musicTrack!!.sourceId }
        assertTrue(listOf(video, music).sumOf { size(context, Uri.parse(it.uri)) } <= 28L * 1024 * 1024)
        val sourcePixels = inspectSourceVideo(context, video, fixtures.music.durationUs, ledger)
        val title = requireNotNull(project.sequence.staticTitle)
        val titleReference = StaticTitleLayout.rasterize(title, requireNotNull(project.sequence.canvas)).use { raster ->
            ledger.put("titleReference", JSONObject().put("profile", raster.proof.profile)
                .put("rasterSha256", raster.proof.rasterSha256).put("layoutFingerprint", raster.proof.layoutFingerprint)
                .put("probePolicy", "Opaque native glyph interior in fixed uniform-source region; no observed-image alignment."))
            var point: Pair<Int, Int>? = null
            // This fixed rectangle maps to source background, outside corners, bits and flash.
            for (y in 130..318) {
                for (x in 182..318) {
                    if ((-2..2).all { dy -> (-2..2).all { dx ->
                            raster.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                        } }) {
                        point = x to y
                        break
                    }
                }
                if (point != null) break
            }
            Triple(requireNotNull(point) { "F3 title has no opaque interior in its fixed uniform-source probe region." },
                raster.proof.rasterSha256, raster.proof.layoutFingerprint)
        }
        val titlePoint = titleReference.first
        val audio = independentAudio(context, video, music, ledger)
        assertOriginalHashes(context, project, fixtures.hashesByUri)
        ledger.put("independentPcmSha256", audio.hash).put("titleProbeX", titlePoint.first)
            .put("titleProbeY", titlePoint.second).put("status", "reference-ready")
        M3OfflineWorkflowReference(projectHash(project), saved.revision, fixtures.hashesByUri.toMap(),
            audio.hash, audio.markers, audio.windows, sourcePixels.first, sourcePixels.second,
            titlePoint.first, titlePoint.second, titleReference.second, titleReference.third)
    }

    fun verifyCompleted(
        context: Context, completed: ExportJobRecord, expected: M3OfflineWorkflowReference, ledger: JSONObject,
    ): Unit = recorded(ledger) {
        ledger.put("status", "verifying-completed-output").put("jobId", completed.id)
            .put("jobState", completed.state.name).put("destination", completed.destination)
        assertEquals(completed.message, ExportJobState.COMPLETE, completed.state)
        assertNull("Completed service still owns a workspace.", completed.workspace)
        assertEquals(0, completed.ownedDestinationFlags)
        val approval = completed.approval as? RenderApproval
            ?: throw AssertionError("The actual service job did not use rendered export.")
        assertTrue(approval.confirmed)
        assertEquals("The completed approval differs from the UI-saved graph.", expected.projectSha256, projectHash(approval.project))
        assertEquals(expected.revision, approval.projectRevision)
        val plan = approval.plan
        assertEquals(SequenceRenderProfile.PORTRAIT720P30_V1, plan.profile)
        assertEquals(1, plan.videoSources.size)
        assertEquals(2, plan.allSources.size)
        assertEquals(VIDEO_FRAMES, plan.schedule.frameCount)
        assertEquals(DURATION_US, plan.schedule.durationUs)
        assertEquals(2, plan.outputAudioChannels)
        assertEquals(expected.titleRasterSha256, requireNotNull(plan.titleProof).rasterSha256)
        assertEquals(expected.titleLayoutFingerprint, requireNotNull(plan.titleProof).layoutFingerprint)
        assertEquals(expected.pcmSha256, requireNotNull(plan.audioMixProof).analysis.pcmSha256)
        assertFalse(requireNotNull(plan.audioMixProof).analysis.hasClipping)
        plan.allSources.forEach {
            assertEquals(expected.hashesByUri.getValue(it.uri), it.sha256)
            assertTrue(it.durationUs in 1L..10_000_000L)
            assertTrue(it.byteCount in 1..16L * 1024 * 1024)
        }
        assertTrue(plan.allSources.sumOf { it.byteCount } <= 28L * 1024 * 1024)
        val destination = Uri.parse(completed.destination)
        assertFalse(expected.hashesByUri.containsKey(destination.toString()))
        val outputBytes = size(context, destination)
        assertTrue(outputBytes in 1..32L * 1024 * 1024)
        ledger.put("planFingerprint", plan.fingerprint).put("audioProof", AudioProofJson.encode(requireNotNull(plan.audioMixProof)))
            .put("outputBytes", outputBytes).put("outputSha256", hash(context, destination))
        verifyVideo(context, destination, expected, ledger)
        verifyAudio(context, destination, expected, ledger)
        val after = assertOriginalHashes(context, approval.project, expected.hashesByUri)
        approval.project.sources.forEach {
            assertTrue("Original durable read access was lost.", MediaAccess(context).hasReadGrant(Uri.parse(it.uri)))
        }
        val workspace = RenderWorkspace(completed.id, approval.project.sources.map { it.id })
        assertFalse("Completed service left its owned render directory.", RenderWorkspaceFiles(context, workspace).directory.exists())
        ledger.put("sourceHashesAfter", JSONObject(after)).put("workspaceCleanupVerified", true)
            .put("durationUs", DURATION_US).put("status", "passed")
    }

    private fun assertGraph(project: EditProject, fixtures: M3OfflineWorkflowFixtures) {
        assertTrue(project.supportsSingleClipWorkflow)
        assertEquals(2, project.sources.size)
        assertEquals(setOf(fixtures.video.uri, fixtures.music.uri), project.sources.map { it.uri }.toSet())
        val video = project.videoSources.single()
        assertEquals(fixtures.video.uri, video.uri)
        assertEquals(4_000_000L, video.durationUs)
        val clip = project.sequence.clips.single()
        assertEquals(video.id, clip.sourceId)
        assertEquals(100_000L, clip.sourceStartUs)
        assertEquals(1_800_000L, clip.sourceEndUs)
        assertEquals(0L, clip.projectStartUs)
        assertEquals(DURATION_US, project.outputDurationUs)
        assertEquals(CanvasVisual(CanvasAspect.PORTRAIT), project.sequence.canvas)
        assertEquals(canonicalVisual, clip.visual)
        assertEquals(ClipAudio(false, -6000), clip.audio)
        val music = requireNotNull(project.sequence.musicTrack)
        val source = project.sources.single { it.id == music.sourceId }
        assertEquals(fixtures.music.uri, source.uri)
        assertEquals(fixtures.music.durationUs, source.durationUs)
        assertEquals(MusicTrack(music.id, source.id, 0, 1_350_000, 350_000, -6000, 600_000, 300_000), music)
        val title = requireNotNull(project.sequence.staticTitle)
        assertEquals(StaticTitle(title.id, "HH", 100_000, 1_600_000, .06, false, 0xffffff,
            TitleAlignment.CENTER, TitleBox(.1, .1, .35, .15)), title)
    }

    private fun inspectSourceVideo(context: Context, source: ProjectSource, musicDurationUs: Long, ledger: JSONObject): Pair<List<Int>, Int> =
        extracting(context, Uri.parse(source.uri)) { extractor ->
            assertTrue(size(context, Uri.parse(source.uri)) in 1..16L * 1024 * 1024)
            assertEquals(2, extractor.trackCount)
            val video = track(extractor, "video/avc")
            val format = extractor.getTrackFormat(video)
            assertVideoFormat(format, 1280, 720, 4_000_000)
            assertAudioFormat(extractor.getTrackFormat(track(extractor, "audio/mp4a-latm")), 1)
            val colors = mutableListOf<Int>()
            var background = 0
            var frames = 0
            extractor.selectTrack(video)
            val count = decodeSamples(extractor, format) { codec, index, info ->
                assertTrue(frames < 120)
                assertTrue(abs(info.presentationTimeUs - cfr(frames)) <= 1)
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val pixels = Pixels(image)
                    assertEquals(1280, pixels.crop.width())
                    assertEquals(720, pixels.crop.height())
                    val identity = identity(pixels::y)
                    assertEquals(1, identity.first)
                    assertEquals(frames, identity.second)
                    if (frames == 0) {
                        colors += sourceCorners.map { pixels.rgb(it.first, it.second) }
                        assertTrue(abs(pixels.y(1200, 600) - 110) <= 10)
                        background = pixels.rgb(1200, 600)
                    }
                    frames++
                } finally { image.close() }
            }
            assertEquals(120, count)
            assertEquals(120, frames)
            ledger.put("sourceProfile", JSONObject().put("video", format.toString())
                .put("wholeVideoDurationUs", 4_000_000).put("wholeMusicDurationUs", musicDurationUs)
                .put("decodedVideoFrames", frames).put("videoBytes", size(context, Uri.parse(source.uri))))
            assertTrue("F3 adjustments must visibly differ from identity.",
                colors.any { abs((VisualRenderFixtures.reference(it, canonicalVisual) and 255) - (it and 255)) > RGB_TOLERANCE })
            colors.toList() to background
        }

    private fun verifyVideo(
        context: Context, uri: Uri, expected: M3OfflineWorkflowReference, ledger: JSONObject,
    ) = extracting(context, uri) { extractor ->
        assertEquals(2, extractor.trackCount)
        val video = track(extractor, "video/avc")
        val format = extractor.getTrackFormat(video)
        assertVideoFormat(format, 720, 1280, DURATION_US)
        val rows = JSONArray()
        ledger.put("video", rows).put("outputVideoFormat", format.toString())
        val cornerColors = expected.sourceCornerRgb.map { VisualRenderFixtures.reference(it, canonicalVisual) }
        val background = VisualRenderFixtures.reference(expected.sourceBackgroundRgb, canonicalVisual)
        val backgroundY = (16 + 219 * (background and 255) / 255.0).roundToInt()
        var frames = 0
        extractor.selectTrack(video)
        assertEquals(0L, extractor.sampleTime)
        assertTrue(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
        val count = decodeSamples(extractor, format) { codec, index, info ->
            assertTrue("Unexpected extra output frame.", frames < VIDEO_FRAMES)
            assertTrue("Output frame $frames is off its independently calculated CFR clock.",
                abs(info.presentationTimeUs - cfr(frames)) <= 1)
            val image = requireNotNull(codec.getOutputImage(index))
            try {
                val pixels = Pixels(image)
                assertEquals(720, pixels.crop.width())
                assertEquals(1280, pixels.crop.height())
                val observed = identity { x, y ->
                    val point = mapped(x, y)
                    pixels.y(point.first, point.second)
                }
                assertEquals("Wrong source at output frame $frames.", 1, observed.first)
                assertEquals("Wrong trimmed source frame at output frame $frames.", frames + 3, observed.second)
                val flashPoint = mapped(640, 570)
                val flash = pixels.y(flashPoint.first, flashPoint.second) > 180
                assertEquals("Wrong decoded flash at frame $frames.", frames in 6..8 || frames in 36..38, flash)
                val patchRows = JSONArray()
                sourceCorners.forEachIndexed { index, point ->
                    val output = mapped(point.first, point.second)
                    val rgb = pixels.rgb(output.first, output.second)
                    assertRgb(cornerColors[index], rgb, RGB_TOLERANCE, "mapped corner $index frame $frames")
                    patchRows.put(rgb and 0xffffff)
                }
                listOf(16 to 16, 704 to 64, 16 to 1264).forEach {
                    assertRgb(0, pixels.rgb(it.first, it.second), RGB_TOLERANCE, "solid black canvas")
                }
                // Fixed samples bracket each analytically known edge by one output pixel.
                listOf(106 to 608, 685 to 608, 396 to 94, 396 to 1121).forEach {
                    assertRgb(0, pixels.rgb(it.first, it.second), RGB_TOLERANCE, "outside one-pixel geometry bound")
                }
                listOf(109 to 608, 682 to 608, 396 to 97, 396 to 1118).forEach {
                    assertRgb(background, pixels.rgb(it.first, it.second), RGB_TOLERANCE, "inside one-pixel geometry bound")
                }
                val visible = info.presentationTimeUs >= 100_000 && info.presentationTimeUs < 1_600_000
                assertEquals(frames in 3..47, visible)
                val titleRgb = pixels.rgb(expected.titleX, expected.titleY)
                val titleY = pixels.y(expected.titleX, expected.titleY)
                assertRgb(if (visible) 0xffffff else background, titleRgb,
                    if (visible) TITLE_RGB_TOLERANCE else RGB_TOLERANCE, "title visibility frame $frames")
                assertTrue("Decoded title luma differs at frame $frames.",
                    abs(titleY - if (visible) 235 else backgroundY) <= TITLE_Y_TOLERANCE)
                rows.put(JSONObject().put("frame", frames).put("ptsUs", info.presentationTimeUs)
                    .put("source", observed.first).put("sourceFrame", observed.second).put("flash", flash)
                    .put("cornerRgb", patchRows).put("titleVisible", visible).put("titleY", titleY)
                    .put("decoder", codec.name))
                frames++
            } finally { image.close() }
        }
        assertEquals(VIDEO_FRAMES, count)
        assertEquals(VIDEO_FRAMES, frames)
    }

    private data class AudioReference(val hash: String, val markers: List<M3WorkflowMarker>, val windows: List<M3WorkflowWindow>)
    private fun interface Signal { fun sample(frame: Int, channel: Int): Double }
    private class Quantized(private val samples: ShortArray) : Signal {
        override fun sample(frame: Int, channel: Int) = samples[frame * 2 + channel] / 32768.0
    }

    private fun independentAudio(
        context: Context, video: ProjectSource, music: ProjectSource, ledger: JSONObject,
    ): AudioReference {
        val sourceSamples = sourcePcm(context, video, 1, ledger)
        val musicSamples = sourcePcm(context, music, 2, ledger)
        val gain = StrictMath.pow(10.0, -6000 / 20_000.0)
        val sourceBase = Signal { frame, _ -> sourceSamples[4800 + frame] / 32768.0 }
        val sourceScaled = Signal { frame, channel -> sourceBase.sample(frame, channel) * gain }
        val musicBase = Signal { frame, channel ->
            val local = frame - 16_800
            if (local in 0 until 64_800) musicSamples[local * 2 + channel] / 32768.0 else 0.0
        }
        val musicScaled = Signal { frame, channel ->
            val local = frame - 16_800
            val fade = when {
                local !in 0 until 64_800 -> 0.0
                local < 28_800 -> local.toDouble() / 28_799
                local >= 50_400 -> (64_799 - local).toDouble() / 14_399
                else -> 1.0
            }
            musicBase.sample(frame, channel) * (gain * fade)
        }
        val samples = ShortArray(FRAMES * 2)
        val digest = MessageDigest.getInstance("SHA-256")
        val block = ByteBuffer.allocate(16 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until FRAMES) for (channel in 0..1) {
            val mixed = sourceScaled.sample(frame, channel) + musicScaled.sample(frame, channel)
            assertTrue("Independent reference clips.", mixed in -1.0..(32767.0 / 32768))
            val value = StrictMath.rint(mixed * 32768).toInt().toShort()
            samples[frame * 2 + channel] = value
            block.putShort(value)
            if (!block.hasRemaining()) { block.flip(); digest.update(block); block.clear() }
        }
        block.flip(); digest.update(block)
        val quantized = Quantized(samples)
        data class Marker(val name: String, val channel: Int, val hz: Int, val nominal: Long, val component: Signal)
        val markers = listOf(
            Marker("source-first", 1, 550, 200_000, sourceScaled),
            Marker("source-last", 1, 550, 1_200_000, sourceScaled),
            Marker("music-left-first", 0, 2350, 550_000, musicScaled),
            Marker("music-left-last", 0, 2350, 1_250_000, musicScaled),
            Marker("music-right-first", 1, 3125, 800_000, musicScaled),
            Marker("music-right-last", 1, 3125, 1_550_000, musicScaled),
        ).map {
            val threshold = threshold(it.component, it.channel, it.hz, it.nominal)
            val component = requireNotNull(onset(it.component, it.channel, it.hz, it.nominal, threshold))
            val mixed = requireNotNull(onset(quantized, it.channel, it.hz, it.nominal, threshold))
            val sourceOnly = if (it.name.startsWith("music-")) onset(sourceScaled, it.channel, it.hz, it.nominal, threshold) else null
            assertTrue("Reference marker ${it.name} is ambiguous.", abs(mixed - component) <= 1000)
            if (it.name.startsWith("music-")) assertNull("Source alone falsely identifies music.", sourceOnly)
            M3WorkflowMarker(it.name, it.channel, it.hz, it.nominal, component, mixed, sourceOnly, threshold)
        }
        data class Window(val name: String, val channel: Int, val hz: Int, val start: Long, val end: Long, val base: Signal)
        val windows = listOf(
            Window("source-gain-left", 0, 550, 270_000, 310_000, sourceBase),
            Window("source-gain-right-unity-mono", 1, 550, 270_000, 310_000, sourceBase),
            Window("source-late-gain-with-music", 1, 550, 1_270_000, 1_290_000, sourceBase),
            Window("music-plateau", 0, 2350, 1_330_000, 1_370_000, musicBase),
            Window("music-fade-in-early", 0, 2350, 620_000, 650_000, musicBase),
            Window("music-fade-in-late", 0, 2350, 680_000, 710_000, musicBase),
            Window("music-fade-out-early", 1, 3125, 1_620_000, 1_650_000, musicBase),
            Window("music-fade-out-late", 1, 3125, 1_660_000, 1_690_000, musicBase),
        ).map {
            val baseline = amplitude(it.base, it.channel, it.hz, it.start, it.end)
            assertTrue("Independent carrier ${it.name} is absent.", baseline > .0001)
            M3WorkflowWindow(it.name, it.channel, it.hz, it.start, it.end, baseline,
                amplitude(quantized, it.channel, it.hz, it.start, it.end))
        }
        ledger.put("oracleMemory", JSONObject().put("componentStorage", "lazy independent PCM16 source views in preparation only")
            .put("inputPcmBytesWhileBuilding", (sourceSamples.size.toLong() + musicSamples.size) * 2)
            .put("quantizedMixPcmBytesWhileBuilding", FRAMES * 2 * 2).put("hashBlockBytes", 16 * 1024)
            .put("retainedInputPcmBytesDuringProduction", 0).put("retainedReferencePcmBytesDuringProduction", 0)
            .put("decodedResultPcmBytesAfterProduction", FRAMES * 2 * 2)
            .put("decodedCoverageBitsetLogicalBytes", (FRAMES + 7) / 8).put("fullLengthDoubleArrays", 0))
        return AudioReference(hex(digest.digest()), markers, windows)
    }

    private fun sourcePcm(context: Context, source: ProjectSource, channels: Int, ledger: JSONObject): ShortArray =
        extracting(context, Uri.parse(source.uri)) { extractor ->
            assertTrue(size(context, Uri.parse(source.uri)) in 1..16L * 1024 * 1024)
            val audio = track(extractor, "audio/mp4a-latm")
            val format = extractor.getTrackFormat(audio)
            assertAudioFormat(format, channels)
            assertTrue(source.durationUs in 1L..10_000_000L)
            if (channels == 2) {
                assertEquals(1, extractor.trackCount)
                assertEquals(source.durationUs, format.getLong(MediaFormat.KEY_DURATION))
                for (key in listOf(MediaFormat.KEY_ENCODER_DELAY, MediaFormat.KEY_ENCODER_PADDING))
                    assertTrue("Music input has unsupported gapless metadata.", !format.containsKey(key) || format.getInteger(key) == 0)
                val clock = readClock(context, Uri.parse(source.uri))
                assertEquals("Music input has an unsupported priming edit.", 0L, clock.mediaTimeTicks)
                assertEquals(1, clock.mediaRateInteger)
                assertEquals(0, clock.mediaRateFraction)
                assertTrue(abs(clock.presentationDurationUs - source.durationUs) <= 21_334)
            }
            val capacity = ((source.durationUs * RATE + 999_999) / 1_000_000 + 8192).toInt() * channels
            val storage = ShortArray(capacity)
            var used = 0
            extractor.selectTrack(audio)
            assertEquals("Qualified input fixture must start at zero without seeking.", 0L, extractor.sampleTime)
            decodeSamples(extractor, format) { codec, slot, info ->
                assertPcmFormat(codec.outputFormat, channels)
                assertEquals(0, info.size % (channels * 2))
                assertTrue("Source PCM clock is not zero-origin/continuous.",
                    abs(info.presentationTimeUs - (used / channels) * 1_000_000L / RATE) <= 2)
                val buffer = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                buffer.position(info.offset); buffer.limit(info.offset + info.size)
                assertTrue("Input PCM exceeds its bounded fixture tail allowance.", buffer.remaining() / 2 <= storage.size - used)
                while (buffer.hasRemaining()) storage[used++] = buffer.short
            }
            assertTrue("Input PCM does not cover the whole declared source.", used / channels >= source.durationUs * RATE / 1_000_000)
            val sources = ledger.optJSONArray("independentSourcePcm") ?: JSONArray().also { ledger.put("independentSourcePcm", it) }
            sources.put(JSONObject().put("sourceId", source.id).put("uri", source.uri).put("format", format.toString())
                .put("channels", channels).put("decodedFrames", used / channels)
                .put("byteCount", size(context, Uri.parse(source.uri))).put("policy", "fresh extractor; no seek or metadata mutation"))
            storage.copyOf(used)
        }

    private fun verifyAudio(
        context: Context, uri: Uri, expected: M3OfflineWorkflowReference, ledger: JSONObject,
    ) {
        val decoded = Quantized(outputPcm(context, uri, ledger))
        val markers = JSONArray().also { ledger.put("markers", it) }
        expected.markers.forEach {
            val observed = requireNotNull(onset(decoded, it.channel, it.hz, it.nominalUs, it.threshold)) {
                "Missing decoded ${it.name}."
            }
            val placement = observed - it.expectedUs
            val frame = ((it.nominalUs * 30 + 500_000) / 1_000_000).toInt()
            val videoTime = ledger.getJSONArray("video").getJSONObject(frame).getLong("ptsUs")
            val av = observed - videoTime
            markers.put(JSONObject().put("name", it.name).put("channel", it.channel).put("frequencyHz", it.hz)
                .put("nominalUs", it.nominalUs).put("independentComponentUs", it.componentUs)
                .put("independentExpectedUs", it.expectedUs).put("independentSourceOnlyUs", it.sourceOnlyUs ?: JSONObject.NULL)
                .put("independentDetectionThreshold", it.threshold).put("decodedUs", observed)
                .put("placementOffsetUs", placement).put("videoFrameIndex", frame).put("videoFrameUs", videoTime)
                .put("commonAvOffsetUs", av))
            assertTrue("${it.name} exceeds the one-frame placement gate: $placement.", abs(placement) <= 33_334)
            assertTrue("${it.name} exceeds the common A/V gate: $av.", abs(av) <= 50_000)
        }
        val windows = JSONArray().also { ledger.put("gainFadeWindows", it) }
        expected.windows.forEach {
            val actual = amplitude(decoded, it.channel, it.hz, it.startUs, it.endUs)
            val expectedDb = 20 * log10(it.expectedAmplitude / it.baselineAmplitude)
            val actualDb = 20 * log10(actual / it.baselineAmplitude)
            val error = actualDb - expectedDb
            windows.put(JSONObject().put("name", it.name).put("channel", it.channel).put("frequencyHz", it.hz)
                .put("startUs", it.startUs).put("endUs", it.endUs).put("independentCarrierAmplitude", it.baselineAmplitude)
                .put("independentMixedAmplitude", it.expectedAmplitude).put("decodedAmplitude", actual)
                .put("independentEffectiveGainDb", expectedDb).put("decodedEffectiveGainDb", actualDb).put("codecErrorDb", error))
            assertTrue("${it.name} exceeds the fixed $CODEC_DB_TOLERANCE dB gate: $error.",
                error.isFinite() && abs(error) <= CODEC_DB_TOLERANCE)
        }
    }

    private fun outputPcm(context: Context, uri: Uri, ledger: JSONObject): ShortArray {
        val clock = readClock(context, uri)
        clock.requireExpectedDuration(DURATION_US)
        return extracting(context, uri) { counter ->
            val audio = track(counter, "audio/mp4a-latm")
            val format = counter.getTrackFormat(audio)
            assertAudioFormat(format, 2)
            val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
            counter.selectTrack(audio)
            val firstPacket = counter.sampleTime
            var packets = 0
            var negativePackets = 0
            val packetPts = JSONArray()
            while (counter.sampleTrackIndex >= 0) {
                assertTrue(++packets <= 472)
                if (counter.sampleTime < 0) negativePackets++
                packetPts.put(counter.sampleTime)
                if (!counter.advance()) break
            }
            val row = JSONObject().put("domain", domain.name).put("presentationDurationUs", clock.presentationDurationUs)
                .put("rawDurationUs", clock.rawDurationUs).put("mediaTimeTicks", clock.mediaTimeTicks)
                .put("extractorFreshFirstPtsUs", firstPacket).put("negativePrerollPackets", negativePackets)
                .put("encodedPacketPtsUs", packetPts)
                .put("decodePolicy", "Separate fresh counter and decoder extractors; all negative preroll retained; native delay metadata unchanged; projectTimeUs once; no seeking, alignment or synthesized samples.")
            ledger.put("audioClock", row)
            val result = ShortArray(FRAMES * 2)
            val covered = BitSet(FRAMES)
            val buffers = JSONArray().also { row.put("buffers", it) }
            var decoded = 0L
            var firstDecoded = Long.MIN_VALUE
            extracting(context, uri) { extractor ->
                extractor.selectTrack(audio)
                assertEquals("Native access-unit origins differ.", firstPacket, extractor.sampleTime)
                decodeSamples(extractor, format) { codec, slot, info ->
                    assertPcmFormat(codec.outputFormat, 2)
                    if (decoded == 0L) firstDecoded = info.presentationTimeUs
                    assertEquals(0, info.size % 4)
                    val buffer = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    buffer.position(info.offset); buffer.limit(info.offset + info.size)
                    val count = info.size / 4
                    val presentation = clock.projectTimeUs(info.presentationTimeUs, domain)
                    val first = Math.floorDiv(presentation * RATE + 500_000, 1_000_000).toInt()
                    assertTrue(abs(presentation - first * 1_000_000L / RATE) <= 2)
                    assertTrue(buffers.length() < 472)
                    buffers.put(JSONObject().put("nativePtsUs", info.presentationTimeUs).put("presentationUs", presentation)
                        .put("firstProjectFrame", first).put("frames", count).put("decoder", codec.name))
                    repeat(count) { offset ->
                        val frame = first + offset
                        val left = buffer.short; val right = buffer.short
                        if (frame in 0 until FRAMES) {
                            assertFalse("Native PCM duplicated project sample $frame.", covered[frame])
                            covered.set(frame)
                            result[frame * 2] = left; result[frame * 2 + 1] = right
                        }
                    }
                    decoded += count
                }
            }
            val delay = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else 0
            val padding = if (format.containsKey(MediaFormat.KEY_ENCODER_PADDING)) format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else 0
            row.put("encoderDelayFrames", delay).put("encoderPaddingFrames", padding).put("packets", packets)
                .put("decodedFrames", decoded).put("coveredProjectFrames", covered.cardinality())
                .put("firstCoveredProjectFrame", covered.nextSetBit(0)).put("lastCoveredProjectFrame", covered.length() - 1)
                .put("firstMissingProjectFrame", covered.nextClearBit(0).let { if (it < FRAMES) it else -1 })
            clock.requireNativeConsumption(domain, delay, padding, packets, decoded, firstPacket, firstDecoded)
            assertEquals("No decoder shortfall may be filled with silence.", FRAMES, covered.cardinality())
            result
        }
    }

    private fun threshold(reference: Signal, channel: Int, hz: Int, nominalUs: Long): Double {
        val low = ((nominalUs - 100_000) * RATE / 1_000_000).toInt()
        val high = ((nominalUs + 100_000) * RATE / 1_000_000).toInt()
        val peak = (low until high - 384 step 48).maxOf { amplitudeFrames(reference, channel, hz, it, it + 384) }
        assertTrue("Independent marker carrier is absent.", peak > .0001)
        return peak * .20
    }

    private fun onset(signal: Signal, channel: Int, hz: Int, nominalUs: Long, threshold: Double): Long? {
        val low = ((nominalUs - 100_000) * RATE / 1_000_000).toInt()
        val high = ((nominalUs + 100_000) * RATE / 1_000_000).toInt()
        for (frame in low until high - 384 step 48)
            if (amplitudeFrames(signal, channel, hz, frame, frame + 384) >= threshold)
                return (frame + 192) * 1_000_000L / RATE
        return null
    }

    private fun amplitude(signal: Signal, channel: Int, hz: Int, startUs: Long, endUs: Long): Double =
        amplitudeFrames(signal, channel, hz, (startUs * RATE / 1_000_000).toInt(), (endUs * RATE / 1_000_000).toInt())

    private fun amplitudeFrames(signal: Signal, channel: Int, hz: Int, start: Int, end: Int): Double {
        var real = 0.0; var imaginary = 0.0; var weights = 0.0
        for (frame in start until end) {
            val weight = .5 - .5 * cos(2 * PI * (frame - start) / (end - start - 1))
            val phase = 2 * PI * hz * frame / RATE
            val value = signal.sample(frame, channel)
            real += value * weight * cos(phase); imaginary += value * weight * sin(phase); weights += weight
        }
        return 2 * sqrt(real * real + imaginary * imaginary) / weights
    }

    // Closed-form F3 expectation, independent of production VisualGeometry/matrix evaluation.
    private fun mapped(x: Int, y: Int): Pair<Int, Int> =
        (396 - (y - 360) * (5.0 / 6)).roundToInt() to (608 - (x - 640) * (5.0 / 6)).roundToInt()

    private fun identity(pixel: (Int, Int) -> Int): Pair<Int, Int> {
        var bits = 0
        for (bit in 0 until 10) if (pixel(178 + bit * 100, 312) > 120) bits = bits or (1 shl bit)
        return (bits ushr 8) to (bits and 255)
    }

    private class Pixels(image: Image) {
        val crop: Rect = image.cropRect
        private val planes = image.planes
        private val origins = IntArray(3) { planes[it].buffer.position() }
        private fun sample(plane: Int, x: Int, y: Int): Int {
            val p = planes[plane]
            return p.buffer.get(origins[plane] + y * p.rowStride + x * p.pixelStride).toInt() and 255
        }
        fun y(x: Int, y: Int) = sample(0, crop.left + x, crop.top + y)
        fun rgb(x: Int, y: Int): Int {
            val sx = crop.left + x; val sy = crop.top + y
            val yy = (sample(0, sx, sy) - 16) / 219.0
            val cb = (sample(1, sx / 2, sy / 2) - 128) / 224.0
            val cr = (sample(2, sx / 2, sy / 2) - 128) / 224.0
            fun channel(v: Double) = (v.coerceIn(0.0, 1.0) * 255).roundToInt()
            return (channel(yy + 1.5748 * cr) shl 16) or
                (channel(yy - .187324 * cb - .468124 * cr) shl 8) or channel(yy + 1.8556 * cb)
        }
    }

    private fun assertVideoFormat(format: MediaFormat, width: Int, height: Int, duration: Long) {
        assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
        assertEquals(width, format.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(height, format.getInteger(MediaFormat.KEY_HEIGHT))
        assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - duration) <= 1)
        assertEquals(1, format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
        assertEquals(3, format.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
        assertEquals(2, format.getInteger(MediaFormat.KEY_COLOR_RANGE))
        assertTrue(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)
        assertTrue(format.keys.none { it.startsWith("crypto") || it.contains("hdr", true) })
        val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
        val bytes = ByteArray(config.remaining()).also(config::get)
        val sps = bytes.indices.firstOrNull {
            it > 0 && it + 3 < bytes.size && bytes[it].toInt() and 31 == 7 && bytes[it - 1] == 1.toByte()
        } ?: throw AssertionError("AVC configuration contains no independently inspectable SPS.")
        assertEquals("AVC Baseline required.", 66, bytes[sps + 1].toInt() and 255)
        assertEquals("AVC Level 3.1 required.", 31, bytes[sps + 3].toInt() and 255)
        renderValidateSps(requireNotNull(format.getByteBuffer("csd-0")), output = true)
    }

    private fun assertAudioFormat(format: MediaFormat, channels: Int) {
        assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME))
        assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
        assertEquals("AAC-LC required.", 2, (config.get(config.position()).toInt() and 255) ushr 3)
    }

    private fun assertPcmFormat(format: MediaFormat, channels: Int) {
        assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        assertTrue("Native decoder changed PCM encoding.", !format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_16BIT)
    }

    private fun assertRgb(expected: Int, actual: Int, tolerance: Int, label: String) {
        for (shift in listOf(16, 8, 0)) assertTrue(
            "$label channel=$shift expected=${expected shr shift and 255} actual=${actual shr shift and 255}",
            abs((expected shr shift and 255) - (actual shr shift and 255)) <= tolerance)
    }

    private fun assertOriginalHashes(context: Context, project: EditProject, expected: Map<String, String>): Map<String, String> {
        val actual = project.sources.associate { it.uri to hash(context, Uri.parse(it.uri)) }
        assertEquals("An original source changed.", expected, actual)
        return actual
    }

    private fun size(context: Context, uri: Uri): Long =
        requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")).use { Os.fstat(it.fileDescriptor).st_size }

    private fun readClock(context: Context, uri: Uri): SequenceAacPresentationClock =
        ParcelFileDescriptor.AutoCloseInputStream(requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))).use {
            SequenceAacPresentationClock.inspect(it.channel)
        }

    private fun hash(context: Context, uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val block = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                digest.update(block, 0, count)
            }
        }
        return hex(digest.digest())
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun projectHash(project: EditProject): String =
        hex(MessageDigest.getInstance("SHA-256").digest(AudioProjectJson.encode(project).toByteArray(Charsets.UTF_8)))
    private fun cfr(frame: Int): Long = (frame * 1_000_000L + 15) / 30
    private fun track(extractor: MediaExtractor, mime: String): Int =
        (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime }

    private inline fun <T> extracting(context: Context, uri: Uri, body: (MediaExtractor) -> T): T {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            return body(extractor)
        } finally { extractor.release() }
    }

    private inline fun <T> recorded(ledger: JSONObject, body: () -> T): T = try {
        body()
    } catch (error: Throwable) {
        ledger.put("status", "failed").put("failure", "${error.javaClass.name}: ${error.message}")
        throw error
    }
}
