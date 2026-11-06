package org.libreframe.app.studio.media.engine

import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Pair as AndroidPair
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.OverlaySettings
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Step-0 feasibility spike: two video layers (full-length main + a 2 s overlay that only covers the
 * middle of the timeline, with its own scale/position/alpha) composed through Media3's multi-input
 * graph, rendered by [Transformer] and played by [CompositionPlayer], verified by decoded pixels.
 */
@OptIn(markerClass = [UnstableApi::class])
@RunWith(AndroidJUnit4::class)
class LayeredCompositionSpikeTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dir = File(context.cacheDir, "layered-spike").apply { mkdirs() }

    @Test
    fun export_rendersWindowedOverlayWithMixedAudio() {
        val (mainFile, overlayFile) = fixtures()
        val settings = SpikeCompositorSettings(Size(CANVAS_W, CANVAS_H))
        val out = File(dir, "export.mp4")
        val result = export(buildComposition(Layout.PRIMARY_GAP_FIRST, mainFile, overlayFile, settings), out)
        Log.i(
            TAG,
            "export ok: ${result.width}x${result.height} frames=${result.videoFrameCount} " +
                "approxMs=${result.approximateDurationMs} bytes=${result.fileSizeBytes} " +
                "venc=${result.videoEncoderName} mime=${result.videoMimeType} " +
                "sr=${result.sampleRate} ch=${result.channelCount}",
        )
        Log.i(TAG, "export compositor calls: ${settings.summary()}")
        logVideoSamples(out)

        val problems = ArrayList<String>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(out.absolutePath)
            for ((timeMs, overlayVisible) in listOf(500L to false, 2_000L to true, 3_500L to false)) {
                val bitmap = retriever.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                if (bitmap == null) {
                    problems += "export t=${timeMs}ms: no decoded frame"
                    continue
                }
                val sx = bitmap.width.toFloat() / CANVAS_W
                val sy = bitmap.height.toFloat() / CANVAS_H
                for (probe in probes(overlayVisible)) {
                    val px = bitmap.getPixel((probe.x * sx).toInt(), (probe.y * sy).toInt())
                    compare("export t=${timeMs}ms ${probe.label}", px, probe.expected, problems)
                }
            }
        } finally {
            retriever.release()
        }

        val pcm = decodeAudio(out)
        Log.i(TAG, "export audio: ${pcm.samples.size} samples @ ${pcm.sampleRate} Hz")
        for ((from, to, has880) in listOf(
            Triple(0.15, 0.85, false),
            Triple(1.15, 2.85, true),
            Triple(3.15, 3.85, false),
        )) {
            val a440 = amplitudeAt(pcm, from, to, 440.0)
            val a880 = amplitudeAt(pcm, from, to, 880.0)
            Log.i(TAG, "audio [$from..$to]s a440=$a440 a880=$a880")
            if (a440 < 0.1) problems += "audio [$from..$to]s main 440 Hz missing (a440=$a440)"
            if (has880 && a880 < 0.1) problems += "audio [$from..$to]s overlay 880 Hz missing (a880=$a880)"
            if (!has880 && a880 > 0.03) problems += "audio [$from..$to]s unexpected 880 Hz (a880=$a880)"
        }
        assertTrue("SPIKE EXPORT FAILED:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun preview_layoutMatrix_playThrough() {
        for (layout in Layout.values()) {
            val rig = Rig(layout)
            try {
                val ready = rig.tryAwaitReady(25_000)
                var endedAfterMs = -1L
                var lastPosition = -1L
                if (ready) {
                    Thread.sleep(1_000)
                    onMain { rig.player.playWhenReady = true }
                    val startedAt = SystemClock.elapsedRealtime()
                    var lastCount = rig.grabber.count.get()
                    var lastProgressAt = startedAt
                    while (SystemClock.elapsedRealtime() - startedAt < 9_000) {
                        val (state, position) = onMain { rig.player.playbackState to rig.player.currentPosition }
                        lastPosition = position
                        if (state == Player.STATE_ENDED) {
                            endedAfterMs = SystemClock.elapsedRealtime() - startedAt
                            break
                        }
                        val count = rig.grabber.count.get()
                        if (count != lastCount) {
                            lastCount = count
                            lastProgressAt = SystemClock.elapsedRealtime()
                        }
                        if (rig.errors.isNotEmpty() || SystemClock.elapsedRealtime() - lastProgressAt > 3_000) break
                        Thread.sleep(50)
                    }
                }
                Log.i(
                    TAG,
                    "MATRIX-PLAY $layout ready=$ready endedAfterMs=$endedAfterMs lastPos=$lastPosition " +
                        "frames=${rig.grabber.count.get()} errors=${rig.errors} compositor=${rig.settings.summary()}",
                )
            } finally {
                rig.release()
            }
        }
    }

    @Test
    fun preview_layoutMatrix_pausedSeeks() {
        for (layout in Layout.values()) {
            val rig = Rig(layout)
            try {
                val ready = rig.tryAwaitReady(25_000)
                val results = ArrayList<String>()
                if (ready) {
                    Thread.sleep(1_500)
                    for (timeMs in listOf(500L, 2_000L, 3_500L, 1_500L, 700L)) {
                        val countBefore = rig.grabber.count.get()
                        onMain { rig.player.seekTo(timeMs) }
                        val gotFrame = rig.waitForFrameAfter(countBefore, 4_000)
                        results += "${timeMs}ms:${if (gotFrame) "frame" else "NO-FRAME"}/state=${rig.state()}"
                    }
                }
                Log.i(TAG, "MATRIX-SEEK $layout ready=$ready ${results.joinToString(" ")} errors=${rig.errors}")
            } finally {
                rig.release()
            }
        }
    }

    @Test
    fun preview_seekProbe_mainOnly() {
        fun scenario(name: String, body: Rig.() -> String) {
            val rig = Rig(Layout.MAIN_ONLY)
            try {
                val ready = rig.tryAwaitReady(25_000)
                val outcome = if (ready) rig.body() else "NOT-READY"
                Log.i(TAG, "PROBE $name -> $outcome errors=${rig.errors}")
            } finally {
                rig.release()
            }
        }

        fun Rig.seek(timeMs: Long, timeoutMs: Long = 4_000): String {
            val gotFrame = seekAndWait(timeMs, timeoutMs)
            return "${timeMs}ms:${if (gotFrame) "frame" else "NO-FRAME"}/state=${state()}"
        }

        scenario("P1 immediate seek 500") { seek(500) }
        scenario("P2 immediate seek chain") { listOf(500L, 2_000L, 3_500L, 1_000L).joinToString(" ") { seek(it) } }
        scenario("P3 scrubbing-mode seeks") {
            onMain { player.setScrubbingModeEnabled(true) }
            Thread.sleep(500)
            listOf(500L, 2_000L, 3_500L).joinToString(" ") { seek(it) }
        }
        scenario("P4 seek while playing") {
            onMain { player.playWhenReady = true }
            Thread.sleep(600)
            listOf(2_000L, 500L, 3_000L).joinToString(" ") { seek(it) }
        }
        scenario("P5 paused seek then nudge play") {
            Thread.sleep(1_500)
            val first = seek(500, 2_000)
            onMain { player.playWhenReady = true }
            Thread.sleep(500)
            onMain { player.playWhenReady = false }
            Thread.sleep(500)
            "$first nudged: frames=${grabber.count.get()} state=${state()} pos=${onMain { player.currentPosition }}"
        }
    }

    @Test
    fun preview_hardSeeks() {
        for (layout in listOf(Layout.MAIN_ONLY, Layout.PRIMARY_GAP_FIRST, Layout.FILLER_LANE_FIRST)) {
            val rig = Rig(layout)
            try {
                val ready = rig.tryAwaitReady(25_000)
                val results = ArrayList<String>()
                if (ready) {
                    Thread.sleep(1_000)
                    for (timeMs in listOf(500L, 2_000L, 3_500L, 1_500L, 700L, 2_500L)) results += rig.hardSeek(timeMs)
                }
                Log.i(TAG, "HARD-SEEK $layout ready=$ready ${results.joinToString(" ")} errors=${rig.errors}")
            } finally {
                rig.release()
            }
        }
    }

    @Test
    fun preview_fillerLane_playThrough() {
        val rig = Rig(Layout.FILLER_LANE_FIRST)
        try {
            val ready = rig.tryAwaitReady(25_000)
            val problems = ArrayList<String>()
            if (ready) {
                Thread.sleep(1_000)
                rig.sampleWhilePlaying(problems, 9_000)
            }
            Log.i(TAG, "FILLER-PLAY ready=$ready state=${rig.state()} problems=$problems errors=${rig.errors}")
        } finally {
            rig.release()
        }
    }

    @Test
    fun preview_seekProbe_engines() {
        val (mainFile, _) = fixtures()
        val tracks = setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)

        fun run(name: String, format: Int, create: (FrameGrabber) -> Player) {
            val grabber = FrameGrabber(CANVAS_W, CANVAS_H, format)
            val errors = CopyOnWriteArrayList<String>()
            val player = onMain { create(grabber) }
            try {
                onMain {
                    player.addListener(
                        object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                errors += error.errorCodeName
                            }
                        },
                    )
                    player.playWhenReady = false
                    player.prepare()
                }
                waitUntil(25_000, "READY $name") {
                    errors.isNotEmpty() || onMain { player.playbackState } == Player.STATE_READY
                }
                Thread.sleep(1_500)
                val results = listOf(500L, 2_000L, 3_500L, 1_000L).joinToString(" ") { timeMs ->
                    val before = grabber.count.get()
                    onMain { player.seekTo(timeMs) }
                    val deadline = SystemClock.elapsedRealtime() + 3_000
                    while (grabber.count.get() <= before && SystemClock.elapsedRealtime() < deadline) Thread.sleep(25)
                    "${timeMs}ms:${if (grabber.count.get() > before) "frame" else "NO-FRAME"}/state=${onMain { player.playbackState }}"
                }
                Log.i(TAG, "PROBE-ENGINE $name -> $results errors=$errors")
            } finally {
                onMain { player.release() }
                grabber.release()
            }
        }

        run("A plain ExoPlayer", ImageFormat.YUV_420_888) { grabber ->
            ExoPlayer.Builder(context).build().apply {
                setVideoSurface(grabber.reader.surface)
                setMediaItem(MediaItem.fromUri(Uri.fromFile(mainFile)))
            }
        }
        run("B CompositionPlayer default graph", PixelFormat.RGBA_8888) { grabber ->
            CompositionPlayer.Builder(context).build().apply {
                setVideoSurface(grabber.reader.surface, Size(CANVAS_W, CANVAS_H))
                val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(mainFile)))
                    .setDurationUs(4_000_000L)
                    .build()
                setComposition(Composition.Builder(EditedMediaItemSequence.Builder(tracks).addItem(item).build()).build())
            }
        }
    }

    private enum class Layout(val windowedInputId: Int) {
        MAIN_ONLY(-1),
        PRIMARY_GAP_FIRST(0),
        SECONDARY_GAP_FIRST(1),
        PRIMARY_VIDEO_THEN_GAP(0),
        PRIMARY_VIDEO_THEN_VIDEO(0),
        GAP_LANE_ALONE(0),
        FILLER_LANE_FIRST(0),
    }

    private inner class Rig(private val layout: Layout) {
        val settings = SpikeCompositorSettings(Size(CANVAS_W, CANVAS_H), layout.windowedInputId)
        val grabber = FrameGrabber(CANVAS_W, CANVAS_H)
        val errors = CopyOnWriteArrayList<String>()
        val player: CompositionPlayer

        init {
            val (mainFile, overlayFile) = fixtures()
            val composition = buildComposition(layout, mainFile, overlayFile, settings)
            player = onMain {
                CompositionPlayer.Builder(context)
                    .setVideoGraphFactory(MultipleInputVideoGraph.Factory())
                    .build()
            }
            onMain {
                player.addListener(
                    object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            errors += "${error.errorCodeName}: ${error.message}"
                            Log.e(TAG, "player error ${error.errorCodeName}", error)
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            Log.i(TAG, "state=$playbackState pos=${player.currentPosition}")
                        }
                    },
                )
                player.setVideoSurface(grabber.reader.surface, Size(CANVAS_W, CANVAS_H))
                player.setComposition(composition)
                player.playWhenReady = false
                player.prepare()
            }
        }

        fun state(): Int = onMain { player.playbackState }

        fun tryAwaitReady(timeoutMs: Long): Boolean {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                if (errors.isNotEmpty()) return false
                if (state() == Player.STATE_READY) {
                    Log.i(TAG, "player ready ($layout): duration=${onMain { player.duration }}ms")
                    return true
                }
                Thread.sleep(50)
            }
            return false
        }

        fun awaitReady() {
            waitUntil(45_000, "player READY") { errors.isNotEmpty() || state() == Player.STATE_READY }
            assertTrue("player error: $errors", errors.isEmpty())
            Log.i(TAG, "player ready: duration=${onMain { player.duration }}ms")
        }

        fun waitForFrameAfter(countBefore: Int, timeoutMs: Long): Boolean {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                if (grabber.count.get() > countBefore) return true
                if (errors.isNotEmpty()) return false
                Thread.sleep(25)
            }
            return false
        }

        fun seekAndWait(timeMs: Long, timeoutMs: Long): Boolean {
            val countBefore = grabber.count.get()
            onMain { player.seekTo(timeMs) }
            return waitForFrameAfter(countBefore, timeoutMs)
        }

        /** Re-sets the composition at [timeMs] instead of calling seekTo(); returns a one-line result. */
        fun hardSeek(timeMs: Long): String {
            val (mainFile, overlayFile) = fixtures()
            val composition = buildComposition(layout, mainFile, overlayFile, settings)
            val before = grabber.count.get()
            val startedAt = SystemClock.elapsedRealtime()
            onMain { player.setComposition(composition, timeMs) }
            val gotFrame = waitForFrameAfter(before, 6_000)
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            Thread.sleep(300)
            val rgb = grabber.latest?.rgb(OVERLAY_X, OVERLAY_Y)
                ?.let { "(${Color.red(it)},${Color.green(it)},${Color.blue(it)})" }
            return "${timeMs}ms:${if (gotFrame) "frame@${elapsed}ms" else "NO-FRAME"}$rgb/state=${state()}"
        }

        fun pausedSeekAndCheck(timeMs: Long, overlayVisible: Boolean, problems: MutableList<String>) {
            val countBefore = grabber.count.get()
            onMain { player.seekTo(timeMs) }
            val gotFrame = waitForFrameAfter(countBefore, 8_000)
            Thread.sleep(500)
            Log.i(TAG, "pausedSeek to=${timeMs}ms gotFrame=$gotFrame state=${state()} frames=${grabber.count.get()}")
            val frame = grabber.latest
            if (!gotFrame || frame == null) {
                problems += "paused seek ${timeMs}ms: no new frame (state=${state()})"
                return
            }
            for (probe in probes(overlayVisible)) {
                compare("paused seek ${timeMs}ms ${probe.label}", frame.rgb(probe.x, probe.y), probe.expected, problems)
            }
        }

        fun sampleWhilePlaying(problems: MutableList<String>, maxMs: Long) {
            val samples = ArrayList<Pair<Long, Int>>()
            onMain { player.playWhenReady = true }
            val startedAt = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - startedAt < maxMs) {
                val (state, position) = onMain { player.playbackState to player.currentPosition }
                val frame = grabber.latest
                if (frame != null) samples += position to frame.rgb(OVERLAY_X, OVERLAY_Y)
                if (state == Player.STATE_ENDED || errors.isNotEmpty()) break
                Thread.sleep(80)
            }
            Log.i(TAG, "playback: ${samples.size} samples, compositor calls: ${settings.summary()}")
            Log.i(TAG, "playback samples: " + samples.joinToString { (p, c) -> "$p:${Color.red(c)},${Color.green(c)},${Color.blue(c)}" })
            if (errors.isNotEmpty()) problems += "player error: $errors"
            if (samples.size < 20) problems += "playback produced only ${samples.size} samples"
            val reachedMs = samples.maxOfOrNull { it.first } ?: 0L
            if (reachedMs < 3_000) problems += "playback position only reached ${reachedMs}ms"
            for ((position, color) in samples) {
                when {
                    position in 150..750 || position in 3_300..3_850 ->
                        compare("playback pos=${position}ms overlay point", color, RED, problems, limit = 3)
                    position in 1_300..2_700 ->
                        compare("playback pos=${position}ms overlay point", color, PURPLE, problems, limit = 3)
                }
            }
        }

        fun release() {
            onMain { player.release() }
            grabber.release()
        }
    }

    private fun probes(overlayVisible: Boolean) = listOf(
        Probe("overlay-content", OVERLAY_X, OVERLAY_Y, if (overlayVisible) PURPLE else RED),
        Probe("overlay-letterbox", 340, 90, RED),
        Probe("main-left", 100, 300, RED),
        Probe("below-overlay", 480, 270, RED),
    )

    private fun fixtures(): Pair<File, File> {
        val main = File(dir, "main_red_4s.mp4")
        val overlay = File(dir, "overlay_blue_2s.mp4")
        if (!main.exists()) createClip(main, 640, 360, RED_YUV, 4_000, 30, 440.0)
        if (!overlay.exists()) createClip(overlay, 320, 240, BLUE_YUV, 2_000, 30, 880.0)
        return main to overlay
    }

    private fun fillerFile(): File {
        val filler = File(dir, "filler_black_1s.mp4")
        if (!filler.exists()) createClip(filler, 64, 64, BLACK_YUV, 1_000, 30, 440.0, amplitude = 0.0)
        return filler
    }

    private fun buildComposition(
        layout: Layout,
        main: File,
        overlay: File,
        settings: VideoCompositorSettings,
    ): Composition {
        fun fit() = Presentation.createForWidthAndHeight(CANVAS_W, CANVAS_H, Presentation.LAYOUT_SCALE_TO_FIT)
        fun mainItem() = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(main)))
            .setDurationUs(4_000_000L)
            .setEffects(Effects(emptyList(), listOf(fit())))
            .build()
        fun overlayItem() = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(overlay)))
            .setDurationUs(2_000_000L)
            .setEffects(Effects(emptyList(), listOf(fit())))
            .build()
        val tracks = setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)
        fun lane(block: EditedMediaItemSequence.Builder.() -> Unit) =
            EditedMediaItemSequence.Builder(tracks).apply(block).build()
        // Media3 draws sequence index 0 (the primary) on top of the later sequences.
        val sequences = when (layout) {
            Layout.MAIN_ONLY -> listOf(lane { addItem(mainItem()) })
            Layout.PRIMARY_GAP_FIRST -> listOf(
                lane { addGap(1_000_000L); addItem(overlayItem()); addGap(1_000_000L) },
                lane { addItem(mainItem()) },
            )
            Layout.SECONDARY_GAP_FIRST -> listOf(
                lane { addItem(mainItem()) },
                lane { addGap(1_000_000L); addItem(overlayItem()); addGap(1_000_000L) },
            )
            Layout.PRIMARY_VIDEO_THEN_GAP -> listOf(
                lane { addItem(overlayItem()); addGap(2_000_000L) },
                lane { addItem(mainItem()) },
            )
            Layout.PRIMARY_VIDEO_THEN_VIDEO -> listOf(
                lane { addItem(overlayItem()); addItem(overlayItem()) },
                lane { addItem(mainItem()) },
            )
            Layout.GAP_LANE_ALONE -> listOf(
                lane { addGap(1_000_000L); addItem(overlayItem()); addGap(1_000_000L) },
            )
            Layout.FILLER_LANE_FIRST -> {
                val filler = fillerFile()
                fun fillerItem() = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(filler)))
                    .setDurationUs(1_000_000L)
                    .setEffects(Effects(emptyList(), listOf(fit())))
                    .build()
                listOf(
                    lane { addItem(fillerItem()); addItem(overlayItem()); addItem(fillerItem()) },
                    lane { addItem(mainItem()) },
                )
            }
        }
        return Composition.Builder(sequences)
            .setVideoCompositorSettings(settings)
            .build()
    }

    private fun export(composition: Composition, out: File): ExportResult {
        out.delete()
        val latch = CountDownLatch(1)
        val result = AtomicReference<ExportResult?>()
        val error = AtomicReference<ExportException?>()
        onMain {
            Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            result.set(exportResult)
                            latch.countDown()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            error.set(exportException)
                            latch.countDown()
                        }
                    },
                )
                .build()
                .start(composition, out.absolutePath)
        }
        assertTrue("export timed out", latch.await(180, TimeUnit.SECONDS))
        error.get()?.let { throw AssertionError("export failed: ${it.errorCodeName}: ${it.message}", it) }
        return result.get()!!
    }

    private fun logVideoSamples(file: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/")) continue
                extractor.selectTrack(i)
                val times = ArrayList<Long>()
                while (extractor.sampleTime >= 0) {
                    times += extractor.sampleTime
                    extractor.advance()
                }
                val deltas = times.zipWithNext { a, b -> b - a }
                Log.i(
                    TAG,
                    "export video samples=${times.size} first=${times.firstOrNull()} last=${times.lastOrNull()} " +
                        "minDeltaUs=${deltas.minOrNull()} maxDeltaUs=${deltas.maxOrNull()} " +
                        "size=${format.getInteger(MediaFormat.KEY_WIDTH)}x${format.getInteger(MediaFormat.KEY_HEIGHT)}",
                )
            }
        } finally {
            extractor.release()
        }
    }

    private fun compare(label: String, actual: Int, expected: Int, problems: MutableList<String>, limit: Int = 0) {
        val ok = abs(Color.red(actual) - Color.red(expected)) <= TOLERANCE &&
            abs(Color.green(actual) - Color.green(expected)) <= TOLERANCE &&
            abs(Color.blue(actual) - Color.blue(expected)) <= TOLERANCE
        Log.i(TAG, "$label actual=(${Color.red(actual)},${Color.green(actual)},${Color.blue(actual)}) ok=$ok")
        if (!ok && (limit == 0 || problems.count { it.startsWith(label.substringBefore(" pos=")) } < limit)) {
            problems += "$label expected~(${Color.red(expected)},${Color.green(expected)},${Color.blue(expected)}) " +
                "got (${Color.red(actual)},${Color.green(actual)},${Color.blue(actual)})"
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val ref = AtomicReference<Any?>()
        val failure = AtomicReference<Throwable?>()
        instrumentation.runOnMainSync {
            try {
                ref.set(block())
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        failure.get()?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return ref.get() as T
    }

    private fun waitUntil(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private data class Probe(val label: String, val x: Int, val y: Int, val expected: Int)

    private class Pcm(val samples: FloatArray, val sampleRate: Int)

    private class Frame(private val data: ByteArray, private val rowStride: Int, private val pixelStride: Int) {
        fun rgb(x: Int, y: Int): Int {
            val i = y * rowStride + x * pixelStride
            return Color.rgb(data[i].toInt() and 0xFF, data[i + 1].toInt() and 0xFF, data[i + 2].toInt() and 0xFF)
        }
    }

    private class FrameGrabber(width: Int, height: Int, private val format: Int = PixelFormat.RGBA_8888) {
        private val thread = HandlerThread("spike-frames").apply { start() }
        val reader: ImageReader = ImageReader.newInstance(width, height, format, 3)
        @Volatile var latest: Frame? = null
        val count = AtomicInteger()

        init {
            reader.setOnImageAvailableListener(
                { r ->
                    try {
                        val image: Image? = r.acquireLatestImage()
                        if (image != null) {
                            try {
                                if (format == PixelFormat.RGBA_8888) {
                                    val plane = image.planes[0]
                                    val bytes = ByteArray(plane.buffer.remaining())
                                    plane.buffer.get(bytes)
                                    latest = Frame(bytes, plane.rowStride, plane.pixelStride)
                                }
                                count.incrementAndGet()
                            } finally {
                                image.close()
                            }
                        }
                    } catch (e: UnsupportedOperationException) {
                        Log.e(TAG, "frame grabber: ${e.message}")
                    }
                },
                Handler(thread.looper),
            )
        }

        fun release() {
            reader.close()
            thread.quitSafely()
        }
    }

    /** Time-windowed overlay settings; coordinates follow the planned model->NDC mapping. */
    private class SpikeCompositorSettings(
        private val canvas: Size,
        private val windowedInputId: Int = 0,
    ) : VideoCompositorSettings {
        private val stats = HashMap<Int, LongArray>()

        override fun getOutputSize(inputSizes: List<Size>): Size {
            Log.i(TAG, "getOutputSize inputs=" + inputSizes.joinToString { "${it.width}x${it.height}" })
            return canvas
        }

        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
            synchronized(stats) {
                val s = stats.getOrPut(inputId) { longArrayOf(0, Long.MAX_VALUE, Long.MIN_VALUE) }
                s[0]++
                s[1] = minOf(s[1], presentationTimeUs)
                s[2] = maxOf(s[2], presentationTimeUs)
            }
            if (inputId != windowedInputId) return SpikeOverlay()
            return if (presentationTimeUs in 1_000_000L until 3_000_000L) {
                // scale 0.5, x=+0.25 (right), y=-0.25 (up) of the canvas -> NDC anchor (2x, -2y), opacity 0.5
                SpikeOverlay(alpha = 0.5f, scale = 0.5f, anchorX = 0.5f, anchorY = 0.5f)
            } else {
                SpikeOverlay(alpha = 0f)
            }
        }

        fun summary(): String = synchronized(stats) {
            stats.entries.sortedBy { it.key }
                .joinToString { "input${it.key}: n=${it.value[0]} pts=[${it.value[1]}..${it.value[2]}]us" }
        }
    }

    private class SpikeOverlay(
        private val alpha: Float = 1f,
        private val scale: Float = 1f,
        private val anchorX: Float = 0f,
        private val anchorY: Float = 0f,
        private val rotationCcw: Float = 0f,
    ) : OverlaySettings {
        override fun getAlphaScale(): Float = alpha

        override fun getBackgroundFrameAnchor(): AndroidPair<Float, Float> = AndroidPair(anchorX, anchorY)

        override fun getScale(): AndroidPair<Float, Float> = AndroidPair(scale, scale)

        override fun getRotationDegrees(): Float = rotationCcw
    }

    // ---- fixture generation (MediaCodec/MediaMuxer, independent of Media3) ----

    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    private class Encoded(val format: MediaFormat, val samples: List<Sample>)

    private fun createClip(
        file: File,
        width: Int,
        height: Int,
        yuv: IntArray,
        durationMs: Int,
        fps: Int,
        toneHz: Double,
        amplitude: Double = 0.3,
    ) {
        val video = encodeSolidVideo(width, height, yuv, durationMs * fps / 1000, fps)
        val audio = encodeTone(44_100, durationMs, toneHz, amplitude)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val videoTrack = muxer.addTrack(video.format)
            val audioTrack = muxer.addTrack(audio.format)
            muxer.start()
            val all = video.samples.map { videoTrack to it } + audio.samples.map { audioTrack to it }
            for ((track, sample) in all.sortedBy { it.second.ptsUs }) {
                val info = MediaCodec.BufferInfo()
                info.set(0, sample.data.size, sample.ptsUs, sample.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                muxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info)
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
    }

    private fun encodeSolidVideo(width: Int, height: Int, yuv: IntArray, frames: Int, fps: Int): Encoded {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        Log.i(TAG, "fixture video encoder: ${codec.name}")
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val samples = ArrayList<Sample>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var fed = 0
        var inputDone = false
        var outputDone = false
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    if (fed >= frames) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        fillSolid(codec.getInputImage(index)!!, yuv)
                        codec.queueInputBuffer(index, 0, width * height * 3 / 2, fed * 1_000_000L / fps, 0)
                        fed++
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, 10_000)
            when {
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
                out >= 0 -> {
                    if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val buffer = codec.getOutputBuffer(out)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buffer.get(data)
                        samples += Sample(data, info.presentationTimeUs, info.flags)
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        codec.stop()
        codec.release()
        check(outputDone && outFormat != null) { "video fixture encode did not finish" }
        return Encoded(outFormat, samples)
    }

    private fun fillSolid(image: Image, yuv: IntArray) {
        for (p in 0..2) {
            val plane = image.planes[p]
            val w = if (p == 0) image.width else image.width / 2
            val h = if (p == 0) image.height else image.height / 2
            val value = yuv[p].toByte()
            for (row in 0 until h) {
                for (col in 0 until w) {
                    plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value)
                }
            }
        }
    }

    private fun encodeTone(sampleRate: Int, durationMs: Int, hz: Double, amplitude: Double): Encoded {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val totalSamples = sampleRate.toLong() * durationMs / 1000
        val chunk = 1024
        var written = 0L
        val samples = ArrayList<Sample>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    if (written >= totalSamples) {
                        codec.queueInputBuffer(index, 0, 0, written * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val count = minOf(chunk.toLong(), totalSamples - written).toInt()
                        val buffer = codec.getInputBuffer(index)!!
                        buffer.clear()
                        buffer.order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until count) {
                            val v = amplitude * sin(2.0 * PI * hz * (written + i) / sampleRate)
                            buffer.putShort((v * 32767).toInt().toShort())
                        }
                        codec.queueInputBuffer(index, 0, count * 2, written * 1_000_000L / sampleRate, 0)
                        written += count
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, 10_000)
            when {
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
                out >= 0 -> {
                    if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val buffer = codec.getOutputBuffer(out)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buffer.get(data)
                        samples += Sample(data, info.presentationTimeUs, info.flags)
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        codec.stop()
        codec.release()
        check(outputDone && outFormat != null) { "audio fixture encode did not finish" }
        return Encoded(outFormat, samples)
    }

    // ---- audio verification ----

    private fun decodeAudio(file: File): Pcm {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var trackIndex = -1
        for (i in 0 until extractor.trackCount) {
            if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                trackIndex = i
                break
            }
        }
        check(trackIndex >= 0) { "no audio track in ${file.name}" }
        extractor.selectTrack(trackIndex)
        val format = extractor.getTrackFormat(trackIndex)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArrayOutputStream()
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var inputDone = false
        var outputDone = false
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!outputDone && SystemClock.elapsedRealtime() < deadline) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, 10_000)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else if (out >= 0) {
                val buffer = codec.getOutputBuffer(out)!!
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val chunk = ByteArray(info.size)
                buffer.get(chunk)
                pcm.write(chunk)
                codec.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        extractor.release()
        val shorts = ByteBuffer.wrap(pcm.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = shorts.remaining() / channels
        val mono = FloatArray(frames) { f ->
            var acc = 0f
            for (c in 0 until channels) acc += shorts.get(f * channels + c) / 32768f
            acc / channels
        }
        return Pcm(mono, rate)
    }

    private fun amplitudeAt(pcm: Pcm, fromSec: Double, toSec: Double, hz: Double): Double {
        val start = (fromSec * pcm.sampleRate).toInt().coerceAtLeast(0)
        val end = (toSec * pcm.sampleRate).toInt().coerceAtMost(pcm.samples.size)
        val n = end - start
        if (n <= 0) return 0.0
        val coeff = 2.0 * cos(2.0 * PI * hz / pcm.sampleRate)
        var s1 = 0.0
        var s2 = 0.0
        for (i in start until end) {
            val s0 = pcm.samples[i] + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
        return sqrt(power.coerceAtLeast(0.0)) * 2.0 / n
    }

    private companion object {
        const val TAG = "Spike"
        const val CANVAS_W = 640
        const val CANVAS_H = 360
        const val OVERLAY_X = 480
        const val OVERLAY_Y = 90
        const val TOLERANCE = 45
        val RED = Color.rgb(255, 0, 0)
        val PURPLE = Color.rgb(127, 0, 127)

        // BT.709 limited-range YUV for pure red / pure blue.
        val RED_YUV = intArrayOf(63, 102, 240)
        val BLUE_YUV = intArrayOf(32, 240, 118)
        val BLACK_YUV = intArrayOf(16, 128, 128)
    }
}
