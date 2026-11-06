package org.libreframe.app

import android.os.Bundle
import java.math.BigDecimal
import java.util.Locale

internal enum class AudioNumber { SOURCE_GAIN, START, END, PLACEMENT, MUSIC_GAIN, FADE_IN, FADE_OUT }

/** Raw editor input is separate from the accepted graph and the parent-owned SAF selection. */
internal data class EditorAudioDraft(
    val token: EditorWidgetToken,
    val muted: Boolean,
    val numbers: Map<AudioNumber, String>,
    val musicSource: ProjectSource? = null,
    val trackId: String? = null,
    val removeMusic: Boolean = false,
    val generation: Long = 0,
    val exactExpanded: Boolean = false,
    val focusedField: String? = null,
    val selections: Map<AudioNumber, TitleSelectionState> = emptyMap(),
    val musicSlot: Int = 0,
) {
    init { require(musicSlot in 0..1) { "Select imported audio lane 1 or 2." } }
    val isComposing: Boolean get() = selections.values.any { it.isComposing }
    val hasMusic: Boolean get() = musicSource != null && trackId != null && !removeMusic

    fun change(musicOnly: Boolean = false): AudioChange {
        if (removeMusic) return if (musicSlot == 0) AudioChange(music = MusicEdit.Remove)
            else AudioChange(secondMusic = MusicEdit.Remove)
        fun time(field: AudioNumber): Long = numbers.getValue(field).toLongOrNull()
            ?: error("Enter exact ${field.name.lowercase()} in microseconds.")
        fun gain(field: AudioNumber): Int = runCatching {
            requireNotNull(gainDecimal(numbers.getValue(field))).movePointRight(3).intValueExact()
        }.getOrElse { error("Enter a finite gain in dB with at most three decimal places.") }
        val music = when {
            hasMusic -> {
                val source = requireNotNull(musicSource)
                val track = MusicTrack(requireNotNull(trackId), source.id,
                    time(AudioNumber.START), time(AudioNumber.END), time(AudioNumber.PLACEMENT),
                    gain(AudioNumber.MUSIC_GAIN), time(AudioNumber.FADE_IN), time(AudioNumber.FADE_OUT))
                require(track.sourceEndUs <= source.durationUs) {
                    "Music source End exceeds the selected source duration. Retained times were not clamped."
                }
                MusicEdit.Put(source, track)
            }
            else -> MusicEdit.Keep
        }
        return AudioChange(if (musicOnly) emptyMap() else mapOf(
            requireNotNull(token.selectedClipId) { "Select a source clip." } to
                ClipAudio(muted, gain(AudioNumber.SOURCE_GAIN))),
            music = if (musicSlot == 0) music else MusicEdit.Keep,
            secondMusic = if (musicSlot == 1) music else MusicEdit.Keep)
    }

    fun sameContent(other: EditorAudioDraft): Boolean =
        token == other.token && muted == other.muted && numbers == other.numbers &&
            musicSource == other.musicSource && trackId == other.trackId && removeMusic == other.removeMusic &&
            musicSlot == other.musicSlot

    fun withMusic(source: ProjectSource, id: String, projectDurationUs: Long): EditorAudioDraft {
        val initial = musicSource == null || trackId == null
        return copy(musicSource = source, trackId = id, removeMusic = false,
            generation = generation + 1,
            numbers = if (!initial) numbers else numbers + mapOf(
                AudioNumber.START to "0", AudioNumber.END to minOf(source.durationUs, projectDurationUs).toString(),
                AudioNumber.PLACEMENT to "0", AudioNumber.MUSIC_GAIN to "0",
                AudioNumber.FADE_IN to "0", AudioNumber.FADE_OUT to "0",
            ))
    }

    fun toBundle(): Bundle = Bundle().apply {
        putString("project", token.projectId)
        putLong("revision", token.revision)
        putString("clip", token.selectedClipId)
        putBoolean("muted", muted)
        numbers.forEach { (key, value) -> putString(key.name, value) }
        selections.forEach { (key, value) ->
            putIntArray("selection_${key.name}", intArrayOf(value.start, value.end, value.composingStart, value.composingEnd))
        }
        musicSource?.let {
            putString("sourceId", it.id)
            putString("uri", it.uri)
            putString("name", it.displayName)
            putLong("duration", it.durationUs)
        }
        putString("track", trackId)
        putBoolean("remove", removeMusic)
        putLong("generation", generation)
        putBoolean("exact", exactExpanded)
        putString("focus", focusedField)
        putInt("musicSlot", musicSlot)
    }

    companion object {
        const val NUMBER_UNITS = 64
        const val PARCEL_BYTES = 16 * 1024
        private val gainPattern = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")

        fun gainText(milliDb: Int): String = BigDecimal.valueOf(milliDb.toLong(), 3).stripTrailingZeros().toPlainString()
        fun gainDecimal(text: String): BigDecimal? =
            if (text.length <= NUMBER_UNITS && gainPattern.matches(text)) text.toBigDecimalOrNull() else null

        fun from(token: EditorWidgetToken, project: EditProject, musicSlot: Int = 0): EditorAudioDraft {
            val clip = project.sequence.clips.single { it.id == token.selectedClipId }
            require(musicSlot in 0..1)
            val music = if (musicSlot == 0) project.sequence.musicTrack else project.sequence.secondMusicTrack
            return EditorAudioDraft(token, clip.audio.muted, mapOf(
                AudioNumber.SOURCE_GAIN to gainText(clip.audio.gainMilliDb),
                AudioNumber.START to (music?.sourceStartUs ?: 0L).toString(),
                AudioNumber.END to (music?.sourceEndUs ?: project.sequence.durationUs).toString(),
                AudioNumber.PLACEMENT to (music?.projectStartUs ?: 0L).toString(),
                AudioNumber.MUSIC_GAIN to gainText(music?.gainMilliDb ?: 0),
                AudioNumber.FADE_IN to (music?.fadeInUs ?: 0L).toString(),
                AudioNumber.FADE_OUT to (music?.fadeOutUs ?: 0L).toString(),
            ), music?.let { node -> project.sources.single { it.id == node.sourceId } }, music?.id, musicSlot = musicSlot)
        }

        @Suppress("DEPRECATION")
        fun restore(bundle: Bundle, current: EditorWidgetToken): EditorAudioDraft {
            require(!bundle.containsKey("musicSlot") || bundle.get("musicSlot") is Int) {
                "Recovered imported audio lane is malformed."
            }
            val numbers = AudioNumber.values().associateWith { key ->
                requireNotNull(bundle.getString(key.name)).also { require(it.length <= NUMBER_UNITS) }
            }
            val source = bundle.getString("sourceId")?.let {
                ProjectSource(it, requireNotNull(bundle.getString("uri")), requireNotNull(bundle.getString("name")),
                    bundle.getLong("duration"))
            }
            return EditorAudioDraft(current.copy(
                projectId = requireNotNull(bundle.getString("project")), revision = bundle.getLong("revision"),
                selectedClipId = bundle.getString("clip"),
            ), bundle.getBoolean("muted"), numbers, source, bundle.getString("track"), bundle.getBoolean("remove"),
                bundle.getLong("generation"), bundle.getBoolean("exact"), bundle.getString("focus"),
                AudioNumber.values().mapNotNull { field ->
                    bundle.getIntArray("selection_${field.name}")?.takeIf { it.size == 4 }?.let {
                        field to TitleSelectionState(it[0], it[1], it[2], it[3]).withText(numbers.getValue(field)).selection
                    }
                }.toMap(), bundle.getInt("musicSlot", 0))
        }
    }
}

internal data class AudioEditorUiState(
    val token: EditorWidgetToken,
    val project: EditProject,
    val draft: EditorAudioDraft? = null,
    val saveState: EditorWidgetSaveState = EditorWidgetSaveState.SAVED,
    val enabled: Boolean = true,
    val message: String? = null,
    val receipt: String? = null,
    val analysisSummary: String? = null,
    val canApply: Boolean = false,
    val canListen: Boolean = false,
    val auditionPlaying: Boolean = false,
    val auditionMessage: String? = null,
    val pendingMusic: Boolean = false,
    val pendingMusicMessage: String? = null,
    val sourceDescription: String? = null,
    val reconciliationOnly: Boolean = false,
    val musicSlot: Int = 0,
)

internal object EditorAudioPeakDisplay {
    fun summary(peak: AudioChannelPeak): String {
        val db = if (peak.peakLinear > 0) String.format(Locale.ROOT, "%.1f dBFS",
            20 * kotlin.math.log10(peak.peakLinear)) else "silence"
        return "Channel ${peak.channel + 1}: $db at ${EditorTimeDisplay.tenths(peak.peakProjectUs).toPlainString()} s; " +
            "${peak.overrangeSamples} clipping samples" + peak.firstOverrangeProjectUs?.let {
                ", first at ${EditorTimeDisplay.tenths(it).toPlainString()} s"
            }.orEmpty()
    }

    fun exact(peak: AudioChannelPeak): String =
        "Channel ${peak.channel + 1}: linear peak ${peak.peakLinear} at ${peak.peakProjectUs} µs; " +
            "${peak.overrangeSamples} overrange samples" +
            peak.firstOverrangeProjectUs?.let { ", first at $it µs" }.orEmpty()
}
