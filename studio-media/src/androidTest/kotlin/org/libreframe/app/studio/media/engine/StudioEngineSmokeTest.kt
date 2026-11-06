package org.libreframe.app.studio.media.engine

import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.NoSuchElementException
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.ExportCodec
import org.libreframe.app.studio.domain.model.ExportResolution
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.domain.port.ExportProgress

/**
 * Smoke tests of the real [StudioExportEngine] / [StudioPreviewEngine] on a device, verified by decoded pixels and
 * decoded audio. One layered project drives both engines: two main clips, a rotated and scaled overlay that covers only
 * part of the timeline, a title whose window starts after the main-lane seam, and an audio lane with a muted clip, a
 * 2x clip and a fading clip.
 */
@OptIn(markerClass = [UnstableApi::class])
@RunWith(AndroidJUnit4::class)
class StudioEngineSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dir = File(context.cacheDir, "studio-smoke").apply { mkdirs() }
    private val exportDir = File(context.cacheDir, "studio-export")

    // ---- export ----

    @Test
    fun export_layeredProject_rendersWindowsTitleAndMixedAudio() {
        val reporter = StudioExportErrorReporter(context, File(dir, "reports-layered.jsonl").also { it.delete() })
        val run = runExport(StudioExportEngine(context, reporter), layeredProject(), EXPORT_15)
        Log.i(TEST_TAG, "EXPORT events=${run.events.size} elapsedMs=${run.elapsedMs} last=${run.events.last()}")
        val problems = ArrayList<String>()
        problems += protocolProblems(run.events)
        val done = run.events.last() as? ExportProgress.Completed
        if (done == null) {
            problems += "export did not complete: ${run.events.last()}"
            fail(problems)
            return
        }
        val file = File(done.filePath)
        try {
            if (!file.exists() || file.length() != done.sizeBytes || file.length() <= 0L) problems += "output file missing or size mismatch"
            if (file.parentFile?.name != "studio-export" || file.name.endsWith(".partial.mp4")) problems += "unexpected output location ${file.name}"

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                for (moment in MOMENTS) {
                    val bitmap = retriever.getFrameAtTime(moment.timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (bitmap == null) {
                        problems += "export t=${moment.timeMs}ms: no decoded frame"
                        continue
                    }
                    if (moment.timeMs == MOMENTS.first().timeMs) Log.i(TEST_TAG, "export frame ${bitmap.width}x${bitmap.height}")
                    checkLayeredFrame(problems, "export t=${moment.timeMs}", BitmapPixels(bitmap), moment, overlayShown = moment.overlay)
                }
            } finally {
                retriever.release()
            }

            val frames = countVideoSamples(file)
            Log.i(TEST_TAG, "export video samples=$frames (15 fps request, 4 s, 30 fps sources: every 2nd frame)")
            if (frames !in 52..68) problems += "15 fps thinning: expected ~60 video samples, got $frames"

            val pcm = decodeAudio(file)
            Log.i(TEST_TAG, "export audio: ${pcm.samples.size} samples @ ${pcm.sampleRate} Hz")
            for (check in AUDIO_CHECKS) {
                val amplitude = amplitudeAt(pcm, check.fromSec, check.toSec, check.hz)
                val ok = if (check.present) amplitude >= PRESENT else amplitude <= ABSENT
                Log.i(TEST_TAG, "audio ${check.label} ${check.hz}Hz [${check.fromSec}..${check.toSec}] amp=$amplitude ok=$ok")
                if (!ok) problems += "audio ${check.label}: ${check.hz} Hz amplitude $amplitude, expected ${if (check.present) "present" else "absent"}"
            }
            val early = amplitudeAt(pcm, 3.02, 3.2, 1320.0)
            val late = amplitudeAt(pcm, 3.6, 3.9, 1320.0)
            Log.i(TEST_TAG, "fade-in 1320Hz early=$early late=$late")
            if (late < PRESENT || early > 0.7 * late) problems += "fade-in: early=$early late=$late (expected a clear ramp)"
        } finally {
            file.delete()
        }
        fail(problems)
    }

    @Test
    fun export_missingMedia_failsAsIoAndReportsWithoutLeakingPaths() {
        val reporter = StudioExportErrorReporter(context, File(dir, "reports-missing.jsonl").also { it.delete() })
        val run = runExport(StudioExportEngine(context, reporter), missingMediaProject(), EXPORT_24)
        val problems = ArrayList<String>()
        problems += protocolProblems(run.events)
        val failed = run.events.last() as? ExportProgress.Failed
        Log.i(TEST_TAG, "MISSING terminal=${run.events.last()}")
        if (failed == null) problems += "expected Failed, got ${run.events.last()}" else if (failed.error.code != "IO") problems += "expected IO, got ${failed.error.code}"
        reporter.flush()
        val log = reporter.readAll()
        Log.i(TEST_TAG, "MISSING report log: $log")
        if (!log.contains("IO")) problems += "failure was not reported (log empty or without the code)"
        for (leak in listOf("does-not-exist", "/data/", "file:", "content:")) {
            if (log.contains(leak)) problems += "report leaks '$leak'"
        }
        if (partialFiles().isNotEmpty()) problems += "partial output left behind"
        fail(problems)
    }

    @Test
    fun export_cancelledCollector_removesThePartialFileAndFreesTheGuard() {
        val reporter = StudioExportErrorReporter(context, File(dir, "reports-cancel.jsonl").also { it.delete() })
        val engine = StudioExportEngine(context, reporter)
        try {
            runBlocking { withTimeout(180_000) { engine.export(layeredProject(), EXPORT_24).first { it is ExportProgress.Running } } }
        } catch (e: NoSuchElementException) {
            throw AssertionError("the export finished before it could be cancelled", e)
        }
        val removed = waitFor(15_000) { partialFiles().isEmpty() }
        Log.i(TEST_TAG, "CANCEL partial removed=$removed")
        val problems = ArrayList<String>()
        if (!removed) problems += "partial file still present after cancellation: ${partialFiles().map { it.name }}"

        // The one-export-at-a-time guard must be free again: a small follow-up export has to succeed. It asks for 24 fps
        // from a 30 fps source, which frame dropping cannot produce, so the 30 fps cadence stays.
        val followUp = runExport(StudioExportEngine(context, reporter), miniProject(), EXPORT_24)
        Log.i(TEST_TAG, "CANCEL follow-up terminal=${followUp.events.last()}")
        problems += protocolProblems(followUp.events)
        val done = followUp.events.last() as? ExportProgress.Completed
        if (done == null) {
            problems += "follow-up export did not complete: ${followUp.events.last()}"
        } else {
            val frames = countVideoSamples(File(done.filePath))
            Log.i(TEST_TAG, "CANCEL follow-up video samples=$frames")
            if (frames !in 26..34) problems += "24 fps request on a 30 fps source: expected the 30 fps cadence (~30 samples), got $frames"
            File(done.filePath).delete()
        }
        fail(problems)
    }

    // ---- preview ----

    @Test
    fun preview_layeredProject_seeksShowTitleAndFlagTheOverlayLimit() {
        val rig = PreviewRig()
        try {
            val problems = ArrayList<String>()
            rig.load(layeredProject())
            val notice = rig.engine.status.value.notice
            Log.i(TEST_TAG, "PREVIEW notice=$notice")
            if (notice.isNullOrBlank()) problems += "the export-only overlay notice is missing"
            for (moment in MOMENTS) {
                val frame = rig.seek(moment.timeMs)
                if (frame == null) problems += "preview t=${moment.timeMs}: no frame after the seek"
                else checkLayeredFrame(problems, "preview t=${moment.timeMs}", frame, moment, overlayShown = false)
            }

            onMain { rig.engine.seekTo(0L) }
            Thread.sleep(800)
            onMain { rig.engine.play() }
            val advanced = waitFor(8_000) { onMain { rig.engine.currentPositionUs() } >= 700_000L }
            val position = onMain { rig.engine.currentPositionUs() }
            onMain { rig.engine.pause() }
            Log.i(TEST_TAG, "PREVIEW playback advanced=$advanced positionUs=$position")
            if (!advanced) problems += "position did not advance while playing (positionUs=$position)"
            if (!waitFor(3_000) { !rig.engine.status.value.isPlaying }) problems += "status still playing after pause()"

            val base = rig.seek(3_800)
            if (base != null) expectColor(problems, "preview before live edit", base, 1200, 650, RED)
            val beforeLive = rig.grabber.count.get()
            onMain {
                rig.engine.setLive("m2", LiveClipParams(effects = ClipEffects(adjustments = ColorAdjustments(brightness = -0.6f))))
            }
            val dark = rig.frameAfter(beforeLive)
            if (dark == null) problems += "live edit: no frame re-rendered while paused"
            else {
                val r = Color.red(colorAt(dark, 1200, 650))
                Log.i(TEST_TAG, "PREVIEW live brightness -0.6 -> r=$r")
                if (r > 170) problems += "live edit had no visible effect (r=$r)"
            }
            val beforeClear = rig.grabber.count.get()
            onMain { rig.engine.setLive("m2", null) }
            val restored = rig.frameAfter(beforeClear)
            if (restored == null) problems += "clearing the live edit did not re-render the paused frame"
            else expectColor(problems, "preview after clearing the live edit", restored, 1200, 650, RED)
            if (rig.engine.status.value.error != null) problems += "preview error: ${rig.engine.status.value.error}"
            fail(problems)
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_textOnlyProject_showsTheTitleOverABlackBase() {
        val rig = PreviewRig()
        try {
            val problems = ArrayList<String>()
            val text = Clip("t1", null, 0L, 0L, 3 * SEC, transform = Transform(x = -0.2f, y = 0.3f), text = TITLE)
            rig.load(
                Project(
                    id = "smoke-text-only",
                    tracks = listOf(
                        Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main"),
                        Track("tx", TrackType.TEXT, StudioLimits.TEXT_Z_BASE, "Titles", clips = listOf(text)),
                    ),
                ),
            )
            val frame = rig.seek(1_000)
            if (frame == null) problems += "no frame after the seek"
            else {
                val green = greenFraction(frame, TITLE_REGION)
                Log.i(TEST_TAG, "TEXT-ONLY greenFraction=$green")
                if (green < 0.3) problems += "title missing over the gap base (green fraction $green)"
                expectColor(problems, "text-only base", frame, 1200, 100, BLACK)
            }
            if (rig.engine.status.value.notice != null) problems += "unexpected notice: ${rig.engine.status.value.notice}"
            fail(problems)
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_mainClipAfterALeadingGap_showsBlackThenVideo() {
        val rig = PreviewRig()
        try {
            val problems = ArrayList<String>()
            val clip = Clip("m", info(red, 640, 360, 4 * SEC), SEC, 0L, 2 * SEC)
            rig.load(Project(id = "smoke-gap", tracks = listOf(Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = listOf(clip)))))
            rig.seek(500)?.let { expectColor(problems, "preview t=500 (gap)", it, 640, 360, BLACK) } ?: problems.add("t=500: no frame")
            rig.seek(2_000)?.let { expectColor(problems, "preview t=2000 (clip)", it, 640, 360, RED) } ?: problems.add("t=2000: no frame")
            fail(problems)
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_rotatedMainClip_usesTheSingleLayerPlacementPath() {
        val rig = PreviewRig()
        try {
            val problems = ArrayList<String>()
            val clip = Clip("b", info(blue, 320, 240, 2 * SEC), 0L, 0L, 2 * SEC, transform = Transform(rotationDegrees = 90f))
            rig.load(Project(id = "smoke-rotated", tracks = listOf(Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = listOf(clip)))))
            val frame = rig.seek(1_000)
            if (frame == null) problems += "no frame after the seek"
            else {
                // A 4:3 clip fitted to 1280x720 spans x 160..1120; turned a quarter it spans x 280..1000 and overflows vertically.
                expectColor(problems, "rotated centre", frame, 640, 360, BLUE)
                expectColor(problems, "rotated top overflow", frame, 640, 40, BLUE)
                expectColor(problems, "left of the rotated footprint", frame, 220, 360, BLACK)
                expectColor(problems, "right of the rotated footprint", frame, 1060, 360, BLACK)
            }
            fail(problems)
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_quickSuccessiveChanges_endHealthyAndShowTheLastProject() {
        val rig = PreviewRig()
        try {
            val problems = ArrayList<String>()
            val clip = Clip("m", info(red, 640, 360, 4 * SEC), 0L, 0L, 4 * SEC)
            fun project(brightness: Float) = Project(
                id = "smoke-rapid",
                tracks = listOf(
                    Track(
                        Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main",
                        clips = listOf(clip.copy(effects = ClipEffects(adjustments = ColorAdjustments(brightness = brightness)))),
                    ),
                ),
            )
            rig.load(project(0f))
            // Changes keep arriving while the previous rebuild may still be starting. Replacing a composition at that point can
            // time out the release of the old player, which is fatal in Media3; the engine waits for the rebuild instead.
            // The cheap synthetic clip rarely makes the release slow enough to fail without that wait (the failure was
            // reproduced with a 720p 13 Mbps clip in the editor), so this checks the end state, not the race itself.
            val brightnesses = listOf(-0.3f, 0f, -0.6f, 0f, -0.6f)
            val gapsMs = listOf(150L, 250L, 350L, 450L, 250L)
            for ((i, brightness) in brightnesses.withIndex()) {
                onMain { rig.engine.setProject(project(brightness)) }
                Thread.sleep(gapsMs[i])
            }
            Thread.sleep(6_000)
            val status = rig.engine.status.value
            Log.i(TEST_TAG, "RAPID status=$status")
            if (status.error != null || status.fatal) problems += "the preview failed after quick successive changes: $status"
            val frame = rig.seek(1_000)
            if (frame == null) problems += "no frame after the seek"
            else {
                val r = Color.red(colorAt(frame, 1200, 650))
                Log.i(TEST_TAG, "RAPID final brightness -0.6 -> r=$r")
                if (r > 170) problems += "the last change (brightness -0.6) is not what is shown (r=$r)"
            }
            fail(problems)
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_unreadableMedia_isAFatalErrorSoTheOwnerReplacesTheEngine() {
        val rig = PreviewRig()
        try {
            onMain { rig.engine.setProject(missingMediaProject()) }
            waitUntil(45_000, "the preview to report the missing file") { rig.engine.status.value.error != null }
            val status = rig.engine.status.value
            Log.i(TEST_TAG, "MISSING status=$status")
            assertTrue("expected a fatal error, got $status", status.fatal && !status.isReady)
        } finally {
            rig.release()
        }
    }

    // ---- rig and helpers ----

    private inner class PreviewRig {
        val engine: StudioPreviewEngine = onMain { StudioPreviewEngine(context) }
        val grabber = FrameGrabber(CANVAS_W, CANVAS_H)

        init {
            onMain {
                val composition = (engine.player as SurfaceAwarePlayer).wrappedPlayer as CompositionPlayer
                composition.setVideoSurface(grabber.reader.surface, Size(CANVAS_W, CANVAS_H))
            }
        }

        fun load(project: Project) {
            onMain { engine.setProject(project) }
            waitUntil(45_000, "the preview to become ready") { engine.status.value.let { it.isReady || it.error != null } }
            val status = engine.status.value
            assertTrue("preview error: ${status.error}", status.error == null)
            Thread.sleep(1_000)
        }

        fun frameAfter(before: Int): Frame? {
            if (!waitFor(6_000) { grabber.count.get() > before }) return null
            Thread.sleep(500)
            return grabber.latest
        }

        fun seek(timeMs: Long): Frame? {
            val before = grabber.count.get()
            onMain { engine.seekTo(timeMs * 1_000L) }
            return frameAfter(before)
        }

        fun release() {
            onMain { engine.release() }
            grabber.release()
        }
    }

    private class Moment(val timeMs: Long, val overlay: Boolean, val title: Boolean)

    private class AudioCheck(val label: String, val hz: Double, val fromSec: Double, val toSec: Double, val present: Boolean)

    private class Run(val events: List<ExportProgress>, val elapsedMs: Long)

    private fun runExport(engine: StudioExportEngine, project: Project, settings: ExportSettings): Run {
        val started = System.nanoTime()
        val events = runBlocking { withTimeout(240_000) { engine.export(project, settings).toList() } }
        instrumentation.waitForIdleSync()
        return Run(events, (System.nanoTime() - started) / 1_000_000L)
    }

    private fun protocolProblems(events: List<ExportProgress>): List<String> {
        val problems = ArrayList<String>()
        if (events.firstOrNull() != ExportProgress.Started) problems += "first item is not Started: ${events.firstOrNull()}"
        val terminals = events.count { it is ExportProgress.Completed || it is ExportProgress.Failed || it is ExportProgress.Cancelled }
        if (terminals != 1) problems += "expected exactly one terminal item, got $terminals"
        if (events.lastOrNull().let { it !is ExportProgress.Completed && it !is ExportProgress.Failed }) problems += "the last item is not terminal"
        val fractions = events.filterIsInstance<ExportProgress.Running>().map { it.fraction }
        if (fractions.zipWithNext().any { (a, b) -> b < a } || fractions.any { it !in 0f..1f }) problems += "progress is not monotone within 0..1: $fractions"
        return problems
    }

    private fun partialFiles(): List<File> =
        exportDir.listFiles { _, name -> name.endsWith(".partial.mp4") }?.toList().orEmpty()

    private fun fail(problems: List<String>) {
        assertTrue("SMOKE FAILED:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private fun checkLayeredFrame(problems: MutableList<String>, label: String, px: PixelSource, moment: Moment, overlayShown: Boolean) {
        val overlayColor = if (overlayShown) BLUE else RED
        // The overlay is a 4:3 clip turned a quarter: its footprint is x 780..1140, y 48..528 (centre 960,288).
        expectColor(problems, "$label overlay centre", px, 960, 288, overlayColor)
        expectColor(problems, "$label overlay top tip", px, 960, 60, overlayColor)
        expectColor(problems, "$label outside the turned footprint", px, 730, 288, RED)
        expectColor(problems, "$label overlay letterbox bar", px, 960, 570, RED)
        expectColor(problems, "$label base corner", px, 1200, 650, RED)
        val green = greenFraction(px, TITLE_REGION)
        Log.i(TEST_TAG, "$label title green fraction=$green")
        if (moment.title && green < 0.3) problems += "$label: title not visible (green fraction $green)"
        if (!moment.title && green > 0.01) problems += "$label: title visible outside its window (green fraction $green)"
    }

    private fun colorAt(px: PixelSource, x: Int, y: Int): Int =
        px.argb((x * px.width / CANVAS_W).coerceIn(0, px.width - 1), (y * px.height / CANVAS_H).coerceIn(0, px.height - 1))

    private fun expectColor(problems: MutableList<String>, label: String, px: PixelSource, x: Int, y: Int, expected: Int, tolerance: Int = 60) {
        val actual = colorAt(px, x, y)
        val ok = abs(Color.red(actual) - Color.red(expected)) <= tolerance &&
            abs(Color.green(actual) - Color.green(expected)) <= tolerance &&
            abs(Color.blue(actual) - Color.blue(expected)) <= tolerance
        Log.i(TEST_TAG, "$label @($x,$y) actual=(${Color.red(actual)},${Color.green(actual)},${Color.blue(actual)}) ok=$ok")
        if (!ok) {
            problems += "$label @($x,$y): expected ~(${Color.red(expected)},${Color.green(expected)},${Color.blue(expected)}) " +
                "got (${Color.red(actual)},${Color.green(actual)},${Color.blue(actual)})"
        }
    }

    private fun greenFraction(px: PixelSource, region: IntArray): Double {
        var green = 0
        var total = 0
        for (y in region[1] until region[3] step 2) {
            for (x in region[0] until region[2] step 2) {
                val c = colorAt(px, x, y)
                total++
                if (Color.green(c) > 150 && Color.red(c) < 110 && Color.blue(c) < 110) green++
            }
        }
        return if (total == 0) 0.0 else green.toDouble() / total
    }

    private fun fixture(name: String, create: (File) -> Unit): File = File(dir, name).also { if (!it.exists()) create(it) }

    private val red: File get() = fixture("red_640x360_4s.mp4") { createClip(it, 640, 360, RED_YUV, 4_000, 30, 440.0) }
    private val blue: File get() = fixture("blue_320x240_2s.mp4") { createClip(it, 320, 240, BLUE_YUV, 2_000, 30, 880.0) }
    private val tone: File get() = fixture("tone_1320_4s.mp4") { createClip(it, 64, 64, BLACK_YUV, 4_000, 30, 1320.0) }

    private fun info(file: File, width: Int, height: Int, durationUs: Long, hasVideo: Boolean = true) = MediaInfo(
        uri = Uri.fromFile(file).toString(),
        displayName = file.name,
        durationUs = durationUs,
        width = width,
        height = height,
        rotationDegrees = 0,
        frameRate = 30f,
        hasVideo = hasVideo,
        hasAudio = true,
        mimeType = "video/mp4",
    )

    private fun layeredProject(): Project {
        val redInfo = info(red, 640, 360, 4 * SEC)
        val blueInfo = info(blue, 320, 240, 2 * SEC)
        val toneInfo = info(tone, 64, 64, 4 * SEC, hasVideo = false)
        return Project(
            id = "smoke-layered",
            tracks = listOf(
                Track(
                    Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main",
                    clips = listOf(
                        Clip("m1", redInfo, 0L, 0L, 2 * SEC),
                        Clip("m2", redInfo, 2 * SEC, 2 * SEC, 4 * SEC),
                    ),
                ),
                Track(
                    "ov", TrackType.OVERLAY_VIDEO, 1, "Overlay",
                    clips = listOf(
                        Clip("o1", blueInfo, SEC, 0L, 2 * SEC, transform = Transform(x = 0.25f, y = -0.1f, scale = 0.5f, rotationDegrees = 90f)),
                    ),
                ),
                Track(
                    "tx", TrackType.TEXT, StudioLimits.TEXT_Z_BASE, "Titles",
                    clips = listOf(Clip("t1", null, 2_500_000L, 0L, SEC, transform = Transform(x = -0.2f, y = 0.3f), text = TITLE)),
                ),
                Track(
                    "au", TrackType.AUDIO, 0, "Audio",
                    clips = listOf(
                        Clip("a2", toneInfo, 0L, 0L, SEC, muted = true),
                        Clip("a3", toneInfo, SEC, 0L, 2 * SEC, speed = 2f),
                        Clip("a1", toneInfo, 3 * SEC, 0L, SEC, fadeInUs = 500_000L),
                    ),
                ),
            ),
        )
    }

    private fun miniProject(): Project = Project(
        id = "smoke-mini",
        tracks = listOf(
            Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = listOf(Clip("m", info(red, 640, 360, 4 * SEC), 0L, 0L, SEC))),
        ),
    )

    private fun missingMediaProject(): Project {
        val ghost = File(dir, "does-not-exist.mp4").also { it.delete() }
        return Project(
            id = "smoke-missing",
            tracks = listOf(
                Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = listOf(Clip("g", info(ghost, 640, 360, 2 * SEC), 0L, 0L, 2 * SEC))),
            ),
        )
    }

    private companion object {
        const val SEC = 1_000_000L
        const val CANVAS_W = 1280
        const val CANVAS_H = 720
        const val PRESENT = 0.08
        const val ABSENT = 0.03
        val RED = Color.rgb(240, 0, 0)
        val BLUE = Color.rgb(0, 0, 250)
        val BLACK = Color.rgb(0, 0, 0)
        val EXPORT_15 = ExportSettings(ExportResolution.P720, 15, ExportCodec.H264)
        val EXPORT_24 = ExportSettings(ExportResolution.P720, 24, ExportCodec.H264)
        val TITLE = TextContent(text = "TITLE", sizeFraction = 0.2f, backgroundColorArgb = 0xFF00FF00.toInt())

        // Canvas region well inside the title box: centre (384,576), box about 430x170.
        val TITLE_REGION = intArrayOf(300, 550, 470, 600)

        // Overlay window [1 s, 3 s); title window [2.5 s, 3.5 s); the main-lane seam is at 2 s.
        val MOMENTS = listOf(
            Moment(500, overlay = false, title = false),
            Moment(1_500, overlay = true, title = false),
            Moment(2_750, overlay = true, title = true),
            Moment(3_250, overlay = false, title = true),
            Moment(3_800, overlay = false, title = false),
        )

        // 440 Hz main audio (0.3), 880 Hz overlay audio [1,3), 1320 Hz audio lane: muted [0,1), 2x [1,2), fade-in clip [3,4).
        val AUDIO_CHECKS = listOf(
            AudioCheck("main 0-1", 440.0, 0.15, 0.85, true),
            AudioCheck("main 1-2", 440.0, 1.15, 1.85, true),
            AudioCheck("main 2-3 (after the seam)", 440.0, 2.15, 2.85, true),
            AudioCheck("main 3-4", 440.0, 3.15, 3.85, true),
            AudioCheck("overlay audio before its window", 880.0, 0.15, 0.85, false),
            AudioCheck("overlay audio inside", 880.0, 1.15, 1.85, true),
            AudioCheck("overlay audio inside 2", 880.0, 2.15, 2.85, true),
            AudioCheck("overlay audio after its window", 880.0, 3.15, 3.85, false),
            AudioCheck("muted clip", 1320.0, 0.15, 0.85, false),
            AudioCheck("2x clip keeps its pitch", 1320.0, 1.15, 1.85, true),
            AudioCheck("2x clip is not an octave up", 2640.0, 1.15, 1.85, false),
            AudioCheck("audio gap", 1320.0, 2.15, 2.85, false),
            AudioCheck("fading clip", 1320.0, 3.6, 3.9, true),
        )
    }
}
