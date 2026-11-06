package org.libreframe.app

import java.util.Collections
import java.util.Locale

internal class SequenceDuplicateReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val clipId: String,
    val duplicateClipId: String,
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
        requireStableId(duplicateClipId)
        require(clipId != duplicateClipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        require(!canApply || candidate != null && candidate.sequence.clips.zipWithNext().any {
            it.first.id == clipId && it.second.id == duplicateClipId
        })
        require(!canApply || alreadyAccepted || plan != null && frameIndex != null)
        require(!alreadyAccepted || canApply && plan == null && frameIndex == null)
        require(candidate == null || candidate.id == projectId)
        require(plan == null || plan.project == candidate && plan.projectRevision == Math.addExact(expectedRevision, 1))
        require(plan == null || frameIndex == requireSequenceDuplicateFrame(plan, duplicateClipId))
    }
}

internal fun requireSequenceDuplicateFrame(plan: SequenceRenderPlan, duplicateClipId: String): Int =
    (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == duplicateClipId }
        ?: throw IllegalArgumentException("DUPLICATE_FRAME_GRID: The candidate has no admitted output frame for the duplicate.")

internal fun sequenceDuplicateSummary(project: EditProject, duplicateClipId: String): String {
    val clips = project.sequence.clips
    val index = clips.indexOfFirst { it.id == duplicateClipId }
    require(index > 0)
    val duplicate = clips[index]
    fun seconds(us: Long) = String.format(Locale.ROOT, "%.1f s", us / 1_000_000.0)
    return "Duration: ${seconds(project.outputDurationUs - duplicate.durationUs)} before → " +
        "${seconds(project.outputDurationUs)} after\n" +
        "Resulting order (stable segment IDs):\n" +
        clips.mapIndexed { position, clip ->
            "${position + 1}. ${clip.id} · [${clip.projectStartUs}, ${clip.projectEndUs}) us"
        }.joinToString("\n") +
        "\nNew selected segment ${index + 1} of ${clips.size}: $duplicateClipId\n" +
        "Copied exactly: source range, speed, picture and sound. Shared original source; no new media or grant.\n" +
        "Not copied or moved: project-clock title, music and PNG layers. Following segments close sequentially with no gaps."
}
