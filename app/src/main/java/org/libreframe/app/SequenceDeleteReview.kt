package org.libreframe.app

import java.util.Collections

internal class SequenceDeleteReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val frameIndex: Int?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
    val selectedClipId: String? = null,
) {
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())

    init {
        requireStableId(projectId)
        requireStableId(clipId)
        selectedClipId?.let(::requireStableId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null && selectedClipId != null)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId && candidate.sequence.clips.none { it.id == clipId })
        require(selectedClipId == null || candidate?.sequence?.clips?.any { it.id == selectedClipId } == true)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceDeleteFrame(plan, requireNotNull(selectedClipId)))
    }
}

internal fun requireSequenceDeleteFrame(plan: SequenceRenderPlan, selectedClipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == selectedClipId }
        ?: throw IllegalArgumentException("DELETE_FRAME_GRID: The candidate has no admitted output frame for the resulting selected segment.")
