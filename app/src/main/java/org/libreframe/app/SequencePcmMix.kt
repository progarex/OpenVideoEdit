package org.libreframe.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.io.Closeable
import kotlin.math.abs

internal object SequenceAudioClock {
    const val RATE = 48_000
    const val BLOCK_FRAMES = 4096
    const val SOURCE_PCM_FRAMES = 488_192
    const val AGGREGATE_SOURCE_BYTES = 28L * 1024 * 1024
    fun frameAtOrAfter(us: Long): Long {
        require(us >= 0 && us / 1_000_000 <= Long.MAX_VALUE / RATE - 1)
        return us / 1_000_000 * RATE + ((us % 1_000_000) * RATE + 999_999) / 1_000_000
    }
    fun timeUs(frame: Long): Long {
        require(frame >= 0 && frame <= Long.MAX_VALUE / 1_000_000)
        return frame * 1_000_000 / RATE
    }
    fun fadeFrames(us: Long): Long = frameAtOrAfter(us)
    fun sourceFrameCount(startUs: Long, endUs: Long): Long = frameAtOrAfter(endUs) - frameAtOrAfter(startUs)
    fun requireFades(track: MusicTrack) {
        val count = sourceFrameCount(track.sourceStartUs, track.sourceEndUs)
        require(count > 0) { "Music source range contains no scheduled PCM sample; authored microseconds were not changed." }
        val input = fadeFrames(track.fadeInUs)
        val output = fadeFrames(track.fadeOutUs)
        require(track.fadeInUs == 0L || input >= 2) { "A nonzero fade-in needs at least two 48000 Hz sample frames." }
        require(track.fadeOutUs == 0L || output >= 2) { "A nonzero fade-out needs at least two 48000 Hz sample frames." }
        require(input <= count && output <= count - input) { "Effective sample-clock music fades overlap; timings were not rounded or shortened." }
    }
    fun fade(track: MusicTrack, offset: Long, count: Long): Double {
        require(offset in 0 until count)
        val input = fadeFrames(track.fadeInUs)
        val output = fadeFrames(track.fadeOutUs)
        return when {
            input > 0 && offset < input -> offset.toDouble() / (input - 1)
            output > 0 && offset >= count - output -> (count - 1 - offset).toDouble() / (output - 1)
            else -> 1.0
        }
    }
}

internal data class AudioChannelPeak(
    val channel: Int,
    val peakLinear: Double,
    val peakProjectUs: Long,
    val overrangeSamples: Long,
    val firstOverrangeProjectUs: Long?,
)

internal data class AudioMixAnalysis(
    val sampleRate: Int,
    val outputChannels: Int,
    val frameCount: Long,
    val channelPeaks: List<AudioChannelPeak>,
    val pcmSha256: String?,
) {
    init {
        require(sampleRate == SequenceAudioClock.RATE && outputChannels in 0..2)
        require(frameCount in 1..480_000 && channelPeaks.map { it.channel } == (0 until outputChannels).toList())
        channelPeaks.forEach {
            require(it.peakLinear.isFinite() && it.peakLinear >= 0 && it.peakProjectUs >= 0 &&
                it.peakProjectUs <= SequenceAudioClock.timeUs(frameCount - 1) &&
                it.overrangeSamples in 0..frameCount &&
                (it.firstOverrangeProjectUs == null) == (it.overrangeSamples == 0L))
            it.firstOverrangeProjectUs?.let { time ->
                require(time in 0..SequenceAudioClock.timeUs(frameCount - 1))
            }
        }
        pcmSha256?.let(::requireRenderHash)
        require(pcmSha256 == null || outputChannels > 0 && !hasClipping)
    }
    val hasClipping: Boolean get() = channelPeaks.any { it.overrangeSamples > 0 }
    val clippingSampleCount: Long get() = channelPeaks.sumOf { it.overrangeSamples }
}

internal data class DecodedSequencePcm(
    val channels: Int,
    val samples: ShortArray,
    val decoderDescriptor: String = "analytic-fixture",
    private val trace: SequenceRenderTrace? = null,
) : Closeable {
    private var closed = false
    init {
        require(channels in 1..2 && samples.size % channels == 0 && samples.size / channels <= SequenceAudioClock.SOURCE_PCM_FRAMES)
    }
    val frameCount: Int get() = samples.size / channels
    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            trace?.pcmReleased(samples.size * 2L)
        }
    }
}

internal data class SequenceMixedPcm(
    val analysis: AudioMixAnalysis,
    val unclippedSha256: String,
)

internal object SequencePcmMix {
    fun outputChannels(project: EditProject, sources: List<SequenceSourceSnapshot>): Int {
        if (project.sequence.musicTrack != null || project.sequence.secondMusicTrack != null) return 2
        val audible = project.sequence.clips.filterNot { it.audio.muted }.map { it.sourceId } +
            listOfNotNull(project.sequence.videoOverlay?.takeUnless { it.audio.muted }?.sourceId)
        return sources.filter { it.sourceId in audible }.maxOfOrNull { it.audioChannels } ?: 0
    }

    fun mix(
        project: EditProject,
        sources: List<SequenceSourceSnapshot>,
        decoded: Map<String, DecodedSequencePcm>,
        isCancelled: () -> Boolean = { false },
        onPcm: ((ByteBuffer) -> Unit)? = null,
    ): SequenceMixedPcm {
        return mixTraced(project, sources, decoded, isCancelled, SequenceRenderSession.currentTrace(), onPcm)
    }

    internal fun mixTraced(
        project: EditProject,
        sources: List<SequenceSourceSnapshot>,
        decoded: Map<String, DecodedSequencePcm>,
        isCancelled: () -> Boolean,
        trace: SequenceRenderTrace?,
        onPcm: ((ByteBuffer) -> Unit)? = null,
    ): SequenceMixedPcm {
        val channels = outputChannels(project, sources)
        val count = SequenceAudioClock.frameAtOrAfter(project.outputDurationUs)
        require(project.outputDurationUs in 1..SequenceRenderLimits.DURATION_US && count in 1..480_000)
        val peaks = DoubleArray(channels)
        val peakFrames = LongArray(channels)
        val over = LongArray(channels)
        val firstOver = arrayOfNulls<Long>(channels)
        val rawHash = MessageDigest.getInstance("SHA-256")
        val pcmHash = MessageDigest.getInstance("SHA-256")
        val raw = ByteBuffer.allocate(SequenceAudioClock.BLOCK_FRAMES * channels * 8).order(ByteOrder.LITTLE_ENDIAN)
        val pcm = ByteBuffer.allocate(SequenceAudioClock.BLOCK_FRAMES * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        val bufferBytes = raw.capacity().toLong() + pcm.capacity() + if (project.hasRetime) 17L * 8 else 0
        trace?.pcmAcquired(bufferBytes)
        try {
        val clips = project.sequence.clips
        val inputs = supplementalPcmInputs(project)
        require(inputs.all { it.endFrame <= count }) {
            "The source-effective music sample count exceeds the project by one quantized endpoint sample. Review placement/trim; no source sample was discarded."
        }
        val sourceChannels = sources.associate { it.sourceId to it.audioChannels }
        val baseInputs = clips.associate { it.id to SequencePcmInput("BASE", it.sourceId,
            it.sourceStartUs, it.sourceEndUs, it.projectStartUs, it.audio.gainMilliDb) }
        var clipIndex = 0
        var frame = 0L
        var clipped = false
        while (frame < count) {
            checkExportCancellation(isCancelled)
            raw.clear(); pcm.clear()
            val blockStart = frame
            val blockEnd = minOf(count, frame + SequenceAudioClock.BLOCK_FRAMES)
            while (frame < blockEnd) {
                while (clipIndex < clips.lastIndex &&
                    frame >= SequenceAudioClock.frameAtOrAfter(clips[clipIndex].projectEndUs)) clipIndex++
                val clip = clips[clipIndex]
                val baseInput = baseInputs.getValue(clip.id)
                val sourceGain = baseInput.gainLinear
                val sourceFrame = baseInput.sourceFrame(frame)
                for (channel in 0 until channels) {
                    fun sample(sourceId: String, sampleFrame: Long): Double {
                        val source = requireNotNull(decoded[sourceId]) { "Required source PCM is missing: $sourceId; it was not omitted." }
                        require(sampleFrame >= 0 && sampleFrame < source.frameCount) {
                            "Source PCM does not cover the approved global sample clock: $sourceId/$sampleFrame."
                        }
                        val inputChannel = if (source.channels == 1) 0 else channel
                        require(inputChannel < source.channels) { "Implicit channel conversion is not supported." }
                        return source.samples[(sampleFrame * source.channels + inputChannel).toInt()] / 32768.0
                    }
                    // A sub-sample endpoint can leave one uncovered global frame. This is the
                    // declared interval quantization, never permission to pad incomplete decoding.
                    val withinSource = sourceFrame < SequenceAudioClock.frameAtOrAfter(clip.sourceEndUs)
                    var value = if (!clip.audio.muted && sourceChannels.getValue(clip.sourceId) > 0) {
                        if (clip.speed != ClipSpeed.NORMAL) SequenceSpeedPcm.sample(clip, frame, channel,
                            requireNotNull(decoded[clip.sourceId]) { "Required retimed source PCM is missing." }) * sourceGain
                        else if (withinSource) sample(clip.sourceId, sourceFrame) * sourceGain else 0.0
                    } else 0.0
                    inputs.forEach { input ->
                        if (frame in input.startFrame until input.endFrame)
                            value += sample(input.sourceId, input.sourceFrame(frame)) * input.gainAt(frame)
                    }
                    require(value.isFinite()) { "Non-finite mix arithmetic." }
                    raw.putDouble(value)
                    if (abs(value) > peaks[channel]) { peaks[channel] = abs(value); peakFrames[channel] = frame }
                    val representable = value >= -1.0 && value <= 32767.0 / 32768.0
                    if (!representable) {
                        over[channel]++
                        if (firstOver[channel] == null) firstOver[channel] = SequenceAudioClock.timeUs(frame)
                        clipped = true
                    } else {
                        val quantized = StrictMath.rint(value * 32768.0).toInt()
                        check(quantized in Short.MIN_VALUE..Short.MAX_VALUE)
                        pcm.putShort(quantized.toShort())
                    }
                }
                frame++
            }
            raw.flip(); rawHash.update(raw)
            if (!clipped && channels > 0) {
                pcm.flip()
                pcmHash.update(pcm.asReadOnlyBuffer())
                onPcm?.invoke(pcm.asReadOnlyBuffer())
            }
            trace?.processedBlock((frame - blockStart).toInt())
            trace?.checkpoint(SequenceRenderPhase.PCM_MIX)
            checkExportCancellation(isCancelled)
        }
        val analysis = AudioMixAnalysis(48_000, channels, count,
            java.util.Collections.unmodifiableList((0 until channels).map {
                AudioChannelPeak(it, peaks[it], SequenceAudioClock.timeUs(peakFrames[it]), over[it], firstOver[it])
            }), if (!clipped && channels > 0) renderHex(pcmHash.digest()) else null)
        return SequenceMixedPcm(analysis, renderHex(rawHash.digest()))
        } finally { trace?.pcmReleased(bufferBytes) }
    }
}
