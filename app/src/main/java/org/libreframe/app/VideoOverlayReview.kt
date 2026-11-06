package org.libreframe.app

import java.util.Collections

internal fun videoOverlayAudioReceipt(audio: ClipAudio): String {
    val gain = java.math.BigDecimal.valueOf(audio.gainMilliDb.toLong(), 3).stripTrailingZeros().toPlainString()
    return if (audio.muted) "PiP source sound is muted; retained gain $gain dB."
        else "PiP source sound is enabled at $gain dB."
}

internal class VideoOverlayReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val change: VideoOverlayChange,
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
        require(operationId.isNotBlank() && expectedRevision >= 0) { "VIDEO_OVERLAY_REVIEW_IDENTITY: Invalid operation or revision." }
        require(!canApply || candidate != null) { "VIDEO_OVERLAY_REVIEW_CANDIDATE: An applicable review requires its complete candidate." }
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null) {
            "VIDEO_OVERLAY_REVIEW_PROOF: An unaccepted applicable review requires a plan and frame."
        }
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null) {
            "VIDEO_OVERLAY_REVIEW_RECEIPT: An accepted retry must not carry a fresh media plan or frame."
        }
        require(candidate == null || candidate.id == projectId && candidate.sequence.videoOverlay == change.overlay) {
            "VIDEO_OVERLAY_REVIEW_NODE: The complete candidate does not match the project or proposed PiP."
        }
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1)) {
            "VIDEO_OVERLAY_REVIEW_PLAN: The media plan does not match the complete candidate and next revision."
        }
        require(plan == null || frameIndex != null && frameIndex in 0 until plan.schedule.frameCount) {
            "VIDEO_OVERLAY_REVIEW_FRAME: The review frame is outside the admitted media plan."
        }
        require(plan == null || ((plan.videoOverlayProof != null || plan.layeredVideoProof != null) == (change.overlay != null) &&
            (plan.videoOverlayProof?.node ?: plan.layeredVideoProof?.node) == change.overlay)) {
            "VIDEO_OVERLAY_REVIEW_VIDEO_PROOF: The typed native proof and proposed PiP disagree."
        }
    }
}
