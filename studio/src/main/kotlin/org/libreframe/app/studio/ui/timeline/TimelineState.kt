package org.libreframe.app.studio.ui.timeline

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.Selection

/** Transient visuals of a gesture in progress; committed edits only ever reach the project through intents. */
@Immutable
internal sealed interface TimelineDrag {
    val clipId: String

    /** A trim handle drag: the clip is previewed over [startUs]..[endUs] and later main-track clips shift by [rippleDeltaUs]. */
    @Immutable
    data class Trim(
        override val clipId: String,
        val trackId: String,
        val edge: TrimEdge,
        val startUs: Long,
        val endUs: Long,
        val rippleDeltaUs: Long,
        val snapUs: Long?,
        val limitMessage: String?,
    ) : TimelineDrag

    /** A long-press drag: the original slot stays as a trail while the ghost shows the drop position. */
    @Immutable
    data class Move(
        override val clipId: String,
        val fromTrackId: String,
        val targetTrackId: String,
        val ghostStartUs: Long,
        val durationUs: Long,
        val snapUs: Long?,
        /** Main-track reorder only: where the dropped clip will be inserted. */
        val insertionUs: Long?,
    ) : TimelineDrag
}

/** Gesture-driven state the canvases read in their draw phase; changing it never recomposes the panel. */
@Stable
internal class TimelineViewState {
    /** Pinch zoom shown immediately; NaN when the committed zoom of the editor state applies. */
    var liveDpPerSecond by mutableFloatStateOf(Float.NaN)

    /** True while two fingers are zooming; the panel keeps [liveDpPerSecond] until the editor state catches up. */
    var pinching by mutableStateOf(false)

    var drag: TimelineDrag? by mutableStateOf(null)

    fun effectiveDp(committed: Float): Float = if (liveDpPerSecond.isNaN()) committed else liveDpPerSecond
}

/** Latest editor values, handed to the long-lived pointer handlers through `rememberUpdatedState`. */
@Immutable
internal class TimelineEnv(
    val project: Project,
    val selection: Selection,
    val dpPerSecond: Float,
    val missingSources: Set<String>,
    val lanes: LaneLayout,
    val clipIndexes: Map<String, ClipIndex>,
    val density: Float,
    val onIntent: (EditorIntent) -> Unit,
) {
    val totalUs: Long get() = project.totalDurationUs
}

/** The timeline's own haptics; the editor's effect channel is reserved for ViewModel-driven feedback. */
@Stable
internal class TimelineFeedback(private val haptics: HapticFeedback) {
    fun snap() = haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)

    fun limit() = haptics.performHapticFeedback(HapticFeedbackType.Reject)

    fun grab() = haptics.performHapticFeedback(HapticFeedbackType.LongPress)
}
