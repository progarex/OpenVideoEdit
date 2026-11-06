package org.libreframe.app

import java.util.Collections

internal class SequenceAppendReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val source: ProjectSource,
    val clipId: String,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val frameIndex: Int?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
) {
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())

    init {
        requireStableId(projectId)
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null && candidate.sequence.clips.last().id == clipId &&
            candidate.sources.singleOrNull { it.id == source.id } == source)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceAppendFrame(plan, clipId))
    }
}

internal fun requireSequenceAppendFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("APPEND_FRAME_GRID: The incoming source has no admitted output frame.")

internal fun sequenceAppendSummary(project: EditProject, source: ProjectSource, clipId: String): String =
    "Incoming: ${source.displayName} · ${source.durationUs} us, whole [0, ${source.durationUs}) us\n" +
        "Resulting total: ${project.outputDurationUs} us · ${project.videoSources.size}/2 video sources · " +
        "${project.sequence.clips.size}/10 segments · 10,000,000 us project/whole-source limit\n" +
        "Append at ${project.sequence.clips.last().projectStartUs} us; new selected segment: $clipId\n" +
        "Normal speed, neutral picture, unmuted 0 dB. Existing clips, canvas, title, music and PNG timing unchanged. " +
        "Original media is protected. No trimming, downscaling, resampling, HDR conversion or missing-audio fill."
