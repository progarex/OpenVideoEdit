package org.libreframe.app.studio.media.effects

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.GLES20
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultGlFrameProcessor
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType
import org.libreframe.app.studio.media.engine.Canvas
import org.libreframe.app.studio.media.engine.CompositionBuilder
import org.libreframe.app.studio.media.engine.FrameGrabber
import org.libreframe.app.studio.media.engine.PixelSource
import org.libreframe.app.studio.media.engine.RenderPurpose
import org.libreframe.app.studio.media.engine.createClip
import org.libreframe.app.studio.media.engine.onMain
import org.libreframe.app.studio.media.engine.waitUntil

/** Bounded native proof: one small pattern, one short video, one 16-segment export, no device matrix. */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
@RunWith(AndroidJUnit4::class)
class VideoStylesInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val types = VideoEffectType.entries.filter { it != VideoEffectType.NONE }
    private val pattern = IntArray(W * H) { index ->
        val x = index % W
        val y = index / W
        val checker = if ((x / 4 + y / 4) % 2 == 0) 65 else 0
        Color.rgb((x * 190 / W + checker).coerceAtMost(255), (y * 190 / H + checker).coerceAtMost(255),
            ((x * 11 + y * 7) % 180 + checker).coerceAtMost(255))
    }

    @Test fun allFifteenShadersChangePixelsMatchCpuAndHaveExactZeroBypass() {
        StyleGlTarget(W, H).use { target ->
            val bitmap = Bitmap.createBitmap(pattern, W, H, Bitmap.Config.ARGB_8888)
            val input = target.texture(bitmap)
            bitmap.recycle()
            val live = LiveParams()
            val clip = Clip("native-style", null, 0, 0, 1_000_000)
            val program = VideoStyleShaderProgram(clip, live)
            try {
                program.configure(W, H)
                fun render(type: VideoEffectType, strength: Float): IntArray {
                    live.params = LiveClipParams(effects = ClipEffects(videoEffect = VideoEffectSelection(type, strength)))
                    target.beginFrame()
                    program.drawFrame(input, TEST_TIME_US)
                    return target.readArgb()
                }
                val baseline = render(VideoEffectType.NONE, 1f)
                assertArrayEquals("identity changed source geometry/pixels", pattern, baseline)
                for (type in types) {
                    assertArrayEquals("$type zero is not exact identity", baseline, render(type, 0f))
                    val actual = render(type, 1f)
                    assertTrue("$type full strength does not visibly change pattern pixels", meanDifference(baseline, actual) > 3.0)
                    assertOracle(type, 1f, actual, pattern, clip.id, TEST_TIME_US, bottomUp = true, maxError = 4)
                }
            } finally { program.release() }
        }
    }

    @Test fun liveBlurAndGlowStrengthsBlendAndProceduralBackwardSeekIsRepeatable() {
        StyleGlTarget(W, H).use { target ->
            val bitmap = Bitmap.createBitmap(pattern, W, H, Bitmap.Config.ARGB_8888)
            val input = target.texture(bitmap)
            bitmap.recycle()
            val live = LiveParams()
            val clip = Clip("native-strength", null, 0, 0, 1_000_000)
            val program = VideoStyleShaderProgram(clip, live)
            try {
                program.configure(W, H)
                fun render(type: VideoEffectType, strength: Float, time: Long = TEST_TIME_US): IntArray {
                    live.params = LiveClipParams(effects = ClipEffects(videoEffect = VideoEffectSelection(type, strength)))
                    target.beginFrame()
                    program.drawFrame(input, time)
                    return target.readArgb()
                }
                for (type in listOf(VideoEffectType.BLUR, VideoEffectType.GLOW)) {
                    val low = render(type, 0.3f)
                    val high = render(type, 0.7f)
                    assertTrue("$type strengths are indistinguishable", meanDifference(low, high) > 3.0)
                    assertTrue("$type stronger effect must change more pixels", meanDifference(pattern, high) > meanDifference(pattern, low))
                    assertOracle(type, 0.3f, low, pattern, clip.id, TEST_TIME_US, true, 4)
                    assertOracle(type, 0.7f, high, pattern, clip.id, TEST_TIME_US, true, 4)
                }
                for (type in listOf(VideoEffectType.GLITCH, VideoEffectType.FILM_GRAIN, VideoEffectType.VHS)) {
                    val first = render(type, 1f)
                    val later = render(type, 1f, TEST_TIME_US + 500_000)
                    assertTrue("$type ignores project time", meanDifference(first, later) > 1.0)
                    assertArrayEquals("$type changes on backward seek", first, render(type, 1f))
                }
            } finally { program.release() }
        }
    }

    @Test fun unsupportedVersionThrowsDuringCreationAndLiveFrames() {
        val invalid = Clip("bad-version", null, 0, 0, 1_000_000,
            effects = ClipEffects(videoEffect = VideoEffectSelection(VideoEffectType.GLOW, 0f, 99)))
        try {
            ClipProcessing.videoStyle(invalid, LiveParams()).let {
                (it as androidx.media3.effect.GlEffect).toGlShaderProgram(context, false)
            }
            fail("An unknown bypassed version was accepted")
        } catch (expected: VideoFrameProcessingException) {
            assertTrue(expected.message.orEmpty().contains("version"))
        }
        StyleGlTarget(W, H).use { target ->
            val bitmap = Bitmap.createBitmap(pattern, W, H, Bitmap.Config.ARGB_8888)
            val input = target.texture(bitmap)
            bitmap.recycle()
            val live = LiveParams()
            val program = VideoStyleShaderProgram(invalid.copy(effects = ClipEffects()), live)
            try {
                program.configure(W, H)
                live.params = LiveClipParams(effects = invalid.effects)
                target.beginFrame()
                try {
                    program.drawFrame(input, 0)
                    fail("A live unknown version became identity")
                } catch (expected: VideoFrameProcessingException) {
                    assertTrue(expected.message.orEmpty().contains("version"))
                }
            } finally { program.release() }
        }
    }

    @Test fun allFifteenPreviewAndSingleSegmentedExportMatchOperatorsWithTrimSpeedAndSourceGeometry() {
        val directory = File(context.filesDir, "studio-video-style-proof-${System.nanoTime()}").apply { mkdirs() }
        val source = File(directory, "pattern.mp4")
        val output = File(directory, "all-styles.mp4")
        val sourceReader = MediaMetadataRetriever()
        val outputReader = MediaMetadataRetriever()
        try {
            createClip(source, W, H, intArrayOf(80, 128, 128), 1_500, 20, 440.0,
                framePainter = { image, frame ->
                    for (planeIndex in 0..2) {
                        val plane = image.planes[planeIndex]
                        val w = if (planeIndex == 0) W else W / 2
                        val h = if (planeIndex == 0) H else H / 2
                        for (y in 0 until h) for (x in 0 until w) {
                            val px = if (planeIndex == 0) x else x * 2
                            val py = if (planeIndex == 0) y else y * 2
                            val value = when (planeIndex) {
                                // Eight-pixel tiles stay inside AVC 4:2:0's chroma bandwidth after channel offsets.
                                // The frame ramp makes a wrong trim or double-applied speed visibly fail the baseline.
                                0 -> (30 + px * 95 / W + py * 35 / H +
                                    (if ((px / 8 + py / 8) % 2 == 0) 65 else 0) + frame * 2).coerceAtMost(235)
                                1 -> if (px < W / 2) 90 else 170
                                else -> if (py < H / 2) 175 else 90
                            }
                            plane.buffer.put(y * plane.rowStride + x * plane.pixelStride, value.toByte())
                        }
                    }
                })
            sourceReader.setDataSource(source.absolutePath)
            val media = MediaInfo(Uri.fromFile(source).toString(), "Pattern", 1_500_000, W, H, frameRate = 20f)
            val clips = VideoEffectType.entries.mapIndexed { index, type ->
                Clip("video-$type", media, index * SEGMENT_US, 200_000, 1_200_000, speed = 2f, muted = true,
                    effects = ClipEffects(videoEffect = VideoEffectSelection(type)))
            }
            val project = Project("style-proof", tracks = listOf(Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", clips = clips)))
            val previewComposition = checkNotNull(CompositionBuilder(project, Canvas(W, H), RenderPurpose.PREVIEW, { LiveParams() }).build())
            val exportComposition = checkNotNull(CompositionBuilder(project, Canvas(W, H), RenderPurpose.EXPORT, { LiveParams() }).build())
            val sourceBitmap = requireNotNull(sourceReader.getFrameAtTime(700_000, MediaMetadataRetriever.OPTION_CLOSEST))
            val decodedSource = bitmapArgb(sourceBitmap)
            sourceBitmap.recycle()
            val previewFrames = preview(previewComposition, clips)
            export(exportComposition, output)
            outputReader.setDataSource(output.absolutePath)
            for (clip in clips) {
                val time = clip.startInTimelineUs + SEGMENT_US / 2
                val bitmap = requireNotNull(outputReader.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    assertEquals("source width/fit geometry", W, bitmap.width)
                    assertEquals("source height/fit geometry", H, bitmap.height)
                    val pixels = bitmapArgb(bitmap)
                    val type = clip.effects.videoEffect.type
                    val preview = requireNotNull(previewFrames[type])
                    val expected = oracle(type, 1f, decodedSource, clip.id, time, bottomUp = false)
                    val drift = meanDifference(preview, pixels)
                    Log.i("StudioVideoStyles", "$type projectUs=$time previewExport=$drift " +
                        "previewOracle=${meanDifference(preview, expected)} exportOracle=${meanDifference(pixels, expected)} " +
                        "previewSource=${meanDifference(preview, decodedSource)} exportSource=${meanDifference(pixels, decodedSource)}")
                    assertTrue("$type preview/export drift: mean RGB error $drift", drift <= 12.0)
                    if (type == VideoEffectType.NONE) {
                        assertTrue("baseline altered source geometry", meanDifference(decodedSource, pixels) <= 5.0)
                    } else {
                        assertTrue("$type export does not visibly change decoded pattern", meanDifference(decodedSource, pixels) > 3.0)
                        assertTrue("$type preview does not visibly change decoded pattern", meanDifference(decodedSource, preview) > 3.0)
                    }
                    assertVideoOracle(type, pixels, decodedSource, clip.id, time)
                    assertVideoOracle(type, preview, decodedSource, clip.id, time)
                } finally { bitmap.recycle() }
            }
        } finally {
            sourceReader.release()
            outputReader.release()
            source.delete()
            output.delete()
            directory.delete()
        }
    }

    private fun preview(composition: Composition, clips: List<Clip>): Map<VideoEffectType, IntArray> {
        val grabber = FrameGrabber(W, H)
        val presented = AtomicLong(-1)
        val failure = AtomicReference<PlaybackException?>()
        val player = onMain {
            CompositionPlayer.Builder(context).setFrameProcessorFactory(DefaultGlFrameProcessor.Factory.Builder(context).build()).build()
        }
        try {
            onMain {
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) { failure.set(error) }
                })
                player.setVideoFrameMetadataListener { timeUs, _, _, _ -> presented.set(timeUs) }
                player.setVideoSurfaceHolder(grabber.holder)
                player.setComposition(composition)
                player.prepare()
            }
            waitUntil(30_000, "style preview ready") { failure.get() != null || onMain { player.playbackState == Player.STATE_READY } }
            failure.get()?.let { throw AssertionError("Style preview failed", it) }
            val frames = LinkedHashMap<VideoEffectType, IntArray>()
            for (clip in clips) {
                val time = clip.startInTimelineUs + SEGMENT_US / 2
                val before = grabber.count.get()
                presented.set(-1)
                onMain { player.seekTo(time / 1_000) }
                waitUntil(8_000, "${clip.id} project-timestamped paused frame") {
                    failure.get() != null || (grabber.count.get() > before && abs(presented.get() - time) <= 25_001)
                }
                failure.get()?.let { throw AssertionError("Style preview failed", it) }
                Thread.sleep(80)
                Log.i("StudioVideoStyles", "${clip.id} requestUs=$time presentedUs=${presented.get()} frames=${grabber.count.get() - before}")
                frames[clip.effects.videoEffect.type] = pixelsArgb(requireNotNull(grabber.latest))
            }
            return frames
        } finally {
            onMain { player.release() }
            grabber.release()
        }
    }

    private fun export(composition: Composition, output: File) {
        val done = CountDownLatch(1)
        val failure = AtomicReference<ExportException?>()
        val transformer = onMain {
            Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(DefaultEncoderFactory.Builder(context).setEnableFallback(false)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(1_500_000).build()).build())
                .setFrameProcessorFactory(DefaultGlFrameProcessor.Factory.Builder(context).build())
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        Log.i("StudioVideoStyles", "export requestedBitrate=1500000 averageVideoBitrate=${exportResult.averageVideoBitrate} " +
                            "frames=${exportResult.videoFrameCount} width=${exportResult.width} height=${exportResult.height}")
                        done.countDown()
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        failure.set(exportException)
                        done.countDown()
                    }
                }).build().also { it.start(composition, output.absolutePath) }
        }
        try {
            assertTrue("Single 16-segment style export timed out", done.await(120, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Style export failed", it) }
            assertTrue("Style output is empty", output.length() > 0)
        } finally { onMain { transformer.cancel() } }
    }

    private fun assertVideoOracle(type: VideoEffectType, actual: IntArray, source: IntArray, clipId: String, time: Long) {
        val expected = oracle(type, 1f, source, clipId, time, bottomUp = false)
        // Independent MediaCodec RGB decode adds chroma resampling/quantization. The direct GL test is <=4/channel.
        assertTrue("$type decoded output differs from operator at project time $time", meanDifference(expected, actual) <= 12.0)
    }

    private fun assertOracle(type: VideoEffectType, strength: Float, actual: IntArray, source: IntArray, clipId: String,
        time: Long, bottomUp: Boolean, maxError: Int) {
        val expected = oracle(type, strength, source, clipId, time, bottomUp)
        var worst = 0
        for (i in actual.indices) for (shift in intArrayOf(16, 8, 0, 24)) {
            worst = maxOf(worst, abs((actual[i] ushr shift and 255) - (expected[i] ushr shift and 255)))
        }
        assertTrue("$type strength $strength GL/CPU worst error $worst > $maxError", worst <= maxError)
    }

    private fun oracle(type: VideoEffectType, strength: Float, source: IntArray, clipId: String, time: Long, bottomUp: Boolean): IntArray =
        IntArray(W * H) { i ->
            val x = i % W
            val y = i / W
            val v = if (bottomUp) (y + 0.5f) / H else 1f - (y + 0.5f) / H
            val color = VideoStyleMath.pixel(VideoEffectSelection(type, strength), clipId, time, W, H, (x + 0.5f) / W, v) { u, sampleV ->
                bilinear(source, u, if (bottomUp) sampleV else 1f - sampleV)
            }
            Color.argb((color[3] * 255).roundToInt(), (color[0] * 255).roundToInt(), (color[1] * 255).roundToInt(), (color[2] * 255).roundToInt())
        }

    private fun bilinear(source: IntArray, u: Float, v: Float): FloatArray {
        val x = u * W - 0.5f
        val y = v * H - 0.5f
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        fun c(px: Int, py: Int, channel: Int): Float =
            (source[py.coerceIn(0, H - 1) * W + px.coerceIn(0, W - 1)] ushr intArrayOf(16, 8, 0, 24)[channel] and 255) / 255f
        return FloatArray(4) { channel ->
            val top = c(ix, iy, channel) * (1f - fx) + c(ix + 1, iy, channel) * fx
            val bottom = c(ix, iy + 1, channel) * (1f - fx) + c(ix + 1, iy + 1, channel) * fx
            top * (1f - fy) + bottom * fy
        }
    }

    private fun bitmapArgb(bitmap: Bitmap): IntArray = IntArray(W * H).also { bitmap.getPixels(it, 0, W, 0, 0, W, H) }
    private fun pixelsArgb(pixels: PixelSource): IntArray = IntArray(W * H) { pixels.argb(it % W, it / W) }
    private fun meanDifference(a: IntArray, b: IntArray): Double {
        var sum = 0L
        for (i in a.indices) for (shift in intArrayOf(16, 8, 0)) sum += abs((a[i] ushr shift and 255) - (b[i] ushr shift and 255))
        return sum.toDouble() / (a.size * 3)
    }

    private companion object {
        const val W = 128
        const val H = 96
        const val SEGMENT_US = 500_000L
        const val TEST_TIME_US = 2_500_000L
    }
}

private class StyleGlTarget(private val width: Int, private val height: Int) : Closeable {
    private val display = GlUtil.getDefaultEglDisplay()
    private val context = GlUtil.createEglContext(display)
    private val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
    private val textures = ArrayList<Int>()
    private val framebuffer = GlUtil.createFboForTexture(GlUtil.createTexture(width, height, false).also { textures += it })

    fun texture(bitmap: Bitmap): Int = GlUtil.createTexture(bitmap).also { textures += it }
    fun beginFrame() {
        GlUtil.focusFramebuffer(display, context, surface, framebuffer, width, height)
        GlUtil.clearFocusedBuffers()
    }
    fun readArgb(): IntArray {
        val buffer = ByteBuffer.allocateDirect(width * height * 4)
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        GlUtil.checkGlError()
        return IntArray(width * height) {
            val r = buffer.get(it * 4).toInt() and 255
            val g = buffer.get(it * 4 + 1).toInt() and 255
            val b = buffer.get(it * 4 + 2).toInt() and 255
            val a = buffer.get(it * 4 + 3).toInt() and 255
            Color.argb(a, r, g, b)
        }
    }
    override fun close() {
        GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        GLES20.glDeleteTextures(textures.size, textures.toIntArray(), 0)
        GlUtil.destroyEglSurface(display, surface)
        GlUtil.destroyEglContext(display, context)
    }
}
