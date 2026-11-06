package org.libreframe.app

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class PlatformDissolveNativeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private var sources = emptyList<ProjectSource>()
    private var previousGrants = emptySet<Uri>()
    private val ledger = JSONObject().put("scope", "Unexposed silent-video platform dissolve feasibility, not a production transition")

    @get:Rule val outcome = object : TestWatcher() {
        override fun succeeded(description: Description) { ledger.put("testPassed", true) }
        override fun failed(error: Throwable, description: Description) {
            ledger.put("testPassed", false).put("failure", error.stackTraceToString().take(16384))
        }
        override fun finished(description: Description) {
            MusicAcceptanceLedger.write("platform-dissolve-native", ledger.put("testCase", description.methodName))
        }
    }

    @Before fun prepareOwnedSources() {
        check(!ExportJobs.get(context).isBusy) { "Do not interrupt an existing export." }
        for (name in listOf("render-a.mp4", "render-b.mp4")) {
            check(ProjectStore(context).sourceUsage("content://org.libreframe.app.test.media/$name") == SourceUsage.UNUSED) {
                "The source fixture is already referenced; do not overwrite it."
            }
        }
        previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        root = File(context.cacheDir.canonicalFile, "platform-dissolve-native-${UUID.randomUUID()}").apply { check(mkdirs()) }
        sources = listOf(SequenceRenderFixtures.source(context, 1))
        sources += SequenceRenderFixtures.source(context, 2)
    }

    @After fun closeOwnedSources() {
        var allUnused = true
        for (source in sources) {
            val uri = Uri.parse(source.uri)
            if (ProjectStore(context).sourceUsage(source.uri) == SourceUsage.UNUSED) {
                if (uri !in previousGrants) MediaAccess(context).releaseRead(uri)
            } else {
                allUnused = false
                ledger.put("retainedSourceAccess", true)
            }
        }
        if (::root.isInitialized && allUnused) check(root.deleteRecursively())
    }

    @Test fun genuineLinearLightPreviewAndFiftyOneFrameExportRespectTwoDecoderOwnership() {
        val project = SequenceRenderFixtures.sequence(sources[0], sources[1])
        val baseline = SequenceRenderPlanner(context).plan(project, 7)
        val mapping = CrossDissolveMapping(project, baseline.sources,
            project.sequence.clips[0].id, project.sequence.clips[1].id)
        val plan = PlatformDissolvePlan(baseline, mapping)
        val oracle = CrossDissolveOracle.create(context, Uri.parse(sources[0].uri), Uri.parse(sources[1].uri))
        val renderer = PlatformDissolveRenderer(context)
        val preview = renderer.captureFrame(plan, 18)
        assertEquals(18, preview.frameIndex)
        assertEquals(600_000L, preview.projectTimeUs)
        assertEquals(mapOf(sources[0].id to 700_000L, sources[1].id to 200_000L),
            preview.sourcePresentationTimesUs)
        val previewEvidence = oracle.verifyPreview(preview.frameIndex, preview.width, preview.height,
            preview.argb, preview.projectTimeUs)
        val bitmap = Bitmap.createBitmap(preview.argb, preview.width, preview.height, Bitmap.Config.ARGB_8888)
        try {
            File(context.filesDir, "platform-dissolve-preview.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        val afterPreview = PlatformDissolveResources.snapshot()
        assertEquals(0, afterPreview.activeDecoders)
        assertEquals(0, afterPreview.activeEncoders)
        assertEquals(2, afterPreview.peakDecoders)
        assertEquals(0, afterPreview.peakEncoders)
        assertClosedNativeResources(afterPreview)

        val output = File(root, "dissolve.mp4").apply { check(createNewFile()) }
        val receipt = renderer.export(plan, output)
        assertEquals(51, receipt.videoFrameCount)
        assertEquals(1_700_000L, receipt.durationUs)
        assertEquals(output.length(), receipt.byteCount)
        assertEquals(MusicAcceptanceLedger.hash(output), receipt.sha256)
        val exported = oracle.verifyExport(output)
        assertEquals(51, exported.frameCount)
        assertEquals(5, exported.blendedFrameCount)
        val packets = MediaExtractor()
        try {
            packets.setDataSource(output.path)
            val video = (0 until packets.trackCount).single {
                packets.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            assertEquals(1, packets.trackCount)
            packets.selectTrack(video)
            var index = 0
            while (packets.sampleTrackIndex >= 0) {
                assertTrue(kotlin.math.abs(packets.sampleTime - renderFrameTimeUs(index)) <= 1)
                index++
                if (!packets.advance()) break
            }
            assertEquals(51, index)
        } finally { packets.release() }
        val resources = PlatformDissolveResources.snapshot()
        assertEquals(0, resources.activeDecoders)
        assertEquals(0, resources.activeEncoders)
        assertEquals(2, resources.peakDecoders)
        assertEquals(1, resources.peakEncoders)
        assertClosedNativeResources(resources)
        sources.forEach {
            assertEquals("Closed native work must not retain an unexplained source pin.",
                SourceUsage.UNUSED, ProjectStore(context).sourceUsage(it.uri))
        }

        assertThrows(IllegalArgumentException::class.java) { renderer.export(plan, output) }
        assertEquals(receipt.sha256, MusicAcceptanceLedger.hash(output))
        assertThrows(CancellationException::class.java) { renderer.captureFrame(plan, 18) { true } }
        assertEquals(0, PlatformDissolveResources.snapshot().activeDecoders)
        oracle.assertOriginalsUnchanged()
        ledger.put("decodedVideoFrames", exported.frameCount).put("genuineMixtureFrames", exported.blendedFrameCount)
            .put("previewFrame", 18).put("previewMaxRgbError", previewEvidence.maxRgbError)
            .put("exportMaxRgbError", exported.maxRgbError).put("rgbTolerance", CrossDissolveOracle.RGB_TOLERANCE)
            .put("encodedPacketPtsToleranceUs", 1)
            .put("peakOwnedDecoders", resources.peakDecoders).put("peakOwnedEncoders", resources.peakEncoders)
            .put("liveOwnedDecodersAfterClose", resources.activeDecoders).put("originalHashesUnchanged", true)
            .put("outputSha256", receipt.sha256).put("mappingFingerprint", mapping.fingerprint)
            .put("productionTransitionUiOrServiceIntegration", false)
    }

    private fun assertClosedNativeResources(resources: PlatformDissolveResourceSnapshot) {
        assertTrue(resources.allResourcesReleased)
        assertEquals(sources.map { it.id }.toSet(), resources.decoderInitializations.keys)
        assertTrue(resources.decoderInitializations.values.all { it == 1 })
        val gl = requireNotNull(resources.compositor)
        assertEquals(2, gl.peakInputs)
        assertEquals(0, gl.currentInputs)
        assertEquals(0, gl.currentTextures)
        assertEquals(0, gl.currentSurfaces)
        assertEquals(0, gl.currentSurfaceTextures)
        assertEquals(0, gl.currentContexts)
        assertFalse(gl.callbackThreadAlive)
        assertFalse(gl.nativeCleanupUncertain)
        assertTrue(gl.closed)
    }
}
