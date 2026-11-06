package org.libreframe.app

import java.util.Collections

internal class TitleReview internal constructor(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val change: TitleChange,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val proof: TitleRenderProof?,
    diagnostics: List<String>,
    val canApply: Boolean,
    val receiptText: String,
    val alreadyAccepted: Boolean = false,
) {
    val diagnostics: List<String> = Collections.unmodifiableList(diagnostics.toList())
}
