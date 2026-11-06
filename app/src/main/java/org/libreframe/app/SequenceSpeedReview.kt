package org.libreframe.app

import java.util.Collections

internal class SequenceSpeedReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val speed: ClipSpeed,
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
        require(!canApply || candidate != null)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId &&
            candidate.sequence.clips.any { it.id == clipId && it.speed == speed })
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceSpeedFrame(plan, clipId))
    }
}

internal fun requireSequenceSpeedFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("SPEED_FRAME_GRID: The candidate has no admitted output frame for the selected segment.")
