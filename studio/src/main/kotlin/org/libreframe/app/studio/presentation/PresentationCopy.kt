package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.edit.Rejection
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.usecase.SkippedImport

/** Plain-language wording for every [Rejection] kind. The snackbar text for a refused edit comes from here. */
internal object RejectionCopy {
    private const val GENERIC = "That change couldn't be made."

    // A new additive Rejection kind must never break the build; it falls back to its own message.
    @Suppress("REDUNDANT_ELSE_IN_WHEN")
    fun message(rejection: Rejection): String = when (rejection) {
        is Rejection.DurationCapExceeded -> {
            val left = (StudioLimits.MAX_PROJECT_DURATION_US - rejection.currentUs).coerceAtLeast(0L)
            val needed = (rejection.attemptedUs - rejection.currentUs).coerceAtLeast(0L)
            "A project can be ${capLabel()} long at most. ${Timecode.clock(left)} left, " +
                "but this needs ${Timecode.clock(needed)} more."
        }

        is Rejection.TrackLocked -> "\u201C${rejection.trackName}\u201D is locked. Unlock it to edit."
        is Rejection.ClipNotFound -> "That clip no longer exists."
        is Rejection.TrackNotFound -> "That track no longer exists."
        is Rejection.OutOfSourceRange -> "That goes beyond the original media. ${rejection.detail}".trim()
        is Rejection.MinDuration -> "Clips can't be shorter than ${rejection.minUs / 1_000L} ms."
        Rejection.SplitOutsideClip -> "Move the playhead inside the clip, away from its edges, to split it."
        is Rejection.LayerLimit -> layerLimit(rejection.type, rejection.max)
        is Rejection.Overlap -> "Another clip is already there. ${rejection.detail}".trim()
        is Rejection.TrackTypeMismatch -> "That clip can't go on this kind of track. ${rejection.detail}".trim()
        Rejection.MainTrackProtected -> "The main track can't be deleted."
        is Rejection.InvalidArgument -> rejection.detail.ifBlank { GENERIC }
        else -> rejection.message.ifBlank { GENERIC }
    }

    fun capLabel(): String = Timecode.clock(StudioLimits.MAX_PROJECT_DURATION_US)

    private fun layerLimit(type: TrackType, max: Int): String = when (type) {
        TrackType.OVERLAY_VIDEO -> "You can have up to $max overlay layers."
        TrackType.TEXT -> "You can have up to $max text tracks."
        TrackType.GRAPHIC -> "You can have up to $max sticker tracks."
        TrackType.AUDIO -> "You can have up to $max audio tracks."
        TrackType.VIDEO -> "There is only one main track."
    }
}

/** Builds the single snackbar that summarizes an import (picked videos, an overlay, an audio file, a recording). */
internal object ImportReport {
    /**
     * @param requested how many items the user asked to add
     * @param added how many clips were actually created
     * @return null when everything requested was added untouched, otherwise one plain-language message
     */
    fun message(requested: Int, added: Int, skipped: List<SkippedImport>, rejection: Rejection?): String? {
        if (skipped.isEmpty() && rejection == null) return null
        val parts = mutableListOf<String>()
        if (requested > 1) {
            parts += if (added > 0) "Added $added of $requested videos." else "Nothing was added."
        }
        skipped.groupingBy { it.reason.ifBlank { "Couldn't read this file." } }.eachCount().forEach { (reason, count) ->
            parts += if (count > 1) "${reason.trimEnd('.')} ($count files)." else reason
        }
        if (skipped.isEmpty() && rejection != null) {
            parts += if (added > 0 && rejection is Rejection.DurationCapExceeded) {
                "Shortened to fit the ${RejectionCopy.capLabel()} project limit."
            } else {
                RejectionCopy.message(rejection)
            }
        }
        return parts.joinToString(" ")
    }
}
