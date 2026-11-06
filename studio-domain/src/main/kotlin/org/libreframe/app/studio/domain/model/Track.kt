package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** GRAPHIC (stickers and pictures) was added in schema 2; new values go at the end. */
enum class TrackType { VIDEO, OVERLAY_VIDEO, TEXT, AUDIO, GRAPHIC }

/**
 * A horizontal lane.
 *
 * zIndex bands: VIDEO main = 0; OVERLAY_VIDEO = 1..; GRAPHIC = [StudioLimits.GRAPHIC_Z_BASE]..;
 * TEXT = [StudioLimits.TEXT_Z_BASE]..; AUDIO = 0.. (lane order only).
 * Higher zIndex draws on top: stickers and pictures above every video layer, text above stickers.
 * [hidden] affects the picture only; audio is governed by [muted] and [solo].
 */
@Serializable
data class Track(
    val id: String,
    val type: TrackType,
    val zIndex: Int,
    val name: String = "",
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val solo: Boolean = false,
    val volume: Float = 1f,
    val clips: List<Clip> = emptyList(),
) {
    val durationUs: Long get() = clips.maxOfOrNull { it.endInTimelineUs } ?: 0L
    val isVisual: Boolean get() = type != TrackType.AUDIO
    val isMain: Boolean get() = type == TrackType.VIDEO

    fun clip(clipId: String): Clip? = clips.firstOrNull { it.id == clipId }
}
