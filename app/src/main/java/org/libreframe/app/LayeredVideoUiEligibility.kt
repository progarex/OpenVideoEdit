package org.libreframe.app

internal fun EditSequence.videoOverlayUiProfileError(): String? = when {
    clips.size !in 1..10 || clips.any { it.speed != ClipSpeed.NORMAL } ->
        "Video PiP requires one to ten NORMAL base clips. No speed or duration was changed."
    clips.map { it.sourceId }.distinct().size > 2 ->
        "Video PiP supports at most two base originals plus its independently timed video role."
    clips.groupBy { it.sourceId }.values.any { ranges ->
        ranges.zipWithNext().any { (left, right) -> left.sourceEndUs > right.sourceStartUs }
    } -> "Video PiP requires monotone base ranges per original. No source ranges were remapped."
    sources.size > 4 ->
        "The current capacity is four media originals plus three PNGs. A third video original plus two imported-audio originals exceeds it."
    canvas?.let { it.aspect != CanvasAspect.LANDSCAPE } == true ->
        "Video PiP needs an upright 16:9 720p30 canvas. No geometry conversion was applied."
    else -> null
}

internal fun ProjectEditState.hasTransitionEntry(): Boolean {
    val sequence = project.sequence
    if (sequence.crossDissolve != null) return true
    val index = sequence.clips.indexOfFirst { it.id == selectedClipId }
    val outgoing = sequence.clips.getOrNull(index) ?: return false
    val incoming = sequence.clips.getOrNull(index + 1) ?: return false
    return outgoing.sourceId != incoming.sourceId &&
        sequence.clips.all { it.speed == ClipSpeed.NORMAL } &&
        sequence.canvas?.let { it.aspect == CanvasAspect.LANDSCAPE } != false &&
        (sequence.videoOverlay == null || sequence.videoOverlayUiProfileError() == null)
}

internal fun EditProject.keepsSegmentEditorContext(contextProjectId: String?): Boolean =
    !supportsSingleClipWorkflow || id == contextProjectId
