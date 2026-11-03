package org.libreframe.app

import java.util.Collections

internal class SequenceSplitReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String?,
    val rightClipId: String,
    val projectSplitUs: Long,
    val sourceSplitUs: Long?,
    val frameIndex: Int?,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
) {
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())

    init {
        requireStableId(projectId)
        requireStableId(rightClipId)
        clipId?.let(::requireStableId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null && clipId != null && sourceSplitUs != null)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
    }
}

internal fun requireSequenceSplitFrame(
    plan: SequenceRenderPlan, action: EditAction.SplitClip, sourceSplitUs: Long,
): Int {
    val index = (0 until plan.schedule.frameCount).firstOrNull {
        plan.schedule.frame(it).projectTimeUs == action.projectTimeUs
    } ?: throw IllegalArgumentException("SPLIT_FRAME_GRID: Choose an exact scheduled global CFR30 frame; split microseconds were not rounded.")
    val frame = plan.schedule.frame(index)
    require(frame.clipId == action.rightClipId && frame.sourceTimeUs == sourceSplitUs) {
        "SPLIT_FRAME_GRID: The scheduled frame does not map to the exact reviewed source cut."
    }
    return index
}
