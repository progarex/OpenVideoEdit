package org.libreframe.app.studio.domain.model

import java.util.Locale

/** Hard limits shared by the domain, the UI and the media engines. Every duration in Studio is in microseconds. */
object StudioLimits {
    const val US_PER_SECOND: Long = 1_000_000L

    /** The whole project (longest track end) can never exceed 60:00. */
    const val MAX_PROJECT_DURATION_US: Long = 60L * 60L * US_PER_SECOND

    /** Shortest clip a trim/split may leave behind. */
    const val MIN_CLIP_DURATION_US: Long = 100_000L

    const val MIN_SPEED: Float = 0.25f
    const val MAX_SPEED: Float = 4f
    const val MAX_VOLUME: Float = 2f

    /** Layer limits (the main track is not counted). The spec asks for at least 5 layers and 5 audio tracks. */
    const val MAX_OVERLAY_TRACKS: Int = 6
    const val MAX_TEXT_TRACKS: Int = 4
    const val MAX_AUDIO_TRACKS: Int = 6
    const val MAX_GRAPHIC_TRACKS: Int = 4

    /** Text tracks always render above every video layer, so they live in a separate zIndex band. */
    const val TEXT_Z_BASE: Int = 1000

    /** Sticker/picture tracks render above every video layer and below every text track. */
    const val GRAPHIC_Z_BASE: Int = 500

    const val DEFAULT_TEXT_DURATION_US: Long = 3_000_000L
    const val DEFAULT_GRAPHIC_DURATION_US: Long = 3_000_000L

    /** Initial transform.scale (1 = contain-fitted in the canvas). */
    const val DEFAULT_STICKER_SCALE: Float = 0.35f
    const val DEFAULT_PICTURE_SCALE: Float = 0.6f

    /** Imported images: files above this size, or with a side above [MAX_GRAPHIC_SIDE_PX], are refused before decoding. */
    const val MAX_GRAPHIC_FILE_BYTES: Long = 40L * 1024L * 1024L
    const val MAX_GRAPHIC_SIDE_PX: Int = 16_384
    const val MAX_GRAPHIC_PIXELS: Long = 120_000_000L
    const val DEFAULT_UNDO_DEPTH: Int = 200
}

object Timecode {
    /** "m:ss" with unbounded minutes, so the cap reads "60:00". */
    fun clock(us: Long): String {
        val seconds = us.coerceAtLeast(0L) / StudioLimits.US_PER_SECOND
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }

    /** "m:ss.t" for scrub read-outs. */
    fun clockWithTenths(us: Long): String {
        val safe = us.coerceAtLeast(0L)
        val seconds = safe / StudioLimits.US_PER_SECOND
        val tenths = (safe % StudioLimits.US_PER_SECOND) / 100_000L
        return String.format(Locale.ROOT, "%d:%02d.%d", seconds / 60, seconds % 60, tenths)
    }
}
