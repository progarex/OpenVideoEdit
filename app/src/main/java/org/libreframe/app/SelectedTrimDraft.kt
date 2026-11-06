package org.libreframe.app

internal data class SelectedTrimDraft(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val rawStartText: String = (sourceStartUs / 1_000).toString(),
    val rawEndText: String = (sourceEndUs / 1_000).toString(),
    val rawEdited: Boolean = false,
    val submitted: Boolean = false,
) {
    fun sourceRange(): Pair<Long, Long> {
        fun endpoint(raw: String, exact: Long, name: String): Long {
            val ms = raw.toLongOrNull() ?: throw IllegalArgumentException("Enter a valid source $name in milliseconds.")
            return if (ms == exact / 1_000) exact else Math.multiplyExact(ms, 1_000L)
        }
        return endpoint(rawStartText, sourceStartUs, "start") to endpoint(rawEndText, sourceEndUs, "end")
    }

    fun matches(review: SequenceTrimReview): Boolean = projectId == review.projectId &&
        expectedRevision == review.expectedRevision && operationId == review.operationId && clipId == review.clipId &&
        runCatching { sourceRange() == (review.sourceStartUs to review.sourceEndUs) }.getOrDefault(false)

    fun isStale(edit: ProjectEditState): Boolean = projectId != edit.project.id ||
        expectedRevision != edit.revision || clipId != edit.selectedClipId

    fun withGesture(candidate: TrimRangeCandidate): SelectedTrimDraft {
        check(!submitted) { "A submitted trim must retry its unchanged range." }
        return copy(sourceStartUs = candidate.startUs, sourceEndUs = candidate.endUs,
            rawStartText = (candidate.startUs / 1_000).toString(), rawEndText = (candidate.endUs / 1_000).toString(),
            rawEdited = false)
    }
}

internal fun snapSelectedTrimCandidate(
    project: EditProject, sources: List<SequenceSourceSnapshot>, clipId: String, previousStartUs: Long, previousEndUs: Long,
    requested: TrimRangeCandidate, stepDirection: Long = 0, outputAudioChannels: Int = sources.first().audioChannels,
): TrimRangeCandidate {
    val clip = project.sequence.clips.single { it.id == clipId }
    val source = sources.single { it.sourceId == clip.sourceId }
    val previous = if (requested.endpoint == TrimEndpoint.START) previousStartUs else previousEndUs
    val desired = if (requested.endpoint == TrimEndpoint.START) requested.startUs else requested.endUs
    val boundaries = source.videoPresentationTimesUs + source.durationUs
    return boundaries.asSequence().filter {
        (stepDirection == 0L || if (stepDirection > 0) it > previous else it < previous) &&
            (if (requested.endpoint == TrimEndpoint.START) it < requested.endUs else it > requested.startUs)
    }.sortedBy { kotlin.math.abs(it - desired) }.map { boundary ->
        if (requested.endpoint == TrimEndpoint.START) requested.copy(startUs = boundary) else requested.copy(endUs = boundary)
    }.firstOrNull { candidate ->
        runCatching {
            val graph = if (candidate.startUs == clip.sourceStartUs && candidate.endUs == clip.sourceEndUs) project
                else trimClipProject(project, clipId, candidate.startUs, candidate.endUs)
            SequenceFrameSchedule(graph, sources)
            require(!graph.requiresPcmPreparation || outputAudioChannels == 0 || graph.outputDurationUs % 125L == 0L) {
                "AUDIO_CLOCK_PROFILE: Gesture endpoint must retain the existing qualified audio clock."
            }
        }.isSuccess
    } ?: requested.copy(startUs = previousStartUs, endUs = previousEndUs)
}
