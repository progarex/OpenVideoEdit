package org.libreframe.app

import android.content.Context
import android.media.Image
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import org.junit.Assert.*
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class CrossDissolveFrameError(val frameIndex: Int, val maxRgbError: Int)
internal data class CrossDissolveEvidence(val frameCount: Int, val maxRgbError: Int, val blendedFrameCount: Int)

/**
 * Independent scalar oracle for original, generated SequenceRenderFixtures A/B/A footage.
 * Limited-range BT.709 Y'CbCr is converted to nonlinear RGB, then decoded with the BT.709
 * inverse OETF (E < .0812: E/4.5; otherwise ((E+.099)/1.099)^(1/.45)).
 * Opaque Normal alpha is (1-a)*A_linear + a*B_linear, encoded using the BT.709 OETF
 * (L < .018: 4.5*L; otherwise 1.099*L^.45-.099). Alpha is never gamma encoded.
 * Neither production mapping nor shaders participate in the expected values.
 *
 * Gate declared before the first native run: <=8 RGB codes per channel for both actual
 * preview pixels and decoded export. PTS uses the existing <=1 ms codec gate.
 * Every frame is decoded using the unchanged 30-second decodeSamples deadline.
 * Only 16 small RGB patch samples per frame are retained, never full-frame bitmaps.
 */
internal class CrossDissolveOracle private constructor(
    private val context: Context,
    private val aUri: Uri,
    private val bUri: Uri,
    private val aHash: String,
    private val bHash: String,
    private val aFrames: List<PatchFrame>,
    private val bFrames: List<PatchFrame>,
    private val expectedAudioChannels: Int,
) {
    fun verifyExport(output: File): CrossDissolveEvidence = verifyExport(Uri.fromFile(output))

    fun verifyExport(output: Uri): CrossDissolveEvidence {
        require(output != aUri && output != bUri) { "Oracle output must not alias an original source URI." }
        assertOriginalsUnchanged()
        var maximum = 0
        var count = 0
        var mixtures = 0
        decode(context, output, 51, 1_700_000, expectedAudioChannels) { observed ->
            val error = compare(count, observed.timeUs, observed.colors)
            maximum = maxOf(maximum, error.maxRgbError)
            if (count in 16..20) mixtures++
            count++
        }
        assertEquals("All five nonzero-alpha seam mixtures must be verified.", 5, mixtures)
        assertOriginalsUnchanged()
        Log.i(TAG, "DISSOLVE_EXPORT frames=$count mixtures=$mixtures measuredMaxRgbError=$maximum gate=$RGB_TOLERANCE")
        return CrossDissolveEvidence(count, maximum, mixtures)
    }

    fun verifyPreview(
        frameIndex: Int,
        width: Int,
        height: Int,
        argb: IntArray,
        projectTimeUs: Long,
    ): CrossDissolveFrameError {
        assertEquals(WIDTH, width)
        assertEquals(HEIGHT, height)
        assertEquals(width * height, argb.size)
        val colors = IntArray(PATCHES.size) { patch ->
            val (x, y) = PATCHES[patch]
            argb[y * width + x] and 0xffffff
        }
        return compare(frameIndex, projectTimeUs, colors).also {
            Log.i(TAG, "DISSOLVE_PREVIEW frame=$frameIndex measuredMaxRgbError=${it.maxRgbError} gate=$RGB_TOLERANCE")
        }
    }

    fun verifyPreview(frame: SequencePresentedFrame): CrossDissolveFrameError {
        assertEquals(WIDTH, frame.width)
        assertEquals(HEIGHT, frame.height)
        val timeUs = frame.actualPresentationTimeNs / 1_000
        assertTrue("Actual presented preview timestamp is unavailable.", frame.actualPresentationTimeNs >= 0)
        val frameIndex = ((timeUs * 30 + 500_000) / 1_000_000).toInt()
        val rgba = frame.rgba
        val base = rgba.position()
        val colors = IntArray(PATCHES.size) { patch ->
            val (x, y) = PATCHES[patch]
            val offset = base + y * frame.rowStride + x * frame.pixelStride
            ((rgba.get(offset).toInt() and 255) shl 16) or
                ((rgba.get(offset + 1).toInt() and 255) shl 8) or
                (rgba.get(offset + 2).toInt() and 255)
        }
        return compare(frameIndex, timeUs, colors).also {
            Log.i(TAG, "DISSOLVE_PREVIEW frame=$frameIndex measuredMaxRgbError=${it.maxRgbError} gate=$RGB_TOLERANCE")
        }
    }

    fun assertOriginalsUnchanged() {
        assertEquals("Original A changed during the feasibility test.", aHash, SequenceRenderFixtures.hash(context, aUri))
        assertEquals("Original B changed during the feasibility test.", bHash, SequenceRenderFixtures.hash(context, bUri))
    }

    private fun compare(index: Int, timeUs: Long, actual: IntArray): CrossDissolveFrameError {
        assertTrue("Unexpected output frame index $index.", index in 0..50)
        val expectedTimeUs = (index * 1_000_000L + 15) / 30
        assertTrue("Frame $index is at $timeUs us, expected $expectedTimeUs us.",
            abs(timeUs - expectedTimeUs) <= PTS_TOLERANCE_US)
        val expected = expected(index)
        var maximum = 0
        var worstPatch = -1
        for (patch in PATCHES.indices) for (shift in intArrayOf(16, 8, 0)) {
            val error = abs((expected[patch] shr shift and 255) - (actual[patch] shr shift and 255))
            if (error > maximum) {
                maximum = error
                worstPatch = patch
            }
        }
        if (maximum > RGB_TOLERANCE) {
            Log.e(TAG, "DISSOLVE_PIXEL_FAILURE frame=$index pts=$timeUs measuredMaxRgbError=$maximum " +
                "gate=$RGB_TOLERANCE patch=$worstPatch " +
                "expected=${expected[worstPatch].toString(16)} actual=${actual[worstPatch].toString(16)}")
        }
        assertTrue("Frame $index differs from independent linear-alpha expectation: " +
            "maxRgbError=$maximum gate=$RGB_TOLERANCE patch=$worstPatch.", maximum <= RGB_TOLERANCE)
        return CrossDissolveFrameError(index, maximum)
    }

    private fun expected(index: Int): IntArray {
        if (index in 15..20) {
            val outgoing = aFrames[index + 3].colors
            val incoming = bFrames[index - 12].colors
            val alpha = (index - 15) / 6.0
            return IntArray(PATCHES.size) { patch -> blend(outgoing[patch], incoming[patch], alpha) }
        }
        return when (index) {
            in 0..14 -> aFrames[index + 3].colors
            in 21..38 -> bFrames[index - 12].colors
            else -> aFrames[index - 6].colors
        }
    }

    private data class PatchFrame(val timeUs: Long, val colors: IntArray)

    companion object {
        const val RGB_TOLERANCE = 8
        const val PTS_TOLERANCE_US = 1_000L
        private const val WIDTH = 1280
        private const val HEIGHT = 720
        private const val TAG = "CortoDissolveOracle"
        private val PATCHES = (0 until 10).map { (178 + it * 100) to 312 } + listOf(
            48 to 32, 1232 to 32, 1232 to 688, 48 to 688, 640 to 570, 640 to 100,
        )

        fun create(context: Context, a: Uri, b: Uri, expectedAudioChannels: Int = 0): CrossDissolveOracle {
            require(a != b) { "Use distinct rights-cleared original A/B fixtures." }
            require(expectedAudioChannels in 0..2)
            val aHash = SequenceRenderFixtures.hash(context, a)
            val bHash = SequenceRenderFixtures.hash(context, b)
            val first = source(context, a, 1, expectedAudioChannels)
            val second = source(context, b, 2, expectedAudioChannels)
            val oracle = CrossDissolveOracle(context, a, b, aHash, bHash, first, second, expectedAudioChannels)
            oracle.assertOriginalsUnchanged()
            // Both source-ID patches have opposing values, distinguishing a mixture from a hard cut.
            for (index in 16..20) {
                val expected = oracle.expected(index)
                val outgoing = first[index + 3].colors
                val incoming = second[index - 12].colors
                for (alternative in listOf(outgoing, incoming)) {
                    val separation = (8..9).maxOf { patch ->
                        abs((expected[patch] and 255) - (alternative[patch] and 255))
                    }
                    assertTrue("Original fixtures cannot discriminate a hard cut at frame $index.",
                        separation > 2 * RGB_TOLERANCE)
                }
            }
            Log.i(TAG, "DISSOLVE_ORIGINALS A=$aHash B=$bHash " +
                "RGB_GATE=$RGB_TOLERANCE PTS_GATE_US=$PTS_TOLERANCE_US " +
                "workingSpace=linear-BT709 EOTF=inverse-BT709-OETF OETF=BT709")
            return oracle
        }

        private fun source(context: Context, uri: Uri, expectedSource: Int, expectedAudioChannels: Int): List<PatchFrame> {
            val frames = mutableListOf<PatchFrame>()
            decode(context, uri, 120, 4_000_000, expectedAudioChannels) { frame ->
                val index = frames.size
                assertTrue("Original fixture PTS changed at frame $index.",
                    abs(frame.timeUs - (index * 1_000_000L + 15) / 30) <= 1)
                fun bit(patch: Int): Int {
                    val rgb = frame.colors[patch]
                    val gray = ((rgb shr 16 and 255) + (rgb shr 8 and 255) + (rgb and 255)) / 3
                    assertTrue("Original barcode is ambiguous at frame $index patch $patch.",
                        gray < 80 || gray > 160)
                    return if (gray > 128) 1 else 0
                }
                var source = 0
                var sourceFrame = 0
                for (patch in 0..7) sourceFrame = sourceFrame or (bit(patch) shl patch)
                for (patch in 8..9) source = source or (bit(patch) shl (patch - 8))
                assertEquals("Wrong original A/B fixture identity.", expectedSource, source)
                assertEquals("Original frame order/identity differs.", index, sourceFrame)
                frames += frame
            }
            return frames.toList()
        }

        private fun decode(
            context: Context,
            uri: Uri,
            expectedFrames: Int,
            expectedDurationUs: Long,
            expectedAudioChannels: Int,
            inspect: (PatchFrame) -> Unit,
        ) {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                assertEquals("Only the declared video and optional audio tracks may exist.",
                    if (expectedAudioChannels == 0) 1 else 2, extractor.trackCount)
                val video = (0 until extractor.trackCount).single {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
                }
                if (expectedAudioChannels != 0) {
                    val audio = (0 until extractor.trackCount).single {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                    }
                    val audioFormat = extractor.getTrackFormat(audio)
                    assertEquals(48_000, audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    assertEquals(expectedAudioChannels, audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                }
                val format = extractor.getTrackFormat(video)
                assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
                assertEquals(WIDTH, format.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(HEIGHT, format.getInteger(MediaFormat.KEY_HEIGHT))
                assertEquals(MediaFormat.COLOR_STANDARD_BT709, format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
                assertEquals(MediaFormat.COLOR_TRANSFER_SDR_VIDEO, format.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
                assertEquals(MediaFormat.COLOR_RANGE_LIMITED, format.getInteger(MediaFormat.KEY_COLOR_RANGE))
                val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
                assertEquals("Oracle expects upright original fixtures.", 0, rotation)
                assertTrue("Output duration differs by more than one unchanged CFR30 frame.",
                    abs(format.getLong(MediaFormat.KEY_DURATION) - expectedDurationUs) <= 33_334)
                extractor.selectTrack(video)
                val decodedCount = decodeSamples(extractor, format) { codec, index, info ->
                    val image = requireNotNull(codec.getOutputImage(index))
                    try {
                        assertEquals(WIDTH, image.cropRect.width())
                        assertEquals(HEIGHT, image.cropRect.height())
                        inspect(PatchFrame(info.presentationTimeUs, IntArray(PATCHES.size) { patch ->
                            val (x, y) = PATCHES[patch]
                            sampleRgb(image, image.cropRect.left + x, image.cropRect.top + y)
                        }))
                    } finally {
                        image.close()
                    }
                }
                assertEquals("Dropped/duplicated output or original frames.", expectedFrames, decodedCount)
            } finally {
                extractor.release()
            }
        }

        private fun sampleRgb(image: Image, x: Int, y: Int): Int {
            fun sample(plane: Int, sx: Int, sy: Int): Int {
                val p = image.planes[plane]
                return p.buffer.get(p.buffer.position() + sy * p.rowStride + sx * p.pixelStride).toInt() and 255
            }
            val yy = (sample(0, x, y) - 16) / 219.0
            val cb = (sample(1, x / 2, y / 2) - 128) / 224.0
            val cr = (sample(2, x / 2, y / 2) - 128) / 224.0
            fun channel(value: Double) = (value.coerceIn(0.0, 1.0) * 255).roundToInt()
            return (channel(yy + 1.5748 * cr) shl 16) or
                (channel(yy - .187324 * cb - .468124 * cr) shl 8) or
                channel(yy + 1.8556 * cb)
        }

        private fun blend(a: Int, b: Int, alpha: Double): Int {
            fun linear(code: Int): Double {
                val value = code / 255.0
                return if (value < .0812) value / 4.5 else ((value + .099) / 1.099).pow(1.0 / .45)
            }
            var rgb = 0
            for (shift in intArrayOf(16, 8, 0)) {
                val value = linear(a shr shift and 255) * (1.0 - alpha) + linear(b shr shift and 255) * alpha
                val encoded = if (value < .018) value * 4.5 else 1.099 * value.pow(.45) - .099
                rgb = rgb or ((encoded.coerceIn(0.0, 1.0) * 255).roundToInt() shl shift)
            }
            return rgb
        }
    }
}
