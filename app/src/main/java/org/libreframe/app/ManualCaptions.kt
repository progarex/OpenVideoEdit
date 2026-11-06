package org.libreframe.app

import java.util.Collections

data class CaptionCue(val id: String, val text: String, val startUs: Long, val endUs: Long) {
    init {
        requireStableId(id)
        require(text.isNotBlank()) { "A manual caption needs user-written, nonblank text." }
        require(text.length <= MAX_TEXT_UNITS) { "A caption exceeds 256 UTF-16 units. Text was not shortened." }
        requireCaptionUtf16(text)
        require(startUs >= 0 && endUs > startUs) { "A caption needs a positive end-exclusive project-microsecond interval." }
    }

    fun asTitle(style: CaptionStyle): StaticTitle = StaticTitle(
        id, text, startUs, endUs, style.fontSize, style.bold, style.rgb, style.alignment, style.box,
    )

    companion object { const val MAX_TEXT_UNITS = 256 }
}

data class CaptionStyle(
    val fontSize: Double = .06,
    val bold: Boolean = false,
    val rgb: Int = 0xffffff,
    val alignment: TitleAlignment = TitleAlignment.CENTER,
    val box: TitleBox = TitleBox(.10, .70, .80, .20),
) {
    init {
        require(fontSize.isFinite() && fontSize in .02.. .12) { "Caption font size must be .02–.12 of canvas height." }
        require(rgb in 0..0xffffff) { "Caption color must be opaque 24-bit sRGB." }
        require(box == box.canonical()) { "Caption coordinates must use canonical zero." }
    }
}

/** One immutable shared-style ledger, ordered on the project clock rather than on any clip. */
class CaptionTrack(val id: String, cues: List<CaptionCue>, val style: CaptionStyle = CaptionStyle()) {
    val cues: List<CaptionCue> = Collections.unmodifiableList(cues.sortedBy { it.startUs })

    init {
        requireStableId(id)
        require(this.cues.size in 1..MAX_CUES) { "A manual caption track needs 1–32 cues; remove the track when all cues are deleted." }
        require(this.cues.sumOf { it.text.length } <= MAX_TEXT_UNITS) { "Manual captions exceed 4096 total UTF-16 units. Text was not shortened." }
        require(this.cues.map { it.id }.distinct().size == this.cues.size) { "Duplicate caption cue identity." }
        require(this.cues.none { it.id == id }) { "Caption track and cue identities must be distinct." }
        this.cues.zipWithNext().forEach { (left, right) ->
            require(left.endUs <= right.startUs) { "Manual captions overlap. Review cue intervals; no timing was changed." }
        }
    }

    fun activeAt(projectUs: Long): CaptionCue? = cues.firstOrNull { projectUs >= it.startUs && projectUs < it.endUs }

    override fun equals(other: Any?): Boolean =
        other is CaptionTrack && id == other.id && cues == other.cues && style == other.style

    override fun hashCode(): Int = 31 * (31 * id.hashCode() + cues.hashCode()) + style.hashCode()
    override fun toString(): String = "CaptionTrack(id=$id, cues=$cues, style=$style)"

    companion object {
        const val MAX_CUES = 32
        const val MAX_TEXT_UNITS = 4096
    }
}

data class CaptionChange(val track: CaptionTrack?, val adoptCanvas: CanvasVisual? = null)

internal fun captionProject(before: EditProject, change: CaptionChange): EditProject {
    val sequence = before.sequence
    require(change.track == null || sequence.captionTrack == null || change.track.id == sequence.captionTrack.id) {
        "Editing manual captions must retain the track's stable identity."
    }
    val canvas = if (change.track == null) {
        require(change.adoptCanvas == null) { "Removing captions cannot adopt or replace the canvas." }
        sequence.canvas
    } else if (sequence.canvas == null) {
        requireNotNull(change.adoptCanvas) { "Review and explicitly adopt the landscape canvas before adding captions." }.also {
            require(it == CanvasVisual()) { "Legacy caption adoption must explicitly use the default landscape canvas." }
        }
    } else {
        require(change.adoptCanvas == null || change.adoptCanvas == sequence.canvas) {
            "Caption edits cannot replace the accepted canvas."
        }
        sequence.canvas
    }
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, sequence.clips, canvas, sequence.staticTitle, sequence.musicTrack,
        sequence.graphicAssets, sequence.graphicOverlays, change.track, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack,
    ))
}

internal fun requireCaptionIntervals(track: CaptionTrack, durationUs: Long) {
    track.cues.forEachIndexed { index, cue ->
        require(cue.endUs <= durationUs) {
            "Caption ${index + 1} exceeds the proposed sequence duration. Review or remove it first; project-clock timing was not clamped."
        }
        // The admitted rounded 30-fps clock repeats 0, 33333, 66667 every 100000 us.
        val remainder = cue.startUs % 100_000
        val untilFrame = when {
            remainder == 0L -> 0L
            remainder <= 33_333 -> 33_333 - remainder
            remainder <= 66_667 -> 66_667 - remainder
            else -> 100_000 - remainder
        }
        require(untilFrame < cue.endUs - cue.startUs) {
            "Caption ${index + 1} contains no admitted 30-fps output frame. Choose a visible project interval; no timing was changed."
        }
    }
}

private fun requireCaptionUtf16(text: String) {
    var index = 0
    while (index < text.length) {
        val value = text[index]
        if (Character.isHighSurrogate(value)) {
            require(index + 1 < text.length && Character.isLowSurrogate(text[index + 1])) {
                "Caption text contains an incomplete UTF-16 surrogate pair. The raw proposal was not saved."
            }
            index += 2
        } else {
            require(!Character.isLowSurrogate(value)) { "Caption text contains an unmatched UTF-16 surrogate. The raw proposal was not saved." }
            index++
        }
    }
}
