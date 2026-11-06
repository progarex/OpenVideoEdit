package org.libreframe.app

import java.util.Collections
import java.util.UUID

data class ProjectSource(
    val id: String,
    val uri: String,
    val displayName: String,
    val durationUs: Long,
) {
    init {
        requireStableId(id)
        require(uri.isNotBlank()) { "Source URI must not be blank." }
        require(durationUs > 0) { "Source duration must be positive." }
    }
}

enum class ClipSpeed(val numerator: Int, val denominator: Int) {
    HALF(1, 2), NORMAL(1, 1), DOUBLE(2, 1);

    fun outputDurationUs(sourceDurationUs: Long): Long {
        require(sourceDurationUs > 0) { "Source duration must be positive." }
        require(sourceDurationUs % numerator == 0L) {
            "SPEED_DURATION: The speed would require a fractional microsecond; source bounds were not rounded."
        }
        val divided = sourceDurationUs / numerator
        require(divided <= Long.MAX_VALUE / denominator) { "SPEED_DURATION: Output duration overflows microseconds." }
        return divided * denominator
    }

    internal fun sourceOffsetUs(projectOffsetUs: Long): Long =
        scaleFloor(projectOffsetUs, numerator, denominator)

    internal fun projectOffsetUs(sourceOffsetUs: Long): Long =
        scaleFloor(sourceOffsetUs, denominator, numerator)

    private fun scaleFloor(value: Long, multiplier: Int, divisor: Int): Long {
        require(value >= 0)
        val whole = value / divisor
        require(whole <= Long.MAX_VALUE / multiplier) { "Speed mapping overflows microseconds." }
        val scaled = whole * multiplier
        val remainder = value % divisor * multiplier / divisor
        require(scaled <= Long.MAX_VALUE - remainder) { "Speed mapping overflows microseconds." }
        return scaled + remainder
    }
}

data class SequenceClip(
    val id: String,
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val visual: ClipVisual = ClipVisual(),
    val audio: ClipAudio = ClipAudio(),
    val speed: ClipSpeed = ClipSpeed.NORMAL,
) {
    init {
        requireStableId(id)
        requireStableId(sourceId)
        require(sourceStartUs >= 0 && sourceEndUs > sourceStartUs) { "Invalid end-exclusive source range." }
        require(projectStartUs >= 0 && projectStartUs <= Long.MAX_VALUE - durationUs) {
            "Project range is negative or overflows microseconds."
        }
    }

    val sourceDurationUs: Long get() = sourceEndUs - sourceStartUs
    val durationUs: Long get() = speed.outputDurationUs(sourceDurationUs)
    val projectEndUs: Long get() = projectStartUs + durationUs

    /** Sampling floors fractional microseconds; structural cuts must use [exactSourceTimeUs]. */
    fun sourceTimeUs(projectTimeUs: Long): Long {
        require(projectTimeUs >= projectStartUs && projectTimeUs < projectEndUs) { "Time is outside the clip's project range." }
        return sourceStartUs + speed.sourceOffsetUs(projectTimeUs - projectStartUs)
    }

    fun exactSourceTimeUs(projectTimeUs: Long): Long {
        val mapped = sourceTimeUs(projectTimeUs)
        require((projectTimeUs - projectStartUs) % speed.denominator == 0L) {
            "SPEED_SPLIT: The cut maps to a fractional source microsecond; no source boundary was rounded."
        }
        return mapped
    }

    fun projectTimeUs(sourceTimeUs: Long): Long {
        require(sourceTimeUs >= sourceStartUs && sourceTimeUs < sourceEndUs) { "Time is outside the clip's source range." }
        return projectStartUs + speed.projectOffsetUs(sourceTimeUs - sourceStartUs)
    }
}

class EditSequence(
    val id: String, sources: List<ProjectSource>, clips: List<SequenceClip>,
    val canvas: CanvasVisual? = null,
    val staticTitle: StaticTitle? = null,
    val musicTrack: MusicTrack? = null,
    graphicAssets: List<GraphicAsset> = emptyList(),
    graphicOverlays: List<GraphicOverlay> = emptyList(),
    val captionTrack: CaptionTrack? = null,
    val crossDissolve: CrossDissolveTransition? = null,
    val videoOverlay: VideoOverlay? = null,
    val secondMusicTrack: MusicTrack? = null,
) {
    val sources: List<ProjectSource> = Collections.unmodifiableList(sources.toList())
    val clips: List<SequenceClip> = Collections.unmodifiableList(clips.toList())
    val graphicAssets: List<GraphicAsset> = Collections.unmodifiableList(graphicAssets.toList())
    val graphicOverlays: List<GraphicOverlay> = Collections.unmodifiableList(graphicOverlays.toList())
    val musicTracks: List<MusicTrack> get() = listOfNotNull(musicTrack, secondMusicTrack)

    init {
        requireStableId(id)
        require(this.sources.isNotEmpty() && this.clips.isNotEmpty()) { "A sequence needs sources and clips." }
        require(this.clips.all { it.visual == it.visual.canonical() }) { "Visual graph values must use canonical zero; submit through VisualChange." }
        require(canvas != null || this.clips.all { it.visual == ClipVisual() }) {
            "Clip visuals require an explicit canvas; legacy COPY cannot discard visual edits."
        }
        require(this.sources.map { it.id }.distinct().size == this.sources.size) { "Duplicate source identity." }
        require(this.clips.map { it.id }.distinct().size == this.clips.size) { "Duplicate clip identity." }
        val byId = this.sources.associateBy { it.id }
        var nextStartUs = 0L
        this.clips.forEach { clip ->
            val source = requireNotNull(byId[clip.sourceId]) { "Clip references a missing source." }
            require(clip.sourceEndUs <= source.durationUs) { "Clip range exceeds its source duration." }
            require(clip.projectStartUs == nextStartUs) {
                "Only ordered contiguous sequences are supported. Gaps and overlaps need a separate policy."
            }
            nextStartUs = clip.projectEndUs
        }
        staticTitle?.let {
            require(canvas != null) { "A title requires an explicitly reviewed canvas." }
            require(it == it.canonical()) { "Title values must use canonical zero." }
            require(it.endUs <= nextStartUs) {
                "The title interval exceeds the proposed sequence duration. Review or remove the title before trimming, relinking or changing speed; its timing was not clamped."
            }
        }
        captionTrack?.let {
            require(canvas != null) { "Manual captions require an explicitly reviewed canvas." }
            requireCaptionIntervals(it, nextStartUs)
        }
        require(musicTracks.map { it.id }.distinct().size == musicTracks.size) { "Music slots require distinct track identities." }
        musicTracks.forEach {
            val source = requireNotNull(byId[it.sourceId]) { "Music references a missing catalog source." }
            require(this.clips.none { clip -> clip.sourceId == it.sourceId }) { "Music and video source roles must be disjoint." }
            require(videoOverlay?.sourceId != it.sourceId) { "Music and PiP source roles must be disjoint." }
            require(it.sourceEndUs <= source.durationUs) { "Music range exceeds its source duration." }
            require(it.projectEndUs <= nextStartUs) {
                "Music exceeds the proposed sequence duration. Review or remove music first; no timing was clamped."
            }
            SequenceAudioClock.requireFades(it)
        }
        requireGraphicCatalog(this.graphicAssets, this.graphicOverlays)
        require(this.graphicAssets.none { asset -> this.sources.any { it.id == asset.id } }) {
            "Graphic and video/music source identities must be disjoint."
        }
        require(this.graphicOverlays.all { it.endUs <= nextStartUs }) {
            "A graphic exceeds the proposed sequence duration. Review or remove it first; project-clock timing was not clamped."
        }
        requireTransition(this)
        requireVideoOverlay(this)
    }

    val durationUs: Long get() = clips.last().projectEndUs

    override fun equals(other: Any?): Boolean =
        other is EditSequence && id == other.id && sources == other.sources && clips == other.clips &&
            canvas == other.canvas && staticTitle == other.staticTitle && musicTrack == other.musicTrack &&
            graphicAssets == other.graphicAssets && graphicOverlays == other.graphicOverlays &&
            captionTrack == other.captionTrack && crossDissolve == other.crossDissolve && videoOverlay == other.videoOverlay &&
            secondMusicTrack == other.secondMusicTrack

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + sources.hashCode()
        result = 31 * result + clips.hashCode()
        result = 31 * result + (canvas?.hashCode() ?: 0)
        result = 31 * result + (staticTitle?.hashCode() ?: 0)
        result = 31 * result + (musicTrack?.hashCode() ?: 0)
        result = 31 * result + graphicAssets.hashCode()
        result = 31 * result + graphicOverlays.hashCode()
        result = 31 * result + (captionTrack?.hashCode() ?: 0)
        result = 31 * result + (crossDissolve?.hashCode() ?: 0)
        result = 31 * result + (videoOverlay?.hashCode() ?: 0)
        return if (secondMusicTrack == null) result else 31 * result + secondMusicTrack.hashCode()
    }

    override fun toString(): String = "EditSequence(id=$id, sources=$sources, clips=$clips, canvas=$canvas, staticTitle=$staticTitle, musicTrack=$musicTrack, graphicAssets=$graphicAssets, graphicOverlays=$graphicOverlays, captionTrack=$captionTrack, crossDissolve=$crossDissolve, videoOverlay=$videoOverlay, secondMusicTrack=$secondMusicTrack)"
}

internal fun requireStableId(id: String) {
    require(UUID.fromString(id).toString() == id) { "Invalid stable identity." }
}

internal fun legacyNodeId(projectId: String, role: String): String =
    UUID.nameUUIDFromBytes("$projectId:$role".toByteArray(Charsets.UTF_8)).toString()
