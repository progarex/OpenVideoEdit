package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow
import kotlin.math.abs
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.Format
import androidx.media3.common.Effect
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import java.lang.reflect.Proxy

class VisualColorTest {
    @Test fun explicitEncoderInputUsesBt709LimitedYuvWithoutSurfaceMatrixGuessing() {
        assertEquals(0x108080, visualRgbLimitedYuv(0x000000))
        assertEquals(0xeb8080, visualRgbLimitedYuv(0xffffff))
        val redPatch = visualRgbLimitedYuv(0xc04040)
        assertEquals(94, redPatch shr 16 and 255)
        assertEquals(115, redPatch shr 8 and 255)
        assertEquals(184, redPatch and 255)
        assertTrue("BT601 luma must not enter the approved output path.", (redPatch shr 16 and 255) != 103)
        for (rgb in listOf(0x000000, 0x101010, 0x404040, 0x808080, 0xc04040, 0x40c040, 0x4040c0, 0xc0c0c0)) {
            val yuv = visualRgbLimitedYuv(rgb)
            val restored = visualYuvRgb(yuv shr 16 and 255, yuv shr 8 and 255, yuv and 255)
            for (shift in listOf(16, 8, 0)) assertTrue(abs((rgb shr shift and 255) - (restored shr shift and 255)) <= 2)
        }
    }
    @OptIn(markerClass = [UnstableApi::class])
    @Test fun listenerForwardsGeometryRateNativeTimeErrorAndEndWithoutDefaultNoops() {
        val events = mutableListOf<String>()
        val error = VideoFrameProcessingException("native failure")
        val listener = object : VideoFrameProcessor.Listener {
            override fun onInputStreamRegistered(inputType: Int, format: Format, effects: List<Effect>) { events += "stream:$inputType" }
            override fun onOutputSizeChanged(width: Int, height: Int) { events += "size:$width:$height" }
            override fun onOutputFrameRateChanged(frameRate: Float) { events += "rate:$frameRate" }
            override fun onOutputFrameAvailableForRendering(timeUs: Long, isRedrawnFrame: Boolean) { events += "frame:$timeUs:$isRedrawnFrame" }
            override fun onError(exception: VideoFrameProcessingException) { assertSame(error, exception); events += "error" }
            override fun onEnded() { events += "end" }
        }
        val forwarded = VisualFrameProcessorListener(listener,
            { _, format, effects -> listener.onInputStreamRegistered(VideoFrameProcessor.INPUT_TYPE_SURFACE, format, effects) },
            { events += "observed:$it" })
        forwarded.onInputStreamRegistered(VideoFrameProcessor.INPUT_TYPE_TEXTURE_ID, Format.Builder().build(), emptyList())
        forwarded.onOutputSizeChanged(720, 1280)
        forwarded.onOutputFrameRateChanged(30f)
        forwarded.onOutputFrameAvailableForRendering(66_667, false)
        forwarded.onError(error)
        forwarded.onEnded()
        assertEquals(listOf("stream:1", "size:720:1280", "rate:30.0", "observed:66667", "frame:66667:false", "error", "end"), events)
    }
    @OptIn(markerClass = [UnstableApi::class])
    @Test fun nativeSurfaceReadyIsForwardedInlineBeforeFrameAdmission() {
        var nativeReady: Runnable? = null
        val delegate = Proxy.newProxyInstance(
            VideoFrameProcessor::class.java.classLoader, arrayOf(VideoFrameProcessor::class.java),
        ) { _, method, arguments ->
            check(method.name == "setOnInputSurfaceReadyListener")
            nativeReady = arguments!![0] as Runnable
            null
        } as VideoFrameProcessor
        var active = false
        var notifications = 0
        armVisualInputSurface(delegate, { active }) { notifications++ }
        checkNotNull(nativeReady).run()
        assertEquals(0, notifications)
        active = true
        checkNotNull(nativeReady).run()
        assertEquals("Source readiness must complete inline, without another listener-executor turn.", 1, notifications)
    }
    @Test fun rawLimitedYuvUsesBt709RatherThanImplicitBt601SurfaceRgb() {
        val rgb = visualYuvRgb(94, 115, 184)
        assertEquals(191, rgb shr 16 and 255)
        assertEquals(64, rgb shr 8 and 255)
        assertEquals(63, rgb and 255)
        assertEquals(0, visualYuvRgb(16, 128, 128))
        assertEquals(0xffffff, visualYuvRgb(235, 128, 128))
    }
    @Test fun neutralRampAndElectricalTransferRoundTripPreserveSamples() {
        repeat(256) { value ->
            val electrical = value / 255.0
            val linear = VisualColor.toLinear(electrical)
            val adjusted = VisualColor.adjust(doubleArrayOf(linear, linear, linear), ClipVisual())
            adjusted.forEach { assertEquals(linear, it, 1e-14) }
            assertEquals(electrical, VisualColor.toElectrical(linear), .0003)
        }
    }

    @Test fun exposureContrastPivotLumaSaturationAndFinalClampHaveIndependentReferences() {
        val source = doubleArrayOf(.12, .3, .6)
        val ev = 1.5
        val contrasted = source.map { .18 + .75 * (it * 2.0.pow(ev) - .18) }
        val y = contrasted[0] * .2126 + contrasted[1] * .7152 + contrasted[2] * .0722
        val expected = contrasted.map { (y + 1.25 * (it - y)).coerceIn(0.0, 1.0) }
        val actual = VisualColor.adjust(source, ClipVisual(exposureEv = ev, contrast = .75, saturation = 1.25))
        expected.zip(actual.toList()).forEach { (a, b) -> assertEquals(a, b, 1e-14) }
        assertArrayEquals(doubleArrayOf(.18, .18, .18),
            VisualColor.adjust(source, ClipVisual(contrast = 0.0)), 1e-14)
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 1.0),
            VisualColor.adjust(doubleArrayOf(0.0, 1.0, 1.0), ClipVisual(exposureEv = 2.0, contrast = 2.0)), 1e-14)
    }
}
