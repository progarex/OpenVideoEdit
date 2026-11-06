package org.libreframe.app

internal const val SEQUENCE_RETIME_PCM_PROFILE = "pcm48-global-rational-half-linear-double-hann17-fc0225-natural-pitch-v1"

internal object SequenceSpeedPcm {
    private const val DENOMINATOR_US = 1_000_000L
    private const val RADIUS = 8
    private val coefficients: DoubleArray = DoubleArray(17) { index ->
        val offset = index - RADIUS
        val sinc = if (offset == 0) 0.45 else StrictMath.sin(2.0 * StrictMath.PI * 0.225 * offset) /
            (StrictMath.PI * offset)
        val hann = 0.5 + 0.5 * StrictMath.cos(StrictMath.PI * offset / RADIUS)
        sinc * hann
    }.let { raw ->
        val sum = raw.sum()
        DoubleArray(raw.size) { raw[it] / sum }
    }

    fun coefficients(): List<Double> = coefficients.toList()

    fun sample(clip: SequenceClip, globalFrame: Long, channel: Int, source: DecodedSequencePcm): Double {
        require(clip.speed != ClipSpeed.NORMAL)
        val q = clip.speed.denominator.toLong()
        val p = clip.speed.numerator.toLong()
        val denominator = q * DENOMINATOR_US
        val numerator = Math.addExact(Math.multiplyExact(Math.multiplyExact(clip.sourceStartUs, q), 48_000L),
            Math.multiplyExact(Math.subtractExact(Math.multiplyExact(globalFrame, DENOMINATOR_US),
                Math.multiplyExact(clip.projectStartUs, 48_000L)), p))
        val first = SequenceAudioClock.frameAtOrAfter(clip.sourceStartUs)
        val end = SequenceAudioClock.frameAtOrAfter(clip.sourceEndUs)
        require(first < end && end <= source.frameCount) { "RETIME_PCM_COVERAGE: Decoded source does not cover the approved trim." }
        val integer = Math.floorDiv(numerator, denominator)
        val remainder = Math.floorMod(numerator, denominator)
        val inputChannel = if (source.channels == 1) 0 else channel
        require(inputChannel in 0 until source.channels)
        fun at(frame: Long): Double =
            source.samples[(frame.coerceIn(first, end - 1) * source.channels + inputChannel).toInt()] / 32768.0
        fun linear(frame: Long): Double {
            val a = at(frame)
            return if (remainder == 0L) a else a + (at(frame + 1) - a) * remainder.toDouble() / denominator
        }
        return if (clip.speed == ClipSpeed.HALF) linear(integer) else {
            var value = 0.0
            for (tap in coefficients.indices) value += coefficients[tap] * linear(integer + tap - RADIUS)
            value
        }
    }
}
