package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.roundToLong

internal const val SEC = 1_000_000L

internal fun videoClip(
    id: String,
    startUs: Long,
    durationUs: Long,
    sourceInUs: Long = 0L,
    speed: Float = 1f,
    mediaDurationUs: Long = 600 * SEC,
    label: String = id,
): Clip = Clip(
    id = id,
    media = MediaInfo(
        uri = "content://media/$id",
        displayName = "$id.mp4",
        durationUs = mediaDurationUs,
        width = 1920,
        height = 1080,
        frameRate = 30f,
    ),
    startInTimelineUs = startUs,
    sourceInUs = sourceInUs,
    sourceOutUs = sourceInUs + (durationUs * speed.toDouble()).roundToLong(),
    speed = speed,
    label = label,
)

internal fun textClip(id: String, startUs: Long, durationUs: Long, text: String = "Hello"): Clip = Clip(
    id = id,
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = durationUs,
    text = TextContent(text = text),
    label = text,
)

internal fun track(
    id: String,
    type: TrackType,
    zIndex: Int,
    clips: List<Clip> = emptyList(),
    name: String = "",
    locked: Boolean = false,
    muted: Boolean = false,
    hidden: Boolean = false,
    solo: Boolean = false,
): Track = Track(
    id = id,
    type = type,
    zIndex = zIndex,
    name = name,
    muted = muted,
    hidden = hidden,
    locked = locked,
    solo = solo,
    clips = clips,
)

internal fun mainTrack(vararg clips: Clip): Track = track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, clips.toList(), name = "Main")

internal fun projectOf(vararg tracks: Track): Project = Project(id = "p", tracks = tracks.toList())
