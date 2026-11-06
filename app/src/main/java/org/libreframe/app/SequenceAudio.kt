package org.libreframe.app

import java.util.Collections

data class ClipAudio(val muted: Boolean = false, val gainMilliDb: Int = 0) {
    init { require(gainMilliDb in -60_000..12_000) { "Audio gain must be -60 to +12 dB." } }
}

data class MusicTrack(
    val id: String,
    val sourceId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val gainMilliDb: Int = 0,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
) {
    init {
        requireStableId(id); requireStableId(sourceId)
        require(sourceStartUs >= 0 && sourceEndUs > sourceStartUs) { "Music needs a nonempty end-exclusive source range." }
        require(projectStartUs >= 0 && projectStartUs <= Long.MAX_VALUE - durationUs) { "Music placement overflows." }
        require(gainMilliDb in -60_000..12_000) { "Music gain must be -60 to +12 dB." }
        require(fadeInUs >= 0 && fadeOutUs >= 0 && fadeInUs <= durationUs &&
            fadeOutUs <= durationUs - fadeInUs) { "Music fades overlap or exceed its duration." }
    }
    val durationUs: Long get() = sourceEndUs - sourceStartUs
    val projectEndUs: Long get() = projectStartUs + durationUs
    fun sourceTimeUs(projectTimeUs: Long): Long {
        require(projectTimeUs in projectStartUs until projectEndUs)
        return sourceStartUs + (projectTimeUs - projectStartUs)
    }
    fun projectTimeUs(sourceTimeUs: Long): Long {
        require(sourceTimeUs in sourceStartUs until sourceEndUs)
        return projectStartUs + (sourceTimeUs - sourceStartUs)
    }
}

sealed interface MusicEdit {
    data object Keep : MusicEdit
    data object Remove : MusicEdit
    data class Put(val source: ProjectSource, val track: MusicTrack) : MusicEdit
}

class AudioChange(
    clips: Map<String, ClipAudio> = emptyMap(),
    val music: MusicEdit = MusicEdit.Keep,
    val overlayAudio: ClipAudio? = null,
    val secondMusic: MusicEdit = MusicEdit.Keep,
) {
    val clips: Map<String, ClipAudio> = Collections.unmodifiableMap(LinkedHashMap(clips))
    override fun equals(other: Any?): Boolean = other is AudioChange && clips == other.clips && music == other.music &&
        overlayAudio == other.overlayAudio && secondMusic == other.secondMusic
    override fun hashCode(): Int = 31 * (31 * (31 * clips.hashCode() + music.hashCode()) +
        (overlayAudio?.hashCode() ?: 0)) + secondMusic.hashCode()
}

internal fun audioProject(before: EditProject, change: AudioChange): EditProject {
    val sequence = before.sequence
    require(change.clips.keys.all { id -> sequence.clips.any { it.id == id } }) { "Audio change references a missing video clip." }
    require(change.overlayAudio == null || sequence.videoOverlay != null) { "PiP audio requires an existing overlay." }
    val edits = listOf(change.music, change.secondMusic)
    val previousTracks = listOf(sequence.musicTrack, sequence.secondMusicTrack)
    require(edits.filterIsInstance<MusicEdit.Put>().groupBy { it.source.id }.values.all { puts ->
        puts.map { it.source }.distinct().size == 1
    }) { "Music slots supplied conflicting metadata for one source." }
    var sources = sequence.sources
    val tracks = edits.mapIndexed { slot, edit ->
        val previous = previousTracks[slot]
        when (edit) {
            MusicEdit.Keep -> previous
            MusicEdit.Remove -> null
            is MusicEdit.Put -> {
                require(edit.source.displayName.isNotBlank()) { "Music source needs a usable display name." }
                require(edit.track.sourceId == edit.source.id) { "Music source/track identities differ." }
                require(sequence.clips.none { it.sourceId == edit.source.id } &&
                    sequence.videoOverlay?.sourceId != edit.source.id) { "Music cannot replace a video source." }
                require(previous == null || previous.id == edit.track.id) { "Music replacement must retain its slot's track identity." }
                val existing = sequence.sources.singleOrNull { it.id == edit.source.id }
                require(existing == null || existing == edit.source ||
                    previous?.sourceId == existing.id && previousTracks.filterIndexed { index, _ -> index != slot }
                        .none { it?.sourceId == existing.id }) {
                    "Music cannot overwrite an unrelated or shared catalog source identity."
                }
                require(existing == null || previousTracks.any { it?.sourceId == existing.id }) {
                    "Music cannot take an unrelated catalog identity."
                }
                require(sources.none { it.uri == edit.source.uri && it.id != edit.source.id } &&
                    sequence.graphicAssets.none { it.uri == edit.source.uri || it.id == edit.source.id }) {
                    "Reuse the existing source identity for the same document; music cannot alias another media role."
                }
                val proposed = sources.singleOrNull { it.id == edit.source.id }
                require(existing != null || proposed == null || proposed == edit.source) {
                    "Music slots supplied conflicting metadata for one source."
                }
                sources = if (proposed == null) sources + edit.source
                    else sources.map { if (it.id == edit.source.id) edit.source else it }
                edit.track
            }
        }
    }
    val retained = sequence.clips.map { it.sourceId }.toSet() + listOfNotNull(sequence.videoOverlay?.sourceId) +
        tracks.filterNotNull().map { it.sourceId }
    val previousMusicSources = sequence.musicTracks.map { it.sourceId }.toSet()
    sources = sources.filterNot { it.id in previousMusicSources && it.id !in retained }
    return before.copy(sequence = EditSequence(sequence.id, sources,
        sequence.clips.map { it.copy(audio = change.clips[it.id] ?: it.audio) },
        sequence.canvas, sequence.staticTitle, tracks[0], sequence.graphicAssets, sequence.graphicOverlays,
        sequence.captionTrack, sequence.crossDissolve,
        sequence.videoOverlay?.let { it.copy(audio = change.overlayAudio ?: it.audio) }, tracks[1]))
}

internal fun validateAudioReplacement(before: EditProject, after: EditProject): Boolean {
    require(before.copy(sequence = after.sequence) == after &&
        before.sequence.id == after.sequence.id && before.sequence.canvas == after.sequence.canvas &&
        before.sequence.staticTitle == after.sequence.staticTitle &&
        before.sequence.captionTrack == after.sequence.captionTrack &&
        before.sequence.crossDissolve == after.sequence.crossDissolve &&
        before.sequence.videoOverlay == after.sequence.videoOverlay?.let {
            it.copy(audio = before.sequence.videoOverlay?.audio ?: it.audio)
        } &&
        before.sequence.graphicAssets == after.sequence.graphicAssets &&
        before.sequence.graphicOverlays == after.sequence.graphicOverlays &&
        before.sequence.clips.size == after.sequence.clips.size) { "Audio history changes unrelated project data." }
    before.sequence.clips.zip(after.sequence.clips).forEach { (a, b) ->
        require(b.copy(audio = a.audio) == a) { "Audio history changes video timing, identity or visuals." }
    }
    fun musicEdit(previous: MusicTrack?, track: MusicTrack?): MusicEdit {
        val source = track?.let { value -> after.sources.single { it.id == value.sourceId } }
        if (previous == track && (source == null || source in before.sources)) return MusicEdit.Keep
        return track?.let { MusicEdit.Put(requireNotNull(source), it) } ?: MusicEdit.Remove
    }
    require(audioProject(before, AudioChange(after.sequence.clips.associate { it.id to it.audio },
        musicEdit(before.sequence.musicTrack, after.sequence.musicTrack), after.sequence.videoOverlay?.audio,
        musicEdit(before.sequence.secondMusicTrack, after.sequence.secondMusicTrack))) == after) {
        "Audio history changes unrelated sources or music identity."
    }
    return before != after
}
