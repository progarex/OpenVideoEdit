package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.net.Uri
import android.util.Log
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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class StaticTitleRenderTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private val workspaces = mutableListOf<RenderWorkspace>()

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "title-render-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }
    @After fun tearDown() {
        workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
        assertTrue(root.deleteRecursively())
    }

    @Test fun offGridProjectClockTitleCrossesClipSeamAndMatchesIndependentSrgbOracle() {
        val source = source()
        val title = title().copy(startUs = 66_666, endUs = 133_334)
        val project = EditProject(id(), "Seam title", EditSequence(id(), listOf(source), listOf(
            SequenceClip(id(), source.id, 100_000, 200_000, 0),
            SequenceClip(id(), source.id, 300_000, 400_000, 100_000),
        ), CanvasVisual(), title))
        val hash = sourceHash(source)
        val plan = SequenceRenderPlanner(context).plan(project, 7)
        StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
            val point = opaquePoint(raster.bitmap)
            val edge = antialiasedPoint(raster.bitmap)
            val edgePixel = raster.bitmap.getPixel(edge.first, edge.second)
            val points = ((-1..1).flatMap { dy -> (-1..1).map { dx -> edge.first + dx to edge.second + dy } } + point).distinct()
            val encoderSamples = ConcurrentHashMap<Int, VisualEncoderFrameSample>()
            val probe = VisualEncoderProbe(points) { sample ->
                check(encoderSamples.putIfAbsent(sample.frameIndex, sample) == null) { "Duplicate native encoder probe frame." }
            }
            val output = render(plan, probe)
            val decoded = VisualRenderFixtures.decode(output, 1280, 720, 6)
            try {
                val rawDecoded = decodeAlphaSamples(output, points)
                Log.i("CortoTitleAlpha", "TITLE_ALPHA_CASE " + JSONObject()
                    .put("profile", raster.proof.profile).put("plan", plan.fingerprint).put("source", hash)
                    .put("sdk", raster.proof.sdkInt).put("build", raster.proof.buildFingerprint)
                    .put("edgeX", edge.first).put("edgeY", edge.second).put("rasterArgb", edgePixel.toUInt().toString(16))
                    .put("alpha", edgePixel ushr 24).put("layout", raster.proof.layoutFingerprint)
                    .put("raster", raster.proof.rasterSha256).put("background", "source fixture patch0 black")
                    .toString())
                assertEquals(plan.schedule.frameCount, encoderSamples.size)
                encoderSamples.values.sortedBy { it.frameIndex }.forEach { sample ->
                    sample.pixels.forEach { pixel ->
                        Log.i("CortoTitleAlpha", "TITLE_ALPHA_ENCODER " + JSONObject()
                            .put("frame", sample.frameIndex).put("ptsUs", sample.presentationTimeUs).put("codec", sample.codecName)
                            .put("x", pixel.x).put("y", pixel.y).put("rgb", pixel.rgb.toString(16))
                            .put("yCode", pixel.luma).put("cbCode", pixel.cb).put("crCode", pixel.cr).toString())
                    }
                }
                for (i in 0 until plan.schedule.frameCount) {
                    val expected = if (i in 2..4) srgbCodeToBt709(128) else 0
                    val frame = Media3HeadlessSequencePreview(context).captureFrame(plan, i, { false })
                    try {
                        points.forEach { (x, y) ->
                            val argb = raster.bitmap.getPixel(x, y)
                            val expectedPixel = if (i in 2..4) srgbCodeToBt709(argb and 255, (argb ushr 24) / 255.0) else 0
                            val raw = rawDecoded[i]
                            val yuv = raw.pixels.getValue(x to y)
                            val encoded = encoderSamples.getValue(i).pixels.single { it.x == x && it.y == y }
                            Log.i("CortoTitleAlpha", "TITLE_ALPHA_PIXEL " + JSONObject()
                                .put("frame", i).put("ptsUs", frame.actualPresentationTimeUs)
                                .put("x", x).put("y", y).put("rasterArgb", argb.toUInt().toString(16)).put("alpha", argb ushr 24)
                                .put("expected", expectedPixel).put("previewRgb", (frame.bitmap.getPixel(x, y) and 0xffffff).toString(16))
                                .put("encoderRgb", encoded.rgb.toString(16)).put("encoderY", encoded.luma)
                                .put("decodedRgb", (decoded[i].getPixel(x, y) and 0xffffff).toString(16))
                                .put("decodedY", yuv.first).put("decodedCb", yuv.second).put("decodedCr", yuv.third)
                                .put("decodedPtsUs", raw.timeUs).put("decoder", raw.codec).toString())
                            assertEquals("Native encoder probe PTS", plan.schedule.frame(i).projectTimeUs,
                                encoderSamples.getValue(i).presentationTimeUs)
                            assertGray(expectedPixel, encoded.rgb, 8, "pre-encoder linear alpha frame=$i at=$x,$y")
                            assertEquals("Written grayscale Y must match actual pre-encoder RGB exactly.",
                                (16 + 219 * ((encoded.rgb shr 16 and 255) * .2126 +
                                    (encoded.rgb shr 8 and 255) * .7152 + (encoded.rgb and 255) * .0722) / 255).roundToInt(),
                                encoded.luma)
                            assertEquals("Written neutral Cb", 128, encoded.cb)
                            assertEquals("Written neutral Cr", 128, encoded.cr)
                        }
                        assertEquals(plan.schedule.frame(i).projectTimeUs, frame.actualPresentationTimeUs)
                        assertGray(expected, frame.bitmap.getPixel(point.first, point.second), 8, "actual preview frame=$i")
                        assertGray(expected, decoded[i].getPixel(point.first, point.second), 14, "independent decoded frame=$i")
                        val edgeExpected = if (i in 2..4)
                            srgbCodeToBt709(edgePixel and 255, (edgePixel ushr 24) / 255.0) else 0
                        assertGray(edgeExpected, frame.bitmap.getPixel(edge.first, edge.second), 8, "premultiplied preview edge=$i")
                        val decodedEdge = decoded[i].getPixel(edge.first, edge.second)
                        Log.i("CortoTitleAlpha", "TITLE_ALPHA_QUALITY " + JSONObject()
                            .put("classification", "lossy-decoded-AA-quality-not-a-pass-fail-gate")
                            .put("frame", i).put("x", edge.first).put("y", edge.second).put("expected", edgeExpected)
                            .put("decodedRgb", (decodedEdge and 0xffffff).toString(16))
                            .put("errorR", (decodedEdge shr 16 and 255) - edgeExpected)
                            .put("errorG", (decodedEdge shr 8 and 255) - edgeExpected)
                            .put("errorB", (decodedEdge and 255) - edgeExpected).toString())
                        assertHalfCoverageShape(raster, decoded[i], i in 2..4, i)
                    } finally { frame.bitmap.recycle() }
                }
            } finally { decoded.forEach(Bitmap::recycle) }
        }
        assertEquals(hash, sourceHash(source))
        assertEquals(66_666L, plan.project.sequence.staticTitle!!.startUs)
    }

    @Test fun titleAcrossBothSeamsPreservesMonoStereoSourceAudioClockAndAllMarkers() {
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val granted = mutableListOf<ProjectSource>()
        try {
            for (channels in 1..2) {
                val a = SequenceRenderFixtures.source(context, 1, channels = channels).also(granted::add)
                val b = SequenceRenderFixtures.source(context, 2, channels = channels).also(granted::add)
                val original = SequenceRenderFixtures.sequence(a, b)
                val hashes = original.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
                val title = StaticTitle(id(), "HH", 100_000, 1_600_000, fontSize = .08, rgb = 0xffffff,
                    alignment = TitleAlignment.START, box = TitleBox(.1, .1, .35, .15))
                val project = original.withTitle(TitleChange(title, CanvasVisual()))
                val plan = SequenceRenderPlanner(context).plan(project, 7, SequenceRenderProfile.P720P30_V1)
                assertEquals(51, plan.schedule.frameCount)
                assertTrue(plan.sources.all { it.audioChannels == channels && it.audioSampleRate == 48_000 })
                val output = render(plan)
                val evidence = SequenceRenderOracle.decode(context, Uri.fromFile(output), channels)
                SequenceRenderOracle.assertPrimaryFrames(evidence.frames)
                assertEquals(channels, evidence.audioChannels)
                assertEquals(3 * channels, evidence.audioOffsetsUs.size)
                evidence.audioOffsetsUs.forEach { offset ->
                    assertTrue("Title/source AAC $channels-channel marker exceeds unchanged 50 ms gate: $offset us",
                        abs(offset) <= 50_000)
                }
                evidence.frames.forEachIndexed { index, frame ->
                    assertTrue("Independently decoded title/AAC video PTS frame=$index: ${frame.timeUs}",
                        abs(frame.timeUs - plan.schedule.frame(index).projectTimeUs) <= 1)
                }
                val clock = SequenceAacPresentationClock.inspect(output)
                clock.requireExpectedDuration(plan.schedule.durationUs)
                val titleFrames = mutableListOf<String>()
                StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
                    assertTrue("Title ink must avoid the qualified corner, bit and audio/flash marker probes.",
                        raster.proof.inkLeft > 96 && raster.proof.inkRight < 1184 &&
                            raster.proof.inkTop > 64 && raster.proof.inkBottom < 240)
                    val point = opaquePoint(raster.bitmap)
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(output.path)
                        val video = (0 until extractor.trackCount).single {
                            extractor.getTrackFormat(it).getString("mime") == "video/avc"
                        }
                        val format = extractor.getTrackFormat(video)
                        extractor.selectTrack(video)
                        val count = decodeSamples(extractor, format) { codec, index, info ->
                            val frame = titleFrames.size
                            assertTrue("Unexpected extra decoded title frame.", frame < 51)
                            assertTrue(abs(info.presentationTimeUs - plan.schedule.frame(frame).projectTimeUs) <= 1)
                            val image = requireNotNull(codec.getOutputImage(index))
                            try {
                                val plane = image.planes[0]
                                val crop = image.cropRect
                                val luma = plane.buffer.get(plane.buffer.position() +
                                    (crop.top + point.second) * plane.rowStride +
                                    (crop.left + point.first) * plane.pixelStride).toInt() and 255
                                // Known base Y=110 in this marker-free fixture region; opaque white title Y=235.
                                val visible = frame in 3..47
                                assertEquals("End-exclusive title interval at independently decoded frame=$frame",
                                    visible, info.presentationTimeUs >= title.startUs && info.presentationTimeUs < title.endUs)
                                assertTrue("Actual title visibility $channels-channel frame=$frame pts=${info.presentationTimeUs} Y=$luma",
                                    abs(luma - if (visible) 235 else 110) <= 10)
                                titleFrames += "${info.presentationTimeUs}:$luma:${if (visible) "title" else "source"}"
                            } finally { image.close() }
                        }
                        assertEquals(51, count)
                        assertEquals(51, titleFrames.size)
                    } finally { extractor.release() }
                }
                assertEquals(hashes, project.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
                Log.i("CortoTitleAudio", "TITLE_SOURCE_AAC channels=$channels profile=${plan.profile} " +
                    "durationUs=${plan.schedule.durationUs} frames=${evidence.frames.size} " +
                    "title=[${title.startUs},${title.endUs}) audioOffsetsUs=${evidence.audioOffsetsUs} " +
                    "sourceHashes=$hashes videoTitleLedger=$titleFrames")
            }
        } finally {
            val base = InstrumentationRegistry.getInstrumentation().targetContext
            val media = ProjectMedia(ProjectStore(base), MediaAccess(base))
            granted.map { Uri.parse(it.uri) }.distinct().filter { it !in previousGrants }.forEach { media.releaseUnused(it) }
        }
    }

    @Test fun compareBypassesClipAdjustmentsButNeverTheCompositionTitle() {
        val source = source()
        val project = project(source, CanvasVisual())
        val adjusted = project.withVisuals(VisualChange(clips = mapOf(
            project.sequence.clips.single().id to ClipVisual(contrast = 0.0),
        )))
        val plan = SequenceRenderPlanner(context).plan(adjusted, 3)
        val fingerprint = plan.fingerprint
        StaticTitleLayout.rasterize(adjusted.sequence.staticTitle!!, CanvasVisual()).use { raster ->
            val point = opaquePoint(raster.bitmap)
            val edited = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false })
            val compare = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false }, adjusted.sequence.clips.single().id)
            try {
                assertGray(srgbCodeToBt709(128), edited.bitmap.getPixel(point.first, point.second), 8, "edited title")
                assertGray(srgbCodeToBt709(128), compare.bitmap.getPixel(point.first, point.second), 8, "compare title")
                assertTrue(abs((edited.bitmap.getPixel(10, 10) and 255) - (compare.bitmap.getPixel(10, 10) and 255)) > 40)
                assertEquals(fingerprint, plan.fingerprint)
            } finally { edited.bitmap.recycle(); compare.bitmap.recycle() }
        }
    }

    @Test fun allThreeCanvasesPreserveNativeTitlePlacementInActualPreviewAndDecodedOutput() {
        val source = source()
        for (aspect in CanvasAspect.entries) {
            val project = project(source, CanvasVisual(aspect))
            val plan = SequenceRenderPlanner(context).plan(project, 2)
            val decoded = VisualRenderFixtures.decode(render(plan), aspect.width, aspect.height, 3)
            val preview = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false })
            StaticTitleLayout.rasterize(project.sequence.staticTitle!!, CanvasVisual(aspect)).use { raster ->
                try {
                    val point = opaquePoint(raster.bitmap)
                    assertEquals(aspect.width, preview.bitmap.width); assertEquals(aspect.height, preview.bitmap.height)
                    assertGray(srgbCodeToBt709(128), preview.bitmap.getPixel(point.first, point.second), 8, "native title $aspect")
                    assertGray(srgbCodeToBt709(128), decoded[0].getPixel(point.first, point.second), 14, "decoded title $aspect")
                } finally { decoded.forEach(Bitmap::recycle); preview.bitmap.recycle() }
            }
        }
    }

    @Test fun approvalThreeBindsNativeProofWhileLegacyApprovalsKeepTheirExactCodecsAndFingerprints() {
        val source = source()
        val plan = SequenceRenderPlanner(context).plan(project(source, CanvasVisual()), 4)
        val approval = RenderApproval(plan, true)
        val text = RenderApprovalJson.encode(approval)
        assertEquals(3L, JSONObject(text).longValue("schemaVersion"))
        assertEquals(approval, RenderApprovalJson.decode(text))
        assertEquals(text, RenderApprovalJson.encode(RenderApprovalJson.decode(text)))
        for (mutate in listOf<(JSONObject) -> Unit>(
            { it.getJSONObject("titleProof").put("rasterSha256", "d".repeat(64)) },
            { it.getJSONObject("titleProof").put("fallbackStatus", "IDENTICAL_FONT") },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONObject("staticTitle").put("text", "Changed") },
            { it.put("schemaVersion", 4) },
        )) assertThrows(Exception::class.java) { RenderApprovalJson.decode(JSONObject(text).also(mutate)) }
        for (canvas in listOf(null, CanvasVisual())) {
            val legacyProject = plan.project.copy(sequence = EditSequence(plan.project.sequence.id,
                plan.project.sources, plan.project.sequence.clips, canvas))
            val old = RenderApproval(SequenceRenderPlanner(context).plan(legacyProject, 4), true)
            val oldText = RenderApprovalJson.encode(old)
            assertEquals(if (canvas == null) 1L else 2L, JSONObject(oldText).longValue("schemaVersion"))
            assertEquals(oldText, RenderApprovalJson.encode(RenderApprovalJson.decode(oldText)))
            assertEquals(old.plan.fingerprint, RenderApprovalJson.decode(oldText).plan.fingerprint)
        }
        val legacyTitleProof = plan.titleProof!!.copy(
            profile = LEGACY_TITLE_RENDER_PROFILE,
            titleFingerprint = titleFingerprint(plan.project.sequence.staticTitle!!, LEGACY_TITLE_RENDER_PROFILE),
            layoutPaddingLeft = 0, layoutPaddingRight = 0,
        )
        val legacyTitleApproval = RenderApproval(SequenceRenderPlan(plan.project, plan.projectRevision,
            plan.profile, plan.sources, titleProof = legacyTitleProof), true)
        val legacyTitleText = RenderApprovalJson.encode(legacyTitleApproval)
        assertFalse(JSONObject(legacyTitleText).getJSONObject("titleProof").has("layoutPaddingRight"))
        assertEquals(legacyTitleApproval, RenderApprovalJson.decode(legacyTitleText))
        assertEquals(legacyTitleText, RenderApprovalJson.encode(RenderApprovalJson.decode(legacyTitleText)))
        assertThrows(IllegalArgumentException::class.java) { verifiedTitleRaster(legacyTitleApproval.plan)?.close() }
        val store = ProjectStore(context)
        store.create(plan.project)
        val record = ExportJobRecord(id(), approval, "content://owned/fresh", ExportJobState.INTERRUPTED, "Interrupted")
        val jobs = ExportJobStore(context)
        jobs.save(ExportJobSnapshot(record, setOf(record.destination)))
        assertEquals(record, jobs.load().record)
        val journal = EditorJournal(context)
        journal.save(EditorSession(projectId = plan.project.id, renderApproval = approval))
        assertEquals(approval, journal.load().renderApproval)
    }

    @Test fun changedNativeRasterProofFailsBeforeAnyDestinationOrWorkspaceAccess() {
        val plan = SequenceRenderPlanner(context).plan(project(source(), CanvasVisual()), 4)
        val changed = SequenceRenderPlan(plan.project, plan.projectRevision, plan.profile, plan.sources,
            titleProof = plan.titleProof!!.copy(rasterSha256 = "d".repeat(64)))
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw AssertionError("Changed title accessed a destination/source provider.")
        }
        val workspace = RenderWorkspace(id(), plan.sources.map { it.sourceId })
        val error = assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(guarded).execute(RenderApproval(changed, true), Uri.parse("content://owned/output"), workspace, { false })
        }
        assertTrue(error.message.orEmpty().contains("Title font/layout/raster changed"))
        assertFalse(RenderWorkspaceFiles(context, workspace).directory.exists())
    }

    private fun project(source: ProjectSource, canvas: CanvasVisual): EditProject = EditProject(
        id(), "Title", EditSequence(id(), listOf(source), listOf(
            SequenceClip(clipId(source), source.id, 0, 100_000, 0)), canvas, title()))
    private fun title() = StaticTitle(id(), "HH", 0, 100_000, fontSize = .08, rgb = 0x808080,
        alignment = TitleAlignment.START, box = TitleBox(.05, .05, .3, .3))
    private fun clipId(source: ProjectSource) = legacyNodeId(source.id, "title-test-clip")
    private fun source(): ProjectSource {
        val file = File(root, "source-${id()}.mp4")
        VisualRenderFixtures.write(file)
        return ProjectSource(id(), Uri.fromFile(file).toString(), file.name, 1_000_000)
    }
    private fun sourceHash(source: ProjectSource) = renderHash(File(requireNotNull(Uri.parse(source.uri).path)).readBytes())
    private fun render(plan: SequenceRenderPlan, probe: VisualEncoderProbe? = null): File {
        val output = File(root, "output-${id()}.mp4").apply { check(createNewFile()) }
        val workspace = RenderWorkspace(id(), plan.sources.map { it.sourceId }).also(workspaces::add)
        Media3SequenceRenderer(context, probe).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace, { false })
        return output
    }
    private fun opaquePoint(bitmap: Bitmap): Pair<Int, Int> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (y in 1 until bitmap.height - 1) for (x in 1 until bitmap.width - 1) {
            if ((-1..1).all { dy -> (-1..1).all { dx -> pixels[(y + dy) * bitmap.width + x + dx] ushr 24 == 255 } })
                return x to y
        }
        throw AssertionError("Native title raster has no opaque interior oracle point.")
    }
    private fun antialiasedPoint(bitmap: Bitmap): Pair<Int, Int> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val index = pixels.indexOfFirst { it ushr 24 in 48..208 }
        assertTrue("Native title raster must expose a partial-coverage pixel.", index >= 0)
        return index % bitmap.width to index / bitmap.width
    }
    private data class AlphaDecodedFrame(
        val timeUs: Long,
        val codec: String,
        val pixels: Map<Pair<Int, Int>, Triple<Int, Int, Int>>,
    )
    private fun decodeAlphaSamples(file: File, points: List<Pair<Int, Int>>): List<AlphaDecodedFrame> {
        val extractor = MediaExtractor()
        val frames = mutableListOf<AlphaDecodedFrame>()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString("mime") == "video/avc" }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            decodeSamples(extractor, format) { codec, index, info ->
                check(frames.size < 6) { "Alpha diagnostic decoded beyond its six-frame fixture." }
                val image = requireNotNull(codec.getOutputImage(index))
                try {
                    val crop = image.cropRect
                    fun sample(p: Int, x: Int, y: Int): Int {
                        val plane = image.planes[p]
                        return plane.buffer.get(plane.buffer.position() + y * plane.rowStride + x * plane.pixelStride).toInt() and 255
                    }
                    frames += AlphaDecodedFrame(info.presentationTimeUs, codec.name, points.associate { (x, y) ->
                        val sx = crop.left + x; val sy = crop.top + y
                        (x to y) to Triple(sample(0, sx, sy), sample(1, sx / 2, sy / 2), sample(2, sx / 2, sy / 2))
                    })
                } finally { image.close() }
            }
            assertEquals(6, frames.size)
            return frames
        } finally { extractor.release() }
    }
    private fun srgbCodeToBt709(code: Int, alpha: Double = 1.0): Int {
        val s = code / 255.0
        val linear = (if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)) * alpha
        return ((if (linear < .018) 4.5 * linear else 1.099 * linear.pow(.45) - .099) * 255).roundToInt()
    }
    private fun assertHalfCoverageShape(raster: TitleRaster, decoded: Bitmap, visible: Boolean, frame: Int) {
        // Fixed source-fixture black patch, not an observed-image crop or an alignment search.
        val width = 320
        val height = 360
        assertTrue(raster.proof.inkLeft >= 0 && raster.proof.inkTop >= 0 &&
            raster.proof.inkRight < width && raster.proof.inkBottom < height)
        val referencePixels = IntArray(width * height)
        val decodedPixels = IntArray(width * height)
        raster.bitmap.getPixels(referencePixels, 0, width, 0, 0, width, height)
        decoded.getPixels(decodedPixels, 0, width, 0, 0, width, height)
        val reference = BooleanArray(referencePixels.size) { visible && referencePixels[it] ushr 24 >= 128 }
        // Half LINEAR foreground coverage over black, then BT.709 encoding; not half sRGB or half encoded RGB.
        val threshold = srgbCodeToBt709(128, .5)
        val observed = BooleanArray(decodedPixels.size) {
            val rgb = decodedPixels[it]
            2126 * (rgb shr 16 and 255) + 7152 * (rgb shr 8 and 255) + 722 * (rgb and 255) >= threshold * 10_000
        }
        val result = TitleShapeOracle.compare(width, height, reference, observed)
        Log.i("CortoTitleAlpha", "TITLE_ALPHA_SHAPE " + JSONObject()
            .put("frame", frame).put("metric", "fixed-50%-coverage-contours-bidirectional-Linf-radius1-output-pixel")
            .put("encodedThreshold", threshold).put("referenceAlphaThreshold", 128)
            .put("referenceBounds", result.referenceBounds?.fields().toString())
            .put("decodedBounds", result.decodedBounds?.fields().toString())
            .put("maximumBoundsDelta", result.maximumBoundsDelta)
            .put("referenceContourPixels", result.referenceContourPixels).put("decodedContourPixels", result.decodedContourPixels)
            .put("missingReferenceContourPixels", result.missingReferenceContourPixels)
            .put("extraDecodedContourPixels", result.extraDecodedContourPixels).put("matches", result.matches).toString())
        assertTrue("Decoded full-glyph shape frame=$frame violates fixed half-coverage bounds/contours <=1 output pixel: $result",
            result.matches)
    }
    private fun assertGray(expected: Int, actual: Int, tolerance: Int, label: String) {
        for (shift in listOf(16, 8, 0)) assertTrue("$label channel=$shift expected=$expected actual=${actual shr shift and 255}",
            abs(expected - (actual shr shift and 255)) <= tolerance)
    }
    private fun id() = UUID.randomUUID().toString()
}
