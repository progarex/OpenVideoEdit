package org.libreframe.app

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.PassthroughShaderProgram
import androidx.media3.transformer.Codec
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** Both release overloads forward their original arguments exactly; no input/output buffers are replaced. */
@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceObserveVideoDecoder(
    codec: Codec, sourceId: String, decoder: Int, diagnostic: SequenceVideoDiagnostic,
): Codec {
    if (diagnostic.mode == SequenceVideoDiagnosticMode.OFF) return codec
    diagnostic.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.DECODER_CREATED,
        sourceId = sourceId, stream = decoder, note = "codec=${codec.name}; format=${codec.configurationFormat}"))
    return object : Codec by codec {
        override fun getMaxPendingFrameCount(): Int = codec.maxPendingFrameCount

        private fun release(render: Boolean, requestedTimeUs: Long?, action: () -> Unit) {
            val info = codec.outputBufferInfo
            val event = SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.DECODER_RELEASE,
                timeUs = info?.presentationTimeUs, requestedTimeUs = requestedTimeUs,
                sourceId = sourceId, stream = decoder, render = render,
                note = "size=${info?.size}; flags=${info?.flags}; overload=${if (requestedTimeUs == null) "boolean" else "timestamp"}")
            diagnostic.record(event)
            action()
            diagnostic.record(event.copy(stage = SequenceVideoDiagnosticStage.DECODER_RELEASED))
        }

        override fun releaseOutputBuffer(render: Boolean) = release(render, null) { codec.releaseOutputBuffer(render) }
        override fun releaseOutputBuffer(renderPresentationTimeUs: Long) =
            release(true, renderPresentationTimeUs) { codec.releaseOutputBuffer(renderPresentationTimeUs) }
    }
}

/**
 * Public Media3 hooks only: the first effect observes normalized Surface-sampled pixels, NOT raw decoder
 * YUV. The last effect observes pre-encoder pixels, before Media3's final color/output-surface stage.
 * Readback synchronizes GPU work. Neither stage proves what the decoder wrote before SurfaceTexture sampling.
 */
@OptIn(markerClass = [UnstableApi::class])
internal fun sequenceVideoDiagnosticProcessorFactory(
    plan: SequenceRenderPlan, diagnostic: SequenceVideoDiagnostic,
): VideoFrameProcessor.Factory {
    require(!plan.project.hasVisualEdits && !plan.project.hasRetime && plan.project.sequence.staticTitle == null)
    if (diagnostic.mode == SequenceVideoDiagnosticMode.OFF) return sequenceFrameProcessorFactory(plan)
    val factory = SequenceVideoFrameProcessorFactory(diagnostic = diagnostic)
    val streams = AtomicInteger()
    return VideoFrameProcessor.Factory { context, debug, color, automatic, executor, listener ->
        val processor = factory.create(context, debug, color, automatic, executor, listener)
        object : VideoFrameProcessor by processor {
            override fun registerInputStream(inputType: Int, format: Format, effects: List<Effect>, offsetToAddUs: Long) {
                val stream = streams.getAndIncrement()
                diagnostic.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.INPUT_STREAM,
                    stream = stream, timeUs = offsetToAddUs,
                    note = "inputType=$inputType; format=$format; effects=${effects.map { it.javaClass.name }}"))
                val observedEffects = if (diagnostic.mode != SequenceVideoDiagnosticMode.PIXELS) effects else
                    listOf(SequenceVideoIdentityProbe(diagnostic, stream, SequenceVideoDiagnosticStage.SURFACE_SAMPLED_PIXELS)) +
                        effects + SequenceVideoIdentityProbe(diagnostic, stream, SequenceVideoDiagnosticStage.PRE_ENCODER_PIXELS)
                processor.registerInputStream(inputType, format, observedEffects, offsetToAddUs)
            }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
private class SequenceVideoIdentityProbe(
    private val diagnostic: SequenceVideoDiagnostic,
    private val stream: Int,
    private val stage: SequenceVideoDiagnosticStage,
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr) { "Diagnostic fixture accepts explicit SDR only; no tone mapping." }
        return object : PassthroughShaderProgram() {
            private val bits = ByteBuffer.allocateDirect(901 * 4)
            private val flash = ByteBuffer.allocateDirect(4)
            private var described = false

            override fun queueInputFrame(provider: GlObjectsProvider, texture: GlTextureInfo, presentationTimeUs: Long) {
                val previous = IntArray(1)
                val owned = IntArray(1)
                var previousKnown = false
                try {
                    if (!described) {
                        diagnostic.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.INPUT_STREAM,
                            stream = stream, timeUs = presentationTimeUs,
                            note = "tap=$stage; texture=${texture.width}x${texture.height}; " +
                                "renderer=${GLES20.glGetString(GLES20.GL_RENDERER)}; " +
                                "vendor=${GLES20.glGetString(GLES20.GL_VENDOR)}; version=${GLES20.glGetString(GLES20.GL_VERSION)}"))
                        described = true
                    }
                    require(texture.width == 1280 && texture.height == 720) {
                        "Unqualified diagnostic tap geometry ${texture.width}x${texture.height} at $stage; no guessed rotation."
                    }
                    GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, previous, 0)
                    previousKnown = true
                    GLES20.glGenFramebuffers(1, owned, 0)
                    check(owned[0] != 0)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, owned[0])
                    GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, texture.texId, 0)
                    check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE)
                    bits.clear()
                    flash.clear()
                    GLES20.glReadPixels(178, 720 - 1 - 312, 901, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bits)
                    GLES20.glReadPixels(640, 720 - 1 - 570, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, flash)
                    GlUtil.checkGlError()
                    fun gray(buffer: ByteBuffer, offset: Int): Int =
                        ((buffer.get(offset).toInt() and 255) + (buffer.get(offset + 1).toInt() and 255) +
                            (buffer.get(offset + 2).toInt() and 255)) / 3
                    var identity = 0
                    for (bit in 0 until 10) if (gray(bits, bit * 100 * 4) > 120) identity = identity or (1 shl bit)
                    diagnostic.record(SequenceVideoDiagnosticEvent(stage, timeUs = presentationTimeUs, stream = stream,
                        source = identity ushr 8, sourceFrame = identity and 255, flash = gray(flash, 0) > 180))
                } catch (error: Exception) {
                    diagnostic.record(SequenceVideoDiagnosticEvent(SequenceVideoDiagnosticStage.PROBE_ERROR,
                        timeUs = presentationTimeUs, stream = stream, note = "$stage: $error"))
                    onError(error)
                    return
                } finally {
                    if (previousKnown) GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, previous[0])
                    if (owned[0] != 0) GLES20.glDeleteFramebuffers(1, owned, 0)
                }
                // Passthrough retains the delegate's texture lease. Never delete or hold an input texture here.
                super.queueInputFrame(provider, texture, presentationTimeUs)
            }
        }
    }
}
