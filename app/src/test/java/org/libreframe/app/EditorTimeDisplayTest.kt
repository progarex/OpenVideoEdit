package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class EditorTimeDisplayTest {
    @Test
    fun rendersOneDecimalWithoutChangingCanonicalMicroseconds() {
        val exact = listOf(0L, 123L, 1_450_001L, 9_000_456L, 59_999_999L, Long.MAX_VALUE)
        assertEquals(listOf("0.0", "0.0", "1.5", "9.0", "60.0", "9223372036854.8"),
            exact.map { EditorTimeDisplay.tenths(it).toPlainString() })
        assertEquals(listOf(0L, 123L, 1_450_001L, 9_000_456L, 59_999_999L, Long.MAX_VALUE), exact)
    }

    @Test
    fun roundingNeverBecomesAGestureOrRetryTimebase() {
        val token = EditorWidgetToken("00000000-0000-4000-8000-000000000001", 7,
            "00000000-0000-4000-8000-000000000002")
        val candidate = TrimRangeProjection.candidate(token, 10_000_123, 123, 9_000_456,
            TrimEndpoint.START, 1_450_001)
        assertEquals("1.5", EditorTimeDisplay.tenths(candidate.startUs).toPlainString())
        assertEquals("9.0", EditorTimeDisplay.tenths(candidate.endUs).toPlainString())
        assertEquals(1_450_001L, candidate.startUs)
        assertEquals(9_000_456L, candidate.endUs)
    }
}
