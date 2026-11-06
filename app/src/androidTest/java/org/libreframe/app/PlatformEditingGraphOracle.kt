package org.libreframe.app

import android.content.Context
import android.media.Image
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import org.junit.Assert.*
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class EditingGraphVideoEvidence(val frames: Int, val sceneError: Int, val inkError: Int)

/** Closed-form reference for the fixture's scale/mirrors/grade and fixed-clock layer windows. */
internal class PlatformEditingGraphOracle(
    private val context: Context,
    a: Uri,
    b: Uri,
    private val whitePoint: Pair<Int, Int>,
    private val greenPoint: Pair<Int, Int>,
    private val pip: Boolean = false,
    private val dissolveBase: Boolean = false,
) {
    // Flat-patch probes avoid the source flash edge even after the third clip's mirror/scale.
    private val probes = if (pip) {
        (0 until 10).map { (270 + it * 80) to 322 } +
            (0 until 10).map { (799 + it * 35) to 163 } +
            listOf(960 to 60, 730 to 180, 740 to 180, 80 to 360, 1088 to 612, 640 to 650)
    } else listOf(200 to 400, 500 to 400, 700 to 400, 980 to 312,
        80 to 360, 1088 to 612, 640 to 650)
    private val background = linearBt709(0x102030)
    private val orange = linearSrgb(0x804020)
    private val aFrames = readOriginal(a, 1)
    private val bFrames = readOriginal(b, 2)

    fun preview(preview: PlatformDissolvePreview): EditingGraphVideoEvidence {
        return previewPixels(preview.frameIndex, preview.width, preview.height, preview.argb)
    }

    fun previewPixels(index: Int, width: Int, height: Int, argb: IntArray): EditingGraphVideoEvidence {
        assertEquals(1280, width); assertEquals(720, height)
        assertEquals(width * height, argb.size)
        val error = compare(index) { x, y -> argb[y * width + x] }
        return EditingGraphVideoEvidence(1, error.first, error.second)
    }

    fun export(file: File): EditingGraphVideoEvidence {
        var maximumScene = 0
        var maximumInk = 0
        var index = 0
        decode(Uri.fromFile(file), 51, 1_700_000, 2) { image ->
            val error = compare(index) { x, y -> image.rgb(x, y) }
            maximumScene = maxOf(maximumScene, error.first)
            maximumInk = maxOf(maximumInk, error.second)
            index++
        }
        assertEquals(51, index)
        return EditingGraphVideoEvidence(index, maximumScene, maximumInk)
    }

    private fun compare(index: Int, pixel: (Int, Int) -> Int): Pair<Int, Int> {
        var sceneError = 0
        var inkError = 0
        for ((probe, point) in probes.withIndex()) {
            var expected = scene(index, probe)
            if (point == (1088 to 612) && index in 15..29) expected = mix(expected, orange, .5)
            val expectedRgb = encoded(expected)
            val actualRgb = pixel(point.first, point.second)
            val error = rgbError(expectedRgb, actualRgb)
            val gate = if (point == (1088 to 612)) 14 else 8
            assertTrue("Editing graph frame=$index probe=$probe point=$point expected=${expectedRgb.toString(16)} " +
                "actual=${actualRgb.toString(16)} error=$error gate=$gate", error <= gate)
            if (point == (1088 to 612)) inkError = maxOf(inkError, error) else sceneError = maxOf(sceneError, error)
        }
        for ((name, point, expected) in listOf(
            Triple("PNG under glyphs", 210 to 240, 0xff0000),
            Triple("existing title above caption", whitePoint, 0xffffff),
            Triple("project-clock caption", greenPoint, if (index in 15..20 || index in 39..41) 0x00ff00 else 0xff0000),
        )) {
            val error = rgbError(expected, pixel(point.first, point.second))
            assertTrue("$name frame=$index error=$error gate=14", error <= 14)
            inkError = maxOf(inkError, error)
        }
        return sceneError to inkError
    }

    private fun scene(index: Int, probe: Int): DoubleArray {
        val base = if (pip && !dissolveBase) a(index + 3, probe, false) else when (index) {
            in 15..20 -> mix(a(index + 3, probe, false), b(index - 12, probe), (index - 15) / 6.0)
            in 0..14 -> a(index + 3, probe, false)
            in 21..38 -> b(index - 12, probe)
            else -> a(index - 6, probe, true)
        }
        if (pip) {
            val point = probes[probe]
            return if (index in 9..44 && point.first in 736 until 1184 && point.second in 54 until 306) {
                val slot = probe + if (dissolveBase) probes.size else 0
                mix(base, linearBt709(bFrames[index - 3][slot]), .5)
            } else base
        }
        return base
    }

    private fun a(index: Int, probe: Int, third: Boolean): DoubleArray {
        val point = probes[probe]
        if (point.first !in 128 until 1152 || point.second !in 72 until 648) return background
        val rgb = aFrames[index][probe + if (third) probes.size else 0]
        return grade(rgb, if (third) .1 else .25, if (third) .9 else .8)
    }

    private fun b(index: Int, probe: Int) = grade(bFrames[index][probe], -.25, 1.1)

    private fun readOriginal(uri: Uri, source: Int): List<IntArray> {
        val frames = mutableListOf<IntArray>()
        decode(uri, 120, 4_000_000, 1) { image ->
            var bits = 0
            for (bit in 0 until 10) if ((image.rgb(178 + bit * 100, 312) and 255) > 120) {
                bits = bits or (1 shl bit)
            }
            assertEquals(source, bits ushr 8)
            assertEquals(frames.size, bits and 255)
            val colors = IntArray(if (source == 1 || pip && dissolveBase) probes.size * 2 else probes.size)
            for ((probe, point) in probes.withIndex()) {
                if (source == 1) {
                    if (point.first in 128 until 1152 && point.second in 72 until 648) {
                        val sx = ((point.first - 640) / .8 + 640).toInt()
                        val sy = ((point.second - 360) / .8 + 360).toInt()
                        colors[probe] = image.rgb(sx, sy)
                        colors[probe + probes.size] = image.rgb(sx, 719 - sy)
                    }
                } else if (pip) {
                    if (dissolveBase) colors[probe] = image.rgb(1279 - point.first, point.second)
                    if (point.first in 736 until 1184 && point.second in 54 until 306) {
                        val slot = probe + if (dissolveBase) probes.size else 0
                        colors[slot] = image.rgb(((point.first - 960) / .35 + 640).toInt(),
                            ((point.second - 180) / .35 + 360).toInt())
                    }
                } else colors[probe] = image.rgb(1279 - point.first, point.second)
            }
            frames += colors
        }
        return frames
    }

    private fun decode(uri: Uri, expectedFrames: Int, durationUs: Long, channels: Int, inspect: (Image) -> Unit) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            assertEquals(2, extractor.trackCount)
            val video = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val audio = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            assertEquals(channels, extractor.getTrackFormat(audio).getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertEquals(48_000, extractor.getTrackFormat(audio).getInteger(MediaFormat.KEY_SAMPLE_RATE))
            val format = extractor.getTrackFormat(video)
            assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
            assertEquals(MediaFormat.COLOR_STANDARD_BT709, format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
            assertEquals(MediaFormat.COLOR_TRANSFER_SDR_VIDEO, format.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
            assertEquals(MediaFormat.COLOR_RANGE_LIMITED, format.getInteger(MediaFormat.KEY_COLOR_RANGE))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - durationUs) <= 1)
            extractor.selectTrack(video)
            var index = 0
            val count = decodeSamples(extractor, format) { codec, slot, info ->
                assertTrue(abs(info.presentationTimeUs - renderFrameTimeUs(index)) <= 1)
                requireNotNull(codec.getOutputImage(slot)).use { image ->
                    assertEquals(1280, image.cropRect.width()); assertEquals(720, image.cropRect.height())
                    inspect(image)
                }
                index++
            }
            assertEquals(expectedFrames, count)
        } finally { extractor.release() }
    }

    private fun Image.rgb(x: Int, y: Int): Int {
        val sx = cropRect.left + x; val sy = cropRect.top + y
        fun sample(plane: Int, px: Int, py: Int): Int {
            val p = planes[plane]
            return p.buffer.get(p.buffer.position() + py * p.rowStride + px * p.pixelStride).toInt() and 255
        }
        val yy = (sample(0, sx, sy) - 16) / 219.0
        val cb = (sample(1, sx / 2, sy / 2) - 128) / 224.0
        val cr = (sample(2, sx / 2, sy / 2) - 128) / 224.0
        fun channel(value: Double) = (value.coerceIn(0.0, 1.0) * 255).roundToInt()
        return (channel(yy + 1.5748 * cr) shl 16) or (channel(yy - .187324 * cb - .468124 * cr) shl 8) or
            channel(yy + 1.8556 * cb)
    }

    private fun grade(rgb: Int, ev: Double, contrast: Double) = linearBt709(rgb).map {
        (.18 + contrast * (it * StrictMath.pow(2.0, ev) - .18)).coerceIn(0.0, 1.0)
    }.toDoubleArray()

    private fun linearBt709(rgb: Int) = intArrayOf(16, 8, 0).map {
        val e = (rgb shr it and 255) / 255.0
        if (e < .0812) e / 4.5 else StrictMath.pow((e + .099) / 1.099, 1 / .45)
    }.toDoubleArray()

    private fun linearSrgb(rgb: Int) = intArrayOf(16, 8, 0).map {
        val e = (rgb shr it and 255) / 255.0
        if (e <= .04045) e / 12.92 else StrictMath.pow((e + .055) / 1.055, 2.4)
    }.toDoubleArray()

    private fun encoded(linear: DoubleArray): Int {
        val channels = linear.map {
            val value = it.coerceIn(0.0, 1.0)
            ((if (value < .018) 4.5 * value else 1.099 * StrictMath.pow(value, .45) - .099) * 255)
                .roundToInt().coerceIn(0, 255)
        }
        return (channels[0] shl 16) or (channels[1] shl 8) or channels[2]
    }

    private fun mix(a: DoubleArray, b: DoubleArray, alpha: Double) =
        DoubleArray(3) { a[it] * (1 - alpha) + b[it] * alpha }

    private fun rgbError(expected: Int, actual: Int) =
        intArrayOf(16, 8, 0).maxOf { abs((expected shr it and 255) - (actual shr it and 255)) }
}
