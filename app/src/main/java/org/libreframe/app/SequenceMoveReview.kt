package org.libreframe.app

import java.util.Collections

internal class SequenceMoveReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val targetIndex: Int,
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
        require(!canApply || candidate != null && targetIndex in candidate.sequence.clips.indices &&
            candidate.sequence.clips[targetIndex].id == clipId)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceMoveFrame(plan, clipId))
    }
}

internal fun requireSequenceMoveFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("MOVE_FRAME_GRID: The candidate has no admitted output frame for the moved segment.")

internal fun sequenceMoveSummary(project: EditProject, clipId: String): String {
    val clips = project.sequence.clips
    val selected = clips.indexOfFirst { it.id == clipId }
    require(selected >= 0)
    val clip = clips[selected]
    return "Resulting order (stable segment IDs):\n" +
        clips.mapIndexed { index, item ->
            "${index + 1}. ${item.id} · [${item.projectStartUs}, ${item.projectEndUs}) us"
        }.joinToString("\n") +
        "\nSelected segment ${selected + 1} of ${clips.size}: ${clip.id} · " +
        "[${clip.projectStartUs}, ${clip.projectEndUs}) us\nComplete duration: ${project.outputDurationUs} us"
}
