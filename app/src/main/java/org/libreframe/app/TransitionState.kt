package org.libreframe.app

data class CrossDissolveTransition(
    val id: String,
    val outgoingClipId: String,
    val incomingClipId: String,
    val durationFrames: Int = 6,
) {
    init {
        requireStableId(id)
        requireStableId(outgoingClipId)
        requireStableId(incomingClipId)
        require(outgoingClipId != incomingClipId) { "TRANSITION_IDENTITY: A dissolve requires two distinct segments." }
        require(durationFrames == 6) { "TRANSITION_DURATION: Only the fixed six-frame (0.2 s) dissolve is supported; no duration was adjusted." }
    }
}

data class TransitionChange(val transition: CrossDissolveTransition?)

internal class TransitionHandleBoundsException(
    val outgoingTailUs: Long,
    val incomingHeadUs: Long,
    val outgoingOwnUs: Long,
    val incomingOwnUs: Long,
) : IllegalArgumentException(
    (if (minOf(outgoingOwnUs, incomingOwnUs) < TRANSITION_HANDLE_US) "TRANSITION_WINDOW: " else "TRANSITION_HANDLES: ") +
        "Fixed six-frame (0.2 s) dissolve requires 100000 µs inside each neighbor, after the outgoing trim and before the incoming trim. " +
        "Available outgoingTailUs=$outgoingTailUs, incomingHeadUs=$incomingHeadUs, " +
        "outgoingOwnUs=$outgoingOwnUs, incomingOwnUs=$incomingOwnUs; " +
        "metadata maximumCenteredDurationUs=${2 * minOf(outgoingTailUs, incomingHeadUs, outgoingOwnUs, incomingOwnUs)}. " +
        "Actual frame availability still requires source-PTS review. No trim or duration was changed; remove the transition before changing its handles.",
)

internal fun requireTransition(sequence: EditSequence) {
    val transition = sequence.crossDissolve ?: return
    require(sequence.clips.all { it.speed == ClipSpeed.NORMAL }) {
        "TRANSITION_SPEED: Remove the transition before changing speed; this profile requires every segment at 1×."
    }
    require(sequence.canvas == null || sequence.canvas.aspect == CanvasAspect.LANDSCAPE) {
        "TRANSITION_CANVAS: The dissolve requires the accepted landscape 1280×720 canvas; no canvas was replaced."
    }
    val index = sequence.clips.indexOfFirst { it.id == transition.outgoingClipId }
    require(index >= 0 && sequence.clips.getOrNull(index + 1)?.id == transition.incomingClipId) {
        "TRANSITION_ADJACENCY: Remove the transition before an edit changes its two adjacent segment identities."
    }
    val outgoing = sequence.clips[index]
    val incoming = sequence.clips[index + 1]
    require(outgoing.sourceId != incoming.sourceId) {
        "TRANSITION_SOURCE: The dissolve requires distinct video source identities."
    }
    val outgoingSource = sequence.sources.single { it.id == outgoing.sourceId }
    val outgoingTailUs = outgoingSource.durationUs - outgoing.sourceEndUs
    if (minOf(outgoingTailUs, incoming.sourceStartUs, outgoing.durationUs, incoming.durationUs) < TRANSITION_HANDLE_US) {
        throw TransitionHandleBoundsException(outgoingTailUs, incoming.sourceStartUs, outgoing.durationUs, incoming.durationUs)
    }
}

internal fun transitionProject(before: EditProject, change: TransitionChange): EditProject {
    val sequence = before.sequence
    require(change.transition == null || sequence.crossDissolve == null ||
        sequence.crossDissolve.id == change.transition.id) {
        "TRANSITION_IDENTITY: Editing the dissolve must retain its stable identity; remove it before adding another."
    }
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
        sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, change.transition, sequence.videoOverlay, sequence.secondMusicTrack,
    ))
}

private const val TRANSITION_HANDLE_US = 100_000L
