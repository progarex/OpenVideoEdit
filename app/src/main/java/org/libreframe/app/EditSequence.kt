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

data class SequenceClip(
    val id: String,
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val visual: ClipVisual = ClipVisual(),
    val audio: ClipAudio = ClipAudio(),
) {
    init {
        requireStableId(id)
        requireStableId(sourceId)
        require(sourceStartUs >= 0 && sourceEndUs > sourceStartUs) { "Invalid end-exclusive source range." }
        require(projectStartUs >= 0 && projectStartUs <= Long.MAX_VALUE - durationUs) {
            "Project range is negative or overflows microseconds."
        }
    }

    val durationUs: Long get() = sourceEndUs - sourceStartUs
    val projectEndUs: Long get() = projectStartUs + durationUs

    fun sourceTimeUs(projectTimeUs: Long): Long {
        require(projectTimeUs >= projectStartUs && projectTimeUs < projectEndUs) { "Time is outside the clip's project range." }
        return sourceStartUs + (projectTimeUs - projectStartUs)
    }

    fun projectTimeUs(sourceTimeUs: Long): Long {
        require(sourceTimeUs >= sourceStartUs && sourceTimeUs < sourceEndUs) { "Time is outside the clip's source range." }
        return projectStartUs + (sourceTimeUs - sourceStartUs)
    }
}

class EditSequence(
    val id: String, sources: List<ProjectSource>, clips: List<SequenceClip>,
    val canvas: CanvasVisual? = null,
    val staticTitle: StaticTitle? = null,
    val musicTrack: MusicTrack? = null,
) {
    val sources: List<ProjectSource> = Collections.unmodifiableList(sources.toList())
    val clips: List<SequenceClip> = Collections.unmodifiableList(clips.toList())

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
                "The title interval exceeds the proposed sequence duration. Review or remove the title before trimming or relinking; its timing was not clamped."
            }
        }
        musicTrack?.let {
            val source = requireNotNull(byId[it.sourceId]) { "Music references a missing catalog source." }
            require(this.clips.none { clip -> clip.sourceId == it.sourceId }) { "Music and video source roles must be disjoint." }
            require(it.sourceEndUs <= source.durationUs) { "Music range exceeds its source duration." }
            require(it.projectEndUs <= nextStartUs) {
                "Music exceeds the proposed sequence duration. Review or remove music first; no timing was clamped."
            }
            SequenceAudioClock.requireFades(it)
        }
    }

    val durationUs: Long get() = clips.last().projectEndUs

    override fun equals(other: Any?): Boolean =
        other is EditSequence && id == other.id && sources == other.sources && clips == other.clips &&
            canvas == other.canvas && staticTitle == other.staticTitle && musicTrack == other.musicTrack

    override fun hashCode(): Int = 31 * (31 * (31 * (31 * id.hashCode() + sources.hashCode()) + clips.hashCode()) +
        (canvas?.hashCode() ?: 0)) + (staticTitle?.hashCode() ?: 0) + 31 * (musicTrack?.hashCode() ?: 0)

    override fun toString(): String = "EditSequence(id=$id, sources=$sources, clips=$clips, canvas=$canvas, staticTitle=$staticTitle, musicTrack=$musicTrack)"
}

internal fun requireStableId(id: String) {
    require(UUID.fromString(id).toString() == id) { "Invalid stable identity." }
}

internal fun legacyNodeId(projectId: String, role: String): String =
    UUID.nameUUIDFromBytes("$projectId:$role".toByteArray(Charsets.UTF_8)).toString()
