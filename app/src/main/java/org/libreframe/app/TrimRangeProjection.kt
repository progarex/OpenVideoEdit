package org.libreframe.app

import kotlin.math.roundToLong

enum class TrimEndpoint { START, END }

data class TrimRangeCandidate(
    val token: EditorWidgetToken,
    val startUs: Long,
    val endUs: Long,
    val endpoint: TrimEndpoint,
)

internal object TrimRangeProjection {
    fun position(timeUs: Long, durationUs: Long): Float {
        require(durationUs > 0 && timeUs in 0..durationUs)
        return (timeUs.toDouble() / durationUs.toDouble()).toFloat()
    }

    fun time(position: Float, durationUs: Long): Long {
        require(durationUs > 0 && position.isFinite())
        if (position <= 0f) return 0
        if (position >= 1f) return durationUs
        return (position.toDouble() * durationUs.toDouble()).roundToLong().coerceIn(0, durationUs)
    }

    fun candidate(
        token: EditorWidgetToken,
        durationUs: Long,
        startUs: Long,
        endUs: Long,
        endpoint: TrimEndpoint,
        requestedUs: Long,
    ): TrimRangeCandidate {
        require(durationUs > 0 && startUs >= 0 && startUs < endUs && endUs <= durationUs)
        return when (endpoint) {
            TrimEndpoint.START -> TrimRangeCandidate(token, requestedUs.coerceIn(0, endUs - 1), endUs, endpoint)
            TrimEndpoint.END -> TrimRangeCandidate(token, startUs, requestedUs.coerceIn(startUs + 1, durationUs), endpoint)
        }
    }

    fun step(
        token: EditorWidgetToken,
        durationUs: Long,
        startUs: Long,
        endUs: Long,
        endpoint: TrimEndpoint,
        deltaUs: Long,
    ): TrimRangeCandidate {
        val current = if (endpoint == TrimEndpoint.START) startUs else endUs
        val requested = if (deltaUs > 0 && current > Long.MAX_VALUE - deltaUs) Long.MAX_VALUE
        else if (deltaUs < 0 && current < Long.MIN_VALUE - deltaUs) Long.MIN_VALUE
        else current + deltaUs
        return candidate(token, durationUs, startUs, endUs, endpoint, requested)
    }
}
