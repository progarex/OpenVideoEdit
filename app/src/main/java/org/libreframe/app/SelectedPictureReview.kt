package org.libreframe.app

import java.util.Collections

internal class SelectedPictureReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    visual: ClipVisual,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val frameIndex: Int?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
    val adoptDefaultCanvas: Boolean = false,
) {
    val visual: ClipVisual = visual.canonical()
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())
    val nativeSourceUnavailable: Boolean get() = diagnostics.any { it.startsWith("PICTURE_RENDER_UNAVAILABLE:") }

    init {
        requireStableId(projectId)
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId &&
            candidate.sequence.clips.any { it.id == clipId && it.visual == this.visual })
        require(!adoptDefaultCanvas || candidate == null || candidate.sequence.canvas == CanvasVisual())
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSelectedPictureFrame(plan, clipId))
    }
}

internal fun requireSelectedPictureFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("PICTURE_FRAME_GRID: The candidate has no admitted output frame for the selected segment.")
