package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.abs

/** Lanes whose clips can make sound, and therefore offer mute: video, overlays and audio (not text or stickers). */
internal fun TrackType.carriesSound(): Boolean = this != TrackType.TEXT && this != TrackType.GRAPHIC

internal object TrackNaming {
    fun typeWord(type: TrackType): String = when (type) {
        TrackType.VIDEO -> "Video"
        TrackType.OVERLAY_VIDEO -> "Overlay"
        TrackType.TEXT -> "Text"
        TrackType.GRAPHIC -> "Sticker"
        TrackType.AUDIO -> "Audio"
    }

    /** "Overlay 1" is the lowest overlay layer: the number is the track's zIndex rank within its type. */
    fun defaultName(project: Project, track: Track): String {
        if (track.isMain) return "Main"
        val rank = project.tracks.filter { it.type == track.type }.sortedBy { it.zIndex }.indexOfFirst { it.id == track.id } + 1
        return "${typeWord(track.type)} ${rank.coerceAtLeast(1)}"
    }

    fun displayName(project: Project, track: Track): String = track.name.trim().ifEmpty { defaultName(project, track) }
}

/** Visible and spoken timeline strings, kept free of Android types so they can be unit-tested. */
internal object TimelineText {
    fun spokenDuration(us: Long): String {
        val safe = us.coerceAtLeast(0L)
        val tenths = (safe + 50_000L) / 100_000L
        if (tenths < 600L) {
            val seconds = tenths / 10L
            val fraction = tenths % 10L
            return if (fraction == 0L) plural(seconds, "second") else "$seconds.$fraction seconds"
        }
        val totalSeconds = (safe + 500_000L) / 1_000_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (seconds == 0L) plural(minutes, "minute") else "${plural(minutes, "minute")} ${plural(seconds, "second")}"
    }

    fun isNormalSpeed(speed: Float): Boolean = abs(speed - 1f) < 0.005f

    fun speedLabel(speed: Float): String = (Math.round(speed * 100f) / 100f).toString().removeSuffix(".0") + "\u00D7"

    fun clipKind(type: TrackType): String = when (type) {
        TrackType.VIDEO -> "Video clip"
        TrackType.OVERLAY_VIDEO -> "Overlay clip"
        TrackType.TEXT -> "Text clip"
        TrackType.GRAPHIC -> "Sticker clip"
        TrackType.AUDIO -> "Audio clip"
    }

    /** The label drawn on the clip: live text for text clips, else the stored caption, else the file or sticker name. */
    fun clipTitle(clip: Clip): String {
        val text = clip.text?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        val raw = text ?: clip.label.ifBlank {
            clip.media?.displayName
                ?: clip.graphic?.stickerId?.let { CortoStickers.byId(it)?.label }
                ?: clip.graphic?.kind?.label
                ?: ""
        }
        return if (raw.length > MAX_TITLE_CHARS) raw.take(MAX_TITLE_CHARS - 1) + "\u2026" else raw
    }

    fun clipDescription(type: TrackType, clip: Clip, trackLocked: Boolean, sourceMissing: Boolean): String = buildString {
        append(if (clip.graphic?.kind == GraphicKind.PICTURE) "Picture clip" else clipKind(type))
        val title = clipTitle(clip)
        if (title.isNotBlank()) append(", ").append(title)
        append(", starts at ").append(spokenDuration(clip.startInTimelineUs))
        append(", length ").append(spokenDuration(clip.durationUs))
        if (!isNormalSpeed(clip.speed)) append(", ").append(speedLabel(clip.speed)).append(" speed")
        if (clip.muted) append(", muted")
        if (trackLocked) append(", track locked")
        if (sourceMissing) append(", source file missing")
    }

    fun trackFlags(track: Track): List<String> = buildList {
        if (track.muted && track.type.carriesSound()) add("muted")
        if (track.solo) add("solo")
        if (track.hidden && track.isVisual) add("hidden")
        if (track.locked) add("locked")
    }

    fun trackDescription(project: Project, track: Track): String {
        val name = TrackNaming.displayName(project, track)
        val head = when {
            track.isMain -> "Main video track"
            name == TrackNaming.defaultName(project, track) -> "$name track"
            else -> "$name, ${TrackNaming.typeWord(track.type).lowercase()} track"
        }
        return (listOf(head) + trackFlags(track)).joinToString(", ")
    }

    fun playheadDescription(positionUs: Long, totalUs: Long): String =
        "Playhead at ${spokenDuration(positionUs)} of ${spokenDuration(totalUs)}"

    /** "58:37 left"; once the 60:00 cap is reached there is nothing left to count. */
    fun remainingLabel(remainingUs: Long): String =
        if (remainingUs <= 0L) "Limit reached" else "${Timecode.clock(remainingUs)} left"

    fun remainingSpoken(remainingUs: Long): String =
        if (remainingUs <= 0L) "The 60 minute project limit is reached" else "${spokenDuration(remainingUs)} left"

    fun isRemainingLow(remainingUs: Long): Boolean = remainingUs <= LOW_REMAINING_US

    fun readoutDescription(positionUs: Long, totalUs: Long, remainingUs: Long): String =
        "Position ${spokenDuration(positionUs)} of ${spokenDuration(totalUs)}, ${remainingSpoken(remainingUs)}"

    private fun plural(count: Long, unit: String): String = if (count == 1L) "1 $unit" else "$count ${unit}s"

    private const val MAX_TITLE_CHARS = 40
    private const val LOW_REMAINING_US = 60L * StudioLimits.US_PER_SECOND
}
