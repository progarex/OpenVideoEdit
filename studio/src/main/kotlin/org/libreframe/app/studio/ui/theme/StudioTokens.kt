package org.libreframe.app.studio.ui.theme

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Layout and motion constants shared by the shell UI. Targets follow the design contract (>= 48 dp, 160-220 ms motion). */
object StudioDimens {
    val minTarget: Dp = 48.dp
    val topBarHeight: Dp = 56.dp
    val barItemMinWidth: Dp = 76.dp
    val panelCorner: Dp = 28.dp
    val screenPadding: Dp = 16.dp
    val chipGap: Dp = 8.dp

    /** The timeline never shrinks below this while a panel is docked in portrait. */
    val minTimelineHeight: Dp = 100.dp

    /** Below this body height (landscape phones) an open panel replaces the timeline. */
    val compactBodyHeight: Dp = 420.dp
}

object StudioMotion {
    const val ENTER_MS = 200
    const val EXIT_MS = 160
    const val CROSSFADE_MS = 160
}

/** Visual size may be smaller; the interactive box is never below 48 x 48 dp. */
fun Modifier.minTouchTarget(): Modifier = defaultMinSize(StudioDimens.minTarget, StudioDimens.minTarget)
