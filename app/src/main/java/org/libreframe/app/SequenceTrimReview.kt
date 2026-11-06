package org.libreframe.app

import java.util.Collections
import java.util.Locale

internal class SequenceTrimReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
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
        require(!canApply || candidate?.sequence?.clips?.singleOrNull { it.id == clipId }?.let {
            it.sourceStartUs == sourceStartUs && it.sourceEndUs == sourceEndUs
        } == true)
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceTrimFrame(plan, clipId))
    }
}

internal fun requireSequenceTrimFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("TRIM_FRAME_GRID: The trimmed selected clip has no admitted output frame.")

internal fun sequenceTrimSummary(before: EditProject, candidate: EditProject, clipId: String): String {
    val clip = candidate.sequence.clips.single { it.id == clipId }
    fun seconds(us: Long) = String.format(Locale.ROOT, "%.1f s", us / 1_000_000.0)
    return "Duration: ${seconds(before.outputDurationUs)} before → ${seconds(candidate.outputDurationUs)} after\n" +
        "Selected source: ${seconds(clip.sourceStartUs)} → ${seconds(clip.sourceEndUs)} (end exclusive)\n" +
        "Selected output: ${seconds(clip.projectStartUs)} → ${seconds(clip.projectEndUs)} · " +
        "${seconds(clip.durationUs)} at ${clip.speed.numerator}/${clip.speed.denominator} speed\n" +
        "Same selected ID, original source, speed, picture and sound. Following segments move gap-free.\n" +
        "Project-clock title, music and PNG timing stay fixed; shortening rejects if they no longer fit."
}
