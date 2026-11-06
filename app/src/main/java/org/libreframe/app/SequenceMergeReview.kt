package org.libreframe.app

import java.util.Collections
import java.util.Locale

internal class SequenceMergeReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val rightClipId: String,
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
        requireStableId(rightClipId)
        require(clipId != rightClipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null && candidate.sequence.clips.any { it.id == clipId } &&
            candidate.sequence.clips.none { it.id == rightClipId })
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceMergeFrame(plan, clipId))
    }
}

internal fun requireSequenceMergeFrame(plan: SequenceRenderPlan, clipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == clipId }
        ?: throw IllegalArgumentException("MERGE_FRAME_GRID: The candidate has no admitted output frame for the merged left segment.")

internal fun sequenceMergeSummary(project: EditProject, clipId: String, rightClipId: String): String {
    val index = project.sequence.clips.indexOfFirst { it.id == clipId }
    require(index >= 0 && project.sequence.clips.none { it.id == rightClipId })
    val merged = project.sequence.clips[index]
    val seconds = String.format(Locale.ROOT, "%.1f s", project.outputDurationUs / 1_000_000.0)
    return "Duration: $seconds before → $seconds after\n" +
        "Retained selected segment ${index + 1} of ${project.sequence.clips.size}: $clipId\n" +
        "Removed next segment ID: $rightClipId\n" +
        "Merged original range: [${merged.sourceStartUs}, ${merged.sourceEndUs}) us\n" +
        "Resulting order (stable segment IDs):\n" +
        project.sequence.clips.mapIndexed { position, clip ->
            "${position + 1}. ${clip.id} · [${clip.projectStartUs}, ${clip.projectEndUs}) us"
        }.joinToString("\n") +
        "\nSame original source, contiguous ranges, 1× speed and identical picture/sound only. " +
        "Left identity and settings retained. All other segment starts, total duration, source catalog, " +
        "project-clock title, music and PNG layers stay unchanged. No media file is joined or changed."
}
