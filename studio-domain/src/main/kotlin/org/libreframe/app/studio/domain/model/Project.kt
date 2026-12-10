package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

enum class AspectRatio(val label: String, val widthUnits: Int, val heightUnits: Int) {
    R16_9("16:9", 16, 9),
    R9_16("9:16", 9, 16),
    R1_1("1:1", 1, 1),
    R4_5("4:5", 4, 5),
    R4_3("4:3", 4, 3),
    R3_4("3:4", 3, 4),
    R21_9("21:9", 21, 9),
    ;

    val ratio: Float get() = widthUnits.toFloat() / heightUnits

    /** Canvas pixel size whose SHORT side is [shortSide] (720 for "720p"), rounded to even numbers for codecs. */
    fun sizeForShortSide(shortSide: Int): Pair<Int, Int> {
        val long = (shortSide * maxOf(widthUnits, heightUnits).toFloat() / minOf(widthUnits, heightUnits)).roundToInt()
        val even = { v: Int -> v - v % 2 }
        return if (widthUnits >= heightUnits) even(long) to even(shortSide) else even(shortSide) to even(long)
    }

    companion object {
        /** Preset closest to a media aspect ratio (used for the first clip in an empty project). */
        fun nearest(aspect: Float): AspectRatio = entries.minBy { abs(it.ratio - aspect) }
    }
}

/**
 * The persisted editing document. A pure value: every edit produces a new Project via an
 * [org.libreframe.app.studio.domain.edit.EditCommand].
 */
@Serializable
data class Project(
    val id: String,
    val name: String = "Untitled",
    val aspectRatio: AspectRatio = AspectRatio.R16_9,
    val backgroundColorArgb: Int = 0xFF000000.toInt(),
    val tracks: List<Track> = listOf(Track(MAIN_TRACK_ID, TrackType.VIDEO, zIndex = 0, name = "Main")),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val schemaVersion: Int = SCHEMA_VERSION,
    val transitions: List<Transition> = emptyList(),
) {
    /** End of the last clip on any track. The 60:00 cap applies to this value. */
    val totalDurationUs: Long get() = tracks.maxOfOrNull { it.durationUs } ?: 0L
    val remainingUs: Long get() = (StudioLimits.MAX_PROJECT_DURATION_US - totalDurationUs).coerceAtLeast(0L)

    val mainTrack: Track get() = tracks.first { it.type == TrackType.VIDEO }
    val isEmpty: Boolean get() = tracks.all { it.clips.isEmpty() }

    /** Visual tracks, topmost first (text, then overlays by zIndex, then main). */
    val visualTracksTopDown: List<Track> get() = tracks.filter { it.isVisual }.sortedByDescending { it.zIndex }

    /** Audio tracks in lane order. */
    val audioTracks: List<Track> get() = tracks.filter { it.type == TrackType.AUDIO }.sortedBy { it.zIndex }

    fun track(trackId: String): Track? = tracks.firstOrNull { it.id == trackId }
    fun trackOf(clipId: String): Track? = tracks.firstOrNull { t -> t.clips.any { it.id == clipId } }
    fun clip(clipId: String): Clip? = tracks.firstNotNullOfOrNull { it.clip(clipId) }

    companion object {
        const val MAIN_TRACK_ID = "main"

        /** 4 adds video-style effects; older drafts default to no video style. */
        const val SCHEMA_VERSION = 4
    }
}
