package org.libreframe.app.studio.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType
import org.libreframe.app.studio.presentation.EditorIntent

@RunWith(AndroidJUnit4::class)
class VideoEffectsPanelInstrumentedTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun choosingAnotherVideoStyleFromZeroStrengthCommitsAtVisibleStrength() {
        val media = MediaInfo("file:///source.mp4", durationUs = 3_000_000L, width = 320, height = 180)
        var clip by mutableStateOf(Clip("clip", media, 0, 0, 3_000_000L).let {
            it.copy(effects = it.effects.copy(videoEffect = VideoEffectSelection(VideoEffectType.BLUR, 0f)))
        })
        val edits = mutableListOf<EditorIntent.Edit>()
        rule.setContent {
            MaterialTheme {
                Box(Modifier.heightIn(max = 550.dp)) {
                    FiltersPanel(clip, { intent ->
                        if (intent is EditorIntent.Edit) {
                            edits += intent
                            val project = org.libreframe.app.studio.domain.model.Project("p", tracks = listOf(
                                org.libreframe.app.studio.domain.model.Track("main", org.libreframe.app.studio.domain.model.TrackType.VIDEO, 0, clips = listOf(clip)),
                            ))
                            val result = intent.command.apply(project)
                            check(result is EditOutcome.Applied)
                            clip = checkNotNull(result.project.clip(clip.id))
                        }
                    }, {})
                }
            }
        }
        rule.onNodeWithTag("video-effect.GRID_2X2").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(VideoEffectType.GRID_2X2, clip.effects.videoEffect.type)
            assertEquals(1f, clip.effects.videoEffect.intensity, 0f)
            assertTrue(edits.isNotEmpty())
        }
        rule.onNodeWithTag("video-effect.BLUR_FOCUS").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(VideoEffectType.BLUR_FOCUS, clip.effects.videoEffect.type)
            assertEquals(1f, clip.effects.videoEffect.intensity, 0f)
        }
        rule.onNodeWithTag("video-effect.NONE").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(VideoEffectType.NONE, clip.effects.videoEffect.type) }
    }
}
