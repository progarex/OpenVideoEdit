package org.libreframe.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RelinkTest {
    private val project = EditProject.create("My project", "content://old", "old.mp4", 10_000_123)
        .withTrim(2_000_123, 8_000_456)

    @Test
    fun longerReplacementKeepsIdentityNameAndExactTrim() {
        val relinked = project.withSource("content://new", "new.mp4", 20_000_000)
        assertEquals(project.id, relinked.id)
        assertEquals(project.name, relinked.name)
        assertEquals(project.createdAtEpochMillis, relinked.createdAtEpochMillis)
        assertEquals(project.trimStartUs, relinked.trimStartUs)
        assertEquals(project.trimEndUs, relinked.trimEndUs)
        assertEquals("content://new", relinked.sourceUri)
        assertEquals("content://old", project.sourceUri)
    }

    @Test
    fun shorterReplacementClampsOnlyEnd() {
        val relinked = project.withSource("content://new", "short.mp4", 5_000_001)
        assertEquals(2_000_123L, relinked.trimStartUs)
        assertEquals(5_000_001L, relinked.trimEndUs)
    }

    @Test
    fun startAtOrBeyondReplacementDurationResetsFullRange() {
        for (duration in listOf(2_000_123L, 1L)) {
            val relinked = project.withSource("content://new", "short.mp4", duration)
            assertEquals(0L, relinked.trimStartUs)
            assertEquals(duration, relinked.trimEndUs)
        }
    }

    @Test
    fun invalidReplacementCannotChangeProject() {
        assertThrows(IllegalArgumentException::class.java) { project.withSource("content://new", "new.mp4", 0) }
        assertThrows(IllegalArgumentException::class.java) { project.withSource("", "new.mp4", 1) }
        assertThrows(IllegalArgumentException::class.java) { project.withSource("content://new", "", 1) }
    }
}
