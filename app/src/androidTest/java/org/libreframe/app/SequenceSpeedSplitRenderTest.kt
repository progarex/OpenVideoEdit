package org.libreframe.app

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class SequenceSpeedSplitRenderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun halfThenExactSplitPreservesAll102ActualPreviewAndExportFramesAcrossNativeSeam() {
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val source = SequenceRenderFixtures.source(context, 1)
        val originalHash = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
        val output = File(context.cacheDir, "speed-split-${id()}.mp4").apply { check(createNewFile()) }
        val workspaces = mutableListOf<RenderWorkspace>()
        try {
            val clip = SequenceClip(id(), source.id, 100_000, 1_800_000, 0)
            val original = EditProject(id(), "HALF then Split", EditSequence(id(), listOf(source), listOf(clip), CanvasVisual()))
            val half = EditCommands.apply(ProjectEditState(original), 0, id(), EditAction.SetSpeed(clip.id, ClipSpeed.HALF))
            val rightId = id()
            val split = EditCommands.apply(half, 1, id(), EditAction.SplitClip(clip.id, 600_000, rightId))
            val project = split.project
            assertEquals(2L, split.revision)
            assertEquals(rightId, split.selectedClipId)
            assertEquals(clip.id, project.sequence.clips.first().id)
            assertEquals(400_000L, project.sequence.clips.first().sourceEndUs)
            assertEquals(400_000L, project.sequence.clips.last().sourceStartUs)
            assertEquals(600_000L, project.sequence.clips.last().projectStartUs)
            assertEquals(3_400_000L, project.outputDurationUs)
            assertTrue(project.sequence.clips.all { it.speed == ClipSpeed.HALF })
            assertEquals(2, sequenceVideoSpans(project).size)
            val plan = SequenceRenderPlanner(context).plan(project, split.revision)
            val approval = RenderApproval(plan, true)
            assertEquals(102, plan.schedule.frameCount)
            fun assertFrames(frames: List<ObservedSequenceFrame>) {
                assertEquals(102, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals("Source identity at $index", 1, frame.source)
                    assertEquals("Source ordinal at $index", 3 + index / 2, frame.sourceFrame)
                    assertTrue("Output PTS at $index: ${frame.timeUs}",
                        abs(frame.timeUs - index * 1_000_000L / 30) <= 1)
                }
                assertEquals(listOf(11, 12, 12), frames.slice(17..19).map { it.sourceFrame })
            }
            val paused = mutableListOf<ObservedSequenceFrame>()
            val previewWorkspace = RenderWorkspace(id(), listOf(source.id)).also(workspaces::add)
            Log.i("CortoSpeedGate", "BEGIN rate=HALF phase=split-seam-all-paused-frames count=102 seamUs=600000")
            val receipt = Media3HeadlessSequencePreview(context, detailedInfoLogging = true)
                .capture(approval, previewWorkspace, { false }) { image -> paused += SequenceRenderOracle.preview(image) }
            assertFrames(paused)
            assertEquals(102, receipt.presentedFrameCount)
            val exportWorkspace = RenderWorkspace(id(), listOf(source.id)).also(workspaces::add)
            val trace = SequenceRenderTrace()
            Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), exportWorkspace, trace, { false })
            val decoded = SequenceRenderOracle.decode(context, Uri.fromFile(output), 0, ::assertFrames,
                expectedDurationUs = 3_400_000, expectedFrameCount = 102)
            assertEquals(paused.map { it.sourceFrame }, decoded.frames.map { it.sourceFrame })
            assertEquals(originalHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
            assertEquals(0L, trace.snapshot().pcmBytes)
            assertTrue(trace.snapshot().activeResources.values.all { it == 0 })
            File(context.filesDir, "sequence-speed-half-split-native.json").writeText(JSONObject()
                .put("revision", split.revision).put("speedNumerator", 1).put("speedDenominator", 2)
                .put("splitProjectUs", 600_000).put("splitSourceUs", 400_000).put("nativeVideoItems", 2)
                .put("durationUs", 3_400_000).put("frameCount", 102)
                .put("sourceOrdinals", JSONArray(decoded.frames.map { it.sourceFrame }))
                .put("outputPtsUs", JSONArray(decoded.frames.map { it.timeUs }))
                .put("previewNativeNs", JSONArray(receipt.actualPresentationTimesNs))
                .put("originalSha256", originalHash).put("sourceUnchanged", true).toString())
            Log.i("CortoSpeedGate", "PASS rate=HALF phase=split-seam-preview-export count=102 seamUs=600000")
        } finally {
            workspaces.forEach { Media3SequenceRenderer(context).cleanup(it) }
            if (Uri.parse(source.uri) !in previous) MediaAccess(context).releaseRead(Uri.parse(source.uri))
            check(!output.exists() || output.delete())
        }
    }

    private fun id() = UUID.randomUUID().toString()
}
