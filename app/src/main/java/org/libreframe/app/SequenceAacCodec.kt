package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.transformer.Codec
import android.media.MediaCodec
import android.util.Log
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Presentation priming measured by the native impulse ledger, not FDK's core encoder delay.
 * Media3's muxer uses this value to preserve priming in its negative-PTS/edit-list path.
 * Real PCM is bit-exact and framed on its sample clock; native output PTS are untouched.
 * Bounded encoder-owned zeros complete the final frame and drain the measured delayed tail.
 * The composition/muxer still owns the unchanged project end.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class SequenceAacCodec private constructor(private val delegate: Codec) : Codec by delegate {
    private val primingFrames = presentationPrimingFrames(
        delegate.name, delegate.configurationFormat.sampleRate, delegate.configurationFormat.channelCount,
    )
    private val bytesPerFrame = delegate.configurationFormat.channelCount * 2
    private val blockBytes = 1024 * bytesPerFrame
    private val callerPcm = ByteBuffer.allocateDirect(blockBytes)
    private val stagedPcm = ByteBuffer.allocateDirect(blockBytes)
    private val nativeInput = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DISABLED)
    private var callerLoan: DecoderInputBuffer? = null
    private var requestedEos = false
    private var nativeEos = false
    private var released = false
    var realInputFrames = 0L
        private set
    var framingZeroFrames = 0
        private set
    var zeroDrainFrames = 0
        private set
    var nativeInputFrames = 0L
        private set
    var requestedEosTimeUs: Long? = null
        private set
    var nativeEosTimeUs: Long? = null
        private set

    override fun maybeDequeueInputBuffer(inputBuffer: DecoderInputBuffer): Boolean {
        check(!released)
        callerLoan?.let {
            check(it === inputBuffer) { "AAC caller cannot hold multiple PCM input loans." }
            return true
        }
        pumpNativeInput()
        if (requestedEos) {
            return false
        }
        if (!stagedPcm.hasRemaining()) return false
        inputBuffer.data = callerPcm
        inputBuffer.clear()
        callerPcm.limit(stagedPcm.remaining())
        callerLoan = inputBuffer
        return true
    }

    override fun queueInputBuffer(inputBuffer: DecoderInputBuffer) {
        check(!released && !requestedEos) { "Real AAC input cannot follow the acknowledged source EOS." }
        check(callerLoan === inputBuffer && inputBuffer.data === callerPcm) { "AAC caller input is not the owned PCM loan." }
        val bytes = callerPcm.remaining()
        require(bytes % bytesPerFrame == 0) { "AAC input must contain complete PCM sample frames." }
        require(abs(inputBuffer.timeUs - realInputFrames * 1_000_000 / 48_000) <= 1) {
            "AAC real input departed from its source sample clock; timestamps will not be replaced."
        }
        if (!inputBuffer.isEndOfStream) {
            require(bytes <= stagedPcm.remaining())
            stagedPcm.put(callerPcm)
            realInputFrames += bytes / bytesPerFrame
            require(realInputFrames <= SequenceRenderLimits.DURATION_US * 48_000 / 1_000_000)
        } else {
            require(bytes == 0 && realInputFrames > 0) { "AAC source EOS must be separate from real PCM." }
            check(realInputFrames - nativeInputFrames == (stagedPcm.position() / bytesPerFrame).toLong()) {
                "AAC real PCM accounting differs from the owned staged remainder."
            }
            requestedEos = true
            requestedEosTimeUs = inputBuffer.timeUs
            if (stagedPcm.position() in 1 until blockBytes) {
                framingZeroFrames = stagedPcm.remaining() / bytesPerFrame
                check(framingZeroFrames in 1..1023)
                repeat(stagedPcm.remaining()) { stagedPcm.put(0.toByte()) }
                Log.i("CortoRenderQualification",
                    "AAC_EOS_FRAMING_INPUT codec=${delegate.name} realFrames=$realInputFrames " +
                        "framingZeroFrames=$framingZeroFrames requestedEosUs=$requestedEosTimeUs framingCap=1023")
            }
        }
        callerLoan = null
        inputBuffer.data = null
        pumpNativeInput()
    }

    private fun pumpNativeInput() {
        if (released || nativeEos) return
        if (requestedEos && stagedPcm.position() == 0 && zeroDrainFrames < primingFrames) {
            check(primingFrames - zeroDrainFrames >= 1024)
            repeat(blockBytes) { stagedPcm.put(0.toByte()) }
            zeroDrainFrames += 1024
        }
        if (stagedPcm.position() != blockBytes && !requestedEos) return
        if (!delegate.maybeDequeueInputBuffer(nativeInput)) return
        val data = requireNotNull(nativeInput.data).apply { clear() }
        check(data.remaining() >= blockBytes) { "Qualified AAC codec cannot hold a complete 1024-frame PCM block." }
        nativeInput.timeUs = nativeInputFrames * 1_000_000 / 48_000
        if (stagedPcm.position() == blockBytes) {
            val firstFrame = nativeInputFrames
            data.put(stagedPcm.duplicate().apply { flip() })
            data.flip()
            nativeInput.setFlags(0)
            nativeInputFrames += 1024
            stagedPcm.clear()
            if (requestedEos) {
                val realFrames = minOf(1024L, (realInputFrames - firstFrame).coerceAtLeast(0))
                Log.i("CortoRenderQualification",
                    "AAC_EOS_ZERO_INPUT codec=${delegate.name} nativeFirstFrame=$firstFrame nativeFrames=1024 " +
                        "realFramesInBlock=$realFrames zeroFramesInBlock=${1024 - realFrames} " +
                        "realFrames=$realInputFrames framingZeroFrames=$framingZeroFrames " +
                        "measuredDrainFrames=$zeroDrainFrames requestedEosUs=$requestedEosTimeUs " +
                        "ptsUs=${nativeInput.timeUs} framingCap=1023 measuredDrainCap=$primingFrames")
            }
        } else {
            check(requestedEos && stagedPcm.position() == 0 && zeroDrainFrames == primingFrames &&
                nativeInputFrames == realInputFrames + framingZeroFrames + zeroDrainFrames)
            data.limit(0)
            nativeInput.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
            nativeEosTimeUs = nativeInput.timeUs
            nativeEos = true
            Log.i("CortoRenderQualification",
                "AAC_EOS_NATIVE codec=${delegate.name} realFrames=$realInputFrames " +
                    "framingZeroFrames=$framingZeroFrames zeroFrames=$zeroDrainFrames " +
                    "requestedEosUs=$requestedEosTimeUs nativeEosUs=${nativeInput.timeUs} nativeFrames=$nativeInputFrames")
        }
        delegate.queueInputBuffer(nativeInput)
    }

    override fun getOutputFormat(): Format? {
        pumpNativeInput()
        val format = delegate.outputFormat ?: return null
        require(format.sampleMimeType == MimeTypes.AUDIO_AAC && format.sampleRate == 48_000 &&
            format.channelCount in 1..2) { "AAC encoder output departed from the measured clock profile." }
        return format.buildUpon().setEncoderDelay(primingFrames).build()
    }

    override fun getOutputBuffer(): ByteBuffer? {
        pumpNativeInput()
        return delegate.outputBuffer
    }

    override fun getOutputBufferInfo(): MediaCodec.BufferInfo? {
        pumpNativeInput()
        return delegate.outputBufferInfo
    }

    override fun isEnded(): Boolean {
        pumpNativeInput()
        return delegate.isEnded
    }

    override fun release() {
        released = true
        callerLoan?.data = null
        callerLoan = null
        delegate.release()
    }

    companion object {
        fun wrap(codec: Codec): SequenceAacCodec = try {
            SequenceAacCodec(codec)
        } catch (error: Throwable) {
            try {
                codec.release()
            } catch (release: Throwable) {
                error.addSuppressed(release)
            }
            throw error
        }

        fun presentationPrimingFrames(codecName: String, sampleRate: Int, channels: Int): Int {
            require(sampleRate == 48_000 && channels in 1..2) {
                "AAC presentation priming is not measured for this rate/channel layout."
            }
            require(codecName in setOf("OMX.google.aac.encoder", "c2.android.aac.encoder")) {
                "AAC presentation priming is not measured for encoder $codecName; no fallback is permitted."
            }
            // SequenceAacClockTest: raw PCM impulse 4096 -> 6144 and 8192 -> 10240
            // on API29 OMX and API36 C2, mono/stereo. This is the observed round-trip
            // sample displacement after the native decoder's own startup handling.
            return 6144 - 4096
        }
    }
}
