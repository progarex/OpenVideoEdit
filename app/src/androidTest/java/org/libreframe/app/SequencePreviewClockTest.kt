package org.libreframe.app

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.math.abs

/** Actual original-source paused preview only; no encoded-export playback or realtime claim. */
@RunWith(AndroidJUnit4::class)
class SequencePreviewClockTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun diagnosticTraceIsQuietByDefaultAndRetainsOnlyFortyEightCappedEntries() {
        val logged = mutableListOf<String>()
        val trace = SequencePreviewDiagnosticTrace(logInfo = { logged += it })
        repeat(100) { trace.record("event=$it\n" + "x".repeat(5_000)) }
        assertTrue("Default preview diagnostics must not emit INFO logs.", logged.isEmpty())
        val entries = trace.snapshot()
        assertEquals(48, entries.size)
        assertTrue(entries.first().startsWith("event=52 "))
        assertTrue(entries.last().startsWith("event=99 "))
        entries.forEach {
            assertEquals(1024, it.length)
            assertTrue(it.endsWith(" [truncated]"))
            assertFalse(it.contains('\n'))
        }
        trace.record("later")
        assertEquals("A diagnostic snapshot must not be a live mutable queue.", 48, entries.size)
        assertTrue(entries.last().startsWith("event=99 "))
    }

    @Test
    fun diagnosticInfoLoggingRequiresExplicitOptInAndUsesTheSameCappedEntries() {
        val logged = mutableListOf<String>()
        val trace = SequencePreviewDiagnosticTrace(detailedInfoLogging = true, logInfo = { logged += it })
        trace.record("nativeUs=33333")
        trace.record("long=" + "x".repeat(5_000))
        assertEquals(trace.snapshot(), logged)
        assertEquals("nativeUs=33333", logged.first())
        assertEquals(1024, logged.last().length)
    }

    @Test
    @OptIn(markerClass = [UnstableApi::class])
    fun sharedProcessorBackpressurePreservesNativeFactoryRenderAndLifecycleContracts() {
        for (automatic in listOf(false, true)) {
            var pending = 0
            var ready = false
            var registrations = 0
            var flushes = 0
            var releases = 0
            var renderedNs = Long.MIN_VALUE
            val native = Proxy.newProxyInstance(
                VideoFrameProcessor::class.java.classLoader, arrayOf(VideoFrameProcessor::class.java),
            ) { _, method, arguments ->
                when (method.name) {
                    "getPendingInputFrameCount" -> pending
                    "registerInputFrame" -> {
                        registrations++
                        if (ready) pending++
                        ready
                    }
                    "renderOutputFrame" -> { renderedNs = arguments!![0] as Long; null }
                    "flush" -> { pending = 0; flushes++; null }
                    "release" -> { releases++; null }
                    else -> error("Unexpected native processor call: ${method.name}")
                }
            } as VideoFrameProcessor
            val requestedContext = context
            val debug = DebugViewProvider.NONE
            val color = ColorInfo.SDR_BT709_LIMITED
            val executor = Executor { it.run() }
            val listener = object : VideoFrameProcessor.Listener {}
            var creations = 0
            val nativeFactory = VideoFrameProcessor.Factory {
                    actualContext, actualDebug, actualColor, actualAutomatic, actualExecutor, actualListener ->
                assertSame(requestedContext, actualContext)
                assertSame(debug, actualDebug)
                assertSame(color, actualColor)
                assertEquals(automatic, actualAutomatic)
                assertSame(executor, actualExecutor)
                assertSame(listener, actualListener)
                creations++
                native
            }
            val processor = SequenceVideoFrameProcessorFactory(nativeFactory).create(
                requestedContext, debug, color, automatic, executor, listener,
            )
            assertEquals(1, creations)
            assertFalse("Native stream-not-ready refusal must propagate.", processor.registerInputFrame())
            ready = true
            assertTrue(processor.registerInputFrame())
            assertFalse("One native pending frame must retain the next decoder buffer.", processor.registerInputFrame())
            assertEquals(2, registrations)
            pending = 5
            assertFalse("An already-overfull native queue must also backpressure.", processor.registerInputFrame())
            assertEquals(2, registrations)
            processor.renderOutputFrame(VideoFrameProcessor.RENDER_OUTPUT_FRAME_WITH_PRESENTATION_TIME)
            assertEquals(VideoFrameProcessor.RENDER_OUTPUT_FRAME_WITH_PRESENTATION_TIME, renderedNs)
            processor.flush()
            assertEquals(1, flushes)
            assertEquals(0, processor.getPendingInputFrameCount())
            assertTrue("Native flush must permit registration again.", processor.registerInputFrame())
            processor.release()
            assertEquals(1, releases)
        }
    }

    @Test
    fun pausedOriginalSourceAllFiftyOneImagesHaveNativeGraphPtsAcrossBothSeams() {
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val sources = mutableListOf<ProjectSource>()
        var workspace: RenderWorkspace? = null
        try {
            val a = SequenceRenderFixtures.source(context, 1).also { sources += it }
            val b = SequenceRenderFixtures.source(context, 2).also { sources += it }
            val project = SequenceRenderFixtures.sequence(a, b)
            val plan = SequenceRenderPlanner(context).plan(project, 0)
            val approval = RenderApproval(plan, confirmed = true)
            val originalHashes = sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            workspace = RenderWorkspace(UUID.randomUUID().toString(), project.sources.map { it.id })
            val observed = mutableListOf<ObservedSequenceFrame>()
            val actualNs = mutableListOf<Long>()
            val preview = Media3HeadlessSequencePreview(context, detailedInfoLogging = true)
            val receipt = preview.capture(approval, workspace, { false }) { image ->
                // Inspect RGBA while ImageReader owns the image. Never retain its native buffer.
                val frame = SequenceRenderOracle.preview(image)
                val expected = plan.schedule.frame(observed.size)
                assertTrue("Actual native PTS differs at ${expected.index}: ${image.actualPresentationTimeNs}",
                    abs(image.actualPresentationTimeNs / 1_000L - expected.projectTimeUs) <= 1)
                observed += frame
                actualNs += image.actualPresentationTimeNs
                Log.i("CortoPreviewClockQualification",
                    "ACTUAL_FRAME api=${Build.VERSION.SDK_INT} index=${expected.index} " +
                        "nativeNs=${image.actualPresentationTimeNs} expectedUs=${expected.projectTimeUs} " +
                        "source=${frame.source} sourceFrame=${frame.sourceFrame} " +
                        "sourceUs=${expected.sourceTimeUs} clip=${expected.clipId}")
            }
            SequenceRenderOracle.assertPrimaryFrames(observed)
            assertEquals(51, actualNs.size)
            assertEquals(actualNs, receipt.actualPresentationTimesNs)
            assertEquals(originalHashes, sources.map { SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) })
            Log.i("CortoPreviewClockQualification",
                "ACTUAL_PREVIEW_PASS api=${Build.VERSION.SDK_INT} frames=${observed.size} nativeNs=$actualNs")
        } finally {
            workspace?.let { Media3SequenceRenderer(context).cleanup(it) }
            val access = MediaAccess(context)
            sources.map { Uri.parse(it.uri) }.distinct().filter { it !in previousGrants }.forEach(access::releaseRead)
        }
    }
}
