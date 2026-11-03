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

class AudioChange(clips: Map<String, ClipAudio> = emptyMap(), val music: MusicEdit = MusicEdit.Keep) {
    val clips: Map<String, ClipAudio> = Collections.unmodifiableMap(LinkedHashMap(clips))
    override fun equals(other: Any?): Boolean = other is AudioChange && clips == other.clips && music == other.music
    override fun hashCode(): Int = 31 * clips.hashCode() + music.hashCode()
}

internal fun audioProject(before: EditProject, change: AudioChange): EditProject {
    val sequence = before.sequence
    require(change.clips.keys.all { id -> sequence.clips.any { it.id == id } }) { "Audio change references a missing video clip." }
    var sources = sequence.sources
    val music = when (val edit = change.music) {
        MusicEdit.Keep -> sequence.musicTrack
        MusicEdit.Remove -> {
            sources = sources.filterNot { it.id == sequence.musicTrack?.sourceId }
            null
        }
        is MusicEdit.Put -> {
            require(edit.source.displayName.isNotBlank()) { "Music source needs a usable display name." }
            require(edit.track.sourceId == edit.source.id) { "Music source/track identities differ." }
            require(sequence.clips.none { it.sourceId == edit.source.id }) { "Music cannot replace a video source." }
            sequence.musicTrack?.let {
                require(it.id == edit.track.id) { "Music replacement must retain its track identity." }
                require(it.sourceId == edit.source.id || sources.none { source -> source.id == edit.source.id }) {
                    "Music replacement cannot reuse an unrelated catalog source identity."
                }
            }
            require(sequence.musicTrack != null || sources.none { it.id == edit.source.id }) {
                "New music cannot reuse an existing catalog identity."
            }
            sources = if (sequence.musicTrack == null) sources + edit.source
                else sources.map { if (it.id == sequence.musicTrack.sourceId) edit.source else it }
            edit.track
        }

    }
    return before.copy(sequence = EditSequence(sequence.id, sources,
        sequence.clips.map { it.copy(audio = change.clips[it.id] ?: it.audio) },
        sequence.canvas, sequence.staticTitle, music))
}

internal fun validateAudioReplacement(before: EditProject, after: EditProject): Boolean {
    require(before.copy(sequence = after.sequence) == after &&
        before.sequence.id == after.sequence.id && before.sequence.canvas == after.sequence.canvas &&
        before.sequence.staticTitle == after.sequence.staticTitle &&
        before.sequence.clips.size == after.sequence.clips.size) { "Audio history changes unrelated project data." }
    before.sequence.clips.zip(after.sequence.clips).forEach { (a, b) ->
        require(b.copy(audio = a.audio) == a) { "Audio history changes video timing, identity or visuals." }
    }
    val musicEdit = after.sequence.musicTrack?.let { track ->
        MusicEdit.Put(after.sources.single { it.id == track.sourceId }, track)
    } ?: MusicEdit.Remove
    require(audioProject(before, AudioChange(after.sequence.clips.associate { it.id to it.audio }, musicEdit)) == after) {
        "Audio history changes unrelated sources or music identity."
    }
    return before != after
}
