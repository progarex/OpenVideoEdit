package org.libreframe.app.studio.presentation.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.port.CoverFrame
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectSummary
import org.libreframe.app.studio.ui.home.limitName
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class HomeTextTest {
    private val zone = ZoneId.of("UTC")
    private val now = at(2025, 6, 15, 12, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun edited(updatedAtMs: Long) = HomeText.edited(updatedAtMs, now, zone, Locale.US)

    @Test
    fun `edited labels go from minutes to calendar dates`() {
        assertEquals("Edited just now", edited(now - 30_000L))
        assertEquals("Edited 5 min ago", edited(now - 5 * 60_000L))
        assertEquals("Edited 3 h ago", edited(at(2025, 6, 15, 9, 0)))
        assertEquals("Edited yesterday", edited(at(2025, 6, 14, 20, 0)))
        assertEquals("Edited 4 days ago", edited(at(2025, 6, 11, 8, 0)))
        assertEquals("Edited Mar 3", edited(at(2025, 3, 3, 8, 0)))
        assertEquals("Edited Mar 3, 2024", edited(at(2024, 3, 3, 8, 0)))
    }

    @Test
    fun `a clock running behind or a missing time never shows a negative age`() {
        assertEquals("Edited just now", edited(now + 3_600_000L))
        assertNull(edited(0L))
    }

    @Test
    fun `a ready project card carries its readouts and a full spoken description`() {
        val card = HomeText.card(summary(updatedAtMs = now - 5 * 60_000L), now, zone, Locale.US)
        assertEquals("Trip", card.title)
        assertEquals("1:05 \u00B7 3 clips", card.lengthLabel)
        assertEquals("9:16", card.aspectLabel)
        assertEquals("Edited 5 min ago", card.subtitle)
        assertEquals("Trip, 1 minute 5 seconds, 3 clips, 9:16 canvas, edited 5 min ago", card.description)
        assertEquals(CoverFrame("content://v/1", 2_000_000L), card.cover)
        assertTrue(card.canOpen)
    }

    @Test
    fun `an empty project says so instead of showing a zero duration`() {
        val card = HomeText.card(summary(name = "  ", durationUs = 0L, clipCount = 0, updatedAtMs = 0L), now, zone, Locale.US)
        assertEquals("Untitled", card.title)
        assertNull(card.lengthLabel)
        assertEquals("Empty project", card.subtitle)
        assertEquals("Untitled, empty, 9:16 canvas", card.description)
    }

    @Test
    fun `damaged and newer projects explain why they cannot be opened`() {
        val damaged = HomeText.card(summary(state = ProjectEntryState.DAMAGED, name = ""), now, zone, Locale.US)
        assertEquals("Damaged project", damaged.title)
        assertEquals("Can't be opened \u00B7 kept aside", damaged.subtitle)
        assertEquals("Damaged project, can't be opened, kept aside", damaged.description)
        assertNull(damaged.cover)
        assertNull(damaged.lengthLabel)
        assertFalse(damaged.canOpen)

        val newer = HomeText.card(summary(state = ProjectEntryState.NEWER_VERSION, name = "Party"), now, zone, Locale.US)
        assertEquals("Party", newer.title)
        assertEquals("Needs a newer Corto", newer.subtitle)
        assertNull(newer.aspectLabel)
        assertFalse(newer.canOpen)
    }

    @Test
    fun `typed names are capped at the library limit without splitting an emoji`() {
        assertEquals("short", limitName("short"))
        assertEquals("a".repeat(80), limitName("a".repeat(90)))
        val emojiAtTheEdge = "a".repeat(79) + "\uD83C\uDFAC" + "tail"
        assertEquals("a".repeat(79), limitName(emojiAtTheEdge))
    }

    private fun summary(
        state: ProjectEntryState = ProjectEntryState.READY,
        name: String = "Trip",
        durationUs: Long = 65_000_000L,
        clipCount: Int = 3,
        updatedAtMs: Long = now,
    ) = ProjectSummary(
        id = "p1",
        state = state,
        name = name,
        createdAtMs = updatedAtMs,
        updatedAtMs = updatedAtMs,
        durationUs = durationUs,
        clipCount = clipCount,
        aspectRatio = AspectRatio.R9_16,
        cover = CoverFrame("content://v/1", 2_000_000L),
    )
}
