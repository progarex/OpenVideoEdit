package org.libreframe.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class PlatformDissolveEditingNativeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private var oldGrants = emptySet<Uri>()
    private var uris = emptyList<Uri>()
    private val ledger = JSONObject().put("scope", "Unexposed native dissolve with current visual/layer/mix primitives")

    @get:Rule val outcome = object : TestWatcher() {
        override fun succeeded(description: Description) { ledger.put("testPassed", true) }
        override fun failed(error: Throwable, description: Description) {
            ledger.put("testPassed", false).put("failure", error.stackTraceToString().take(16384))
        }
        override fun finished(description: Description) {
            MusicAcceptanceLedger.write("platform-dissolve-editing", ledger.put("testCase", description.methodName))
        }
    }

    @Before fun prepareOwnedRoot() {
        check(!ExportJobs.get(context).isBusy)
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        root = File(context.cacheDir.canonicalFile, "platform-editing-native-${id()}").apply { check(mkdirs()) }
        for (name in listOf("render-a-mono.mp4", "render-b-mono.mp4", "render-f35-music-stereo.m4a",
            "render-graphic-1.png", "render-graphic-2.png", "render-graphic-3.png")) {
            check(ProjectStore(context).sourceUsage("content://org.libreframe.app.test.media/$name") == SourceUsage.UNUSED)
        }
    }

    @After fun closeOwnedSources() {
        var allUnused = true
        uris.forEach {
            if (ProjectStore(context).sourceUsage(it.toString()) == SourceUsage.UNUSED) {
                if (it !in oldGrants) MediaAccess(context).releaseRead(it)
            } else {
                allUnused = false
                ledger.put("retainedSourceAccess", true)
            }
        }
        if (::root.isInitialized && allUnused) check(root.deleteRecursively())
    }

    @Test fun existingTransformsLayersAndProjectClockMusicSurviveSharedDissolvePreviewAndExport() {
        val a = SequenceRenderFixtures.source(context, 1, channels = 1).also { uris += Uri.parse(it.uri) }
        val b = SequenceRenderFixtures.source(context, 2, channels = 1).also { uris += Uri.parse(it.uri) }
        val musicSource = MusicAudioFixtures.acceptanceSource(context).also { uris += Uri.parse(it.uri) }
        val assets = (1..3).map { index ->
            val uri = GraphicRenderFixtures.publish(context, index, when (index) {
                1 -> 0xffff0000.toInt(); 2 -> 0xff804020.toInt(); else -> 0xff0000ff.toInt()
            })
            assertEquals(uri, MediaFixtures.grant(requireNotNull(uri.lastPathSegment)))
            MediaAccess(context).acquireRead(uri, MediaFixtures.flags)
            uris += uri
            val probe = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
                probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        }
        val project = DissolveEditingFixtures.project(a, b, musicSource, assets)
        val clips = project.sequence.clips
        val originalHashes = uris.associate { it.toString() to SequenceRenderFixtures.hash(context, it) }
        val expected = DissolveEditingFixtures.referencePcm(MusicAudioFixtures.decode(context, a), MusicAudioFixtures.decode(context, b),
            MusicAudioFixtures.decode(context, musicSource))
        val bytes = ByteBuffer.allocate(expected.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        expected.forEach(bytes::putShort)
        val expectedPcmHash = renderHash(bytes.array())
        val baseline = SequenceRenderPlanner(context).plan(project, 7)
        assertEquals(expectedPcmHash, baseline.audioMixProof!!.analysis.pcmSha256)
        val mapping = CrossDissolveMapping(project, baseline.sources, clips[0].id, clips[1].id)
        val plan = PlatformDissolvePlan.withEditingGraph(context, baseline, mapping)
        assertEquals(project, plan.baseline.project)
        assertEquals(expectedPcmHash, plan.audioProof!!.pcmSha256)
        assertEquals(2, plan.audioProof!!.outputChannels)
        val points = DissolveEditingFixtures.glyphPoints(project)
        val oracle = PlatformEditingGraphOracle(context, Uri.parse(a.uri), Uri.parse(b.uri), points.first, points.second)
        val renderer = PlatformDissolveRenderer(context)
        val preview = renderer.captureFrame(plan, 18)
        val previewEvidence = oracle.preview(preview)
        val output = File(root, "editing.mp4").apply { check(createNewFile()) }
        val receipt = renderer.export(plan, output)
        assertEquals(51, receipt.videoFrameCount)
        assertEquals(MusicAcceptanceLedger.hash(output), receipt.sha256)
        val videoEvidence = oracle.export(output)
        val decoded = ShortArray(81_600 * 2)
        val covered = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), 2,
            SequenceAacPresentationClock.inspect(output), 1_700_000) { frame, channel, value ->
            decoded[frame * 2 + channel] = value
        }
        assertEquals(81_600L, covered)
        DissolveEditingFixtures.assertAudio(expected, decoded, ledger)
        val resources = PlatformDissolveResources.snapshot()
        assertEquals(0, resources.activeDecoders); assertEquals(0, resources.activeEncoders)
        assertEquals(0, resources.activeAudioDecoders); assertEquals(0, resources.activeAudioEncoders)
        assertEquals(0, resources.activeAudioExtractors)
        assertTrue(resources.peakTotalDecoders <= 2); assertTrue(resources.peakTotalEncoders <= 1)
        assertTrue(resources.allResourcesReleased); assertFalse(resources.nativeAudioCleanupUncertain)
        val gl = requireNotNull(resources.compositor)
        assertEquals(0, gl.currentInputs); assertEquals(0, gl.currentTextures)
        assertEquals(0, gl.currentContexts); assertFalse(gl.callbackThreadAlive)
        assertFalse(gl.nativeCleanupUncertain)
        assertEquals(TextOverlayResourceSnapshot(0, 0, 0, 0, 0, 0), TextOverlayResources.snapshot())
        assertEquals(GraphicRasterResources(0, 0, 0, 0), GraphicRasterBudget.snapshot())
        originalHashes.forEach { (uri, hash) ->
            assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri)))
            assertEquals(SourceUsage.UNUSED, ProjectStore(context).sourceUsage(uri))
        }
        ledger.put("decodedVideoFrames", videoEvidence.frames).put("decodedAudioFrames", covered)
            .put("previewSceneError", previewEvidence.sceneError).put("exportSceneError", videoEvidence.sceneError)
            .put("previewInkError", previewEvidence.inkError).put("exportInkError", videoEvidence.inkError)
            .put("independentPcmSha256", expectedPcmHash).put("preparedPcmSha256", plan.audioProof!!.pcmSha256)
            .put("allOriginalHashesAndGraphRetained", true).put("allOwnedResourcesReleased", true)
            .put("productionTransitionUiOrServiceIntegration", false)
    }

    private fun id() = UUID.randomUUID().toString()
}
