package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project

/** What stopped a trim edge from going further. */
enum class TrimLimit { NONE, SOURCE, NEIGHBOR, MIN_DURATION, DURATION_CAP }

/**
 * Allowed range for the SOURCE-time position of one trim edge, plus the reason for each end.
 * The UI clamps drags with [clamp] and uses the limits to explain (snackbar/haptic on DURATION_CAP).
 */
data class TrimRange(
    val minSourceUs: Long,
    val maxSourceUs: Long,
    val minLimit: TrimLimit,
    val maxLimit: TrimLimit,
) {
    fun clamp(sourceUs: Long): Long = sourceUs.coerceIn(minSourceUs, maxSourceUs)

    /** Which limit is binding for [sourceUs] if it lies outside the range, else NONE. */
    fun limitFor(sourceUs: Long): TrimLimit = when {
        sourceUs < minSourceUs -> minLimit
        sourceUs > maxSourceUs -> maxLimit
        else -> TrimLimit.NONE
    }
}

object TrimBounds {
    /**
     * Range a [TrimClip] with this [edge] would accept right now (same rules as TrimClip.apply: source duration,
     * minimum clip length, neighbouring clips on free tracks, and the project cap). Null if the clip does not exist.
     */
    fun compute(project: Project, clipId: String, edge: TrimEdge): TrimRange? {
        val track = project.trackOf(clipId) ?: return null
        val clip = track.clips.first { it.id == clipId }
        val current = if (edge == TrimEdge.START) clip.sourceInUs else clip.sourceOutUs
        // A locked track accepts no trim at all, so the only allowed position is where the edge already is.
        if (track.locked) return TrimRange(current, current, TrimLimit.NONE, TrimLimit.NONE)
        val window = trimWindow(project, track, clip, edge, includeCap = true)
        return TrimRange(window.min.valueUs, window.max.valueUs, window.min.limit, window.max.limit)
    }
}
