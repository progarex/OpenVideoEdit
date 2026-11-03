package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class EditorTitleStateTest {
    private val token = EditorWidgetToken("00000000-0000-4000-8000-000000000001", 7,
        "00000000-0000-4000-8000-000000000002", 3)

    @Test
    fun rawUnicodeCompositionAndSelectionDoNotNormalizeText() {
        val text = "العربية 123\nעברית A\u0301 👩🏽‍💻 中文  \n"
        val state = TitleTextState(text, 4, 1, 0, 7).valid()
        assertEquals(text, state.text)
        assertEquals(4, state.selectionStart)
        assertEquals(1, state.selectionEnd)
        assertEquals(0, state.composingStart)
        assertEquals(7, state.composingEnd)
        assertTrue(state.isComposing)
        assertFalse(state.copy(composingStart = -1, composingEnd = -1).isComposing)
    }

    @Test
    fun replacementLimitRejectsWholeInsertWithoutSplittingSurrogates() {
        assertTrue(TitleRawLimit.accepts(16_382, 16_382, 16_382, "🙂".length))
        assertFalse(TitleRawLimit.accepts(16_383, 16_383, 16_383, "🙂".length))
        assertTrue(TitleRawLimit.accepts(16_384, 10, 12, 2))
        assertFalse(TitleRawLimit.accepts(16_384, 10, 12, 3))
        assertFalse(TitleRawLimit.accepts(1, -1, 0, 0))
        assertFalse(TitleRawLimit.accepts(Int.MAX_VALUE, 0, 0, Int.MAX_VALUE))
    }

    @Test
    fun exactProjectTimesAndUntouchedGeometrySurvivePresentation() {
        val raw = EditorTitleDraft.from(token, null, 9_000_456).copy(
            text = TitleTextState("A\u0301 שלום 123"),
            numbers = EditorTitleDraft.from(token, null, 9_000_456).numbers +
                (TitleNumber.START to "1450001") + (TitleNumber.LEFT to "0.123456789"),
        )
        val title = raw.title()
        assertEquals(1_450_001, title.startUs)
        assertEquals(9_000_456, title.endUs)
        assertEquals("1.5", EditorTimeDisplay.tenths(title.startUs).toPlainString())
        assertEquals(.123456789, title.box.left, 0.0)
        assertEquals("A\u0301 שלום 123", title.text)
    }

    @Test
    fun invalidRawNumbersAndOverAcceptedLimitRemainEditableButNotCandidates() {
        val base = EditorTitleDraft.from(token, null, 1_700_000)
        val raw = base.copy(text = TitleTextState("x".repeat(4097)),
            numbers = base.numbers + (TitleNumber.START to ""))
        assertEquals("", raw.numbers[TitleNumber.START])
        assertEquals(4097, raw.text.text.length)
        assertTrue(raw.hasChangesFrom(null))
        assertTrue(runCatching { raw.title() }.isFailure)
    }

    @Test
    fun selectionDoesNotInvalidateContentButTimingAndRevisionDo() {
        val base = EditorTitleDraft.from(token, null, 1_700_000).copy(text = TitleTextState("abc"))
        assertTrue(base.sameContent(base.copy(text = base.text.copy(selectionStart = 0, selectionEnd = 1))))
        assertFalse(base.sameContent(base.copy(numbers = base.numbers + (TitleNumber.END to "1600001"))))
        assertFalse(base.sameContent(base.copy(token = token.copy(revision = token.revision + 1))))
    }
}
