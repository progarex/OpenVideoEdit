package org.libreframe.app.studio.presentation

import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.model.TransitionType
import java.math.BigDecimal

internal data class TransitionSeam(val left: Clip, val right: Clip, val transition: Transition?) {
    val timeUs: Long get() = left.endInTimelineUs
    val label: String get() = "${left.label.ifBlank { "Video" }} to ${right.label.ifBlank { "Video" }}"
}

internal fun transitionSeams(project: Project): List<TransitionSeam> {
    val transitions = project.transitions.associateBy { it.leftClipId to it.rightClipId }
    return project.tracks.firstOrNull { it.type == TrackType.VIDEO }?.clips
        ?.sortedBy { it.startInTimelineUs }?.zipWithNext { left, right ->
            TransitionSeam(left, right, transitions[left.id to right.id])
        }.orEmpty()
}

internal fun transitionSeamFor(project: Project, selectedId: String?): TransitionSeam? {
    val seams = transitionSeams(project)
    return seams.firstOrNull { it.left.id == selectedId } ?: seams.lastOrNull { it.right.id == selectedId }
}

internal fun TransitionType.displayLabel(): String = when (this) {
    TransitionType.CROSS_DISSOLVE -> "Cross-dissolve"
    TransitionType.WIPE_LEFT -> "Wipe left"
    TransitionType.SLIDE_LEFT -> "Slide left"
    TransitionType.DIP_BLACK -> "Fade through black"
    TransitionType.DIP_WHITE -> "Fade through white"
    TransitionType.ZOOM_IN -> "Zoom in"
    TransitionType.SPIN -> "Spin"
    TransitionType.BLUR_DISSOLVE -> "Blur dissolve"
    TransitionType.IRIS -> "Circle reveal"
    TransitionType.PIXEL_DISSOLVE -> "Pixel dissolve"
    TransitionType.DIAGONAL_WIPE -> "Diagonal wipe"
    TransitionType.VENETIAN_BLINDS -> "Venetian blinds"
}

internal fun transitionSeconds(us: Long): String =
    BigDecimal.valueOf(us, 6).stripTrailingZeros().toPlainString()

internal fun parseTransitionSeconds(text: String): Long? = try {
    text.trim().toBigDecimalOrNull()?.movePointRight(6)?.longValueExact()
} catch (_: ArithmeticException) {
    null
}

internal fun transitionDraftError(project: Project, seam: TransitionSeam, type: TransitionType, durationUs: Long?): String? {
    if (durationUs == null) return "Enter seconds with up to six decimal places."
    val usedIds = project.transitions.mapTo(HashSet()) { it.id }
    var draftId = "transition-draft"
    while (draftId in usedIds) draftId += "-"
    val candidate = Transition(
        seam.transition?.id ?: draftId,
        seam.left.id,
        seam.right.id,
        type,
        durationUs,
    )
    return TransitionRules.validate(
        project.copy(transitions = project.transitions.filterNot { it.id == seam.transition?.id } + candidate),
    )
}
