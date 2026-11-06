package org.libreframe.app

import android.content.ContentResolver
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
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
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ManualCaptionRenderTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private val workspaces = mutableListOf<RenderWorkspace>()
    private var grant: Uri? = null

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "caption-render-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }

    @After fun tearDown() {
        workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
        grant?.let { MediaAccess(context).releaseRead(it) }
        assertEquals(TextOverlayResourceSnapshot(0, 0, 0, 0, 0, 0), TextOverlayResources.snapshot())
        assertEquals(GraphicRasterResources(0, 0, 0, 0), GraphicRasterBudget.snapshot())
        assertTrue(root.deleteRecursively())
    }

    @Test fun unequalProjectClockCuesShareNativeGlyphsAndExportBetweenPngAndExistingTitle() {
        val videoFile = File(root, "video.mp4")
        VisualRenderFixtures.write(videoFile)
        val video = ProjectSource(id(), Uri.fromFile(videoFile).toString(), videoFile.name, 1_000_000)
        val uri = MediaFixtures.grant("render-graphic-1.png")
        val access = MediaAccess(context)
        if (!access.hasReadGrant(uri)) { access.acquireRead(uri, MediaFixtures.flags); grant = uri }
        assertEquals(uri, GraphicRenderFixtures.publish(context, 1, 0xffff0000.toInt()))
        val metadata = GraphicAssetProbe(context).probe(uri)
        val asset = GraphicAsset(id(), metadata.uri, metadata.displayName, metadata.width, metadata.height,
            metadata.encodedBytes, metadata.sha256, rightsConfirmed = true)
        val layer = GraphicOverlay(id(), asset.id, 0, 200_000, .125, .25, .2)
        val style = CaptionStyle(fontSize = .06, rgb = 0x00ff00, alignment = TitleAlignment.START,
            box = TitleBox(.075, .16, .15, .20))
        val captions = CaptionTrack(id(), listOf(
            CaptionCue(id(), "HH", 33_333, 100_000),
            CaptionCue(id(), "HH", 133_333, 166_667),
        ), style)
        val title = captions.cues.first().asTitle(style).copy(id = id(), text = "H", startUs = 0,
            endUs = 200_000, rgb = 0xffffff)
        val project = EditProject(id(), "Manual caption native proof", EditSequence(id(), listOf(video), listOf(
            SequenceClip(id(), video.id, 300_000, 400_000, 0),
            SequenceClip(id(), video.id, 600_000, 700_000, 100_000),
        ), CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(layer), captionTrack = captions))
        val originalHashes = project.renderSourceUris.associateWith { SequenceRenderFixtures.hash(context, Uri.parse(it)) }
        val plan = SequenceRenderPlanner(context).plan(project, 2)
        assertEquals(listOf(null, captions.cues[0].id, captions.cues[0].id, null, captions.cues[1].id, null),
            (0 until 6).map { captions.activeAt(renderFrameTimeUs(it))?.id })
        val encoded = RenderApprovalJson.encode(RenderApproval(plan, true))
        assertEquals(7L, JSONObject(encoded).longValue("schemaVersion"))
        assertEquals(9L, JSONObject(encoded).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(RenderApproval(plan, true), RenderApprovalJson.decode(encoded))
        val hostile = JSONObject(encoded).also {
            it.getJSONObject("captionProof").getJSONArray("cues").getJSONObject(1)
                .getJSONObject("titleProof").put("rasterSha256", "d".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(hostile) }
        assertThrows(UnsupportedOperationException::class.java) {
            (requireNotNull(plan.captionProof).cues as MutableList).clear()
        }
        val legacy = project.copy(sequence = EditSequence(project.sequence.id, project.sources, project.sequence.clips,
            project.sequence.canvas, title, graphicAssets = listOf(asset), graphicOverlays = listOf(layer)))
        val legacyPlan = SequenceRenderPlan(legacy, 2, plan.profile, plan.sources,
            titleProof = plan.titleProof, graphicProofs = plan.graphicProofs)
        val legacyEncoded = RenderApprovalJson.encode(RenderApproval(legacyPlan))
        assertEquals(6L, JSONObject(legacyEncoded).longValue("schemaVersion"))
        assertEquals(legacyPlan, RenderApprovalJson.decode(legacyEncoded).plan)

        val points = StaticTitleLayout.rasterize(captions.cues[0].asTitle(style), CanvasVisual()).use { cueRaster ->
            StaticTitleLayout.rasterize(title, CanvasVisual()).use { titleRaster ->
                val captionPoint = point(cueRaster.bitmap) { x, y ->
                    titleRaster.bitmap.getPixel(x, y) ushr 24 == 0 && x in 90..225 && y in 110..245
                }
                val titlePoint = point(titleRaster.bitmap) { x, y -> x in 90..225 && y in 110..245 }
                captionPoint to titlePoint
            }
        }
        val output = File(root, "output.mp4").apply { check(createNewFile()) }
        val workspace = renderWorkspace(id(), project).also(workspaces::add)
        val trace = SequenceRenderTrace()
        Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace, trace, { false })
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 6)
        try {
            for (index in 0 until 6) {
                val visible = index in listOf(1, 2, 4)
                val frame = Media3HeadlessSequencePreview(context).captureFrame(plan, index, { false })
                try {
                    assertEquals(plan.schedule.frame(index).projectTimeUs, frame.actualPresentationTimeUs)
                    val expectedCaption = if (visible) 0x00ff00 else 0xff0000
                    assertColor(expectedCaption, frame.bitmap, points.first, 8, "native cue frame=$index")
                    assertColor(expectedCaption, decoded[index], points.first, 14, "decoded cue frame=$index")
                    assertColor(0xffffff, frame.bitmap, points.second, 8, "existing title above caption")
                    assertColor(0xffffff, decoded[index], points.second, 14, "decoded existing title")
                    assertColor(frame.bitmap.getPixel(points.first.first, points.first.second),
                        decoded[index], points.first, 16, "native preview/export parity")
                } finally { frame.bitmap.recycle() }
                assertEquals(TextOverlayResourceSnapshot(0, 0, 0, 0, 0, 0), TextOverlayResources.snapshot())
            }
        } finally { decoded.forEach(Bitmap::recycle) }
        val resources = trace.snapshot()
        assertTrue(resources.activeResources.values.all { it == 0 })
        for (key in listOf("captionBitmap", "captionTexture", "titleBitmap", "titleTexture"))
            assertEquals("At most one live owned $key", 1, resources.peakResources.getValue(key))
        originalHashes.forEach { (sourceUri, hash) ->
            assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(sourceUri)))
        }
        val changedProof = requireNotNull(plan.captionProof).let { proof ->
            CaptionRenderProof(proof.profile, proof.trackFingerprint, proof.cues.mapIndexed { index, cue ->
                if (index == 1) cue.copy(titleProof = cue.titleProof.copy(rasterSha256 = "d".repeat(64))) else cue
            })
        }
        val changed = SequenceRenderPlan(project, 2, plan.profile, plan.sources, titleProof = plan.titleProof,
            graphicProofs = plan.graphicProofs, captionProof = changedProof)
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw AssertionError("Unreviewed caption accessed a provider.")
        }
        val untouched = renderWorkspace(id(), project)
        val failure = assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(guarded).execute(RenderApproval(changed, true),
                Uri.parse("content://owned/output"), untouched, { false })
        }
        assertTrue(failure.message.orEmpty().contains("CAPTION_FONT_CHANGED"))
        assertFalse(RenderWorkspaceFiles(context, untouched).directory.exists())
        GraphicRenderFixtures.publish(context, 1, 0xff0000ff.toInt())
        val refused = File(root, "refused.mp4").apply { check(createNewFile()) }
        val refusedWorkspace = renderWorkspace(id(), project).also(workspaces::add)
        assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(refused), refusedWorkspace, { false })
        }
        assertEquals(0L, refused.length())
    }

    private fun point(bitmap: Bitmap, accept: (Int, Int) -> Boolean): Pair<Int, Int> {
        for (y in 1 until bitmap.height - 1) for (x in 1 until bitmap.width - 1)
            if (accept(x, y) && (-1..1).all { dy -> (-1..1).all { dx ->
                bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
            } }) return x to y
        throw AssertionError("Native shaped glyph has no opaque interior oracle point.")
    }

    private fun assertColor(expected: Int, bitmap: Bitmap, point: Pair<Int, Int>, tolerance: Int, label: String) {
        val actual = bitmap.getPixel(point.first, point.second)
        for (shift in listOf(16, 8, 0)) assertTrue("$label channel=$shift expected=$expected actual=$actual",
            abs((expected shr shift and 255) - (actual shr shift and 255)) <= tolerance)
    }

    private fun id() = UUID.randomUUID().toString()
}
