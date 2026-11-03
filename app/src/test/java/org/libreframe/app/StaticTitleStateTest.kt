package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class StaticTitleStateTest {
    @Test fun legacySizingAndExplicitAdoptionRemainDistinctAndReversible() {
        val original = project()
        val title = title()
        assertFalse(original.requiresRenderedExport)
        assertNull(original.sequence.canvas)
        assertThrows(IllegalArgumentException::class.java) { original.withTitle(TitleChange(title)) }
        val titled = original.withTitle(TitleChange(title, CanvasVisual()))
        assertTrue(titled.requiresRenderedExport)
        assertEquals(title, titled.sequence.staticTitle)
        assertEquals(original.updatedAtEpochMillis, titled.updatedAtEpochMillis)
        val removed = titled.withTitle(TitleChange(null))
        assertNull(removed.sequence.staticTitle)
        assertEquals(CanvasVisual(), removed.sequence.canvas)
        assertTrue(removed.requiresRenderedExport)
    }

    @Test fun exactUnicodeAnd4096Utf16UnitsAreNotNormalizedOrShortened() {
        val text = "العربية עברית 123 e\u0301 😀 中文\n"
        assertEquals(text, title().copy(text = text).text)
        assertEquals(4096, title().copy(text = "a".repeat(4096)).text.length)
        assertThrows(IllegalArgumentException::class.java) { title().copy(text = "a".repeat(4097)) }
    }

    @Test fun titleIntervalsAreEndExclusiveLongMicroseconds() {
        val title = title().copy(startUs = 12_345, endUs = 66_666)
        assertFalse(title.visibleAt(12_344))
        assertTrue(title.visibleAt(12_345))
        assertTrue(title.visibleAt(66_665))
        assertFalse(title.visibleAt(66_666))
        assertThrows(IllegalArgumentException::class.java) { title.copy(endUs = title.startUs) }
        assertThrows(IllegalArgumentException::class.java) { title.copy(startUs = -1) }
    }

    @Test fun geometryAndFontLimitsRejectNonfiniteOrOutOfCanvasWithoutClamping() {
        assertThrows(IllegalArgumentException::class.java) { TitleBox(width = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { TitleBox(left = .5, width = .6) }
        assertThrows(IllegalArgumentException::class.java) { TitleBox(top = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { title().copy(fontSize = .019) }
        assertThrows(IllegalArgumentException::class.java) { title().copy(fontSize = .121) }
        assertThrows(IllegalArgumentException::class.java) { title().copy(rgb = -1) }
    }

    @Test fun trimAndShorterRelinkPreserveTitleOrRejectWithSpecificTimingReview() {
        val title = title()
        val project = project().withTitle(TitleChange(title, CanvasVisual()))
        assertEquals(title, project.withTrim(0, 900_000).sequence.staticTitle)
        assertEquals(title, project.withSource("content://new", "new.mp4", 900_000).sequence.staticTitle)
        for (change in listOf<() -> Unit>(
            { project.withTrim(0, 500_000) },
            { project.withSource("content://short", "short.mp4", 500_000) },
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) { change() }
            assertTrue(error.message.orEmpty().contains("title interval"))
        }
        assertEquals(800_000L, project.sequence.staticTitle!!.endUs)
    }

    private fun title() = StaticTitle(UUID.randomUUID().toString(), "Manual", 0, 800_000)
    private fun project() = EditProject.create("Title", "content://original", "original.mp4", 1_000_000)
}
