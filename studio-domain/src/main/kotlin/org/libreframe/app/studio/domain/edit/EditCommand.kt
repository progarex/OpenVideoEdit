package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.TrackType

/**
 * One reversible edit. Commands are pure: they compute a new [Project] from the old one and never mutate anything.
 * History (undo/redo, coalescing, the 60:00 cap) is handled by [TimelineEditor].
 */
interface EditCommand {
    /** Human label for undo/redo hints, e.g. "Split clip". */
    val label: String

    /**
     * Consecutive commands with the same non-null key collapse into ONE undo step (slider and gesture drags).
     * Callers must use a distinct key per gesture, e.g. "volume:<clipId>:<gestureId>".
     */
    val mergeKey: String? get() = null

    fun apply(project: Project): EditOutcome
}

sealed interface EditOutcome {
    data class Applied(val project: Project) : EditOutcome
    data class Rejected(val rejection: Rejection) : EditOutcome
}

/** Why an edit was refused. [message] is shown to the user verbatim (snackbar). */
sealed interface Rejection {
    val message: String

    data class DurationCapExceeded(val attemptedUs: Long, val currentUs: Long) : Rejection {
        override val message: String
            get() {
                val left = (StudioLimits.MAX_PROJECT_DURATION_US - currentUs).coerceAtLeast(0L)
                val needed = (attemptedUs - currentUs).coerceAtLeast(0L)
                return "Project limit is ${Timecode.clock(StudioLimits.MAX_PROJECT_DURATION_US)}. " +
                    "Only ${Timecode.clock(left)} left, but this needs ${Timecode.clock(needed)} more."
            }
    }

    data class TrackLocked(val trackName: String) : Rejection {
        override val message: String get() = "\u201C$trackName\u201D is locked. Unlock it to edit."
    }

    data class ClipNotFound(val clipId: String) : Rejection {
        override val message: String get() = "That clip no longer exists."
    }

    data class TrackNotFound(val trackId: String) : Rejection {
        override val message: String get() = "That track no longer exists."
    }

    data class OutOfSourceRange(val detail: String) : Rejection {
        override val message: String get() = "That goes beyond the source media. $detail".trim()
    }

    data class MinDuration(val minUs: Long) : Rejection {
        override val message: String get() = "Clips can't be shorter than ${minUs / 1_000L} ms."
    }

    data object SplitOutsideClip : Rejection {
        override val message: String get() = "Move the playhead inside the clip (not at its very edge) to split it."
    }

    data class LayerLimit(val type: TrackType, val max: Int) : Rejection {
        override val message: String
            get() = when (type) {
                TrackType.OVERLAY_VIDEO -> "You can have up to $max overlay layers."
                TrackType.TEXT -> "You can have up to $max text tracks."
                TrackType.AUDIO -> "You can have up to $max audio tracks."
                TrackType.GRAPHIC -> "You can have up to $max sticker tracks."
                TrackType.VIDEO -> "There is only one main track."
            }
    }

    data class Overlap(val detail: String = "") : Rejection {
        override val message: String get() = "Another clip is already there. ${detail}".trim()
    }

    data class TrackTypeMismatch(val detail: String = "") : Rejection {
        override val message: String get() = "That clip can't go on this kind of track. ${detail}".trim()
    }

    data object MainTrackProtected : Rejection {
        override val message: String get() = "The main track can't be deleted."
    }

    data class InvalidArgument(val detail: String) : Rejection {
        override val message: String get() = detail
    }
}
