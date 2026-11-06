package org.libreframe.app.studio.ui.timeline

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

internal data class TileKey(val uri: String, val timeUs: Long, val heightPx: Int)

internal data class AudioSource(val uri: String, val durationUs: Long)

/** Decides which frames and waveforms the timeline needs for a time window; pure so it can be unit-tested. */
internal object ThumbnailPlan {
    const val MAX_TILES = 160

    /**
     * Frames for clips intersecting [fromUs]..[toUs], nearest to [centreUs] first. It uses the drawer's tile geometry,
     * so every tile that gets drawn has a matching request. Clips whose source is in [skipUris] are left out.
     */
    fun wanted(
        project: Project,
        lanes: LaneLayout,
        density: Float,
        pxPerUs: Double,
        fromUs: Long,
        toUs: Long,
        centreUs: Long,
        skipUris: Set<String>,
    ): List<TileKey> {
        val nearest = LinkedHashMap<TileKey, Long>()
        for (lane in lanes.lanes) {
            if (lane.type != TrackType.VIDEO && lane.type != TrackType.OVERLAY_VIDEO) continue
            val track = project.track(lane.trackId) ?: continue
            val innerHeight = lane.height - 2f * TimelineDims.CLIP_INSET * density
            for (clip in track.clips) {
                val media = clip.media ?: continue
                if (!media.hasVideo || media.uri in skipUris) continue
                if (clip.endInTimelineUs <= fromUs || clip.startInTimelineUs >= toUs) continue
                val geometry = ThumbnailTiles.geometry(clip, innerHeight, pxPerUs)
                val tileUs = geometry.tileDurationUs
                if (!(tileUs > 0.0)) continue
                val lastTile = ceil(clip.durationUs / tileUs).toInt() - 1
                val first = floor((maxOf(fromUs, clip.startInTimelineUs) - clip.startInTimelineUs) / tileUs).toInt()
                    .coerceAtLeast(0)
                val last = floor((minOf(toUs, clip.endInTimelineUs) - clip.startInTimelineUs) / tileUs).toInt()
                    .coerceAtMost(lastTile)
                    .coerceAtMost(first + MAX_TILES - 1)
                for (i in first..last) {
                    val key = TileKey(media.uri, ThumbnailTiles.sourceTimeUs(clip, i, tileUs), geometry.requestHeightPx)
                    val centre = clip.startInTimelineUs + ((i + 0.5) * tileUs).roundToLong()
                    val distance = abs(centre - centreUs)
                    val known = nearest[key]
                    if (known == null || distance < known) nearest[key] = distance
                }
            }
        }
        return nearest.entries.sortedBy { it.value }.take(MAX_TILES).map { it.key }
    }

    /** Distinct sources of audio-lane clips intersecting [fromUs]..[toUs] that actually carry audio. */
    fun audioSources(project: Project, fromUs: Long, toUs: Long, skipUris: Set<String>): List<AudioSource> {
        val found = LinkedHashMap<String, AudioSource>()
        for (track in project.tracks) {
            if (track.type != TrackType.AUDIO) continue
            for (clip in track.clips) {
                val media = clip.media ?: continue
                if (!media.hasAudio || media.uri in skipUris || media.uri in found) continue
                if (clip.endInTimelineUs <= fromUs || clip.startInTimelineUs >= toUs) continue
                found[media.uri] = AudioSource(media.uri, media.durationUs)
            }
        }
        return found.values.toList()
    }
}
