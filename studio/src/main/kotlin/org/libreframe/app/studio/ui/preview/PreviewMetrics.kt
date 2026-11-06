package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Rect

/** Every pixel size the preview draws or hit-tests, derived once from the screen density. */
internal class PreviewMetrics(val density: Float) {
    private fun dp(value: Float): Float = value * density

    /** Breathing room between the stage edge and the canvas, so edge handles never sit under the system gesture area. */
    val stagePadding = dp(16f)
    val snapThreshold = dp(6f)

    /** 24 dp radii around each handle make the 48 dp minimum touch target. */
    val handles = HandleMetrics(
        touchRadius = dp(24f),
        cornerInnerRadius = dp(14f),
        bodyInflate = dp(10f),
        minHalfExtent = dp(24f),
    )

    val rotateGap = dp(28f)
    val stroke = dp(2f)
    val casing = dp(4f)
    val guideStroke = dp(1.5f)
    val guideCasing = dp(3.5f)
    val cornerDot = dp(7f)
    val cornerCasing = dp(9f)
    val rotateDot = dp(12f)
    val rotateCasing = dp(14f)
    val rotateIcon = dp(16f)
    val lockDisc = dp(18f)
    val lockIcon = dp(20f)
    val dash = dp(8f)
    val dashGap = dp(6f)

    /** Smallest size of the accessibility node that stands in for the selected element. */
    val minNode = dp(48f)

    /** The rotate handle stays reachable: it is kept inside the stage minus the padding. */
    fun handleBounds(stageWidth: Float, stageHeight: Float): Rect {
        val bounds = Rect(0f, 0f, stageWidth, stageHeight)
        return if (stageWidth > 2f * stagePadding && stageHeight > 2f * stagePadding) bounds.deflate(stagePadding) else bounds
    }
}
