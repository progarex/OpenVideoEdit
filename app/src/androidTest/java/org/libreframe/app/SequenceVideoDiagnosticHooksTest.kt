package org.libreframe.app

import android.media.MediaCodec
import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Codec
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
@OptIn(markerClass = [UnstableApi::class])
class SequenceVideoDiagnosticHooksTest {
    @Test fun decoderReleaseOverloadsAreUnchangedAndReadbackNeverRereadsAReleasedBuffer() {
        val released = mutableListOf<Any>()
        var bufferInfoReads = 0
        val format = Format.Builder().setWidth(720).setHeight(1280).setRotationDegrees(270).setLabel("keep-label").build()
        val info = MediaCodec.BufferInfo().apply { set(0, 7, 666_666, 0) }
        val codec = proxy(Codec::class.java) { method, args ->
            when (method) {
                "getName" -> "observational-test-decoder"
                "getConfigurationFormat", "getOutputFormat" -> format
                "getMaxPendingFrameCount" -> 1
                "getOutputBufferInfo" -> { bufferInfoReads++; info }
                "releaseOutputBuffer" -> { released += requireNotNull(args).single(); info.presentationTimeUs = -1; null }
                else -> error("Unexpected decoder operation $method")
            }
        }
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS)
        val observed = sequenceObserveVideoDecoder(codec, "source-a", 3, trace)
        assertSame(format, observed.outputFormat)
        assertEquals(1, observed.maxPendingFrameCount)
        observed.releaseOutputBuffer(false)
        info.presentationTimeUs = 666_667
        observed.releaseOutputBuffer(566_667L)
        assertEquals(listOf(false, 566_667L), released)
        assertEquals(2, bufferInfoReads)
        val releases = trace.snapshot().rows.filter { it.event.stage == SequenceVideoDiagnosticStage.DECODER_RELEASE }.map { it.event }
        val returned = trace.snapshot().rows.filter { it.event.stage == SequenceVideoDiagnosticStage.DECODER_RELEASED }.map { it.event }
        assertEquals(listOf(666_666L, 666_667L), releases.map { it.timeUs })
        assertEquals(listOf(null, 566_667L), releases.map { it.requestedTimeUs })
        assertEquals(listOf(false, true), releases.map { it.render })
        assertEquals(releases.map { it.timeUs }, returned.map { it.timeUs })
        assertTrue(releases.all { it.sourceId == "source-a" && it.stream == 3 })
    }

    @Test fun offReturnsTheExactDecoderAndReleaseFailureIsNotSwallowedOrRelabelledSuccess() {
        val failure = IllegalStateException("native release failed")
        val codec = proxy(Codec::class.java) { method, _ ->
            when (method) {
                "getName" -> "test"
                "getConfigurationFormat" -> Format.Builder().build()
                "getOutputBufferInfo" -> MediaCodec.BufferInfo().apply { set(0, 1, 123, 0) }
                "releaseOutputBuffer" -> throw failure
                else -> error("Unexpected decoder operation $method")
            }
        }
        assertSame(codec, sequenceObserveVideoDecoder(codec, "a", 0, SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.OFF)))
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS)
        val observed = sequenceObserveVideoDecoder(codec, "a", 0, trace)
        assertSame(failure, assertThrows(IllegalStateException::class.java) { observed.releaseOutputBuffer(true) })
        assertEquals(1L, trace.snapshot().counts.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASE))
        assertEquals(0L, trace.snapshot().counts.getValue(SequenceVideoDiagnosticStage.DECODER_RELEASED))
    }

    @Test fun admissionObserverPreservesTheOnePendingFrameGateAndForwardsTheExactCallback() {
        var pending = 1
        var registrations = 0
        val processor = proxy(VideoFrameProcessor::class.java) { method, _ ->
            when (method) {
                "getPendingInputFrameCount" -> pending
                "registerInputFrame" -> { registrations++; true }
                else -> error("Unexpected processor operation $method")
            }
        }
        var nativeListener: VideoFrameProcessor.Listener? = null
        val delegate = VideoFrameProcessor.Factory { _, _, _, _, _, listener ->
            nativeListener = listener
            processor
        }
        val callbacks = mutableListOf<Pair<Long, Boolean>>()
        val listener = object : VideoFrameProcessor.Listener {
            override fun onOutputFrameAvailableForRendering(presentationTimeUs: Long, isRedrawnFrame: Boolean) {
                callbacks += presentationTimeUs to isRedrawnFrame
            }
        }
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val observed = SequenceVideoFrameProcessorFactory(delegate, trace).create(context, DebugViewProvider.NONE,
            ColorInfo.SDR_BT709_LIMITED, true, Executor { it.run() }, listener)
        assertFalse(observed.registerInputFrame())
        assertEquals(0, registrations)
        pending = 0
        assertTrue(observed.registerInputFrame())
        assertEquals(1, registrations)
        requireNotNull(nativeListener).onOutputFrameAvailableForRendering(566_666, true)
        assertEquals(listOf(566_666L to true), callbacks)
        val admissions = trace.snapshot().rows.filter { it.event.stage == SequenceVideoDiagnosticStage.INPUT_ADMISSION }.map { it.event }
        assertEquals(listOf(1, 0), admissions.map { it.pendingFrames })
        assertEquals(listOf(false, true), admissions.map { it.accepted })
        assertEquals(566_666L, trace.snapshot().rows.single { it.event.stage == SequenceVideoDiagnosticStage.FRAME_READY }.event.timeUs)
        SequenceVideoFrameProcessorFactory(delegate).create(context, DebugViewProvider.NONE, ColorInfo.SDR_BT709_LIMITED,
            true, Executor { it.run() }, listener)
        assertSame("The default factory must not introduce a callback wrapper.", listener, nativeListener)
    }

    @Test fun everyPublicProcessorListenerCallbackIncludingJavaDefaultsIsForwardedExactlyOnce() {
        var nativeListener: VideoFrameProcessor.Listener? = null
        val delegate = VideoFrameProcessor.Factory { _, _, _, _, _, listener ->
            nativeListener = listener
            proxy(VideoFrameProcessor::class.java) { method, _ -> error("Unexpected processor operation $method") }
        }
        val callbacks = mutableListOf<Pair<String, List<Any>>>()
        val listener = proxy(VideoFrameProcessor.Listener::class.java) { method, args ->
            callbacks += method to args.orEmpty().toList()
            null
        }
        val trace = SequenceVideoDiagnostic(SequenceVideoDiagnosticMode.TIMESTAMPS)
        SequenceVideoFrameProcessorFactory(delegate, trace).create(
            InstrumentationRegistry.getInstrumentation().targetContext, DebugViewProvider.NONE,
            ColorInfo.SDR_BT709_LIMITED, true, Executor { it.run() }, listener)
        val observed = requireNotNull(nativeListener)
        val format = Format.Builder().setWidth(1280).setHeight(720).build()
        val effects = emptyList<Effect>()
        val error = VideoFrameProcessingException.from(IllegalStateException("test callback failure"))
        observed.onInputStreamRegistered(VideoFrameProcessor.INPUT_TYPE_SURFACE, format, effects)
        observed.onOutputSizeChanged(1280, 720)
        observed.onOutputFrameRateChanged(30f)
        observed.onOutputFrameAvailableForRendering(566_666, false)
        observed.onError(error)
        observed.onEnded()
        val names = listOf("onInputStreamRegistered", "onOutputSizeChanged", "onOutputFrameRateChanged",
            "onOutputFrameAvailableForRendering", "onError", "onEnded")
        assertEquals(names, callbacks.map { it.first })
        assertEquals("Cover every callback in the pinned public interface, including default methods.",
            VideoFrameProcessor.Listener::class.java.declaredMethods.map { it.name }.toSet(), names.toSet())
        assertSame(format, callbacks[0].second[1])
        assertSame(effects, callbacks[0].second[2])
        assertEquals(listOf(1280, 720), callbacks[1].second)
        assertEquals(listOf(30f), callbacks[2].second)
        assertEquals(listOf(566_666L, false), callbacks[3].second)
        assertSame(error, callbacks[4].second.single())
        assertTrue(callbacks[5].second.isEmpty())
        assertEquals(1L, trace.snapshot().counts.getValue(SequenceVideoDiagnosticStage.FRAME_READY))
    }

    private fun <T> proxy(type: Class<T>, call: (String, Array<out Any>?) -> Any?): T = type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args -> call(method.name, args) })
}
