package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SubtitleFormatsTest {
    @Test fun utf8BomCrlfMultilineUnicodeAndWhitespaceArePreserved() {
        val text = "  e\u0301 עברית العربية 中文 \uD83D\uDE03  \nsecond <3 line \t"
        val bytes = ("\uFEFF" + srt(text = text).replace("\n", "\r\n")).toByteArray(Charsets.UTF_8)
        val before = bytes.clone()
        val parsed = SubtitleFormats.parse(bytes, SubtitleFormat.SRT)
        assertTrue(parsed.diagnostics.toString(), parsed.canImport)
        assertEquals(SubtitleParsedCue("1", text, 100_000, 200_000, 1), parsed.cues.single())
        assertArrayEquals(before, bytes)
        assertThrows(UnsupportedOperationException::class.java) {
            (parsed.cues as MutableList<SubtitleParsedCue>).clear()
        }
    }

    @Test fun optionalVttIdentifiersAndShortTimesAreSupportedWithoutInventingIdentity() {
        val parsed = parse(
            "WEBVTT\n\nnamed\n00:00.100 --> 00:00.200\nFirst\n\n00:00:00.300 --> 00:00:00.400\nSecond\n\n",
            SubtitleFormat.WEBVTT,
        )
        assertTrue(parsed.diagnostics.toString(), parsed.canImport)
        assertEquals(listOf("named", null), parsed.cues.map { it.identifier })
        assertEquals(listOf(3, 7), parsed.cues.map { it.line })
        assertEquals(listOf(100_000L, 300_000L), parsed.cues.map { it.startUs })
    }

    @Test fun malformedUtf8NulAndUnsupportedLineSeparatorsAreBlocking() {
        listOf(
            byteArrayOf(0xc3.toByte(), 0x28),
            byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()),
            byteArrayOf(0xef.toByte(), 0xbb.toByte()),
        ).forEach {
            val parsed = SubtitleFormats.parse(it, SubtitleFormat.SRT)
            assertFalse(parsed.canImport)
            assertTrue(parsed.diagnostics.single().message.contains("UTF-8"))
        }
        assertBlocked(srt(text = "a\u0000b"), line = 3)
        assertBlocked(srt().replace("\n", "\r"), line = 1)
        assertBlocked("\uFEFF\uFEFF" + srt(), line = 1)
        assertEquals("a\uFEFFb", parse(srt(text = "a\uFEFFb")).cues.single().text)
    }

    @Test fun emptyDocumentsAndMalformedHeadersCannotClearTheLedger() {
        listOf("", "\n\n", " \n").forEach { assertBlocked(it) }
        listOf("", "WEBVTT", "WEBVTT metadata\n\n", "WEBVTT\nSTYLE\n\n", "\nWEBVTT\n\n", "WEBVTT\n\n")
            .forEach { assertBlocked(it, SubtitleFormat.WEBVTT) }
        assertFalse(SubtitleParseResult(emptyList(), emptyList()).canImport)
    }

    @Test fun srtIdentifiersAreStrictSequentialPositiveUniqueWithLineDiagnostics() {
        val duplicate = parse(srt() + srt(text = "Second", start = "00:00:00,300", end = "00:00:00,400"))
        assertFalse(duplicate.canImport)
        assertTrue(duplicate.diagnostics.any { it.line == 5 && it.cueIndex == 2 && it.message.contains("Duplicate") })
        listOf("0", "-1", "01", "2", "id", "99999999999999999999999999").forEach {
            assertBlocked(srt().replaceFirst("1\n", "$it\n"), line = 1)
        }
    }

    @Test fun vttDuplicateAndMalformedIdentifiersAreBlocking() {
        val duplicate = "WEBVTT\n\nsame\n00:00.100 --> 00:00.200\nFirst\n\nsame\n00:00.300 --> 00:00.400\nSecond\n\n"
        assertBlocked(duplicate, SubtitleFormat.WEBVTT, 7)
        listOf(" leading", "trailing ", "\t", "x".repeat(257), "<b>identifier</b>").forEach {
            assertBlocked("WEBVTT\n\n$it\n00:00.100 --> 00:00.200\nText\n\n", SubtitleFormat.WEBVTT)
        }
    }

    @Test fun stylesRegionsNotesAndCueSettingsAreNeverSilentlyDiscarded() {
        listOf(
            "STYLE\n::cue { color: red; }",
            "REGION\nid:region",
            "NOTE a note\ntext",
        ).forEach { assertBlocked("WEBVTT\n\n$it\n\n", SubtitleFormat.WEBVTT, 3) }
        listOf("align:start", "position:50%", "line:2", "region:here", "vertical:rl").forEach {
            assertBlocked("WEBVTT\n\n00:00.100 --> 00:00.200 $it\nText\n\n", SubtitleFormat.WEBVTT, 3)
        }
    }

    @Test fun markupEntitiesInlineTimestampsAndStyleOverridesAreBlockingButMathIsPlaintext() {
        listOf(
            "<b>bold</b>", "<i>italic</i>", "<v speaker>Words", "<c.red>Words</c>",
            "&amp;", "&#65;", "&#x41;", "<00:01.000>Words", "{\\an8}Words",
            "<b", "<!-- comment -->",
        ).forEach { text ->
            assertBlocked(srt(text = text), line = 3)
            assertBlocked("WEBVTT\n\n00:00.100 --> 00:00.200\n$text\n\n", SubtitleFormat.WEBVTT, 4)
        }
        assertTrue(parse(srt(text = "A <3 B; 2 < 3 > 1; R&D")).canImport)
        assertBlocked(srt(text = "First\n<b>Second</b>"), line = 4)
    }

    @Test fun invalidReversedOverlappingOutOfOrderAndOverflowTimesAreBlocking() {
        listOf(
            "-00:00:00,100", "00:60:00,100", "00:00:60,100", "00:00:00,1",
            "00:00:00.100", "9999999999:00:00,000",
        ).forEach { assertBlocked(srt(start = it), line = 2) }
        assertBlocked(srt(start = "00:00:00,200"), line = 2)
        assertBlocked(srt(start = "00:00:00,201"), line = 2)
        val later = srt(identifier = 2, start = "00:00:00,150", end = "00:00:00,300")
        assertBlocked(srt() + later, line = 6)
        assertBlocked(srt(start = "00:00:00,300", end = "00:00:00,400") + later, line = 6)
        assertTrue(parse(srt() + srt(2, start = "00:00:00,200", end = "00:00:00,300")).canImport)
    }

    @Test fun fileCueTextTotalAndLineBoundsNeverExposeOversizedDtos() {
        val oversized = SubtitleFormats.parse(ByteArray(SubtitleFormats.MAX_INPUT_BYTES + 1), SubtitleFormat.SRT)
        assertFalse(oversized.canImport)
        assertTrue(oversized.cues.isEmpty())
        assertBlocked(srt(text = "x".repeat(257)), line = 3)
        val maxUnicode = "\uD83D\uDE03".repeat(128)
        assertTrue(parse(srt(text = maxUnicode)).canImport)
        val cues = (1..33).joinToString("") {
            srt(it, start = "00:00:${(it - 1).toString().padStart(2, '0')},000", end = "00:00:${it.toString().padStart(2, '0')},000")
        }
        val tooMany = parse(cues)
        assertFalse(tooMany.canImport)
        assertEquals(32, tooMany.cues.size)
        val largeText = (1..17).joinToString("") {
            srt(it, text = "x".repeat(256), start = "00:00:${(it - 1).toString().padStart(2, '0')},000",
                end = "00:00:${it.toString().padStart(2, '0')},000")
        }
        val tooMuchText = parse(largeText)
        assertFalse(tooMuchText.canImport)
        assertEquals(4096, tooMuchText.cues.sumOf { it.text.length })
        val tooManyLines = parse("\n".repeat(SubtitleFormats.MAX_LINES + 1))
        assertFalse(tooManyLines.canImport)
        assertTrue(tooManyLines.cues.isEmpty())
        val exactBytes = srt() + "\n".repeat(SubtitleFormats.MAX_INPUT_BYTES - srt().toByteArray().size)
        assertTrue(SubtitleFormats.parse(exactBytes.toByteArray(), SubtitleFormat.SRT).diagnostics.isNotEmpty())
    }

    @Test fun hostileInputsHaveBoundedDiagnosticsAndNoInvalidCandidateCues() {
        val malformed = (1..32).joinToString("") {
            srt(identifier = 0, text = "<b>bad</b>", start = "00:00:00,200", end = "00:00:00,100")
        }
        val parsed = parse(malformed)
        assertFalse(parsed.canImport)
        assertEquals(SubtitleFormats.MAX_DIAGNOSTICS, parsed.diagnostics.size)
        assertTrue(parsed.cues.isEmpty())
        val nul = parse("\u0000".repeat(SubtitleFormats.MAX_INPUT_BYTES))
        assertEquals(SubtitleFormats.MAX_DIAGNOSTICS, nul.diagnostics.size)
        assertTrue(nul.cues.isEmpty())
    }

    @Test fun canonicalFormatRoundTripsUseUtf8LfAndTextTimesOnly() {
        val original = track(
            cue(" e\u0301 \uD83D\uDE03 \nSecond <3 line ", 100_000, 200_000),
            cue("עברית العربية 中文", 300_000, 400_000),
        )
        SubtitleFormat.entries.forEach { format ->
            val serialized = SubtitleFormats.serialize(original, format)
            assertEquals(0, serialized.roundedCueCount)
            assertEquals(0L, serialized.maxRoundingUs)
            assertFalse(serialized.text.contains('\r'))
            assertFalse(serialized.text.startsWith("\uFEFF"))
            assertTrue(serialized.text.endsWith("\n\n"))
            assertTrue(serialized.styleLossText.contains("text and times only"))
            assertTrue(serialized.styleLossText.contains("no caption style or geometry"))
            val parsed = SubtitleFormats.parse(serialized.text.toByteArray(Charsets.UTF_8), format)
            assertTrue(parsed.diagnostics.toString(), parsed.canImport)
            assertEquals(original.cues.map { it.text }, parsed.cues.map { it.text })
            assertEquals(original.cues.map { it.startUs to it.endUs }, parsed.cues.map { it.startUs to it.endUs })
            assertEquals(serialized, SubtitleFormats.serialize(original, format))
        }
        assertEquals("1\n00:00:00,100 --> 00:00:00,200\nText\n\n",
            SubtitleFormats.serialize(track(cue()), SubtitleFormat.SRT).text)
        assertEquals("WEBVTT\n\n00:00:00.100 --> 00:00:00.200\nText\n\n",
            SubtitleFormats.serialize(track(cue()), SubtitleFormat.WEBVTT).text)
    }

    @Test fun nearestMillisecondTiesRoundUpWithoutMutatingTrackOrStyle() {
        val original = track(cue("Tie", 100_500, 200_500), cue("Other", 300_499, 400_501))
        val before = original.cues.toList()
        val style = original.style
        SubtitleFormat.entries.forEach { format ->
            val serialized = SubtitleFormats.serialize(original, format)
            assertEquals(2, serialized.roundedCueCount)
            assertEquals(500L, serialized.maxRoundingUs)
            val reparsed = SubtitleFormats.parse(serialized.text.toByteArray(Charsets.UTF_8), format)
            assertTrue(reparsed.canImport)
            assertEquals(listOf(101_000L to 201_000L, 300_000L to 401_000L), reparsed.cues.map { it.startUs to it.endUs })
            assertEquals(before, original.cues)
            assertSame(style, original.style)
            assertEquals(100_500L, original.cues.first().startUs)
            assertEquals(200_500L, original.cues.first().endUs)
        }
    }

    @Test fun collapsedCueAndNonRoundTrippableManualTextBlockRatherThanTrim() {
        val collapsed = track(cue("Short", 100_100, 100_499))
        SubtitleFormat.entries.forEach { format ->
            assertTrue(assertThrows(IllegalArgumentException::class.java) {
                SubtitleFormats.serialize(collapsed, format)
            }.message!!.contains("collapses"))
            listOf("A\n\nB", "\nText", "Text\n", "a\rb", "a\u0000b", "<b>bold</b>", "x &amp; y")
                .forEach { text ->
                    val original = track(cue(text))
                    val exception = assertThrows(IllegalArgumentException::class.java) {
                        SubtitleFormats.serialize(original, format)
                    }
                    assertTrue(exception.message!!.contains("Caption 1"))
                    assertEquals(text, original.cues.single().text)
                }
        }
    }

    @Test fun longTimestampsDoNotOverflowOrWrapDuringRounding() {
        val safeEnd = (Long.MAX_VALUE / 1000) * 1000
        val safe = track(cue("Far future", safeEnd - 1000, safeEnd))
        val serialized = SubtitleFormats.serialize(safe, SubtitleFormat.SRT)
        val parsed = parse(serialized.text)
        assertTrue(parsed.diagnostics.toString(), parsed.canImport)
        assertEquals(safeEnd, parsed.cues.single().endUs)
        assertThrows(IllegalArgumentException::class.java) {
            SubtitleFormats.serialize(track(cue("Overflow", Long.MAX_VALUE - 1000, Long.MAX_VALUE)), SubtitleFormat.SRT)
        }
    }

    private fun assertBlocked(text: String, format: SubtitleFormat = SubtitleFormat.SRT, line: Int? = null) {
        val parsed = parse(text, format)
        assertFalse(parsed.toString(), parsed.canImport)
        assertTrue(parsed.diagnostics.isNotEmpty())
        if (line != null) assertTrue(parsed.diagnostics.toString(), parsed.diagnostics.any { it.line == line })
        assertTrue(parsed.cues.size <= CaptionTrack.MAX_CUES)
        assertTrue(parsed.cues.all { it.text.length <= CaptionCue.MAX_TEXT_UNITS && it.endUs > it.startUs })
        assertTrue(parsed.cues.sumOf { it.text.length } <= CaptionTrack.MAX_TEXT_UNITS)
    }

    private fun parse(text: String, format: SubtitleFormat = SubtitleFormat.SRT) =
        SubtitleFormats.parse(text.toByteArray(Charsets.UTF_8), format)

    private fun srt(
        identifier: Int = 1,
        text: String = "Text",
        start: String = "00:00:00,100",
        end: String = "00:00:00,200",
    ) = "$identifier\n$start --> $end\n$text\n\n"

    private fun cue(text: String = "Text", startUs: Long = 100_000, endUs: Long = 200_000) =
        CaptionCue(UUID.randomUUID().toString(), text, startUs, endUs)

    private fun track(vararg cues: CaptionCue) = CaptionTrack(UUID.randomUUID().toString(), cues.toList())
}
