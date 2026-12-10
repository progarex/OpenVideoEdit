package org.libreframe.app.studio.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.SetTransition
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.EditorPanel
import org.libreframe.app.studio.presentation.EditorUiState
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.presentation.Selection

@RunWith(AndroidJUnit4::class)
class TransitionPanelInstrumentedTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun typeAndExactDurationApplyAndRemoveWithoutMovingClips() {
        val source = MediaInfo(
            uri = "file:///fixture.mp4",
            displayName = "Fixture",
            durationUs = 4_000_000L,
            width = 320,
            height = 180,
            hasVideo = true,
            hasAudio = false,
        )
        val left = Clip("a", source, 0L, 0L, 2_000_000L)
        val right = Clip("b", source, 2_000_000L, 1_000_000L, 3_000_000L)
        var state by mutableStateOf(
            EditorUiState(
                project = Project("p", tracks = listOf(Track("main", TrackType.VIDEO, 0, clips = listOf(left, right)))),
                selection = Selection("main", "a"),
                panel = EditorPanel.TRANSITION,
                expandedTool = PrimaryTool.TRANSITIONS,
            ),
        )
        val intents = mutableListOf<EditorIntent>()
        rule.setContent {
            MaterialTheme {
                Box(Modifier.heightIn(max = 400.dp)) {
                    TransitionPanel(state, { intent ->
                        intents += intent
                        val command = when (intent) {
                            is EditorIntent.ApplyTransition -> SetTransition(
                                Transition("seam", "a", "b", intent.type, intent.durationUs),
                            )
                            is EditorIntent.Edit -> intent.command
                            else -> null
                        }
                        if (command != null) {
                            val outcome = command.apply(state.project)
                            check(outcome is EditOutcome.Applied)
                            state = state.copy(project = outcome.project)
                        }
                    }, {})
                }
            }
        }
        rule.onNodeWithTag("transition.apply").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithText("Slide left").performScrollTo().performClick()
        rule.onNodeWithTag("transition.duration").performScrollTo().performTextReplacement("0.600001")
        rule.onNodeWithTag("transition.apply").assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(TransitionType.SLIDE_LEFT, state.project.transitions.single().type)
            assertEquals(600_001L, state.project.transitions.single().durationUs)
            assertEquals(listOf(left, right), state.project.mainTrack.clips)
            assertEquals(4_000_000L, state.project.totalDurationUs)
        }
        rule.onNodeWithTag("transition.duration").performScrollTo().performTextReplacement("2.1")
        rule.onNodeWithTag("transition.apply").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("transition.remove").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertTrue(state.project.transitions.isEmpty())
            assertEquals(1, intents.filterIsInstance<EditorIntent.ApplyTransition>().size)
        }
    }

    @Test
    fun preparingWholeClipsRequiresExplicitConfirmationAndCancelMakesNoEdit() {
        val source = MediaInfo(
            uri = "file:///whole-fixture.mp4",
            durationUs = 2_000_000L,
            width = 320,
            height = 180,
            hasVideo = true,
            hasAudio = false,
        )
        val project = Project("p", tracks = listOf(Track("main", TrackType.VIDEO, 0, clips = listOf(
            Clip("a", source, 0L, 0L, 2_000_000L),
            Clip("b", source, 2_000_000L, 0L, 2_000_000L),
        ))))
        val state = EditorUiState(
            project = project,
            selection = Selection("main", "a"),
            panel = EditorPanel.TRANSITION,
        )
        val intents = mutableListOf<EditorIntent>()
        rule.setContent {
            MaterialTheme { TransitionPanel(state, { intents += it }, {}) }
        }
        rule.onNodeWithTag("transition.apply").assertIsNotEnabled()
        rule.onNodeWithTag("transition.prepare-handles").assertIsDisplayed().performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertTrue(intents.isEmpty()) }
        rule.onNodeWithTag("transition.prepare-handles").performClick()
        rule.onNodeWithTag("transition.confirm-handles").performClick()
        rule.runOnIdle {
            assertEquals(listOf(EditorIntent.PrepareTransition("a", TransitionType.CROSS_DISSOLVE, 400_000L)), intents)
        }
    }
}
