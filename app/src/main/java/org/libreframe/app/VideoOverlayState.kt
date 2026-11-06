package org.libreframe.app

/** One normal-speed video role, timed independently on the project clock. */
data class VideoOverlay(
    val id: String,
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val centerX: Double = .75,
    val centerY: Double = .25,
    val sizeFraction: Double = .35,
    val opacity: Double = 1.0,
    val visible: Boolean = true,
    val audio: ClipAudio = ClipAudio(muted = true),
) {
    init {
        requireStableId(id)
        requireStableId(sourceId)
        require(id != sourceId) { "VIDEO_OVERLAY_IDENTITY: Node and source identities must differ." }
        require(sourceStartUs >= 0 && sourceEndUs > sourceStartUs) { "VIDEO_OVERLAY_RANGE: Invalid end-exclusive source interval." }
        require(projectStartUs >= 0 && projectStartUs <= Long.MAX_VALUE - durationUs) {
            "VIDEO_OVERLAY_RANGE: Project interval overflows microseconds."
        }
        require(durationUs >= 33_333L) { "VIDEO_OVERLAY_FRAME_GRID: The overlay requires at least one 30 fps output frame; native PTS review is still required." }
        require(centerX.isFinite() && centerY.isFinite() && centerX in 0.0..1.0 && centerY in 0.0..1.0 &&
            sizeFraction.isFinite() && sizeFraction in .1.. .75 && opacity.isFinite() && opacity in 0.0..1.0) {
            "VIDEO_OVERLAY_GEOMETRY: Position, size or opacity is outside the supported bounds."
        }
        val half = sizeFraction / 2
        require(centerX - half >= 0 && centerX + half <= 1 && centerY - half >= 0 && centerY + half <= 1) {
            "VIDEO_OVERLAY_GEOMETRY: The entire overlay box must fit the canvas; no value was clamped."
        }
    }

    val durationUs: Long get() = sourceEndUs - sourceStartUs
    val projectEndUs: Long get() = projectStartUs + durationUs

    fun sourceTimeUs(projectTimeUs: Long): Long {
        require(projectTimeUs >= projectStartUs && projectTimeUs < projectEndUs) { "Time is outside the overlay interval." }
        return sourceStartUs + (projectTimeUs - projectStartUs)
    }
}

data class VideoOverlayChange(val overlay: VideoOverlay?, val source: ProjectSource? = null)

internal fun requireVideoOverlay(sequence: EditSequence) {
    val overlay = sequence.videoOverlay ?: return
    require(sequence.clips.size in 1..10 && sequence.clips.all { it.speed == ClipSpeed.NORMAL } &&
        sequence.clips.map { it.sourceId }.distinct().size <= 2) {
        "VIDEO_OVERLAY_BASE: PiP requires one to ten normal-speed base clips from at most two base video sources."
    }
    sequence.clips.groupBy { it.sourceId }.values.forEach { clips ->
        require(clips.zipWithNext().all { (left, right) -> left.sourceEndUs <= right.sourceStartUs }) {
            "VIDEO_OVERLAY_BASE_ORDER: Base ranges must be monotone per source; no ranges were remapped."
        }
    }
    require(sequence.sources.size <= 4) {
        "VIDEO_OVERLAY_SOURCE_CAP: The unchanged catalog permits at most four media sources; a third original plus two imported-audio sources is not supported."
    }
    require(sequence.canvas == null || sequence.canvas.aspect == CanvasAspect.LANDSCAPE) {
        "VIDEO_OVERLAY_CANVAS: PiP requires the landscape 1280×720 canvas."
    }
    val source = requireNotNull(sequence.sources.singleOrNull { it.id == overlay.sourceId }) {
        "VIDEO_OVERLAY_SOURCE: The overlay source is missing."
    }
    require(overlay.sourceEndUs <= source.durationUs && overlay.projectEndUs <= sequence.durationUs) {
        "VIDEO_OVERLAY_RANGE: Overlay exceeds its source or project; remove or review PiP first."
    }
    require(sequence.musicTracks.none { it.sourceId == overlay.sourceId } &&
        sequence.clips.none { it.id == overlay.id } && sequence.sources.none { it.id == overlay.id } &&
        sequence.graphicAssets.none { it.id == overlay.id } && sequence.graphicOverlays.none { it.id == overlay.id } &&
        sequence.staticTitle?.id != overlay.id && sequence.captionTrack?.id != overlay.id) {
        "VIDEO_OVERLAY_IDENTITY: Video, music and graph node roles conflict."
    }
}

internal fun videoOverlayProject(before: EditProject, change: VideoOverlayChange): EditProject {
    val old = before.sequence
    require(change.overlay != null || change.source == null) { "VIDEO_OVERLAY_SOURCE: Removal cannot add a source." }
    require(change.overlay == null || old.videoOverlay == null || old.videoOverlay.id == change.overlay.id) {
        "VIDEO_OVERLAY_IDENTITY: Retain the existing overlay identity; remove it before adding another."
    }
    var sources = old.sources
    change.source?.let { source ->
        require(source.id == change.overlay?.sourceId) { "VIDEO_OVERLAY_SOURCE: Metadata belongs to another overlay source." }
        val existing = sources.singleOrNull { it.id == source.id }
        require(sources.none { it.uri == source.uri && it.id != source.id } &&
            old.graphicAssets.none { it.uri == source.uri || it.id == source.id }) {
            "VIDEO_OVERLAY_SOURCE: Reuse the existing video source identity for the same document; PiP cannot alias another media role."
        }
        require(existing == null || existing == source ||
            old.videoOverlay?.sourceId == source.id && old.clips.none { it.sourceId == source.id } &&
            old.musicTracks.none { it.sourceId == source.id }) {
            "VIDEO_OVERLAY_SOURCE: Replacing PiP cannot change a shared base/music source."
        }
        sources = if (existing == null) sources + source else sources.map { if (it.id == source.id) source else it }
    }
    old.videoOverlay?.sourceId?.let { previous ->
        if (previous != change.overlay?.sourceId && old.clips.none { it.sourceId == previous } &&
            old.musicTracks.none { it.sourceId == previous }) sources = sources.filterNot { it.id == previous }
    }
    return before.copy(sequence = EditSequence(old.id, sources, old.clips, old.canvas, old.staticTitle, old.musicTrack,
        old.graphicAssets, old.graphicOverlays, old.captionTrack, old.crossDissolve, change.overlay, old.secondMusicTrack))
}
