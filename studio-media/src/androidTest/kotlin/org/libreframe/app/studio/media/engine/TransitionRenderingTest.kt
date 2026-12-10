package org.libreframe.app.studio.media.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.util.ArrayDeque
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.floor
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.model.*
import org.libreframe.app.studio.domain.port.ExportProgress

/** One focused proof: real moving decoded handle pictures, paused/backwards seeks, playback and independent export. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TransitionRenderingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "studio-transition-proof").apply { mkdirs() }

    @Test fun allTypes_previewSeekPlaybackAndDecodedExport_keepSourceAndAudioClocks() {
        val leftFile = fixture("left", RED_YUV, intArrayOf(219, 16, 138), 90, 440.0)
        val rightFile = fixture("right", BLUE_YUV, intArrayOf(188, 154, 16), 30, 880.0)
        val leftReader = ReferenceClip(leftFile)
        val rightReader = ReferenceClip(rightFile)
        val durationProblems = ArrayList<String>()
        try {
            val requestedType = InstrumentationRegistry.getArguments().getString("transitionType")
            val types = requestedType?.let { listOf(TransitionType.valueOf(it)) } ?: TransitionType.entries
            val requestedParity = InstrumentationRegistry.getArguments().getString("transitionParity")?.toInt()
            val prefixes = requestedParity?.let { listOf(it * 2 * SEC) } ?: listOf(0L, 2 * SEC)
            for (type in types) for (prefixUs in prefixes) {
                val project = project(type, leftFile, rightFile, prefixUs)
                val grabber = TransitionFrameObserver(W, H)
                val presentedUs = AtomicLong(-1L)
                val engine = onMain { StudioPreviewEngine(context) }
                try {
                    onMain {
                        ((engine.player as SurfaceAwarePlayer).wrappedPlayer as CompositionPlayer).apply {
                            setVideoFrameMetadataListener { timeUs, _, _, _ ->
                                presentedUs.set(timeUs)
                                grabber.recordMetadata(timeUs)
                            }
                            setVideoSurfaceHolder(grabber.holder)
                        }
                        engine.setProject(project)
                    }
                    waitUntil(30_000, "$type preview ready") { engine.status.value.let { it.isReady || it.error != null } }
                    assertNull("$type preview error", engine.status.value.error)
                    waitUntil(8_000, "$type initial presented video") { presentedUs.get() >= 0L && grabber.count.get() > 0 }
                    // Enter/exit both handles, including a backwards seek and the exact middle of the seam.
                    for (relativeUs in listOf(1_500_000L, 1_750_000L, 2_250_000L, 2_000_000L, 1_750_000L, 2_500_000L, 2_750_000L)) {
                        val timeUs = relativeUs + prefixUs
                        val before = grabber.count.get()
                        presentedUs.set(-1L)
                        onMain { engine.seekTo(timeUs) }
                        waitUntil(8_000, "$type new paused frame at $timeUs (last ${presentedUs.get()})") {
                            grabber.count.get() > before && abs(presentedUs.get() - timeUs) <= 33_334L
                        }
                        Thread.sleep(100)
                        val frame = requireNotNull(grabber.latest)
                        checkFrame("$type parity=${prefixUs / (2 * SEC)} paused $timeUs", frame, type, presentedUs.get() - prefixUs,
                            leftReader, rightReader, incomingTop = prefixUs != 0L)
                        assertFalse("paused seek started playback", engine.status.value.isPlaying)
                    }
                    val playbackStartUs = 1_500_000L + prefixUs
                    val seekFrames = grabber.count.get()
                    presentedUs.set(-1L)
                    onMain { engine.seekTo(playbackStartUs) }
                    waitUntil(8_000, "$type actual playback-start frame at $playbackStartUs") {
                        engine.status.value.error != null ||
                            (grabber.count.get() > seekFrames && abs(presentedUs.get() - playbackStartUs) <= 33_334L)
                    }
                    assertNull("$type playback-start seek error", engine.status.value.error)
                    val before = grabber.count.get()
                    val colors = HashSet<Int>()
                    grabber.beginPlayback()
                    onMain { engine.play() }
                    waitUntil(8_000, "$type playing through the seam") {
                        colors += grabber.playbackColors()
                        engine.status.value.error != null || onMain { engine.currentPositionUs() } > 2_600_000L + prefixUs
                    }
                    onMain { engine.pause() }
                    Thread.sleep(100)
                    colors += grabber.playbackColors()
                    grabber.endPlayback()
                    val playbackFrames = grabber.count.get() - before
                    Log.i(TEST_TAG, "$type parity=${prefixUs / (2 * SEC)} playback frames=$playbackFrames colors=${colors.size} lastUs=${presentedUs.get()}")
                    Log.i(TEST_TAG, "$type parity=${prefixUs / (2 * SEC)} ${grabber.diagnostics()}")
                    assertNull("$type playback error", engine.status.value.error)
                    assertTrue("$type playback produced no moving video: $playbackFrames frames", playbackFrames >= 10)
                    assertTrue("$type playback reused a frozen picture", colors.size >= 3)
                } finally {
                    onMain { engine.release() }
                    grabber.release()
                }

                val reporter = StudioExportErrorReporter(context, File(dir, "$type.jsonl"))
                val events = runBlocking {
                    withTimeout(120_000) {
                        StudioExportEngine(context, reporter).export(
                            project, ExportSettings(ExportResolution.P720, 30, ExportCodec.H264),
                        ).toList()
                    }
                }
                val completed = events.last() as? ExportProgress.Completed
                    ?: throw AssertionError("$type export failed: ${events.last()}")
                val file = File(completed.filePath)
                try {
                    val output = reader(file)
                    try {
                        val durationMs = requireNotNull(output.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                        val expectedDurationMs = 4_000L + prefixUs / 1_000L
                        Log.i(TEST_TAG, "$type output durationMs=$durationMs expectedMs=$expectedDurationMs toleranceMs=34")
                        logTrackDurations(type, file, (4 * SEC + prefixUs))
                        if (abs(durationMs - expectedDurationMs) > 34L) durationProblems += "$type changed project duration: $durationMs"
                        for (relativeUs in listOf(1_500_000L, 1_750_000L, 2_000_000L, 2_250_000L, 2_500_000L, 2_750_000L)) {
                            val timeUs = relativeUs + prefixUs
                            val actualUs = closestVideoTimeUs(file, timeUs)
                            assertTrue("$type output frame clock $actualUs requested $timeUs", abs(actualUs - timeUs) <= 33_334L)
                            val bitmap = requireNotNull(output.getFrameAtTime(actualUs, MediaMetadataRetriever.OPTION_CLOSEST))
                            try { checkFrame("$type parity=${prefixUs / (2 * SEC)} output $timeUs", BitmapPixels(bitmap), type,
                                actualUs - prefixUs, leftReader, rightReader, incomingTop = prefixUs != 0L) }
                            finally { bitmap.recycle() }
                        }
                    } finally { output.release() }
                    val pcm = decodeAudio(file)
                    val decodedAudioDurationUs = pcm.samples.size * SEC / pcm.sampleRate
                    Log.i(TEST_TAG, "$type decoded audio durationUs=$decodedAudioDurationUs samples=${pcm.samples.size} rate=${pcm.sampleRate}")
                    assertTrue("$type decoded audio exceeds the composition: $decodedAudioDurationUs",
                        abs(decodedAudioDurationUs - (4 * SEC + prefixUs)) <= 33_334L)
                    assertTrue("$type lost in-range audio at the project end",
                        amplitudeAt(pcm, 3.9 + prefixUs.toDouble() / SEC, 3.99 + prefixUs.toDouble() / SEC, 880.0) > 0.1)
                    for ((from, to, leftAudible) in listOf(Triple(1.65, 1.9, true), Triple(2.1, 2.35, false))) {
                        val leftAmp = amplitudeAt(pcm, from + prefixUs.toDouble() / SEC, to + prefixUs.toDouble() / SEC, 440.0)
                        val rightAmp = amplitudeAt(pcm, from + prefixUs.toDouble() / SEC, to + prefixUs.toDouble() / SEC, 880.0)
                        assertTrue("$type original hard-cut audio: left=$leftAmp right=$rightAmp at $from",
                            if (leftAudible) leftAmp > 0.1 && rightAmp < 0.03 else rightAmp > 0.1 && leftAmp < 0.03)
                    }
                    Log.i(TEST_TAG, "$type paused/backwards/mid-seam/playback/export/hard-cut audio passed; duration gate checked separately")
                } finally { file.delete() }
            }
            assertTrue(durationProblems.joinToString("\n"), durationProblems.isEmpty())
        } finally {
            leftReader.release()
            rightReader.release()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun durationBoundsAndTransformedBlackBaseline_previewAndDecodedExport() {
        val leftFile = fixture("boundary-left", RED_YUV, intArrayOf(219, 16, 138), 90, 440.0)
        val rightFile = fixture("boundary-right", BLUE_YUV, intArrayOf(188, 154, 16), 30, 880.0)
        val leftReader = ReferenceClip(leftFile)
        val rightReader = ReferenceClip(rightFile)
        try {
            for (durationUs in listOf(100_000L, 2 * SEC)) {
                val project = project(TransitionType.CROSS_DISSOLVE, leftFile, rightFile, durationUs = durationUs)
                val start = 2 * SEC - durationUs / 2
                probePreviewAndExport(project, listOf(start, 2 * SEC, start + durationUs)) { label, frame, timeUs ->
                    checkFrame(label, frame, TransitionType.CROSS_DISSOLVE, timeUs, leftReader, rightReader,
                        transitionDurationUs = durationUs)
                }
            }
            val transformed = project(TransitionType.CROSS_DISSOLVE, leftFile, rightFile).let { project ->
                project.copy(tracks = project.tracks.map { track ->
                    if (!track.isMain) track else track.copy(clips = track.clips.map {
                        it.copy(transform = Transform(scale = 0.5f, opacity = 0.8f))
                    })
                })
            }
            probePreviewAndExport(transformed, listOf(1_500_000L, 2 * SEC, 2_500_000L)) { label, frame, timeUs ->
                val a = requireNotNull(leftReader.getFrameAtTime(timeUs + SEC, MediaMetadataRetriever.OPTION_CLOSEST))
                val b = requireNotNull(rightReader.getFrameAtTime(timeUs - SEC, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    val p = ((timeUs - 1_500_000L) / SEC.toFloat()).coerceIn(0f, 1f)
                    for ((x, y) in listOf(0.2f to 0.25f, 0.45f to 0.4f, 0.7f to 0.4f)) {
                        val actual = frame.argb((x * frame.width).toInt(), (y * frame.height).toInt())
                        val expected = if (x < 0.25f) Color.BLACK else {
                            fun source(bitmap: Bitmap): Int = bitmap.getPixel(
                                ((x - 0.25f) * 2 * bitmap.width).toInt(),
                                ((y - 0.25f) * 2 * bitmap.height).toInt(),
                            )
                            mix(Color.BLACK, mix(source(a), source(b), p), 0.8f)
                        }
                        assertTrue("$label flattened baseline expected=${hex(expected)} actual=${hex(actual)}",
                            colorDistance(expected, actual) <= 18)
                    }
                } finally { a.recycle(); b.recycle() }
            }
        } finally {
            leftReader.release()
            rightReader.release()
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    private fun probePreviewAndExport(
        project: Project, timesUs: List<Long>, check: (String, PixelSource, Long) -> Unit,
    ) {
        val grabber = TransitionFrameObserver(W, H)
        val presentedUs = AtomicLong(-1L)
        val engine = onMain { StudioPreviewEngine(context) }
        try {
            onMain {
                ((engine.player as SurfaceAwarePlayer).wrappedPlayer as CompositionPlayer).apply {
                    setVideoFrameMetadataListener { timeUs, _, _, _ ->
                        presentedUs.set(timeUs)
                        grabber.recordMetadata(timeUs)
                    }
                    setVideoSurfaceHolder(grabber.holder)
                }
                engine.setProject(project)
            }
            waitUntil(30_000, "boundary preview ready") { engine.status.value.let { it.isReady || it.error != null } }
            assertNull(engine.status.value.error)
            waitUntil(8_000, "boundary initial frame") { presentedUs.get() >= 0L && grabber.count.get() > 0 }
            for (timeUs in timesUs) {
                val before = grabber.count.get()
                presentedUs.set(-1L)
                onMain { engine.seekTo(timeUs) }
                waitUntil(8_000, "boundary seek $timeUs") {
                    grabber.count.get() > before && abs(presentedUs.get() - timeUs) <= 33_334L
                }
                Thread.sleep(100)
                check("preview duration=${project.transitions.single().durationUs} at $timeUs",
                    requireNotNull(grabber.latest), presentedUs.get())
            }
        } finally { onMain { engine.release() }; grabber.release() }
        val events = runBlocking {
            withTimeout(120_000) {
                StudioExportEngine(context, StudioExportErrorReporter(context, File(dir, "boundary.jsonl")))
                    .export(project, ExportSettings(ExportResolution.P720, 30, ExportCodec.H264)).toList()
            }
        }
        val completed = events.last() as? ExportProgress.Completed
            ?: throw AssertionError("boundary export failed: ${events.last()}")
        val file = File(completed.filePath)
        try {
            logTrackDurations(TransitionType.CROSS_DISSOLVE, file, project.totalDurationUs)
            val output = reader(file)
            try {
                val durationMs = requireNotNull(output.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                assertTrue("boundary export duration $durationMs", abs(durationMs * 1_000L - project.totalDurationUs) <= 34_000L)
                for (requestedUs in timesUs) {
                    val actualUs = closestVideoTimeUs(file, requestedUs)
                    assertTrue("boundary output frame clock $actualUs requested $requestedUs", abs(actualUs - requestedUs) <= 33_334L)
                    val bitmap = requireNotNull(output.getFrameAtTime(actualUs, MediaMetadataRetriever.OPTION_CLOSEST))
                    try { check("export duration=${project.transitions.single().durationUs} at $actualUs", BitmapPixels(bitmap), actualUs) }
                    finally { bitmap.recycle() }
                }
            } finally { output.release() }
        } finally { file.delete() }
    }

    private fun closestVideoTimeUs(file: File, requestedUs: Long): Long {
        return videoTimesUs(file).minBy { abs(it - requestedUs) }
    }

    private fun videoTimesUs(file: File): List<Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            extractor.selectTrack(index)
            val times = ArrayList<Long>()
            while (extractor.sampleTrackIndex >= 0) {
                times += extractor.sampleTime
                if (!extractor.advance()) break
            }
            return times
        } finally { extractor.release() }
    }

    /**
     * Reuses the existing surface fixture, but consumes every queued image rather than counting acquireLatestImage.
     * Playback retains only colors/timing; paused pixel assertions retain one full image.
     */
    private class TransitionFrameObserver(width: Int, height: Int) {
        private val surface = FrameGrabber(width, height)
        private val thread = HandlerThread("transition-observer").apply { start() }
        private val handler = Handler(thread.looper)
        private val lock = Any()
        private val metadata = ArrayDeque<Metadata>()
        private val images = ArrayDeque<ObservedImage>()
        private val colors = LinkedHashSet<Int>()
        private val projectTimeUs = AtomicLong(-1L)
        @Volatile private var playback = false
        @Volatile private var released = false
        private var playbackStartMs = -1L
        private var playbackEndMs = -1L
        val holder get() = surface.holder
        val count = AtomicInteger()
        @Volatile var latest: Frame? = null
            private set

        init {
            surface.reader.setOnImageAvailableListener({ reader ->
                while (!released) {
                    val image = reader.acquireNextImage() ?: break
                    try {
                        val wallMs = SystemClock.elapsedRealtime()
                        val plane = image.planes[0]
                        val pixel = (image.height / 4) * plane.rowStride + (image.width / 2) * plane.pixelStride
                        val color = Color.rgb(
                            plane.buffer.get(pixel).toInt() and 255,
                            plane.buffer.get(pixel + 1).toInt() and 255,
                            plane.buffer.get(pixel + 2).toInt() and 255,
                        )
                        if (!playback) {
                            val bytes = ByteArray(plane.buffer.remaining())
                            plane.buffer.get(bytes)
                            latest = Frame(bytes, plane.rowStride, plane.pixelStride, image.width, image.height)
                        }
                        synchronized(lock) {
                            if (images.size == HISTORY_LIMIT) images.removeFirst()
                            images.addLast(ObservedImage(projectTimeUs.get(), image.timestamp / 1_000L, wallMs))
                            if (playback && colors.size < COLOR_LIMIT) colors += color
                        }
                        count.incrementAndGet()
                    } finally { image.close() }
                }
            }, handler)
        }

        fun recordMetadata(timeUs: Long) {
            projectTimeUs.set(timeUs)
            synchronized(lock) {
                if (metadata.size == HISTORY_LIMIT) metadata.removeFirst()
                metadata.addLast(Metadata(timeUs, SystemClock.elapsedRealtime()))
            }
        }

        fun beginPlayback() {
            synchronized(lock) {
                colors.clear()
                metadata.clear()
                images.clear()
                playbackStartMs = SystemClock.elapsedRealtime()
                playbackEndMs = -1L
                playback = true
            }
        }

        fun endPlayback() {
            synchronized(lock) {
                playbackEndMs = SystemClock.elapsedRealtime()
                playback = false
            }
        }

        fun playbackColors(): Set<Int> = synchronized(lock) { colors.toSet() }

        fun diagnostics(): String = synchronized(lock) {
            "observation startWallMs=$playbackStartMs endWallMs=$playbackEndMs " +
                "metadata=${metadata.joinToString { "(${it.projectUs},${it.wallMs})" }} " +
                "images=${images.joinToString { "(${it.latestCallbackProjectUs},${it.surfaceTimestampUs},${it.wallMs})" }}"
        }

        fun release() {
            released = true
            surface.reader.setOnImageAvailableListener(null, null)
            val drained = CountDownLatch(1)
            handler.post { drained.countDown() }
            try {
                check(drained.await(2L, TimeUnit.SECONDS)) { "Transition observer did not finish closing its image." }
            } finally {
                surface.release()
                thread.quitSafely()
            }
        }

        private data class Metadata(val projectUs: Long, val wallMs: Long)
        // Surface timestamps and the latest metadata callback are recorded separately, not assumed to be paired.
        private data class ObservedImage(val latestCallbackProjectUs: Long, val surfaceTimestampUs: Long, val wallMs: Long)

        private companion object {
            const val HISTORY_LIMIT = 64
            const val COLOR_LIMIT = 256
        }
    }

    /** Reference decoding must not retain scarce emulator codecs while the real three-picture compositor runs. */
    private inner class ReferenceClip(file: File) {
        private val times = videoTimesUs(file)
        private val frames = reader(file).let { retriever ->
            try { times.map { requireNotNull(retriever.getFrameAtTime(it, MediaMetadataRetriever.OPTION_CLOSEST)) } }
            finally { retriever.release() }
        }

        fun getFrameAtTime(timeUs: Long, option: Int): Bitmap {
            require(option == MediaMetadataRetriever.OPTION_CLOSEST)
            val index = times.indices.minBy { abs(times[it] - timeUs) }
            return frames[index].copy(Bitmap.Config.ARGB_8888, false)
        }

        fun release() { frames.forEach { it.recycle() } }
    }

    private fun checkFrame(
        label: String, frame: PixelSource, type: TransitionType, timeUs: Long,
        left: ReferenceClip, right: ReferenceClip,
        incomingTop: Boolean = false,
        transitionDurationUs: Long = SEC,
    ) {
        // The extra handles must keep left source=time+1s and right source=time-1s, not freeze either trim edge.
        val a = requireNotNull(left.getFrameAtTime(timeUs + SEC, MediaMetadataRetriever.OPTION_CLOSEST))
        val b = requireNotNull(right.getFrameAtTime((timeUs - SEC).coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST))
        try {
            val startUs = 2 * SEC - transitionDurationUs / 2
            val endUs = startUs + transitionDurationUs
            val p = ((timeUs - startUs).toFloat() / transitionDurationUs).coerceIn(0f, 1f)
            var effectWitnesses = 0
            for (y in listOf(0.25f, 0.3f, 0.43f, 0.52f)) for (x in listOf(0.15f, 0.18f, 0.3f, 0.4f, 0.49f, 0.51f, 0.65f, 0.9f)) {
                fun pixel(bitmap: Bitmap, sampleX: Float): Int =
                    bitmap.getPixel((sampleX.coerceIn(0f, 0.999f) * bitmap.width).toInt(), (y * bitmap.height).toInt())
                val expected = when {
                    timeUs <= startUs -> pixel(a, x)
                    timeUs >= endUs -> pixel(b, x)
                    type == TransitionType.CROSS_DISSOLVE -> mix(pixel(a, x), pixel(b, x), p)
                    type == TransitionType.WIPE_LEFT -> if (x < 1f - p) pixel(a, x) else pixel(b, x)
                    type == TransitionType.SLIDE_LEFT -> if (x < 1f - p) pixel(a, x + p) else pixel(b, x - (1f - p))
                    else -> referencePixel(type, p, x, y, incomingTop, a, b)
                }
                val actual = frame.argb((x * frame.width).toInt(), (y * frame.height).toInt())
                val error = maxOf(abs(Color.red(expected) - Color.red(actual)),
                    abs(Color.green(expected) - Color.green(actual)), abs(Color.blue(expected) - Color.blue(actual)))
                assertTrue("$label x=$x y=$y expected=${hex(expected)} actual=${hex(actual)} error=$error", error <= 45)
                if (abs(p - 0.5f) < 0.005f && type != TransitionType.CROSS_DISSOLVE) {
                    val dissolved = mix(pixel(a, x), pixel(b, x), p)
                    val expectedDifference = colorDistance(expected, dissolved)
                    if (expectedDifference > 30 && colorDistance(actual, dissolved) > 12) effectWitnesses++
                }
            }
            if (abs(p - 0.5f) < 0.005f && type != TransitionType.CROSS_DISSOLVE) {
                assertTrue("$label has no visible geometry/tint/blur/mosaic beyond ordinary dissolve", effectWitnesses > 0)
            }
            val overlay = frame.argb((0.11f * frame.width).toInt(), (0.08f * frame.height).toInt())
            assertTrue("$label overlay video was lost", Color.red(overlay) > 140 && Color.blue(overlay) < 70)
            var green = 0
            for (y in 570 until 610 step 4) for (x in 330 until 440 step 4) {
                val c = frame.argb(x * frame.width / W, y * frame.height / H)
                if (Color.green(c) > 180 && Color.red(c) < 70 && Color.blue(c) < 70) green++
            }
            assertTrue("$label title must stay above the transition", green >= 5)
            val graphic = frame.argb((0.85f * frame.width).toInt(), (0.85f * frame.height).toInt())
            assertTrue("$label graphic must stay above the transition",
                Color.red(graphic) > 200 && Color.blue(graphic) > 200 && Color.green(graphic) < 70)
        } finally { a.recycle(); b.recycle() }
    }

    private fun project(type: TransitionType, left: File, right: File, prefixUs: Long = 0L, durationUs: Long = SEC): Project {
        fun info(file: File) = MediaInfo(Uri.fromFile(file).toString(), file.name, 4 * SEC,
            160, 90, 0, 30f, true, true, "video/mp4")
        val leftInfo = info(left)
        val picture = File(dir, "graphic.png")
        if (!picture.exists()) {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.MAGENTA)
            try { picture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }
        }
        val project = Project(
            id = "transition-$type",
            tracks = listOf(
                Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = listOf(
                    Clip("left", leftInfo, 0L, SEC, 3 * SEC),
                    Clip("right", info(right), 2 * SEC, SEC, 3 * SEC),
                )),
                Track("overlay", TrackType.OVERLAY_VIDEO, 1, "Overlay", clips = listOf(
                    Clip("overlay", leftInfo, 0L, 0L, 4 * SEC, muted = true,
                        transform = Transform(x = -0.42f, y = -0.42f, scale = 0.15f)),
                )),
                Track("title", TrackType.TEXT, 100, "Titles", clips = listOf(
                    Clip("title", null, 0L, 0L, 4 * SEC,
                        transform = Transform(x = -0.2f, y = 0.3f),
                        text = TextContent("TITLE", sizeFraction = 0.2f, backgroundColorArgb = Color.GREEN)),
                )),
                Track("graphic", TrackType.GRAPHIC, 90, "Graphics", clips = listOf(
                    Clip("graphic", null, 0L, 0L, 4 * SEC,
                        transform = Transform(x = 0.35f, y = 0.35f, scale = 0.15f),
                        graphic = GraphicContent(GraphicKind.PICTURE, uri = Uri.fromFile(picture).toString(),
                            widthPx = 16, heightPx = 16, sourceBytes = picture.length())),
                )),
            ),
            transitions = listOf(Transition("seam", "left", "right", type, durationUs)),
        )
        if (prefixUs == 0L) return project
        return project.copy(tracks = project.tracks.map { track ->
            val shifted = track.clips.map { it.copy(startInTimelineUs = it.startInTimelineUs + prefixUs) }
            track.copy(clips = if (track.isMain) listOf(Clip("prefix", leftInfo, 0L, SEC, 3 * SEC)) + shifted else shifted)
        })
    }

    private fun fixture(name: String, first: IntArray, second: IntArray, changeFrame: Int, hz: Double): File =
        File(dir, "$name.mp4").also { file ->
            createClip(file, 160, 90, first, 4_000, 30, hz, frameColor = { if (it < changeFrame) first else second },
                framePainter = { image, frame ->
                    val plane = image.planes[0]
                    for (y in 0 until image.height) for (x in 0 until image.width) {
                        val i = y * plane.rowStride + x * plane.pixelStride
                        val original = plane.buffer.get(i).toInt() and 255
                        val moving = (original - (frame % 15) * 2).coerceAtLeast(16)
                        val baseline = if (x < image.width / 2) 16 + (moving - 16) / 2 else moving
                        val movingX = 28 + (frame % 30) * 2
                        val patterned = if (x in movingX until movingX + 24 && y in 25 until 55) 220 else baseline
                        plane.buffer.put(i, patterned.toByte())
                    }
                })
        }

    private fun reader(file: File) = MediaMetadataRetriever().apply { setDataSource(file.absolutePath) }
    private fun logTrackDurations(type: TransitionType, file: File, expectedDurationUs: Long) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                extractor.selectTrack(index)
                extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var previousUs = -1L
                var lastUs = -1L
                var firstUs = -1L
                var count = 0
                while (extractor.sampleTrackIndex >= 0) {
                    previousUs = lastUs
                    lastUs = extractor.sampleTime
                    if (firstUs < 0L) firstUs = lastUs
                    count++
                    if (!extractor.advance()) break
                }
                val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else -1L
                Log.i(TEST_TAG, "$type track=${format.getString(MediaFormat.KEY_MIME)} durationUs=$durationUs samples=$count lastUs=$lastUs lastStepUs=${lastUs - previousUs}")
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    assertTrue("$type leaked source/item offset into output timestamps: $firstUs", firstUs in 0L..33_334L)
                    val endUs = lastUs + (lastUs - previousUs)
                    assertTrue("$type actual video timestamps changed duration: $endUs expected=$expectedDurationUs",
                        abs(endUs - expectedDurationUs) <= 33_334L)
                }
                extractor.unselectTrack(index)
            }
        } finally { extractor.release() }
    }
    private fun hex(color: Int): String = Integer.toHexString(color)
    private fun colorDistance(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)),
    )
    private fun referencePixel(
        type: TransitionType, p: Float, x: Float, y: Float, incomingTop: Boolean, left: Bitmap, right: Bitmap,
    ): Int {
        val aspect = W.toFloat() / H
        fun sample(bitmap: Bitmap, u: Float, v: Float): FloatArray {
            if (u < 0f || u > 1f || v < 0f || v > 1f) return FloatArray(3)
            val px = u * bitmap.width - 0.5f
            val py = v * bitmap.height - 0.5f
            val ix = floor(px).toInt()
            val iy = floor(py).toInt()
            val fx = px - ix
            val fy = py - iy
            val result = FloatArray(3)
            for (dy in 0..1) for (dx in 0..1) {
                val c = bitmap.getPixel((ix + dx).coerceIn(0, bitmap.width - 1), (iy + dy).coerceIn(0, bitmap.height - 1))
                val w = (if (dx == 0) 1f - fx else fx) * (if (dy == 0) 1f - fy else fy)
                result[0] += Color.red(c) * w
                result[1] += Color.green(c) * w
                result[2] += Color.blue(c) * w
            }
            return result
        }
        fun render(incoming: Boolean, top: Boolean): Pair<FloatArray, Float> {
            val pixel = TransitionPlanner.evaluate(type, p, incoming, top, x, y, aspect)
            val bitmap = if (incoming) right else left
            val rgb = sample(bitmap, pixel.x, pixel.y)
            if (pixel.blurRadius > 0f) {
                for (i in rgb.indices) rgb[i] *= 0.25f
                for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)) {
                    val tapped = sample(bitmap, pixel.x + dx * pixel.blurRadius / aspect, pixel.y + dy * pixel.blurRadius)
                    val weight = if (dx == 0 || dy == 0) 0.125f else 0.0625f
                    for (i in rgb.indices) rgb[i] += tapped[i] * weight
                }
            }
            for (i in rgb.indices) rgb[i] = rgb[i] * pixel.colorScale + 255f * pixel.colorOffset
            return rgb to pixel.alpha
        }
        val (top, alpha) = render(incomingTop, true)
        val (bottom, _) = render(!incomingTop, false)
        return Color.rgb(
            (top[0] * alpha + bottom[0] * (1f - alpha)).roundToInt().coerceIn(0, 255),
            (top[1] * alpha + bottom[1] * (1f - alpha)).roundToInt().coerceIn(0, 255),
            (top[2] * alpha + bottom[2] * (1f - alpha)).roundToInt().coerceIn(0, 255),
        )
    }
    private fun mix(a: Int, b: Int, p: Float): Int = Color.rgb(
        (Color.red(a) * (1f - p) + Color.red(b) * p).roundToInt(),
        (Color.green(a) * (1f - p) + Color.green(b) * p).roundToInt(),
        (Color.blue(a) * (1f - p) + Color.blue(b) * p).roundToInt(),
    )

    private companion object {
        const val SEC = 1_000_000L
        const val W = 1280
        const val H = 720
    }
}
