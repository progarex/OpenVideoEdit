package org.libreframe.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** One focused API-36 generated-fixture proof, not another device/stress qualification matrix. */
@RunWith(AndroidJUnit4::class)
class GraphicRenderTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private val workspaces = mutableListOf<RenderWorkspace>()
    private val grants = mutableListOf<Uri>()

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "graphic-render-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }

    @After fun tearDown() {
        workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
        grants.forEach { MediaAccess(context).releaseRead(it) }
        assertEquals(GraphicRasterResources(0, 0, 0, 0), GraphicRasterBudget.snapshot())
        assertTrue(root.deleteRecursively())
    }

    @Test fun threePngLayersShareLinearAlphaTimingTitleOrderAndDecodedExportAndRetainChangedOriginals() {
        assumeTrue("This bounded native fixture is assigned to API 36 only.", Build.VERSION.SDK_INT == 36)
        val videoFile = File(root, "video.mp4")
        VisualRenderFixtures.write(videoFile)
        val video = ProjectSource(id(), Uri.fromFile(videoFile).toString(), videoFile.name, 1_000_000)
        val assets = listOf(0xffff0000.toInt(), 0x8000ff00.toInt(), 0xff0000ff.toInt()).mapIndexed { index, argb ->
            val uri = MediaFixtures.grant("render-graphic-${index + 1}.png")
            val access = MediaAccess(context)
            if (!access.hasReadGrant(uri)) { access.acquireRead(uri, MediaFixtures.flags); grants += uri }
            assertEquals(uri, GraphicRenderFixtures.publish(context, index + 1, argb))
            val metadata = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), metadata.uri, metadata.displayName, metadata.width, metadata.height,
                metadata.encodedBytes, metadata.sha256, rightsConfirmed = true)
        }
        val layers = listOf(
            GraphicOverlay(id(), assets[0].id, 0, 200_000, .125, .25, .2, opacity = 1.0),
            GraphicOverlay(id(), assets[1].id, 66_666, 133_334, .125, .25, .2, opacity = .5),
            GraphicOverlay(id(), assets[2].id, 0, 200_000, .125, .25, .2, opacity = 0.0),
        )
        val title = StaticTitle(id(), "HH", 0, 200_000, fontSize = .04, rgb = 0xffffff,
            alignment = TitleAlignment.START, box = TitleBox(.075, .15, .2, .3))
        val project = EditProject(id(), "Three original PNGs", EditSequence(id(), listOf(video), listOf(
            SequenceClip(id(), video.id, 0, 100_000, 0),
            SequenceClip(id(), video.id, 100_000, 200_000, 100_000),
        ), CanvasVisual(), title, graphicAssets = assets, graphicOverlays = layers))
        val originalHashes = project.renderSourceUris.associateWith { SequenceRenderFixtures.hash(context, Uri.parse(it)) }
        val plan = SequenceRenderPlanner(context).plan(project, 0)
        assertEquals(3, plan.graphicProofs.size)
        assertApprovalSerialization(plan)
        assertEquals(project.renderSourceIds.toList(), plan.allRenderSources.map { it.sourceId })
        assertEquals(1, plan.allSources.size)
        assertThrows(UnsupportedOperationException::class.java) { (plan.graphicProofs as MutableList).clear() }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(project, plan.projectRevision, plan.profile, plan.sources, titleProof = plan.titleProof)
        }
        val output = render(plan)
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 6)
        try {
            val colorPoint = 160 to 240
            val titlePoint = StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
                (110 until 155).asSequence().flatMap { y -> (100 until 220).asSequence().map { x -> x to y } }
                    .first { (x, y) -> raster.bitmap.getPixel(x, y) ushr 24 == 255 }
            }
            for (index in 0 until 6) {
                val alpha = if (index in 2..4) (128 / 255.0) * .5 else 0.0
                val expected = (code(1 - alpha) shl 16) or (code(alpha) shl 8)
                val preview = Media3HeadlessSequencePreview(context).captureFrame(plan, index, { false })
                try {
                    assertEquals(plan.schedule.frame(index).projectTimeUs, preview.actualPresentationTimeUs)
                    assertColor(expected, preview.bitmap.getPixel(colorPoint.first, colorPoint.second), 8, "linear PNG preview frame=$index")
                    assertColor(expected, decoded[index].getPixel(colorPoint.first, colorPoint.second), 14, "independent decoded PNG frame=$index")
                    assertColor(0xffffff, preview.bitmap.getPixel(titlePoint.first, titlePoint.second), 8, "title above all PNGs")
                    assertColor(preview.bitmap.getPixel(colorPoint.first, colorPoint.second),
                        decoded[index].getPixel(colorPoint.first, colorPoint.second), 16, "shared preview/export graph")
                } finally { preview.bitmap.recycle() }
            }
            fun assertVariant(changed: List<GraphicOverlay>, expected: Int, label: String) {
                val candidate = project.withGraphics(GraphicChange(assets, changed))
                val review = SequenceRenderPlanner(context).plan(candidate, plan.projectRevision)
                assertEquals(plan.allRenderSources, review.allRenderSources)
                val preview = Media3HeadlessSequencePreview(context).captureFrame(review, 3, { false })
                try { assertColor(expected, preview.bitmap.getPixel(colorPoint.first, colorPoint.second), 8, label) }
                finally { preview.bitmap.recycle() }
                assertNotEquals(plan.fingerprint, review.fingerprint)
            }
            assertVariant(listOf(layers[1], layers[0], layers[2]), 0xff0000, "red above green after reorder")
            assertVariant(listOf(layers[0], layers[1].copy(visible = false), layers[2]), 0xff0000, "hidden layer is not composited")
            assertVariant(listOf(layers[0], layers[1], layers[2].copy(opacity = 1.0)), 0x0000ff, "opaque top PNG wins")
        } finally { decoded.forEach(Bitmap::recycle) }
        originalHashes.forEach { (uri, hash) -> assertEquals("Original bytes never rewritten", hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        val unchanged = project
        GraphicRenderFixtures.publish(context, 3, 0xffffffff.toInt())
        assertThrows(IllegalArgumentException::class.java) {
            Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false })
        }
        val refusedOutput = File(root, "refused.mp4").apply { check(createNewFile()) }
        val failedWorkspace = renderWorkspace(id(), project).also(workspaces::add)
        assertThrows(IllegalArgumentException::class.java) {
            Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(refusedOutput), failedWorkspace, { false })
        }
        assertEquals(0L, refusedOutput.length())
        assertEquals(unchanged, project)
        assets.forEach { assertTrue(MediaAccess(context).hasReadGrant(Uri.parse(it.uri))) }
        assertEquals(GraphicRasterResources(0, 0, 0, 0), GraphicRasterBudget.snapshot())
    }

    private fun render(plan: SequenceRenderPlan): File {
        val output = File(root, "output-${id()}.mp4").apply { check(createNewFile()) }
        val workspace = renderWorkspace(id(), plan.project).also(workspaces::add)
        Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace, { false })
        return output
    }

    private fun assertApprovalSerialization(plan: SequenceRenderPlan) {
        val unconfirmed = RenderApproval(plan)
        val encoded = RenderApprovalJson.encode(unconfirmed)
        val json = JSONObject(encoded)
        assertEquals(6L, json.longValue("schemaVersion"))
        assertEquals(8L, json.getJSONObject("project").longValue("schemaVersion"))
        assertFalse(RenderApprovalJson.decode(encoded).confirmed)
        assertEquals(unconfirmed, RenderApprovalJson.decode(encoded))
        assertEquals(RenderApproval(plan, true), RenderApprovalJson.decode(RenderApprovalJson.encode(RenderApproval(plan, true))))
        val mutated = JSONObject(encoded).also {
            val proof = it.getJSONArray("graphicProofs").getJSONObject(0)
            val replacement = if (proof.stringValue("decodedPixelSha256") == "f".repeat(64)) "e".repeat(64) else "f".repeat(64)
            proof.put("decodedPixelSha256", replacement)
        }
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(mutated) }
        val reordered = JSONObject(encoded).also {
            val layers = it.getJSONObject("project").getJSONObject("sequence").getJSONArray("graphicOverlays")
            val first = layers.getJSONObject(0)
            layers.put(0, layers.getJSONObject(1)); layers.put(1, first)
        }
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(reordered) }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(plan.project, plan.projectRevision + 1, plan.profile, plan.sources,
                titleProof = plan.titleProof, graphicProofs = plan.graphicProofs, fingerprint = plan.fingerprint)
        }
        val sequence = plan.project.sequence
        val plain = plan.project.copy(sequence = EditSequence(sequence.id, sequence.sources, sequence.clips))
        val plainPlan = SequenceRenderPlan(plain, 0, visualRenderProfile(plain), plan.sources)
        val plainEncoded = RenderApprovalJson.encode(RenderApproval(plainPlan))
        assertEquals(1L, JSONObject(plainEncoded).longValue("schemaVersion"))
        assertEquals(plainPlan, RenderApprovalJson.decode(plainEncoded).plan)
        val visual = plain.copy(sequence = EditSequence(sequence.id, sequence.sources, sequence.clips, CanvasVisual()))
        val visualPlan = SequenceRenderPlan(visual, 0, visualRenderProfile(visual), plan.sources)
        val visualEncoded = RenderApprovalJson.encode(RenderApproval(visualPlan))
        assertEquals(2L, JSONObject(visualEncoded).longValue("schemaVersion"))
        assertEquals(visualPlan, RenderApprovalJson.decode(visualEncoded).plan)
        val titled = graphicAvProject(plan.project)
        val titlePlan = SequenceRenderPlan(titled, 0, visualRenderProfile(titled), plan.sources, titleProof = plan.titleProof)
        val titleEncoded = RenderApprovalJson.encode(RenderApproval(titlePlan))
        assertEquals(3L, JSONObject(titleEncoded).longValue("schemaVersion"))
        assertEquals(titlePlan, RenderApprovalJson.decode(titleEncoded).plan)
    }

    private fun code(linear: Double): Int = ((if (linear < .018) 4.5 * linear else 1.099 * linear.pow(.45) - .099) * 255).roundToInt()
    private fun assertColor(expected: Int, actual: Int, tolerance: Int, label: String) {
        for (shift in listOf(16, 8, 0)) assertTrue("$label channel=$shift expected=${expected shr shift and 255} actual=${actual shr shift and 255}",
            abs((expected shr shift and 255) - (actual shr shift and 255)) <= tolerance)
    }
    private fun id() = UUID.randomUUID().toString()
}
