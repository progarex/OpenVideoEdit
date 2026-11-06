package org.libreframe.app

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor
import kotlin.math.abs

internal const val SEQUENCE_RETIME_CADENCE_PROFILE = "cfr30-source-ordinal-floor-hold-drop-v1"

internal data class SequenceSpeedInputFrame(val timeUs: Long, val outputTimesUs: List<Long>)

internal fun sequenceSpeedInputFrames(plan: SequenceRenderPlan, span: SequenceVideoSpan): List<SequenceSpeedInputFrame> {
    val source = plan.sources.single { it.sourceId == span.sourceId }
    val output = (0 until plan.schedule.frameCount).map(plan.schedule::frame).filter {
        it.sourceId == span.sourceId && it.projectTimeUs >= span.projectStartUs - 1 &&
            it.projectTimeUs < span.projectEndUs - 1
    }.groupBy { it.sourceTimeUs }
    return source.videoPresentationTimesUs.filter { it >= span.sourceStartUs && it < span.sourceEndUs }.map { time ->
        SequenceSpeedInputFrame(span.projectStartUs +
            (time - span.sourceStartUs) * span.speed.denominator / span.speed.numerator,
            output[time].orEmpty().map { it.projectTimeUs })
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class SequenceSpeedFrameEffect(plan: SequenceRenderPlan, span: SequenceVideoSpan) : GlEffect {
    private val inputs = sequenceSpeedInputFrames(plan, span)
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr) { "Retiming accepts only the qualified SDR profile." }
        return SequenceSpeedShaderProgram(inputs)
    }
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

/** One retained input texture, with at most two sequential output leases and no frame cache. */
@OptIn(markerClass = [UnstableApi::class])
internal class SequenceSpeedShaderProgram(private val inputs: List<SequenceSpeedInputFrame>) : GlShaderProgram {
    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorListener = GlShaderProgram.ErrorListener {}
    private var errorExecutor = Executor { it.run() }
    private var texture: GlTextureInfo? = null
    private var times = emptyList<Long>()
    private var next = 0
    private var endRequested = false
    private var released = false

    override fun setInputListener(listener: GlShaderProgram.InputListener) {
        inputListener = listener
        if (texture == null && !released) listener.onReadyToAcceptInputFrame()
    }
    override fun setOutputListener(listener: GlShaderProgram.OutputListener) { outputListener = listener }
    override fun setErrorListener(executor: Executor, listener: GlShaderProgram.ErrorListener) {
        errorExecutor = executor; errorListener = listener
    }

    override fun queueInputFrame(provider: GlObjectsProvider, input: GlTextureInfo, presentationTimeUs: Long) {
        try {
            check(!released && texture == null) { "Retiming input exceeded the one-texture bound." }
            val matches = inputs.filter { abs(it.timeUs - presentationTimeUs) <= 2 }
            require(matches.size == 1) {
                "RETIME_INPUT_CLOCK: Native speed frame $presentationTimeUs does not match the approved input clock; expected ${inputs.take(4).map { it.timeUs }}."
            }
            times = matches.single().outputTimesUs
            require(times.size <= 2) { "Retiming exceeded the approved 0.5x repeat bound." }
            next = 0
            if (times.isEmpty()) {
                inputListener.onInputFrameProcessed(input)
                inputListener.onReadyToAcceptInputFrame()
            } else {
                texture = input
                emitNext()
            }
        } catch (error: Exception) {
            errorExecutor.execute { errorListener.onError(VideoFrameProcessingException.from(error)) }
        }
    }

    private fun emitNext() {
        val current = checkNotNull(texture)
        val time = times[next++]
        outputListener.onOutputFrameAvailable(current, time)
    }

    override fun releaseOutputFrame(output: GlTextureInfo) {
        if (released) return
        check(texture?.texId == output.texId) { "Retiming released an unowned output texture." }
        if (next < times.size) emitNext() else {
            texture = null
            times = emptyList()
            inputListener.onInputFrameProcessed(output)
            if (endRequested) outputListener.onCurrentOutputStreamEnded()
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun signalEndOfCurrentInputStream() {
        endRequested = true
        if (texture == null) outputListener.onCurrentOutputStreamEnded()
    }
    override fun flush() {
        texture = null; times = emptyList(); next = 0; endRequested = false
        inputListener.onFlush()
        if (!released) inputListener.onReadyToAcceptInputFrame()
    }
    override fun release() {
        released = true
        texture = null; times = emptyList()
    }
}
