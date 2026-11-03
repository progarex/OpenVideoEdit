package org.libreframe.app

import java.util.Collections

internal class AudioReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val change: AudioChange,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val analysis: AudioMixAnalysis?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val canAudition: Boolean,
    val canExport: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
) {
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())
    init {
        requireStableId(projectId); require(operationId.isNotBlank()); require(expectedRevision >= 0)
        require(!canApply || candidate != null)
        require(!canAudition || candidate != null && plan != null && analysis != null &&
            !analysis.hasClipping && analysis.outputChannels > 0)
        require(!canExport || candidate != null && plan != null && analysis?.hasClipping != true)
    }
}
