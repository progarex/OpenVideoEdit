package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionRules

/** Adds or explicitly replaces the transition at this seam without changing timeline placement. */
class SetTransition(val transition: Transition) : EditCommand {
    override val label: String get() = "Set transition"

    override fun apply(project: Project): EditOutcome {
        val main = project.tracks.firstOrNull { it.isMain }
        if (main?.locked == true) return rejected(Rejection.TrackLocked(main.displayName))
        if (project.transitions.any {
                it.id == transition.id &&
                    (it.leftClipId != transition.leftClipId || it.rightClipId != transition.rightClipId)
            }
        ) {
            return invalid("That transition id is already used at another seam.")
        }
        val index = project.transitions.indexOfFirst {
            it.leftClipId == transition.leftClipId && it.rightClipId == transition.rightClipId
        }
        val transitions = project.transitions.toMutableList()
        if (index < 0) transitions.add(transition) else transitions[index] = transition
        val candidate = project.copy(transitions = transitions)
        TransitionRules.validate(candidate)?.let { return invalid(it) }
        return applied(candidate)
    }
}

class RemoveTransition(val transitionId: String) : EditCommand {
    override val label: String get() = "Remove transition"

    override fun apply(project: Project): EditOutcome {
        if (project.transitions.none { it.id == transitionId }) return invalid("That transition no longer exists.")
        val main = project.tracks.firstOrNull { it.isMain }
        if (main?.locked == true) return rejected(Rejection.TrackLocked(main.displayName))
        val candidate = project.copy(transitions = project.transitions.filterNot { it.id == transitionId })
        TransitionRules.validate(candidate)?.let { return invalid(it) }
        return applied(candidate)
    }
}
