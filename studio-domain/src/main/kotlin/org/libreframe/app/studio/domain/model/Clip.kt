package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/**
 * One item on a track.
 *
 * Time model: the clip plays source range [sourceInUs, sourceOutUs] at [speed] starting at [startInTimelineUs], so it
 * occupies [startInTimelineUs, endInTimelineUs) on the timeline where duration = sourceDuration / speed.
 * Text and graphic (sticker/picture) clips have no [media]; their source range is a virtual 0..duration.
 */
@Serializable
data class Clip(
    val id: String,
    val media: MediaInfo? = null,
    val startInTimelineUs: Long,
    val sourceInUs: Long,
    val sourceOutUs: Long,
    val speed: Float = 1f,
    val transform: Transform = Transform(),
    /** 0..[StudioLimits.MAX_VOLUME]; 1 is unity gain. */
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInUs: Long = 0L,
    val fadeOutUs: Long = 0L,
    val effects: ClipEffects = ClipEffects(),
    val blendMode: BlendMode = BlendMode.NORMAL,
    val text: TextContent? = null,
    /** Short caption for the timeline chip (file name, text excerpt, "Voice 1"...). */
    val label: String = "",
    /** Sticker or picture; only on GRAPHIC tracks. */
    val graphic: GraphicContent? = null,
) {
    /** URI of the clip's media file (never an imported picture; see [graphicUri]). */
    val sourceUri: String? get() = media?.uri
    val isText: Boolean get() = text != null
    val isGraphic: Boolean get() = graphic != null

    /** URI of an imported sticker/picture, or null (bundled stickers have no URI). */
    val graphicUri: String? get() = graphic?.uri

    /** Titles and graphics: no media, a virtual source range, no speed, no sound. */
    val isVirtual: Boolean get() = media == null

    val sourceDurationUs: Long get() = sourceOutUs - sourceInUs
    val durationUs: Long get() = (sourceDurationUs / speed.toDouble()).roundToLong()
    val endInTimelineUs: Long get() = startInTimelineUs + durationUs

    val sourceInMs: Long get() = sourceInUs / 1_000L
    val sourceOutMs: Long get() = sourceOutUs / 1_000L
    val startInTimelineMs: Long get() = startInTimelineUs / 1_000L

    fun containsTimelineUs(timelineUs: Long): Boolean = timelineUs >= startInTimelineUs && timelineUs < endInTimelineUs

    fun timelineToSourceUs(timelineUs: Long): Long =
        sourceInUs + ((timelineUs - startInTimelineUs) * speed.toDouble()).roundToLong()

    fun sourceToTimelineUs(sourceUs: Long): Long =
        startInTimelineUs + ((sourceUs - sourceInUs) / speed.toDouble()).roundToLong()
}
