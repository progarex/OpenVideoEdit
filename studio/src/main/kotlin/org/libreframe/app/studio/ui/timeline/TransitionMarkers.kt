package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.TransitionSeam
import org.libreframe.app.studio.presentation.displayLabel
import org.libreframe.app.studio.presentation.transitionSeams
import org.libreframe.app.studio.presentation.transitionSeconds
import kotlin.math.roundToInt

internal fun spacedSeams(seams: List<TransitionSeam>, fromUs: Long, toUs: Long, minimumSpacingUs: Long): List<TransitionSeam> {
    val kept = ArrayList<TransitionSeam>()
    for (seam in seams) {
        if (seam.timeUs < fromUs || seam.timeUs > toUs) continue
        if (kept.isEmpty() || seam.timeUs - kept.last().timeUs >= minimumSpacingUs) kept += seam
        if (kept.size == ClipGhosts.MAX_GHOSTS) break
    }
    return kept
}

@Composable
internal fun TransitionMarkers(
    env: TimelineEnv,
    view: TimelineViewState,
    playhead: PlayheadState,
    viewportPx: Int,
    modifier: Modifier = Modifier,
) {
    val lane = env.lanes.lane(env.project.mainTrack.id) ?: return
    val seams = remember(env.project) { transitionSeams(env.project) }
    val pxPerUs = TimeScale.pxPerUs(view.effectiveDp(env.dpPerSecond), env.density)
    val spanUs = ViewWindow.spanUs(viewportPx, pxPerUs)
    val bucketUs = ViewWindow.bucketUs(spanUs)
    val bucket by remember(playhead, bucketUs) { derivedStateOf { playhead.positionUs / bucketUs } }
    val targetPx = 48f * env.density
    val visible = remember(seams, bucket, spanUs, pxPerUs, targetPx) {
        val centre = bucket * bucketUs + bucketUs / 2
        spacedSeams(
            seams,
            centre - spanUs,
            centre + spanUs,
            (targetPx / pxPerUs).toLong() + 1L,
        )
    }
    Box(modifier.clipToBounds()) {
        for (seam in visible) {
            val label = seam.transition?.let { "${it.type.displayLabel()}, ${transitionSeconds(it.durationUs)} seconds" }
                ?: "Add transition"
            FilledTonalIconButton(
                onClick = { env.onIntent(EditorIntent.OpenTransition(seam.left.id)) },
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (viewportPx / 2.0 + (seam.timeUs - playhead.positionUs) * pxPerUs - targetPx / 2).roundToInt(),
                            (lane.top + (lane.height - targetPx) / 2).roundToInt(),
                        )
                    }
                    .size(48.dp)
                    .testTag("timeline.transition.${seam.left.id}"),
            ) {
                Icon(
                    if (seam.transition == null) Icons.Filled.Add else Icons.Filled.Animation,
                    contentDescription = "$label: ${seam.label}",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
