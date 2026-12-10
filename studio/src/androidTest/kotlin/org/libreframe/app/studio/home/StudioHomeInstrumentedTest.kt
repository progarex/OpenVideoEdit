package org.libreframe.app.studio.home

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.StudioHomeActivity
import org.libreframe.app.studio.container.StudioContainer
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.ui.home.HomeTags

/**
 * The projects home on the real library: a saved project shows as a card and can be renamed and deleted from its
 * menu, with every change written to disk.
 */
@RunWith(AndroidJUnit4::class)
class StudioHomeInstrumentedTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val library = StudioContainer.get(InstrumentationRegistry.getInstrumentation().targetContext).library
    private val projectId = "home-it-${System.nanoTime()}"
    private var scenario: ActivityScenario<StudioHomeActivity>? = null

    @Before
    fun seed() = runBlocking {
        library.store(projectId).save(
            Project(id = projectId, name = "Home test", createdAtMs = System.currentTimeMillis(), updatedAtMs = System.currentTimeMillis()),
        )
    }

    @After
    fun cleanUp() {
        scenario?.close()
        runBlocking { library.delete(projectId) }
    }

    @Test
    fun aSavedProjectCanBeRenamedAndDeletedFromItsCard() {
        scenario = ActivityScenario.launch(StudioHomeActivity::class.java)
        val card = HomeTags.card(projectId)
        compose.onNodeWithText("New project").assertIsDisplayed()
        compose.onNodeWithText("Classic editor").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options", useUnmergedTree = true).assertDoesNotExist()
        compose.waitUntil(LIST_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(card)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(HomeTags.GRID).performScrollToNode(hasTestTag(card))
        compose.onNodeWithTag(card).assertIsDisplayed()
        assertTrue(cardDescription(card).startsWith("Home test, empty"))

        compose.onNodeWithTag(HomeTags.menu(projectId)).performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithTag(HomeTags.RENAME_FIELD).performTextReplacement("Beach day")
        compose.onNodeWithText("Rename").performClick()
        compose.waitUntil(LIST_TIMEOUT_MS) { cardDescription(card).startsWith("Beach day") }
        assertEquals("Beach day", runBlocking { library.list() }.first { it.id == projectId }.name)

        compose.onNodeWithTag(HomeTags.menu(projectId)).performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete \u201CBeach day\u201D?").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(LIST_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(card)).fetchSemanticsNodes().isEmpty() }
        assertFalse(runBlocking { library.list() }.any { it.id == projectId })
    }

    @Test
    fun helpSearchAndQuestionsOpenOfflineAndClosingReturnsToTheSameProject() {
        scenario = ActivityScenario.launch(StudioHomeActivity::class.java)
        val card = HomeTags.card(projectId)
        compose.waitUntil(LIST_TIMEOUT_MS) { compose.onAllNodes(hasTestTag(card)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(HomeTags.HELP).assertIsDisplayed().performClick()
        compose.onNodeWithTag("help.dialog").assertIsDisplayed()
        compose.onNodeWithTag("help.search").performTextReplacement("Add transitions without changing timing")
        compose.onNodeWithTag("help.article.guide-transitions").performClick()
        compose.onNodeWithTag("help.body.guide-transitions").assertIsDisplayed()
        compose.onNodeWithTag("help.search").performTextReplacement("nothing-will-match-this-query")
        compose.onNodeWithTag("help.empty").assertIsDisplayed()
        scenario?.recreate()
        compose.onNodeWithTag("help.empty").assertIsDisplayed()
        compose.onNodeWithText("Common questions").performClick()
        compose.onNodeWithTag("help.search").performTextReplacement("Why can I not add a transition?")
        compose.onNodeWithTag("help.article.faq-transitions").assertIsDisplayed().performClick()
        compose.onNodeWithTag("help.body.faq-transitions").assertIsDisplayed()
        compose.onNodeWithTag("help.close").performClick()
        compose.onNodeWithTag("help.dialog").assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.RATE).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.GRID).performScrollToNode(hasTestTag(card))
        compose.onNodeWithTag(card).assertIsDisplayed()
        assertEquals("Home test", runBlocking { library.list() }.first { it.id == projectId }.name)
    }

    private fun cardDescription(tag: String): String =
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()

    private companion object {
        const val LIST_TIMEOUT_MS = 5_000L
    }
}
