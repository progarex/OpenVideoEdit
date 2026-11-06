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
class SequenceSpeedRenderTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun halfNormalDoubleHaveExactActualPausedAndExportedPictures() = verify(false)

    @Test fun visualHalfNormalDoubleHaveExactActualPausedAndExportedPictures() = verify(true)

    private fun verify(visual: Boolean) {
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val source = SequenceRenderFixtures.source(context, 1)
        val originalHash = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
        val root = File(context.cacheDir, "speed-native-${id()}").apply { check(mkdirs()) }
        val workspaces = mutableListOf<RenderWorkspace>()
        try {
            for (speed in listOf(ClipSpeed.HALF, ClipSpeed.NORMAL, ClipSpeed.DOUBLE)) {
                Log.i("CortoSpeedGate", "BEGIN rate=$speed visual=$visual phase=plan")
                val middleDuration = 600_000L * speed.denominator / speed.numerator
                val clips = listOf(
                    SequenceClip(id(), source.id, 0, 100_000, 0),
                    SequenceClip(id(), source.id, 100_000, 700_000, 100_000, speed = speed),
                    SequenceClip(id(), source.id, 700_000, 1_000_000, 100_000 + middleDuration),
                )
                val project = EditProject(id(), "Speed native gate", EditSequence(id(), listOf(source), clips,
                    if (visual) CanvasVisual() else null))
                val plan = SequenceRenderPlanner(context).plan(project, 3)
                val approval = RenderApproval(plan, true)
                assertEquals(approval, RenderApprovalJson.decode(RenderApprovalJson.encode(approval)))
                val middleFrames = 18 * speed.denominator / speed.numerator
                val count = 12 + middleFrames
                fun assertObserved(frames: List<ObservedSequenceFrame>) {
                    assertEquals(count, frames.size)
                    for ((index, frame) in frames.withIndex()) {
                        val ordinal = when {
                            index < 3 -> index
                            index < 3 + middleFrames -> 3 + (index - 3) * speed.numerator / speed.denominator
                            else -> 21 + index - 3 - middleFrames
                        }
                        assertEquals("$speed output $index source", 1, frame.source)
                        assertEquals("$speed output $index source ordinal", ordinal, frame.sourceFrame)
                        assertTrue("$speed output $index PTS ${frame.timeUs}",
                            abs(frame.timeUs - index * 1_000_000L / 30) <= 1)
                    }
                }
                val paused = mutableListOf<ObservedSequenceFrame>()
                val previewWorkspace = RenderWorkspace(id(), listOf(source.id)).also(workspaces::add)
                val preview = Media3HeadlessSequencePreview(context, detailedInfoLogging = true)
                if (speed == ClipSpeed.HALF) {
                    for (targetIndex in listOf(4, 10)) {
                        Log.i("CortoSpeedGate", "BEGIN rate=$speed visual=$visual phase=independent-target-$targetIndex")
                        val ownedRoot = File(context.cacheDir, "sequence-render-v1")
                        val priorWorkspaces = ownedRoot.listFiles().orEmpty().map { it.name }.toSet()
                        val single = preview.captureFrame(plan, targetIndex, { false })
                        try {
                            assertEquals(targetIndex, single.frameIndex)
                            assertTrue(abs(single.actualPresentationTimeUs - targetIndex * 1_000_000L / 30) <= 1)
                            var bits = 0
                            for (bit in 0 until 10) {
                                val rgb = single.bitmap.getPixel(178 + bit * 100, 312)
                                val gray = ((rgb ushr 16 and 255) + (rgb ushr 8 and 255) + (rgb and 255)) / 3
                                if (gray > 120) bits = bits or (1 shl bit)
                            }
                            assertEquals(1, bits ushr 8)
                            assertEquals(3 + (targetIndex - 3) / 2, bits and 255)
                        } finally { single.bitmap.recycle() }
                        assertEquals("Single-frame native owner left a workspace.",
                            priorWorkspaces, ownedRoot.listFiles().orEmpty().map { it.name }.toSet())
                        assertFalse("Single-frame native release poisoned ownership.", SequenceRenderSession.isPoisoned())
                        Log.i("CortoSpeedGate", "PASS rate=$speed visual=$visual phase=independent-target-$targetIndex")
                    }
                }
                Log.i("CortoSpeedGate", "BEGIN rate=$speed visual=$visual phase=all-paused-frames")
                val receipt = preview.capture(approval, previewWorkspace, { false }) {
                    paused += SequenceRenderOracle.preview(it)
                }
                assertObserved(paused)
                assertEquals(count, receipt.presentedFrameCount)
                Log.i("CortoSpeedGate", "PASS rate=$speed visual=$visual phase=all-paused-frames count=$count")
                val output = File(root, "${speed.name}.mp4").apply { check(createNewFile()) }
                val exportWorkspace = RenderWorkspace(id(), listOf(source.id)).also(workspaces::add)
                Log.i("CortoSpeedGate", "BEGIN rate=$speed visual=$visual phase=export-and-independent-decode")
                Media3SequenceRenderer(context).execute(approval, Uri.fromFile(output), exportWorkspace, { false })
                val decoded = SequenceRenderOracle.decode(context, Uri.fromFile(output), 0, ::assertObserved,
                    expectedDurationUs = 400_000 + middleDuration, expectedFrameCount = count)
                assertEquals(paused.map { it.source to it.sourceFrame }, decoded.frames.map { it.source to it.sourceFrame })
                assertEquals(originalHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
                val report = File(context.filesDir, "sequence-speed-${if (visual) "visual" else "plain"}-${speed.name}.json")
                report.writeText(JSONObject().put("cadence", SEQUENCE_RETIME_CADENCE_PROFILE)
                    .put("speedNumerator", speed.numerator).put("speedDenominator", speed.denominator)
                    .put("projectDurationUs", plan.schedule.durationUs).put("frameCount", count)
                    .put("previewNativeNs", JSONArray(receipt.actualPresentationTimesNs))
                    .put("sourceOrdinals", JSONArray(decoded.frames.map { it.sourceFrame }))
                    .put("outputPtsUs", JSONArray(decoded.frames.map { it.timeUs }))
                    .put("originalSha256", originalHash).put("sourceUnchanged", true).toString())
                Log.i("CortoSpeedGate", "PASS rate=$speed visual=$visual phase=export-and-independent-decode count=$count")
            }
        } finally {
            for (workspace in workspaces) Media3SequenceRenderer(context).cleanup(workspace)
            if (Uri.parse(source.uri) !in previous) MediaAccess(context).releaseRead(Uri.parse(source.uri))
            check(root.deleteRecursively())
        }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
