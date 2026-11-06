package org.libreframe.app.studio.container

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.StudioActivity
import org.libreframe.app.studio.presentation.EditorViewModel

/**
 * Launch sanity for the real wiring: the Activity builds the process container (real data and media services), shows
 * the editor chrome and keeps the same ViewModel when the system recreates it. The screenshot is only written when the
 * run passes `-Pandroid.testInstrumentationRunnerArguments.shellScreenshots=true`.
 */
@RunWith(AndroidJUnit4::class)
class StudioActivityLaunchInstrumentedTest {

    @get:Rule
    val rule = createAndroidComposeRule<StudioActivity>()

    @Test
    fun launchesWithTheRealWiringAndKeepsTheEditorAcrossRecreation() {
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.onNodeWithText("Export").assertIsDisplayed()
        assertFalse(rule.activity.isFinishing)

        val viewModel = editorViewModel()
        assertEquals(0L, viewModel.state.value.project.totalDurationUs)
        captureScreenshot("launch")

        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        rule.onNodeWithText("Export").assertIsDisplayed()
        assertSame(viewModel, editorViewModel())
    }

    private fun editorViewModel() = ViewModelProvider(rule.activity)[EditorViewModel::class.java]

    private fun captureScreenshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString(SCREENSHOT_ARG) != "true") return
        Thread.sleep(SCREENSHOT_SETTLE_MS)
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p /sdcard/Download/e-presentation-$name.png")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    private companion object {
        const val SCREENSHOT_ARG = "shellScreenshots"
        const val SCREENSHOT_SETTLE_MS = 800L
    }
}
