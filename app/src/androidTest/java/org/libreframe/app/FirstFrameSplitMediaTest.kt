package org.libreframe.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class FirstFrameSplitMediaTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun firstInteriorSplitSingleTargetAllFiftyOnePausedImagesAndWholeGraphExportKeepExactIdentityAndClock() {
        val previousGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val root = File(context.cacheDir, "first-frame-split-${id()}").apply { check(mkdirs()) }
        val workspaces = mutableListOf<RenderWorkspace>()
        var source: ProjectSource? = null
        try {
            val original = SequenceRenderFixtures.source(context, 1).also { source = it }
            val clip = SequenceClip(id(), original.id, 100_000, 1_800_000, 0)
            val before = EditProject(id(), "First interior frame split",
                EditSequence(id(), listOf(original), listOf(clip), CanvasVisual()), 7, 11)
            val rightId = id()
            val split = EditCommands.apply(ProjectEditState(before), 0, "first-interior-split",
                EditAction.SplitClip(clip.id, 33_333, rightId))
            val plan = SequenceRenderPlanner(context).plan(split.project, split.revision)
            assertEquals(2, plan.project.sequence.clips.size)
            assertEquals(51, plan.schedule.frameCount)
            assertEquals(1_700_000L, plan.schedule.durationUs)
            assertNull(plan.project.sequence.staticTitle)
            assertEquals(33_333L, plan.schedule.frame(1).projectTimeUs)
            assertEquals(133_333L, plan.schedule.frame(1).sourceTimeUs)
            assertEquals(rightId, plan.schedule.frame(1).clipId)
            val hash = SequenceRenderFixtures.hash(context, Uri.parse(original.uri))
            val preview = Media3HeadlessSequencePreview(context, detailedInfoLogging = true)

            // This fresh-player nonzero target is the UI failure, not a warmed full-capture seek.
            val target = preview.captureFrame(plan, 1, { false })
            try {
                assertEquals(1, target.frameIndex)
                assertEquals(split.revision, target.projectRevision)
                assertTrue(abs(target.actualPresentationTimeUs - 33_333L) <= 1)
                assertFrame(1, bitmapFrame(target.bitmap, target.actualPresentationTimeUs), plan)
            } finally { target.bitmap.recycle() }

            val paused = mutableListOf<ObservedSequenceFrame>()
            val actualNs = mutableListOf<Long>()
            val approval = RenderApproval(plan, confirmed = true)
            val previewWorkspace = RenderWorkspace(id(), listOf(original.id)).also(workspaces::add)
            val receipt = preview.capture(approval, previewWorkspace, { false }) { image ->
                val observed = SequenceRenderOracle.preview(image)
                assertFrame(paused.size, observed, plan)
                assertTrue(abs(image.actualPresentationTimeNs / 1000L - plan.schedule.frame(paused.size).projectTimeUs) <= 1)
                actualNs += image.actualPresentationTimeNs
                paused += observed
            }
            assertEquals(51, receipt.presentedFrameCount)
            assertEquals(actualNs, receipt.actualPresentationTimesNs)
            assertEquals((3..53).toList(), paused.map { it.sourceFrame })

            val output = File(root, "whole-split.mp4").apply { check(createNewFile()) }
            val exportWorkspace = RenderWorkspace(id(), listOf(original.id)).also(workspaces::add)
            val exported = Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), exportWorkspace, { false })
            assertEquals(51, exported.videoFrameCount)
            assertEquals(1_700_000L, exported.durationUs)
            val decoded = SequenceRenderOracle.decode(context, Uri.fromFile(output), 0, assertFrames = { frames ->
                assertEquals(51, frames.size)
                frames.forEachIndexed { index, frame -> assertFrame(index, frame, plan) }
            })
            assertEquals(51, decoded.frames.size)
            assertEquals(paused.map { it.source to it.sourceFrame }, decoded.frames.map { it.source to it.sourceFrame })
            assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(original.uri)))
            Log.i("CortoFirstFrameSplit",
                "FIRST_INTERIOR_SPLIT_PASS api=${Build.VERSION.SDK_INT} target=1 seamUs=33333 sourceUs=133333 " +
                    "paused=51 exported=51 sourceFrames=3..53 nativeTimestampToleranceUs=1 originalHash=$hash")
        } finally {
            try {
                workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
            } finally {
                try {
                    source?.let {
                        val uri = Uri.parse(it.uri)
                        if (uri !in previousGrants) MediaAccess(context).releaseRead(uri)
                    }
                } finally { assertTrue(root.deleteRecursively()) }
            }
        }
    }

    private fun assertFrame(index: Int, frame: ObservedSequenceFrame, plan: SequenceRenderPlan) {
        val expected = plan.schedule.frame(index)
        assertEquals("Source identity at project frame $index", 1, frame.source)
        assertEquals("Exact original source frame at project frame $index", index + 3, frame.sourceFrame)
        assertTrue("Actual PTS at project frame $index: $frame, expected=$expected",
            abs(frame.timeUs - expected.projectTimeUs) <= 1)
        assertEquals("Original flash marker at project frame $index",
            frame.sourceFrame in 9..11 || frame.sourceFrame in 39..41, frame.flash)
        Log.i("CortoFirstFrameSplit", "FRAME api=${Build.VERSION.SDK_INT} projectFrame=$index " +
            "actualUs=${frame.timeUs} expectedUs=${expected.projectTimeUs} sourceUs=${expected.sourceTimeUs} " +
            "sourceFrame=${frame.sourceFrame} clip=${expected.clipId}")
    }

    private fun bitmapFrame(bitmap: Bitmap, timeUs: Long): ObservedSequenceFrame {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val rgba = ByteBuffer.allocate(pixels.size * 4)
        pixels.forEach { pixel ->
            rgba.put((pixel shr 16 and 255).toByte())
            rgba.put((pixel shr 8 and 255).toByte())
            rgba.put((pixel and 255).toByte())
            rgba.put(255.toByte())
        }
        rgba.flip()
        return SequenceRenderOracle.preview(SequencePresentedFrame(timeUs * 1000L,
            bitmap.width, bitmap.height, bitmap.width * 4, 4, rgba))
    }

    private fun id() = UUID.randomUUID().toString()
}
