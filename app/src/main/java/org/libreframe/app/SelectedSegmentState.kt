package org.libreframe.app

internal data class SelectedSegmentPresentation(
    val projectRevision: Long,
    val frameIndex: Int,
    val projectTimeUs: Long,
    val clipId: String,
    val sourceTimeUs: Long,
)

internal data class SelectedSegmentUiState(
    val edit: ProjectEditState,
    val plan: SequenceRenderPlan? = null,
    val frameIndex: Int = 0,
    val presented: SelectedSegmentPresentation? = null,
    val pending: PendingSegmentSplit? = null,
    val rawTime: String = pending?.rawProjectTimeUs.orEmpty(),
    val review: SequenceSplitReview? = null,
    val reviewedFrameShown: Boolean = false,
    val busy: Boolean = false,
    val staging: Boolean = false,
    val externallyBusy: Boolean = false,
    val message: String? = null,
    val mediaError: String? = null,
    val pendingSpeed: PendingSegmentSpeed? = null,
    val speedReview: SequenceSpeedReview? = null,
) {
    val selectedClip: SequenceClip? get() = edit.project.sequence.clips.firstOrNull { it.id == edit.selectedClipId }
    val canNavigate: Boolean get() = !busy && !staging && !externallyBusy
    val canEditRaw: Boolean get() = !busy && !externallyBusy && pendingSpeed == null && review?.alreadyAccepted != true &&
        (pending == null || pending.expectedRevision == edit.revision && pending.selectedClipId == edit.selectedClipId)
    val canStep: Boolean get() = canNavigate && pending == null && pendingSpeed == null && plan != null
    val canChooseSpeed: Boolean get() = canNavigate && pending == null && pendingSpeed == null && selectedClip != null
    val canSplitShownFrame: Boolean get() {
        val clip = selectedClip ?: return false
        val frame = presented ?: return false
        val schedule = plan?.schedule ?: return false
        return canStep && edit.project.sequence.clips.size < 10 &&
            frame.projectRevision == edit.revision && frame.clipId == clip.id &&
            frame.projectTimeUs > clip.projectStartUs && frame.projectTimeUs < clip.projectEndUs &&
            frame.frameIndex in 0 until schedule.frameCount && schedule.frame(frame.frameIndex).let {
                it.clipId == frame.clipId && it.projectTimeUs == frame.projectTimeUs &&
                    it.sourceTimeUs == frame.sourceTimeUs
            }
    }
    val canApply: Boolean get() = canNavigate && (
        pending != null && review?.let { it.canApply && (it.alreadyAccepted || reviewedFrameShown) } == true ||
        pendingSpeed != null && speedReview?.let { it.canApply && (it.alreadyAccepted || reviewedFrameShown) } == true)
    val hasPendingEdit: Boolean get() = pending != null || pendingSpeed != null
    val canOpenTransition: Boolean get() = canNavigate && !hasPendingEdit && edit.hasTransitionEntry()
    val canOpenVideoOverlay: Boolean get() = canNavigate && !hasPendingEdit &&
        (edit.project.sequence.videoOverlay != null || edit.project.sequence.videoOverlayUiProfileError() == null)
    val canExport: Boolean get() = canNavigate && !hasPendingEdit && plan != null &&
        plan.audioMixProof?.analysis?.hasClipping != true
}
