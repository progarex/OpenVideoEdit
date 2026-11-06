package org.libreframe.app

internal data class VideoOverlayDraft(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val nodeId: String,
    val sourceId: String,
    val requestId: String? = null,
    val sourceStartUs: Long = 0,
    val sourceEndUs: Long = 0,
    val projectStartUs: Long = 0,
    val centerX: Double = .75,
    val centerY: Double = .25,
    val sizeFraction: Double = .35,
    val opacity: Double = 1.0,
    val visible: Boolean = true,
    val rawStartText: String = (sourceStartUs / 1000).toString(),
    val rawEndText: String = (sourceEndUs / 1000).toString(),
    val rawEdited: Boolean = false,
    val removal: Boolean = false,
    val submitted: Boolean = false,
    val audio: ClipAudio = ClipAudio(muted = true),
    val rawAudioGainText: String = EditorAudioDraft.gainText(audio.gainMilliDb),
    val audioGainSelection: TitleSelectionState = TitleSelectionState(0, 0),
    val audioExactExpanded: Boolean = false,
) {
    fun change(source: ProjectSource?): VideoOverlayChange {
        fun endpoint(raw: String, exact: Long, name: String): Long {
            val ms = raw.toLongOrNull() ?: throw IllegalArgumentException("Enter a valid source $name in milliseconds.")
            return if (ms == exact / 1000) exact else Math.multiplyExact(ms, 1000L)
        }
        require(removal || !audioGainSelection.isComposing) { "Finish entering the PiP source gain before reviewing." }
        val sourceAudio = if (removal) audio else ClipAudio(audio.muted,
            runCatching { requireNotNull(EditorAudioDraft.gainDecimal(rawAudioGainText)).movePointRight(3).intValueExact() }
                .getOrElse { error("Enter a finite PiP source gain in dB with at most three decimal places.") })
        return VideoOverlayChange(if (removal) null else VideoOverlay(nodeId, sourceId,
            endpoint(rawStartText, sourceStartUs, "start"), endpoint(rawEndText, sourceEndUs, "end"),
            projectStartUs, centerX, centerY, sizeFraction, opacity, visible, sourceAudio), if (removal) null else source)
    }

    fun withRange(candidate: TrimRangeCandidate): VideoOverlayDraft {
        check(!submitted)
        return copy(sourceStartUs = candidate.startUs, sourceEndUs = candidate.endUs,
            rawStartText = (candidate.startUs / 1000).toString(), rawEndText = (candidate.endUs / 1000).toString(),
            rawEdited = false)
    }

    fun matches(review: VideoOverlayReview, source: ProjectSource?): Boolean = projectId == review.projectId &&
        expectedRevision == review.expectedRevision && operationId == review.operationId &&
        runCatching { change(source) == review.change }.getOrDefault(false)
}

internal fun snapVideoOverlayRange(
    candidate: TrimRangeCandidate, presentationTimesUs: List<Long>, durationUs: Long,
    previousStartUs: Long, previousEndUs: Long, direction: Long = 0,
): TrimRangeCandidate {
    val previous = if (candidate.endpoint == TrimEndpoint.START) previousStartUs else previousEndUs
    val desired = if (candidate.endpoint == TrimEndpoint.START) candidate.startUs else candidate.endUs
    val nearest = (presentationTimesUs + durationUs).asSequence().filter { boundary ->
        (direction == 0L || if (direction > 0) boundary > previous else boundary < previous) &&
            (if (candidate.endpoint == TrimEndpoint.START) boundary < candidate.endUs else boundary > candidate.startUs)
    }.minByOrNull { kotlin.math.abs(it - desired) }
    return if (nearest == null) candidate.copy(startUs = previousStartUs, endUs = previousEndUs)
        else if (candidate.endpoint == TrimEndpoint.START) candidate.copy(startUs = nearest)
        else candidate.copy(endUs = nearest)
}
