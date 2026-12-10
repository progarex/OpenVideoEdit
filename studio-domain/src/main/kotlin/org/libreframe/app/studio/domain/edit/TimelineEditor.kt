package org.libreframe.app.studio.domain.edit

import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TransitionRules

/**
 * Owns the current [Project] and its undo/redo history. Synchronous and single-threaded: call it from one
 * coroutine/thread (the ViewModel's main dispatcher).
 *
 * Responsibilities:
 *  - run commands and record (command, before, after) snapshots;
 *  - coalesce consecutive commands that share a [EditCommand.mergeKey] into one undo step;
 *  - enforce the 60:00 cap for EVERY command: an edit that makes the project longer than the cap AND longer than it
 *    was before is rejected (shrinking edits are always allowed, so over-cap legacy drafts can be repaired).
 */
class TimelineEditor(
    initial: Project,
    private val maxDepth: Int = StudioLimits.DEFAULT_UNDO_DEPTH,
) {
    private class Entry(val label: String, val mergeKey: String?, val before: Project, val after: Project)

    private val undoStack = ArrayList<Entry>()
    private val redoStack = ArrayList<Entry>()

    var project: Project = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoLabel: String? get() = undoStack.lastOrNull()?.label
    val redoLabel: String? get() = redoStack.lastOrNull()?.label

    fun execute(command: EditCommand): EditOutcome {
        val before = project
        val outcome = command.apply(before)
        if (outcome !is EditOutcome.Applied) return outcome
        val after = outcome.project
        TransitionRules.validate(after)?.let {
            return invalid("$it Remove the transition first, then try this edit.")
        }
        if (after == before) return outcome

        val newTotal = after.totalDurationUs
        if (newTotal > StudioLimits.MAX_PROJECT_DURATION_US && newTotal > before.totalDurationUs) {
            return EditOutcome.Rejected(Rejection.DurationCapExceeded(attemptedUs = newTotal, currentUs = before.totalDurationUs))
        }

        val key = command.mergeKey
        val last = undoStack.lastOrNull()
        if (key != null && last != null && last.mergeKey == key) {
            undoStack.removeAt(undoStack.lastIndex)
            if (after != last.before) undoStack.add(Entry(command.label, key, last.before, after))
        } else {
            undoStack.add(Entry(command.label, key, before, after))
            while (undoStack.size > maxDepth) undoStack.removeAt(0)
        }
        redoStack.clear()
        project = after
        return outcome
    }

    fun undo(): Boolean {
        val entry = undoStack.removeLastOrNull() ?: return false
        redoStack.add(entry)
        project = entry.before
        return true
    }

    fun redo(): Boolean {
        val entry = redoStack.removeLastOrNull() ?: return false
        undoStack.add(entry)
        project = entry.after
        return true
    }

    /** Replaces the document (draft restore, new project) and forgets the history. */
    fun reset(project: Project) {
        undoStack.clear()
        redoStack.clear()
        this.project = project
    }
}
