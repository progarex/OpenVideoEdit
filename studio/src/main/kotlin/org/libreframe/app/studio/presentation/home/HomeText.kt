package org.libreframe.app.studio.presentation.home

import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectSummary
import org.libreframe.app.studio.ui.common.spokenDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Home screen strings, free of Android types so they can be unit-tested. */
internal object HomeText {
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 60 * MINUTE_MS
    private const val WEEK_DAYS = 7L

    fun displayName(summary: ProjectSummary): String = when (summary.state) {
        ProjectEntryState.READY -> summary.name.trim().ifEmpty { "Untitled" }
        ProjectEntryState.DAMAGED -> summary.name.trim().ifEmpty { "Damaged project" }
        ProjectEntryState.NEWER_VERSION -> summary.name.trim().ifEmpty { "Project from a newer Corto" }
    }

    fun clipCount(count: Int): String = if (count == 1) "1 clip" else "$count clips"

    /** "Edited just now", "Edited 5 min ago", "Edited 3 h ago", "Edited yesterday", "Edited 4 days ago", "Edited Mar 3". */
    fun edited(
        updatedAtMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (updatedAtMs <= 0L) return null
        val elapsed = (nowMs - updatedAtMs).coerceAtLeast(0L)
        if (elapsed < MINUTE_MS) return "Edited just now"
        if (elapsed < HOUR_MS) return "Edited ${elapsed / MINUTE_MS} min ago"
        val then = Instant.ofEpochMilli(updatedAtMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(then, today)
        return when {
            days <= 0L -> "Edited ${elapsed / HOUR_MS} h ago"
            days == 1L -> "Edited yesterday"
            days < WEEK_DAYS -> "Edited $days days ago"
            then.year == today.year -> "Edited " + then.format(DateTimeFormatter.ofPattern("MMM d", locale))
            else -> "Edited " + then.format(DateTimeFormatter.ofPattern("MMM d, yyyy", locale))
        }
    }

    fun card(
        summary: ProjectSummary,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): ProjectCardUi {
        val title = displayName(summary)
        val edited = edited(summary.updatedAtMs, nowMs, zone, locale)
        return when (summary.state) {
            ProjectEntryState.READY -> {
                val hasContent = summary.durationUs > 0L
                val clips = clipCount(summary.clipCount).takeIf { summary.clipCount > 0 }
                val subtitle = when {
                    !hasContent && clips == null -> "Empty project"
                    else -> edited ?: clips.orEmpty()
                }
                val spoken = buildList {
                    add(title)
                    add(if (hasContent) spokenDuration(summary.durationUs) else "empty")
                    if (summary.clipCount > 0) add(clipCount(summary.clipCount))
                    add("${summary.aspectRatio.label} canvas")
                    edited?.let { add(it.replaceFirstChar { c -> c.lowercase(locale) }) }
                }.joinToString(", ")
                ProjectCardUi(
                    id = summary.id,
                    state = summary.state,
                    title = title,
                    lengthLabel = if (hasContent) {
                        listOfNotNull(Timecode.clock(summary.durationUs), clips).joinToString(" \u00B7 ")
                    } else {
                        null
                    },
                    subtitle = subtitle,
                    aspectLabel = summary.aspectRatio.label,
                    cover = summary.cover,
                    description = spoken,
                )
            }
            ProjectEntryState.DAMAGED -> unavailable(summary, title, "Can't be opened", "kept aside")
            ProjectEntryState.NEWER_VERSION -> unavailable(summary, title, "Needs a newer Corto", null)
        }
    }

    private fun unavailable(summary: ProjectSummary, title: String, reason: String, detail: String?) = ProjectCardUi(
        id = summary.id,
        state = summary.state,
        title = title,
        lengthLabel = null,
        subtitle = listOfNotNull(reason, detail).joinToString(" \u00B7 "),
        aspectLabel = null,
        cover = null,
        description = listOfNotNull(title, reason.lowercase(), detail).joinToString(", "),
    )

    fun openBlockedMessage(state: ProjectEntryState): String = when (state) {
        ProjectEntryState.READY -> ""
        ProjectEntryState.DAMAGED ->
            "This project's file was damaged, so it can't be opened. It was kept aside, not deleted; you can delete it."
        ProjectEntryState.NEWER_VERSION ->
            "This project was saved by a newer version of Corto. Update Corto to open it; it was left untouched."
    }

    const val DELETE_EXPLANATION =
        "The project and its edits are removed from Corto. Your original videos and music and the videos you " +
            "exported stay on your device. Voice recordings made only for this project are removed too."
}
