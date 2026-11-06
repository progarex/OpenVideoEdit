package org.libreframe.app.studio.media.engine

import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType

internal const val SEC = 1_000_000L

internal val CANVAS_720 = Canvas(1280, 720)

internal fun testMedia(
    uri: String = "content://media/1",
    durationUs: Long = 600 * SEC,
    hasVideo: Boolean = true,
    hasAudio: Boolean = true,
    width: Int = 1920,
    height: Int = 1080,
    rotation: Int = 0,
    fps: Float = 30f,
) = MediaInfo(
    uri = uri,
    displayName = uri,
    durationUs = durationUs,
    width = width,
    height = height,
    rotationDegrees = rotation,
    frameRate = fps,
    hasVideo = hasVideo,
    hasAudio = hasAudio,
    mimeType = "video/mp4",
)

/** A media clip whose SOURCE length is [sourceUs]; the timeline length follows [speed]. */
internal fun mediaClip(
    id: String,
    startUs: Long,
    sourceUs: Long,
    media: MediaInfo? = testMedia(),
    speed: Float = 1f,
    muted: Boolean = false,
    blend: BlendMode = BlendMode.NORMAL,
    sourceInUs: Long = 0L,
) = Clip(
    id = id,
    media = media,
    startInTimelineUs = startUs,
    sourceInUs = sourceInUs,
    sourceOutUs = sourceInUs + sourceUs,
    speed = speed,
    muted = muted,
    blendMode = blend,
    label = id,
)

internal fun textClip(id: String, startUs: Long, durationUs: Long) = Clip(
    id = id,
    media = null,
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = durationUs,
    text = TextContent(text = id),
    label = id,
)

internal fun mainTrack(
    vararg clips: Clip,
    muted: Boolean = false,
    hidden: Boolean = false,
    solo: Boolean = false,
    volume: Float = 1f,
) = Track(Project.MAIN_TRACK_ID, TrackType.VIDEO, 0, "Main", muted, hidden, false, solo, volume, clips.toList())

internal fun overlayTrack(
    id: String,
    zIndex: Int,
    vararg clips: Clip,
    muted: Boolean = false,
    hidden: Boolean = false,
    solo: Boolean = false,
    volume: Float = 1f,
) = Track(id, TrackType.OVERLAY_VIDEO, zIndex, id, muted, hidden, false, solo, volume, clips.toList())

internal fun audioTrack(
    id: String,
    zIndex: Int,
    vararg clips: Clip,
    muted: Boolean = false,
    solo: Boolean = false,
    volume: Float = 1f,
) = Track(id, TrackType.AUDIO, zIndex, id, muted, false, false, solo, volume, clips.toList())

internal fun textTrack(id: String, zIndex: Int, vararg clips: Clip) =
    Track(id, TrackType.TEXT, zIndex, id, clips = clips.toList())

internal fun graphicClip(id: String, startUs: Long, durationUs: Long, stickerId: String = "hello") = Clip(
    id = id,
    media = null,
    startInTimelineUs = startUs,
    sourceInUs = 0L,
    sourceOutUs = durationUs,
    graphic = CortoStickers.content(stickerId),
    label = id,
)

internal fun graphicTrack(id: String, zIndex: Int, vararg clips: Clip, hidden: Boolean = false) =
    Track(id, TrackType.GRAPHIC, zIndex, id, hidden = hidden, clips = clips.toList())

internal fun projectOf(vararg tracks: Track, aspect: AspectRatio = AspectRatio.R16_9) =
    Project(id = "p", aspectRatio = aspect, tracks = tracks.toList())

internal fun LayerPlan.laneIds(): List<String> = videoLanes.map { it.trackId }

internal fun VideoLane.clipItems(): List<ClipItem> = items.filterIsInstance<ClipItem>()
