package org.libreframe.app.studio.ui.timeline

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import org.libreframe.app.studio.domain.edit.DeleteClip
import org.libreframe.app.studio.domain.edit.TrimClip
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PlayheadState
import org.libreframe.app.studio.presentation.SubAction

private const val TENTH_US = 100_000L

/**
 * Semantics for the clips the canvas draws. One invisible, pointer-free node per clip near the playhead gives TalkBack
 * and switch access a target with a description and the non-gesture alternatives (trim, split, move, delete).
 * The nodes are rebuilt only when the playhead crosses a bucket, an edit lands or the zoom changes; between those,
 * the playhead is read in the placement block only, so playback re-places them without recomposing anything.
 */
@Composable
internal fun ClipGhostLayer(
    env: TimelineEnv,
    envState: State<TimelineEnv>,
    playhead: PlayheadState,
    widthPx: Int,
    modifier: Modifier = Modifier,
) {
    val pxPerUs = TimeScale.pxPerUs(env.dpPerSecond, env.density)
    val spanUs = ViewWindow.spanUs(widthPx, pxPerUs)
    val bucketUs = ViewWindow.bucketUs(spanUs)
    val bucket by remember(playhead, bucketUs) { derivedStateOf { playhead.positionUs / bucketUs } }
    val ghosts = remember(env, bucket, spanUs) {
        ClipGhosts.select(
            project = env.project,
            lanes = env.lanes,
            clipIndexes = env.clipIndexes,
            selectedClipId = env.selection.clipId,
            missingSources = env.missingSources,
            centreUs = bucket * bucketUs + bucketUs / 2,
            spanUs = spanUs,
        )
    }
    val inset = TimelineDims.CLIP_INSET * env.density
    Box(modifier) {
        for (ghost in ghosts) {
            val lane = env.lanes.lane(ghost.trackId) ?: continue
            key(ghost.clip.id) {
                ClipGhost(
                    ghost = ghost,
                    topPx = (lane.top + inset).toInt(),
                    heightPx = (lane.height - 2f * inset).toInt().coerceAtLeast(1),
                    pxPerUs = pxPerUs,
                    viewportPx = widthPx,
                    playhead = playhead,
                    envState = envState,
                )
            }
        }
    }
}

@Composable
private fun ClipGhost(
    ghost: GhostClip,
    topPx: Int,
    heightPx: Int,
    pxPerUs: Double,
    viewportPx: Int,
    playhead: PlayheadState,
    envState: State<TimelineEnv>,
) {
    val clip = ghost.clip
    val widthPx = ClipGhosts.widthPx(clip.durationUs * pxPerUs, viewportPx)
    val description = TimelineText.clipDescription(ghost.type, clip, ghost.locked, ghost.sourceMissing)
    val actions = remember(ghost) { clipActions(ghost, envState) }
    Box(
        Modifier
            .offset {
                val playheadUs = playhead.positionUs
                val centre = viewportPx / 2.0
                val left = centre + (clip.startInTimelineUs - playheadUs) * pxPerUs
                val right = centre + (clip.endInTimelineUs - playheadUs) * pxPerUs
                IntOffset(ClipGhosts.leftPx(left, right, widthPx), topPx)
            }
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(widthPx, heightPx))
                layout(widthPx, heightPx) { placeable.place(0, 0) }
            }
            .testTag("timeline.clip.${clip.id}")
            .semantics {
                contentDescription = description
                selected = ghost.selected
                role = Role.Button
                onClick(label = "Select") {
                    envState.value.onIntent(EditorIntent.SelectClip(ghost.trackId, clip.id))
                    true
                }
                customActions = actions
            },
    )
}

private fun clipActions(ghost: GhostClip, envState: State<TimelineEnv>): List<CustomAccessibilityAction> {
    if (ghost.locked) return emptyList()
    val id = ghost.clip.id
    val step = ClipActions.STEP_US

    fun trim(label: String, edge: TrimEdge, deltaUs: Long) = CustomAccessibilityAction(label) {
        val env = envState.value
        val current = env.project.clip(id) ?: return@CustomAccessibilityAction false
        val target = ClipActions.trimTargetSourceUs(env.project, current, edge, deltaUs)
        env.onIntent(EditorIntent.Edit(TrimClip(id, edge, target)))
        true
    }

    fun move(label: String, earlier: Boolean) = CustomAccessibilityAction(label) {
        val env = envState.value
        val track = env.project.trackOf(id) ?: return@CustomAccessibilityAction false
        val current = track.clip(id) ?: return@CustomAccessibilityAction false
        val command = ClipActions.moveCommand(env.project, track, current, earlier)
            ?: return@CustomAccessibilityAction false
        env.onIntent(EditorIntent.Edit(command))
        true
    }

    return buildList {
        add(trim("Extend start by 1 second", TrimEdge.START, -step))
        add(trim("Trim start by 1 second", TrimEdge.START, step))
        add(trim("Extend end by 1 second", TrimEdge.END, step))
        add(trim("Trim end by 1 second", TrimEdge.END, -step))
        add(
            CustomAccessibilityAction("Split at playhead") {
                val env = envState.value
                // The sub-action splits the selected clip at the playhead; the ViewModel explains when it cannot.
                env.onIntent(EditorIntent.SelectClip(ghost.trackId, id))
                env.onIntent(EditorIntent.RunSubAction(SubAction.SPLIT_AT_PLAYHEAD))
                true
            },
        )
        if (ghost.canMoveEarlier) add(move("Move earlier", earlier = true))
        if (ghost.canMoveLater) add(move("Move later", earlier = false))
        add(
            CustomAccessibilityAction("Delete clip") {
                envState.value.onIntent(EditorIntent.Edit(DeleteClip(id)))
                true
            },
        )
    }
}

/**
 * The playhead as an adjustable value for TalkBack and switch access: a slider over the project length plus actions
 * to step by a second, by a frame or to the neighbouring clip edge. It has no pointer input, so touches keep reaching
 * the ruler and the lanes below it.
 */
@Composable
internal fun PlayheadSemantics(
    playhead: PlayheadState,
    envState: State<TimelineEnv>,
    modifier: Modifier = Modifier,
) {
    // Tenths of a second keep frame steps audible; this small scope recomposes at most ten times a second.
    val tenths by remember(playhead) { derivedStateOf { playhead.positionUs / TENTH_US } }
    val actions = remember(playhead, envState) { playheadActions(playhead, envState) }
    val totalUs = envState.value.totalUs
    val totalSeconds = totalUs / 1e6f
    val seconds = (tenths / 10f).coerceIn(0f, totalSeconds)
    val description = TimelineText.playheadDescription(tenths * TENTH_US, totalUs)
    Box(
        modifier
            .testTag("timeline.playhead")
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(current = seconds, range = 0f..totalSeconds)
                setProgress("Seek") { requested ->
                    val env = envState.value
                    val target = (requested.toDouble() * StudioLimits.US_PER_SECOND).toLong().coerceIn(0L, env.totalUs)
                    env.onIntent(EditorIntent.Seek(target, scrubbing = false))
                    true
                }
                customActions = actions
                traversalIndex = -1f
            },
    )
}

private fun playheadActions(playhead: PlayheadState, envState: State<TimelineEnv>): List<CustomAccessibilityAction> {
    fun nudge(label: String, deltaUs: (Project, Long) -> Long) = CustomAccessibilityAction(label) {
        val env = envState.value
        val now = playhead.positionUs
        val target = (now + deltaUs(env.project, now)).coerceIn(0L, env.totalUs)
        env.onIntent(EditorIntent.Seek(target, scrubbing = false))
        true
    }

    fun jump(label: String, forward: Boolean) = CustomAccessibilityAction(label) {
        val env = envState.value
        val target = ClipActions.editPointUs(env.project, playhead.positionUs, forward)
            ?: return@CustomAccessibilityAction false
        env.onIntent(EditorIntent.Seek(target.coerceIn(0L, env.totalUs), scrubbing = false))
        true
    }

    return listOf(
        nudge("Back 1 second") { _, _ -> -ClipActions.STEP_US },
        nudge("Forward 1 second") { _, _ -> ClipActions.STEP_US },
        nudge("Back 1 frame") { project, now -> -ClipActions.frameStepUs(project, now) },
        nudge("Forward 1 frame") { project, now -> ClipActions.frameStepUs(project, now) },
        jump("Previous clip edge", forward = false),
        jump("Next clip edge", forward = true),
    )
}
