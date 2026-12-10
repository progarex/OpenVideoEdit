package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionRules

/** Explicitly confirmed trim of missing source handles and transition insertion, as one reversible edit. */
class PrepareAndSetTransition(val transition: Transition) : EditCommand {
    override val label: String get() = "Trim handles and add transition"

    override fun apply(project: Project): EditOutcome {
        if (transition.durationUs !in TransitionRules.MIN_DURATION_US..TransitionRules.MAX_DURATION_US) {
            return invalid("Transition duration must be between 0.1 and 2 seconds.")
        }
        val left = project.clip(transition.leftClipId) ?: return rejected(Rejection.ClipNotFound(transition.leftClipId))
        val right = project.clip(transition.rightClipId) ?: return rejected(Rejection.ClipNotFound(transition.rightClipId))
        val source = left.media ?: return invalid("Choose two adjacent main-track videos.")
        if (left.speed != 1f || right.speed != 1f) return invalid("Set both transition clips to normal speed (1x) first.")
        val before = transition.durationUs / 2
        val after = transition.durationUs - before
        val leftTrim = (after - (source.durationUs - left.sourceOutUs)).coerceAtLeast(0L)
        val rightTrim = (before - right.sourceInUs).coerceAtLeast(0L)
        val commands = buildList {
            if (leftTrim > 0L) add(TrimClip(left.id, TrimEdge.END, left.sourceOutUs - leftTrim))
            if (rightTrim > 0L) add(TrimClip(right.id, TrimEdge.START, right.sourceInUs + rightTrim))
            add(SetTransition(transition))
        }
        return CompositeCommand(label, commands).apply(project)
    }
}
