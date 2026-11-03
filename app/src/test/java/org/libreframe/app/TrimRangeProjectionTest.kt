package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class TrimRangeProjectionTest {
    private val token = EditorWidgetToken(
        "00000000-0000-4000-8000-000000000001", 17,
        "00000000-0000-4000-8000-000000000002", 2,
    )

    @Test
    fun changedStartNeverRoundTripsFractionalEnd() {
        val duration = 100_000_123L
        val end = 98_765_432L
        val proposed = TrimRangeProjection.candidate(token, duration, 123, end, TrimEndpoint.START,
            TrimRangeProjection.time(0.33333334f, duration))
        assertEquals(end, proposed.endUs)
        assertEquals(token, proposed.token)
    }

    @Test
    fun changedEndNeverRoundTripsFractionalStart() {
        val proposed = TrimRangeProjection.candidate(token, 100_000_123, 12_345_678, 99_000_456, TrimEndpoint.END,
            TrimRangeProjection.time(0.9f, 100_000_123))
        assertEquals(12_345_678L, proposed.startUs)
    }

    @Test
    fun exactEdgesSurviveDurationsBeyondDoubleIntegerPrecision() {
        assertEquals(0L, TrimRangeProjection.time(0f, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, TrimRangeProjection.time(1f, Long.MAX_VALUE))
        assertEquals(0f, TrimRangeProjection.position(0, Long.MAX_VALUE), 0f)
        assertEquals(1f, TrimRangeProjection.position(Long.MAX_VALUE, Long.MAX_VALUE), 0f)
    }

    @Test
    fun clampingKeepsAnEndExclusivePositiveMicrosecondRange() {
        assertEquals(456L, TrimRangeProjection.candidate(token, 1_000, 123, 457, TrimEndpoint.START, 900).startUs)
        assertEquals(124L, TrimRangeProjection.candidate(token, 1_000, 123, 457, TrimEndpoint.END, -20).endUs)
    }

    @Test
    fun fineStepsPreserveFractionalEndpointsAndAvoidOverflow() {
        val start = TrimRangeProjection.step(token, 10_000_123, 1_000_123, 9_000_456, TrimEndpoint.START, 1_000)
        assertEquals(1_001_123L, start.startUs)
        assertEquals(9_000_456L, start.endUs)
        val end = TrimRangeProjection.step(token, Long.MAX_VALUE, 123, Long.MAX_VALUE - 5, TrimEndpoint.END, 1_000)
        assertEquals(Long.MAX_VALUE, end.endUs)
        assertEquals(123L, end.startUs)
    }

    @Test
    fun randomizedCandidatesRetainTheUntouchedLongEndpoint() {
        val random = Random(4_031)
        repeat(2_000) {
            val duration = (random.nextLong().ushr(1)).coerceAtLeast(1)
            val start = random.nextLong().ushr(1) % duration
            val end = start + 1 + random.nextLong().ushr(1) % (duration - start)
            val requested = random.nextLong()
            val changedStart = TrimRangeProjection.candidate(token, duration, start, end, TrimEndpoint.START, requested)
            val changedEnd = TrimRangeProjection.candidate(token, duration, start, end, TrimEndpoint.END, requested)
            assertEquals(end, changedStart.endUs)
            assertEquals(start, changedEnd.startUs)
            assertTrue(changedStart.startUs in 0 until changedStart.endUs)
            assertTrue(changedEnd.endUs in (changedEnd.startUs + 1)..duration)
        }
    }
}
