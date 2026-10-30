package org.libreframe.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class TrimInputTest {
    private val project = EditProject.create("Draft", "content://source", "clip.mp4", 10_000_123)

    @Test
    fun unchangedFieldsPreserveSubMillisecondPrecision() {
        assertSame(project, project.withTrimInput("0", "10000"))
        assertSame(project, project.withTrimInput("00", "010000"))
        assertEquals(10_000_123L, project.withTrimInput("1000", "10000").trimEndUs)
    }

    @Test
    fun validInputUsesIntegerMicroseconds() {
        val saved = project.withTrimInput("1234", "9000")
        assertEquals(1_234_000L, saved.trimStartUs)
        assertEquals(9_000_000L, saved.trimEndUs)
        assertEquals(project.sourceUri, saved.sourceUri)
    }

    @Test
    fun invalidIncompleteAndOverflowInputCannotBeAccepted() {
        for ((start, end) in listOf(
            "" to "9000", "bad" to "9000", "-1" to "9000",
            "9000" to "9000", "9001" to "9000", "0" to "10001",
        )) {
            assertThrows(RuntimeException::class.java) { project.withTrimInput(start, end) }
        }
        assertThrows(ArithmeticException::class.java) { project.withTrimInput("0", Long.MAX_VALUE.toString()) }
        assertEquals(0L, project.trimStartUs)
    }
}
