package org.libreframe.app

import android.graphics.Bitmap
import android.content.ContextWrapper
import android.media.MediaExtractor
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
import kotlin.math.min
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class VisualRenderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private val workspaces = mutableListOf<RenderWorkspace>()
    private val grantedSources = mutableListOf<ProjectSource>()
    private var previousGrants = emptySet<Uri>()
    @Before fun setUp() {
        root = File(context.cacheDir, "visual-render-${id()}").apply { check(mkdirs()) }
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
    }
    @After fun tearDown() {
        workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
        grantedSources.map { Uri.parse(it.uri) }.distinct().filter { it !in previousGrants }.forEach { MediaAccess(context).releaseRead(it) }
        assertTrue(root.deleteRecursively())
    }

    @Test fun squareAndPortraitRetainQualifiedMonoStereoNativeAudioClockAndMarkers() {
        for (channels in 1..2) {
            val a = SequenceRenderFixtures.source(context, 1, channels = channels).also(grantedSources::add)
            val b = SequenceRenderFixtures.source(context, 2, channels = channels).also(grantedSources::add)
            val original = SequenceRenderFixtures.sequence(a, b)
            val hashes = original.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            for (aspect in listOf(CanvasAspect.SQUARE, CanvasAspect.PORTRAIT)) {
                val project = original.copy(sequence = EditSequence(original.sequence.id, original.sources,
                    original.sequence.clips, CanvasVisual(aspect)))
                val plan = SequenceRenderPlanner(context).plan(project, 7)
                val output = render(plan)
                verifySequenceOutput(output, plan) { false }
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(output.path)
                    val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString("mime") == "audio/mp4a-latm" }
                    val format = extractor.getTrackFormat(track)
                    assertEquals(48_000, format.getInteger("sample-rate"))
                    assertEquals(channels, format.getInteger("channel-count"))
                    val clock = SequenceAacPresentationClock.inspect(output)
                    clock.requireExpectedDuration(plan.schedule.durationUs)
                    selectRenderTrackFromStart(extractor, track)
                    val offsets = SequenceRenderOracle.decodeAudio(extractor, format, channels, clock)
                    assertEquals(3 * channels, offsets.size)
                    offsets.forEach { assertTrue("Visual $aspect audio marker exceeded 50 ms: $it", abs(it) <= 50_000) }
                } finally { extractor.release() }
            }
            assertEquals(hashes, original.sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
        }
    }

    @Test fun threeExactUprightProfilesRenderSolidBackgroundAndSingleNativeTarget() {
        val source = source()
        val originalHash = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
        for (aspect in CanvasAspect.entries) {
            val canvas = CanvasVisual(aspect, 0x336699)
            val visual = ClipVisual(scale = .5)
            val plan = plan(source, canvas, visual)
            val output = render(plan)
            val decoded = VisualRenderFixtures.decode(output, aspect.width, aspect.height, 3)
            val preview = Media3HeadlessSequencePreview(context).captureFrame(plan, 2, { false })
            try {
                assertEquals(2, preview.frameIndex); assertEquals(7L, preview.projectRevision)
                assertEquals(plan.schedule.frame(2).projectTimeUs, preview.actualPresentationTimeUs)
                assertEquals(aspect.width, preview.bitmap.width); assertEquals(aspect.height, preview.bitmap.height)
                for ((x, y) in listOf(16 to 16, aspect.width - 17 to 16, 16 to aspect.height - 17)) {
                    VisualRenderFixtures.assertRgb(canvas.rgb, decoded[2].getPixel(x, y), "export solid $aspect")
                    VisualRenderFixtures.assertRgb(canvas.rgb, preview.bitmap.getPixel(x, y), "actual preview solid $aspect")
                }

                assertPatchMapping(source, canvas, visual, preview.bitmap, decoded[2])
            } finally { preview.bitmap.recycle(); decoded.forEach(Bitmap::recycle) }
        }
        assertEquals(originalHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
    }

    @Test fun applyPreflightRejectsSubpixelCropWithoutChangingAcceptedBytesAndRetriesAreExact(): Unit {
        val source = source()
        val project = EditProject.create("Visual acceptance", source.uri, source.displayName, source.durationUs)
        val isolated = object : ContextWrapper(context) { override fun getFilesDir() = root }
        val store = ProjectStore(isolated)
        val created = store.create(project)
        val file = File(File(root, "projects"), "${project.id}.json")
        val original = file.readBytes()
        assertThrows(IllegalArgumentException::class.java) {
            store.commitVisuals(project.id, 0, "subpixel", VisualChange(
                clips = mapOf(created.selectedClipId!! to ClipVisual(crop = NormalizedCrop(right = .001)))))
        }
        assertArrayEquals(original, file.readBytes())
        val change = VisualChange(CanvasVisual(CanvasAspect.SQUARE), mapOf(created.selectedClipId!! to ClipVisual(mirrorX = true)))
        val changed = store.commitVisuals(project.id, 0, "accepted", change)
        val accepted = file.readBytes()
        assertEquals(changed, store.commitVisuals(project.id, 0, "accepted", change))
        assertArrayEquals(accepted, file.readBytes())
        assertEquals(changed, ProjectStore(isolated).readEditState(project.id))
        assertEquals(changed.revision, store.readVisualState(project.id)!!.revision)
    }

    @Test fun metadataAndUserRotationsMirrorsCropScaleTranslationMapReferencePatches() {
        for (metadata in listOf(0, 90, 180, 270)) {
            val source = source(metadata)
            val before = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
            for ((index, rotation) in listOf(0, 90, 180, 270).withIndex()) {
                val visual = ClipVisual(NormalizedCrop(.1, .1, .9, .9), rotation,
                    mirrorX = index and 1 != 0, mirrorY = index and 2 != 0,
                    positionX = .1, positionY = -.1, scale = .8)
                val canvas = CanvasVisual(CanvasAspect.SQUARE, 0x204060)
                val plan = plan(source, canvas, visual)
                val output = render(plan)
                val decoded = VisualRenderFixtures.decode(output, canvas.aspect.width, canvas.aspect.height, 3)
                val preview = Media3HeadlessSequencePreview(context).captureFrame(plan, 1, { false })
                try { assertPatchMapping(source, canvas, visual, preview.bitmap, decoded[1], metadata) }
                finally { preview.bitmap.recycle(); decoded.forEach(Bitmap::recycle) }
            }
            assertEquals(before, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        }
    }

    @Test fun fitBarsHaveOnePixelBoundaryAndFillCropsInsteadOfStretching() {
        val source = source()
        val canvas = CanvasVisual(CanvasAspect.SQUARE)
        val fitPlan = plan(source, canvas, ClipVisual())
        val fit = VisualRenderFixtures.decode(render(fitPlan), 720, 720, 3)
        val fillPlan = plan(source, canvas, ClipVisual(fitMode = VisualFitMode.FILL))
        val fill = VisualRenderFixtures.decode(render(fillPlan), 720, 720, 3)
        val native = Media3HeadlessSequencePreview(context).captureFrame(fillPlan, 0, { false })
        val sourcePixels = VisualRenderFixtures.decode(File(Uri.parse(source.uri).path!!), 320, 180, 30)
        try {
            val firstVisible = (0 until 360).first { (fit[0].getPixel(630, it) shr 16 and 255) > 64 }
            assertTrue("FIT boundary drifted more than one pixel: $firstVisible", abs(firstVisible + .5 - 157.5) <= 1)
            for (patch in listOf(1, 2, 5, 6)) {
                val sx = (patch % 4) * 80 + 40
                val sy = (patch / 4) * 90 + 45
                val x = (sx - 160) * 4 + 360
                val y = sy * 4
                val rgb = sourcePixels[0].getPixel(sx, sy)
                VisualRenderFixtures.assertRgb(rgb, fill[0].getPixel(x, y), "FILL export retained scale")
                VisualRenderFixtures.assertRgb(rgb, native.bitmap.getPixel(x, y), "FILL native retained scale")
            }
        } finally {
            fit.forEach(Bitmap::recycle); fill.forEach(Bitmap::recycle)
            sourcePixels.forEach(Bitmap::recycle); native.bitmap.recycle()
        }
    }

    @Test fun linearColorNeutralExtremesResetAndEphemeralCompareMatchIndependentRgbReference() {
        val source = source()
        val canvas = CanvasVisual()
        val sourcePixels = VisualRenderFixtures.decode(File(Uri.parse(source.uri).path!!), 320, 180, 30)
        try {
            for (visual in listOf(ClipVisual(), ClipVisual(exposureEv = 1.0, contrast = .75, saturation = 1.25),
                ClipVisual(exposureEv = -2.0, contrast = 2.0, saturation = 0.0), ClipVisual(exposureEv = 2.0, contrast = 0.0, saturation = 2.0))) {
                val plan = plan(source, canvas, visual)
                val fingerprint = plan.fingerprint
                val decoded = VisualRenderFixtures.decode(render(plan), 1280, 720, 3)
                val preview = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false })
                val compare = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false }, plan.project.sequence.clips.single().id)
                try {
                    for (patch in 0..7) {
                        val sx = (patch % 4) * 80 + 40
                        val sy = (patch / 4) * 90 + 45
                        val original = sourcePixels[0].getPixel(sx, sy)
                        val expected = VisualRenderFixtures.reference(original, visual)
                        val x = sx * 4; val y = sy * 4
                        VisualRenderFixtures.assertRgb(expected, preview.bitmap.getPixel(x, y), "linear actual preview patch=$patch $visual")
                        VisualRenderFixtures.assertRgb(expected, decoded[0].getPixel(x, y), "linear export patch=$patch $visual")
                        VisualRenderFixtures.assertRgb(original, compare.bitmap.getPixel(x, y), "ephemeral original patch=$patch")
                    }
                    assertEquals(fingerprint, plan.fingerprint)
                    assertEquals(ClipVisual(), visual.resetAdjustments())
                } finally { preview.bitmap.recycle(); compare.bitmap.recycle(); decoded.forEach(Bitmap::recycle) }
            }
        } finally { sourcePixels.forEach(Bitmap::recycle) }
    }

    @Test fun visualApprovalsRoundTripWithoutChangingLegacyApprovalSchemaOrFingerprint() {
        val source = source()
        val visual = RenderApproval(plan(source, CanvasVisual(CanvasAspect.PORTRAIT), ClipVisual(mirrorY = true)), true)
        val text = RenderApprovalJson.encode(visual)
        assertEquals(2L, JSONObject(text).longValue("schemaVersion"))
        assertEquals(visual, RenderApprovalJson.decode(text))
        val changed = JSONObject(text)
        changed.getJSONObject("project").getJSONObject("sequence").getJSONObject("canvas").put("rgb", 1)
        assertThrows(IllegalArgumentException::class.java) { RenderApprovalJson.decode(changed) }
        val legacyProject = visual.project.copy(sequence = EditSequence(visual.project.sequence.id, visual.project.sources,
            visual.project.sequence.clips.map { it.copy(visual = ClipVisual()) }))
        val legacy = RenderApproval(SequenceRenderPlanner(context).plan(legacyProject, 7), true)
        val old = RenderApprovalJson.encode(legacy)
        assertEquals(1L, JSONObject(old).longValue("schemaVersion"))
        assertEquals(legacy, RenderApprovalJson.decode(old))
        assertEquals(old, RenderApprovalJson.encode(RenderApprovalJson.decode(old)))
    }

    private fun assertPatchMapping(
        source: ProjectSource, canvas: CanvasVisual, visual: ClipVisual, preview: Bitmap, export: Bitmap, metadata: Int = 0,
    ) {
        val sourcePixels = VisualRenderFixtures.decode(File(Uri.parse(source.uri).path!!), 320, 180, 30)
        try {
            val sideways = metadata in setOf(90, 270)
            val width = if (sideways) 180.0 else 320.0
            val height = if (sideways) 320.0 else 180.0
            val croppedWidth = width * (visual.crop.right - visual.crop.left)
            val croppedHeight = height * (visual.crop.bottom - visual.crop.top)
            val userSideways = visual.rotationDegrees in setOf(90, 270)
            val fit = min(canvas.aspect.width / (if (userSideways) croppedHeight else croppedWidth),
                canvas.aspect.height / (if (userSideways) croppedWidth else croppedHeight)) * visual.scale
            fun rotate(x: Double, y: Double, degrees: Int): Pair<Double, Double> = when (degrees) {
                0 -> x to y; 90 -> -y to x; 180 -> -x to -y; else -> y to -x
            }
            for (patch in 0..7) {
                val sx = (patch % 4) * 80 + 40
                val sy = (patch / 4) * 90 + 45
                val oriented = rotate(sx - 160.0, sy - 90.0, metadata)
                val mirrored = oriented.first * (if (visual.mirrorX) -1 else 1) to
                    oriented.second * (if (visual.mirrorY) -1 else 1)
                val turned = rotate(mirrored.first, mirrored.second, visual.rotationDegrees)
                val x = (canvas.aspect.width * (.5 + visual.positionX) + turned.first * fit).roundToInt()
                val y = (canvas.aspect.height * (.5 + visual.positionY) + turned.second * fit).roundToInt()
                val rgb = sourcePixels[0].getPixel(sx, sy)
                VisualRenderFixtures.assertRgb(rgb, preview.getPixel(x, y), "matrix actual preview metadata=$metadata patch=$patch $visual")
                VisualRenderFixtures.assertRgb(rgb, export.getPixel(x, y), "matrix export metadata=$metadata patch=$patch $visual")
            }
        } finally { sourcePixels.forEach(Bitmap::recycle) }
    }

    private fun source(rotation: Int = 0): ProjectSource {
        val file = File(root, "source-${id()}.mp4")
        VisualRenderFixtures.write(file, rotation)
        return ProjectSource(id(), Uri.fromFile(file).toString(), file.name, 1_000_000)
    }
    private fun plan(source: ProjectSource, canvas: CanvasVisual, visual: ClipVisual): SequenceRenderPlan {
        val project = EditProject(id(), "Visual reference", EditSequence(id(), listOf(source), listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0, visual)), canvas))
        return SequenceRenderPlanner(context).plan(project, 7)
    }
    private fun render(plan: SequenceRenderPlan): File {
        val output = File(root, "output-${id()}.mp4").apply { check(createNewFile()) }
        val workspace = RenderWorkspace(id(), plan.project.sources.map { it.id }).also(workspaces::add)
        Media3SequenceRenderer(context).execute(RenderApproval(plan, true), Uri.fromFile(output), workspace, { false })
        return output
    }
    private fun id() = UUID.randomUUID().toString()
}
