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

@RunWith(AndroidJUnit4::class)
class PlatformDissolveAudioNativeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private var sources = emptyList<ProjectSource>()
    private var oldGrants = emptySet<Uri>()
    private val ledger = JSONObject().put("scope", "Unexposed platform dissolve plus unchanged source-audio hard cuts")

    @get:Rule val outcome = object : TestWatcher() {
        override fun succeeded(description: Description) { ledger.put("testPassed", true) }
        override fun failed(error: Throwable, description: Description) {
            ledger.put("testPassed", false).put("failure", error.stackTraceToString().take(16384))
        }
        override fun finished(description: Description) {
            MusicAcceptanceLedger.write("platform-dissolve-audio", ledger.put("testCase", description.methodName))
        }
    }

    @Before fun prepareOwnedRoot() {
        check(!ExportJobs.get(context).isBusy)
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        root = File(context.cacheDir.canonicalFile, "platform-dissolve-audio-${UUID.randomUUID()}").apply { check(mkdirs()) }
    }

    @After fun closeOwnedSources() {
        var allUnused = true
        sources.forEach {
            if (ProjectStore(context).sourceUsage(it.uri) == SourceUsage.UNUSED) {
                if (Uri.parse(it.uri) !in oldGrants) MediaAccess(context).releaseRead(Uri.parse(it.uri))
            } else {
                allUnused = false
                ledger.put("retainedSourceAccess", true)
            }
        }
        if (::root.isInitialized && allUnused) check(root.deleteRecursively())
    }

    @Test fun monoHardCutsKeepIndependentPcmAndCommonAvClockWhileVideoDissolves() = verify(1)
    @Test fun stereoHardCutsKeepIndependentPcmAndCommonAvClockWhileVideoDissolves() = verify(2)

    private fun verify(channels: Int) {
        val suffix = if (channels == 1) "mono" else "stereo"
        for (name in listOf("render-a-$suffix.mp4", "render-b-$suffix.mp4")) {
            check(ProjectStore(context).sourceUsage("content://org.libreframe.app.test.media/$name") == SourceUsage.UNUSED)
        }
        sources = listOf(SequenceRenderFixtures.source(context, 1, channels = channels))
        sources += SequenceRenderFixtures.source(context, 2, channels = channels)
        val originalPcm = sources.map { MusicAudioFixtures.decode(context, it) }
        val expected = ShortArray(81_600 * channels)
        var write = 0
        for ((sourceIndex, first, end) in listOf(Triple(0, 4800, 33600),
            Triple(1, 9600, 43200), Triple(0, 52800, 72000))) {
            val count = (end - first) * channels
            originalPcm[sourceIndex].copyInto(expected, write, first * channels, end * channels)
            write += count
        }
        assertEquals(expected.size, write)
        val bytes = ByteBuffer.allocate(expected.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        expected.forEach(bytes::putShort)
        val expectedHash = renderHash(bytes.array())
        val project = SequenceRenderFixtures.sequence(sources[0], sources[1])
        val baseline = SequenceRenderPlanner(context).plan(project, 7)
        val mapping = CrossDissolveMapping(project, baseline.sources,
            project.sequence.clips[0].id, project.sequence.clips[1].id)
        val plan = PlatformDissolvePlan.withHardCutAudio(context, baseline, mapping)
        val audio = requireNotNull(plan.audioProof)
        assertEquals(channels, audio.outputChannels)
        assertEquals(81_600L, audio.frameCount)
        assertEquals("Audio must use only the baseline trim ranges, never the visual dissolve handles.",
            expectedHash, audio.pcmSha256)
        ledger.put("channels", channels).put("independentBaselinePcmSha256", expectedHash)
            .put("preparedPcmSha256", audio.pcmSha256).put("preparedAudioFrames", audio.frameCount)
        val oracle = CrossDissolveOracle.create(context, Uri.parse(sources[0].uri), Uri.parse(sources[1].uri), channels)
        val renderer = PlatformDissolveRenderer(context)
        val preview = renderer.captureFrame(plan, 18)
        val previewEvidence = oracle.verifyPreview(preview.frameIndex, preview.width, preview.height,
            preview.argb, preview.projectTimeUs)
        ledger.put("previewMaxRgbError", previewEvidence.maxRgbError)
        val output = File(root, "hard-cut-$suffix.mp4").apply { check(createNewFile()) }
        val receipt = renderer.export(plan, output)
        assertEquals(51, receipt.videoFrameCount)
        assertEquals(1_700_000L, receipt.durationUs)
        assertEquals(MusicAcceptanceLedger.hash(output), receipt.sha256)
        val video = oracle.verifyExport(output)
        val decoded = SequenceRenderOracle.decode(context, Uri.fromFile(output), channels,
            assertFrames = { frames ->
                assertEquals(51, frames.size)
                frames.forEachIndexed { index, frame ->
                    if (index !in 15..20) {
                        assertEquals(if (index in 21..38) 2 else 1, frame.source)
                        assertEquals(when (index) {
                            in 0..14 -> index + 3
                            in 21..38 -> index - 12
                            else -> index - 6
                        }, frame.sourceFrame)
                    }
                }
            }, expectedDurationUs = 1_700_000, expectedFrameCount = 51)
        val covered = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), channels,
            SequenceAacPresentationClock.inspect(output), 1_700_000)
        assertEquals(81_600L, covered)
        assertTrue(decoded.audioOffsetsUs.all { kotlin.math.abs(it) <= 50_000 })
        val resources = PlatformDissolveResources.snapshot()
        assertEquals(0, resources.activeDecoders)
        assertEquals(0, resources.activeEncoders)
        assertEquals(2, resources.peakDecoders)
        assertEquals(1, resources.peakEncoders)
        assertEquals(0, resources.activeAudioDecoders)
        assertEquals(0, resources.activeAudioEncoders)
        assertEquals(0, resources.activeAudioExtractors)
        assertTrue(resources.peakAudioDecoders <= 1)
        assertTrue(resources.peakAudioEncoders <= 1)
        assertTrue(resources.peakTotalDecoders <= 2)
        assertTrue(resources.peakTotalEncoders <= 1)
        assertFalse(resources.nativeAudioCleanupUncertain)
        assertTrue(resources.allResourcesReleased)
        val gl = requireNotNull(resources.compositor)
        assertEquals(0, gl.currentInputs)
        assertEquals(0, gl.currentContexts)
        assertFalse(gl.callbackThreadAlive)
        assertFalse(gl.nativeCleanupUncertain)
        sources.forEach { assertEquals(SourceUsage.UNUSED, ProjectStore(context).sourceUsage(it.uri)) }
        oracle.assertOriginalsUnchanged()
        ledger.put("channels", channels).put("independentBaselinePcmSha256", expectedHash)
            .put("preparedPcmSha256", audio.pcmSha256).put("decodedAudioFrames", covered)
            .put("audioOffsetsUs", JSONArray(decoded.audioOffsetsUs)).put("commonAvGateUs", 50_000)
            .put("decodedVideoFrames", video.frameCount).put("genuineMixtureFrames", video.blendedFrameCount)
            .put("previewMaxRgbError", previewEvidence.maxRgbError).put("exportMaxRgbError", video.maxRgbError)
            .put("peakOwnedVideoDecoders", resources.peakDecoders).put("peakOwnedEncoders", resources.peakEncoders)
            .put("peakTotalDecoders", resources.peakTotalDecoders).put("peakTotalEncoders", resources.peakTotalEncoders)
            .put("peakAudioDecoders", resources.peakAudioDecoders).put("peakAudioEncoders", resources.peakAudioEncoders)
            .put("allResourcesReleased", true).put("sourceAudioPolicy", "Unchanged baseline hard cuts; no crossfade or audio handles")
            .put("originalHashesUnchanged", true).put("productionTransitionUiOrServiceIntegration", false)
    }
}
