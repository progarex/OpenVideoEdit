package org.libreframe.app

import java.util.UUID

/** Pure whole-ledger proposals; the runtime supplies its Unicode grapheme boundary check. */
internal object ManualCaptionCueOperations {
    fun split(
        track: CaptionTrack,
        selectedId: String?,
        selectionStart: Int,
        selectionEnd: Int,
        splitUs: Long,
        durationUs: Long,
        isGraphemeBoundary: (String, Int) -> Boolean,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): CaptionTrack {
        requireCaptionIntervals(track, durationUs)
        val index = track.cues.indexOfFirst { it.id == selectedId }
        require(index >= 0) { "Select a manual cue before splitting." }
        val cue = track.cues[index]
        require(selectionStart == selectionEnd) { "Collapse the text selection to one cursor before splitting." }
        require(selectionStart in 1 until cue.text.length) { "Place the cursor inside the cue text, not at either end." }
        require(isGraphemeBoundary(cue.text, selectionStart)) {
            "The cursor is inside a Unicode grapheme. Place it between complete characters before splitting."
        }
        require(splitUs > cue.startUs && splitUs < cue.endUs) {
            "Split project time must be strictly inside the selected cue's Start and End."
        }
        require(track.cues.size < CaptionTrack.MAX_CUES) { "Splitting would exceed 32 manual cues." }
        val left = cue.copy(text = cue.text.substring(0, selectionStart), endUs = splitUs)
        val right = cue.copy(text = cue.text.substring(selectionStart), startUs = splitUs)
        // Validate both frame spans and all text limits before allocating the new identity.
        val validated = CaptionTrack(track.id, track.cues.toMutableList().apply { set(index, left) }, track.style)
        requireCaptionIntervals(validated, durationUs)
        requireCaptionIntervals(CaptionTrack(track.id, listOf(right), track.style), durationUs)
        return CaptionTrack(track.id, track.cues.toMutableList().apply {
            set(index, left)
            add(index + 1, right.copy(id = newId()))
        }, track.style)
    }

    fun mergeWithNext(track: CaptionTrack, selectedId: String?, durationUs: Long): CaptionTrack {
        requireCaptionIntervals(track, durationUs)
        val index = track.cues.indexOfFirst { it.id == selectedId }
        require(index >= 0) { "Select a manual cue before merging." }
        require(index < track.cues.lastIndex) { "The last chronological cue has no next cue to merge." }
        val left = track.cues[index]
        val right = track.cues[index + 1]
        require(left.endUs == right.startUs) {
            "Merge requires touching cues: selected End must equal next Start. Gaps and overlaps are not filled."
        }
        val merged = left.copy(text = left.text + "\n" + right.text, endUs = right.endUs)
        return CaptionTrack(track.id, track.cues.toMutableList().apply {
            set(index, merged)
            removeAt(index + 1)
        }, track.style).also { requireCaptionIntervals(it, durationUs) }
    }
}
