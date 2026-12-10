package org.libreframe.app.studio.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.ui.help.HelpCategory
import org.libreframe.app.studio.ui.help.HelpContent

class HelpContentTest {
    @Test
    fun `search finds body terms regardless of case and separates whitespace`() {
        val transitionGuide = HelpContent.articles.single { it.id == "guide-transitions" }

        assertEquals(
            listOf(transitionGuide),
            HelpContent.search(HelpCategory.GUIDES, "  TrImMeD\tHaNdLeS\n"),
        )
        assertEquals(
            listOf(transitionGuide),
            HelpContent.search(HelpCategory.GUIDES, "trimmed\u2003handles"),
        )
    }

    @Test
    fun `blank search returns its category and matching results retain article order`() {
        val guides = HelpContent.articles.filter { it.category == HelpCategory.GUIDES }
        val questions = HelpContent.articles.filter { it.category == HelpCategory.QUESTIONS }

        assertEquals(guides, HelpContent.search(HelpCategory.GUIDES, ""))
        assertEquals(questions, HelpContent.search(HelpCategory.QUESTIONS, " \t\r\n"))

        val matchingGuides = HelpContent.search(HelpCategory.GUIDES, "clip")
        val matchingQuestions = HelpContent.search(HelpCategory.QUESTIONS, "clip")
        assertTrue(matchingGuides.size > 1)
        assertTrue(matchingQuestions.size > 1)
        assertTrue(matchingGuides.all { it.category == HelpCategory.GUIDES })
        assertTrue(matchingQuestions.all { it.category == HelpCategory.QUESTIONS })
        assertEquals(guides.filter { it in matchingGuides }, matchingGuides)
        assertEquals(questions.filter { it in matchingQuestions }, matchingQuestions)
    }

    @Test
    fun `all terms must match across title and body with no results for an absent term`() {
        val transitionGuide = HelpContent.articles.single { it.id == "guide-transitions" }

        assertEquals(
            listOf(transitionGuide),
            HelpContent.search(HelpCategory.GUIDES, "transitions clocks"),
        )
        assertEquals(
            listOf(transitionGuide),
            HelpContent.search(HelpCategory.GUIDES, "clocks transitions"),
        )
        assertTrue(HelpContent.search(HelpCategory.GUIDES, "transitions clocks no-such-help-term").isEmpty())
        assertTrue(HelpContent.search(HelpCategory.QUESTIONS, "no-such-help-term").isEmpty())
    }
}
