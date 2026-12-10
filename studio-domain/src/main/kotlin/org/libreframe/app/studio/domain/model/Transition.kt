package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class TransitionType {
    CROSS_DISSOLVE, WIPE_LEFT, SLIDE_LEFT,
    DIP_BLACK, DIP_WHITE, ZOOM_IN, SPIN, BLUR_DISSOLVE, IRIS, PIXEL_DISSOLVE, DIAGONAL_WIPE, VENETIAN_BLINDS,
}

/**
 * A visual transition centred on the unchanged main-track seam. Extra trimmed source handles supply the
 * overlap; neither clip placement nor source-audio timing changes.
 */
@Serializable
data class Transition(
    val id: String,
    val leftClipId: String,
    val rightClipId: String,
    val type: TransitionType,
    val durationUs: Long,
)

/** Metadata-only checks: unavailable source files must never prevent draft recovery. */
object TransitionRules {
    const val MIN_DURATION_US = 100_000L
    const val MAX_DURATION_US = 2_000_000L

    fun validate(project: Project): String? {
        val ids = HashSet<String>()
        val seams = HashSet<Pair<String, String>>()
        for (transition in project.transitions) {
            if (transition.id.isBlank()) return "Give the transition a non-empty id."
            if (!ids.add(transition.id)) return "Each transition needs a unique id."
            if (transition.leftClipId.isBlank() || transition.rightClipId.isBlank() ||
                transition.leftClipId == transition.rightClipId
            ) {
                return "Choose two different main-track clips for the transition."
            }
            if (!seams.add(transition.leftClipId to transition.rightClipId)) {
                return "Only one transition is allowed at each seam."
            }
            val neighbours = neighbours(project, transition.leftClipId, transition.rightClipId)
            if (neighbours is Neighbours.Invalid) return neighbours.reason
            neighbours as Neighbours.Valid
            if (transition.durationUs !in MIN_DURATION_US..MAX_DURATION_US) {
                return "Transition duration must be between 100,000 and 2,000,000 microseconds."
            }
            val maximum = maximum(neighbours.left, neighbours.right)
            if (transition.durationUs > maximum) {
                return "Not enough trimmed source handles or clip length. " +
                    "The maximum transition here is $maximum microseconds; shorten it explicitly or trim more handles."
            }
        }
        return null
    }

    /** Returns zero when this seam cannot support even the minimum duration. Track locks affect edits, not rendering. */
    fun maxDurationUs(project: Project, leftClipId: String, rightClipId: String): Long {
        val neighbours = neighbours(project, leftClipId, rightClipId)
        if (neighbours !is Neighbours.Valid) return 0L
        return maximum(neighbours.left, neighbours.right).takeIf { it >= MIN_DURATION_US } ?: 0L
    }

    fun seamUs(project: Project, transition: Transition): Long =
        requireNotNull(project.clip(transition.leftClipId)) { "The transition's left clip no longer exists." }.endInTimelineUs

    private sealed interface Neighbours {
        data class Valid(val left: Clip, val right: Clip) : Neighbours
        data class Invalid(val reason: String) : Neighbours
    }

    private fun neighbours(project: Project, leftClipId: String, rightClipId: String): Neighbours {
        if (leftClipId.isBlank() || rightClipId.isBlank() || leftClipId == rightClipId) {
            return Neighbours.Invalid("Choose two different main-track clips for the transition.")
        }
        val main = project.tracks.singleOrNull { it.isMain }
            ?: return Neighbours.Invalid("Transitions need one main video track.")
        val ordered = main.clips.sortedBy { it.startInTimelineUs }
        val leftIndex = ordered.indexOfFirst { it.id == leftClipId }
        val left = ordered.getOrNull(leftIndex)
        val right = ordered.getOrNull(leftIndex + 1)
        if (left == null || right == null || right.id != rightClipId) {
            return Neighbours.Invalid("Transitions need adjacent video clips on the main track.")
        }
        for (clip in listOf(left, right)) {
            if (project.tracks.sumOf { track -> track.clips.count { it.id == clip.id } } != 1) {
                return Neighbours.Invalid("Transition clips need unique clip ids.")
            }
            val media = clip.media
            if (media == null || !media.hasVideo || clip.text != null || clip.graphic != null) {
                return Neighbours.Invalid("Transitions need two media clips with video on the main track.")
            }
            if (clip.speed != 1f) {
                return Neighbours.Invalid("Transitions require both clips at normal speed (1x).")
            }
            if (clip.sourceInUs < 0L || clip.sourceOutUs <= clip.sourceInUs || clip.sourceOutUs > media.durationUs ||
                clip.startInTimelineUs < 0L || clip.startInTimelineUs > Long.MAX_VALUE - clip.sourceDurationUs
            ) {
                return Neighbours.Invalid("Fix the transition clip's source range and timeline position.")
            }
        }
        if (left.endInTimelineUs != right.startInTimelineUs) {
            return Neighbours.Invalid("Transition clips must touch without a gap or overlap.")
        }
        return Neighbours.Valid(left, right)
    }

    private fun maximum(left: Clip, right: Clip): Long {
        val beforeLimit = minOf(right.sourceInUs, left.durationUs / 2L, MAX_DURATION_US)
        val afterLimit = minOf(left.media!!.durationUs - left.sourceOutUs, right.durationUs / 2L, MAX_DURATION_US)
        // floor(duration / 2) <= beforeLimit; ceil(duration / 2) <= afterLimit. Keep the odd microsecond.
        return minOf(MAX_DURATION_US, beforeLimit * 2L + 1L, afterLimit * 2L)
    }
}
