package org.libreframe.app

import java.util.Collections

internal enum class EditKind { SPLIT, TRIM, RELINK, VISUAL, TITLE, AUDIO }

internal sealed interface EditAction {
    data class SelectClip(val clipId: String) : EditAction
    data class SplitClip(val clipId: String, val projectTimeUs: Long, val rightClipId: String) : EditAction
    data class ReplaceProject(val project: EditProject, val kind: EditKind) : EditAction
    data class SetVisuals(val change: VisualChange) : EditAction
    data class SetTitle(val change: TitleChange) : EditAction
    data class SetAudio(val change: AudioChange) : EditAction
    data object Undo : EditAction
    data object Redo : EditAction
    data object ResetHistory : EditAction
}

internal data class EditReceipt(
    val operationId: String,
    val expectedRevision: Long,
    val action: EditAction,
)

internal data class EditHistoryEntry(
    val operationId: String,
    val kind: EditKind,
    val before: EditProject,
    val after: EditProject,
    val beforeSelection: String?,
    val afterSelection: String?,
)

internal class ProjectEditState(
    val project: EditProject,
    val revision: Long = 0,
    history: List<EditHistoryEntry> = emptyList(),
    val cursor: Int = history.size,
    val selectedClipId: String? = project.sequence.clips.first().id,
    val lastOperation: EditReceipt? = null,
) {
    val history: List<EditHistoryEntry> = Collections.unmodifiableList(history.toList())

    init {
        require(revision >= 0) { "Edit revision must not be negative." }
        require(this.history.size <= EditCommands.MAX_HISTORY_ENTRIES) { HISTORY_LIMIT_MESSAGE }
        require(cursor in 0..this.history.size) { "History cursor is outside the retained history." }
        require(revision >= 2L * this.history.size - cursor) {
            "Edit revision precedes its retained history and undo cursor."
        }
        requireSelection(project, selectedClipId)
        require(this.history.map { it.operationId }.distinct().size == this.history.size) {
            "History contains a reused operation identity."
        }
        var lastSplitIndex = -1
        this.history.forEachIndexed { index, entry ->
            requireOperationId(entry.operationId)
            requireSelection(entry.before, entry.beforeSelection)
            requireSelection(entry.after, entry.afterSelection)
            when (entry.kind) {
                EditKind.SPLIT -> {
                    val splitIndex = validateSplit(entry.before, entry.after)
                    if (index == this.history.lastIndex) lastSplitIndex = splitIndex
                    require(entry.afterSelection == entry.after.sequence.clips[splitIndex + 1].id) {
                        "Split history must select the right clip."
                    }
                }
                EditKind.TRIM, EditKind.RELINK -> {
                    require(validateReplacement(entry.before, entry.after, entry.kind)) {
                        "History contains a no-op replacement."
                    }
                    require(entry.beforeSelection == entry.afterSelection) { "Replacement history changes selection." }
                }
                EditKind.VISUAL -> {
                    require(validateVisualReplacement(entry.before, entry.after)) { "Visual history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Visual history changes selection." }
                }
                EditKind.TITLE -> {
                    require(validateTitleReplacement(entry.before, entry.after)) { "Title history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Title history changes selection." }
                }
                EditKind.AUDIO -> {
                    require(validateAudioReplacement(entry.before, entry.after)) { "Audio history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Audio history changes selection." }
                }
            }
            if (index > 0) {
                val previous = this.history[index - 1]
                require(previous.after == entry.before) {
                    "History graph chain is incoherent."
                }
            }
        }
        if (this.history.isNotEmpty()) {
            val expectedProject = if (cursor == 0) this.history.first().before else this.history[cursor - 1].after
            require(project == expectedProject) {
                "Current graph does not match the history cursor."
            }
        }
        lastOperation?.let { receipt ->
            requireOperationId(receipt.operationId)
            require(receipt.expectedRevision >= 0 && receipt.expectedRevision < Long.MAX_VALUE &&
                receipt.expectedRevision + 1 == revision) { "Receipt does not describe the current revision." }
            validateReceipt(this, receipt, lastSplitIndex)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ProjectEditState && project == other.project && revision == other.revision &&
            history == other.history && cursor == other.cursor && selectedClipId == other.selectedClipId &&
            lastOperation == other.lastOperation

    override fun hashCode(): Int {
        var result = project.hashCode()
        result = 31 * result + revision.hashCode()
        result = 31 * result + history.hashCode()
        result = 31 * result + cursor
        result = 31 * result + (selectedClipId?.hashCode() ?: 0)
        return 31 * result + (lastOperation?.hashCode() ?: 0)
    }
}

internal object EditCommands {
    const val MAX_HISTORY_ENTRIES = 100

    fun apply(
        state: ProjectEditState,
        expectedRevision: Long,
        operationId: String,
        action: EditAction,
    ): ProjectEditState {
        requireOperationId(operationId)
        state.lastOperation?.takeIf { it.operationId == operationId }?.let {
            require(it.expectedRevision == expectedRevision && it.action == action) {
                "Operation identity was already used with a different revision or action."
            }
            return state
        }
        require(expectedRevision == state.revision) {
            "Stale edit revision: expected $expectedRevision, current ${state.revision}. Reload the accepted draft."
        }
        require(state.history.none { it.operationId == operationId }) {
            "Operation identity is already present in retained history. Allocate a new operation identity."
        }

        val receipt = EditReceipt(operationId, expectedRevision, action)
        return when (action) {
            is EditAction.SelectClip -> {
                requireStableId(action.clipId)
                requireSelection(state.project, action.clipId)
                ProjectEditState(state.project, nextRevision(state), state.history, state.cursor, action.clipId, receipt)
            }
            is EditAction.SplitClip -> {
                // Supported history transitions only retain or add clip identities, including the redo branch.
                val retainedTip = state.history.lastOrNull()?.after ?: state.project
                require(retainedTip.sequence.clips.none { it.id == action.rightClipId }) {
                    "Right clip identity is already present in retained history. Allocate a new clip identity."
                }
                val after = splitProject(state.project, action)
                append(state, operationId, EditKind.SPLIT, after, action.rightClipId, receipt)
            }
            is EditAction.ReplaceProject -> {
                if (!validateReplacement(state.project, action.project, action.kind)) return state
                append(state, operationId, action.kind, action.project, state.selectedClipId, receipt)
            }
            is EditAction.SetVisuals -> {
                val after = visualProject(state.project, action.change)
                if (!validateVisualReplacement(state.project, after)) return state
                append(state, operationId, EditKind.VISUAL, after, state.selectedClipId, receipt)
            }
            is EditAction.SetTitle -> {
                val after = titleProject(state.project, action.change)
                if (!validateTitleReplacement(state.project, after)) return state
                append(state, operationId, EditKind.TITLE, after, state.selectedClipId, receipt)
            }
            is EditAction.SetAudio -> {
                val after = audioProject(state.project, action.change)
                if (!validateAudioReplacement(state.project, after)) return state
                append(state, operationId, EditKind.AUDIO, after, state.selectedClipId, receipt)
            }
            EditAction.Undo -> {
                require(state.cursor > 0) { "There is no edit to undo." }
                val entry = state.history[state.cursor - 1]
                ProjectEditState(
                    entry.before, nextRevision(state), state.history, state.cursor - 1,
                    entry.beforeSelection, receipt,
                )
            }
            EditAction.Redo -> {
                require(state.cursor < state.history.size) { "There is no edit to redo." }
                val entry = state.history[state.cursor]
                ProjectEditState(
                    entry.after, nextRevision(state), state.history, state.cursor + 1,
                    entry.afterSelection, receipt,
                )
            }
            EditAction.ResetHistory -> ProjectEditState(
                state.project, nextRevision(state), emptyList(), 0, state.selectedClipId, receipt,
            )
        }
    }

    private fun append(
        state: ProjectEditState,
        operationId: String,
        kind: EditKind,
        after: EditProject,
        afterSelection: String?,
        receipt: EditReceipt,
    ): ProjectEditState {
        require(state.cursor < MAX_HISTORY_ENTRIES) { HISTORY_LIMIT_MESSAGE }
        val entry = EditHistoryEntry(
            operationId, kind, state.project, after, state.selectedClipId, afterSelection,
        )
        val history = state.history.take(state.cursor) + entry
        return ProjectEditState(after, nextRevision(state), history, history.size, afterSelection, receipt)
    }

    private fun nextRevision(state: ProjectEditState): Long = Math.addExact(state.revision, 1)
}

private const val HISTORY_LIMIT_MESSAGE =
    "The 100-entry edit history is full. Explicitly reset history to keep the current edit and start a new undo history."

private fun requireOperationId(operationId: String) {
    require(operationId.isNotBlank()) { "Operation identity must not be blank." }
}

private fun requireSelection(project: EditProject, selection: String?) {
    require(selection == null || project.sequence.clips.any { it.id == selection }) {
        "Selected clip is not present in the project."
    }
}

private fun splitProject(before: EditProject, action: EditAction.SplitClip): EditProject {
    requireStableId(action.clipId)
    requireStableId(action.rightClipId)
    val sequence = before.sequence
    val index = sequence.clips.indexOfFirst { it.id == action.clipId }
    require(index >= 0) { "The clip to split is missing." }
    require(sequence.clips.none { it.id == action.rightClipId }) {
        "Right clip identity already exists. Allocate a new clip identity."
    }
    val clip = sequence.clips[index]
    require(action.projectTimeUs > clip.projectStartUs && action.projectTimeUs < clip.projectEndUs) {
        "Split time must be strictly inside the clip's end-exclusive project range."
    }
    val sourceTimeUs = clip.sourceTimeUs(action.projectTimeUs)
    val left = clip.copy(sourceEndUs = sourceTimeUs)
    val right = clip.copy(
        id = action.rightClipId, sourceStartUs = sourceTimeUs, projectStartUs = action.projectTimeUs,
    )
    val clips = sequence.clips.take(index) + listOf(left, right) + sequence.clips.drop(index + 1)
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack))
}

private fun validateSplit(before: EditProject, after: EditProject): Int {
    require(before.id == after.id && before.name == after.name &&
        before.createdAtEpochMillis == after.createdAtEpochMillis &&
        before.updatedAtEpochMillis == after.updatedAtEpochMillis &&
        before.sequence.id == after.sequence.id && before.sources == after.sources &&
        before.sequence.canvas == after.sequence.canvas && before.sequence.staticTitle == after.sequence.staticTitle &&
        before.sequence.musicTrack == after.sequence.musicTrack) {
        "Split history changes unsupported graph or project metadata."
    }
    val beforeClips = before.sequence.clips
    val afterClips = after.sequence.clips
    require(afterClips.size.toLong() == beforeClips.size.toLong() + 1) { "Split history has invalid clip counts." }
    val index = beforeClips.indices.firstOrNull { beforeClips[it] != afterClips[it] }
    require(index != null && index + 1 < afterClips.size) { "Split history has no interior cut." }
    val original = beforeClips[index]
    val left = afterClips[index]
    val right = afterClips[index + 1]
    require(right.projectStartUs > original.projectStartUs && right.projectStartUs < original.projectEndUs) {
        "Split history has no interior cut."
    }
    val sourceTimeUs = original.sourceTimeUs(right.projectStartUs)
    require(left.id == original.id && left.sourceId == original.sourceId &&
        left.sourceStartUs == original.sourceStartUs && left.sourceEndUs == sourceTimeUs &&
        left.projectStartUs == original.projectStartUs && right.sourceId == original.sourceId &&
        right.sourceStartUs == sourceTimeUs && right.sourceEndUs == original.sourceEndUs &&
        left.visual == original.visual && right.visual == original.visual &&
        left.audio == original.audio && right.audio == original.audio) {
        "Split history changes unsupported clip identity, source mapping or placement."
    }
    // Both sequences already validate identity uniqueness and source references. Retain every other clip exactly.
    for (downstreamIndex in index + 1 until beforeClips.size) {
        require(beforeClips[downstreamIndex] == afterClips[downstreamIndex + 1]) {
            "Split history changes an unsplit clip."
        }
    }
    return index
}

private fun validateReplacement(before: EditProject, after: EditProject, kind: EditKind): Boolean {
    require(kind in setOf(EditKind.TRIM, EditKind.RELINK)) { "Use the typed split or visual command, not ReplaceProject." }
    before.requireSingleClipWorkflow()
    after.requireSingleClipWorkflow()
    require(before.id == after.id && before.name == after.name &&
        before.createdAtEpochMillis == after.createdAtEpochMillis && before.sequence.id == after.sequence.id &&
        before.sequence.canvas == after.sequence.canvas && before.sequence.staticTitle == after.sequence.staticTitle &&
        before.sequence.musicTrack == after.sequence.musicTrack) {
        "Replacement must preserve project identity, name, creation time and sequence identity."
    }
    val beforeClip = before.sequence.clips.single()
    val afterClip = after.sequence.clips.single()
    require(beforeClip.id == afterClip.id && beforeClip.sourceId == afterClip.sourceId &&
        beforeClip.projectStartUs == afterClip.projectStartUs && before.videoSources.single().id == after.videoSources.single().id &&
        beforeClip.visual == afterClip.visual && beforeClip.audio == afterClip.audio &&
        before.sources.filterNot { it.id == beforeClip.sourceId } == after.sources.filterNot { it.id == afterClip.sourceId }) {
        "Replacement must preserve source and clip identities and project placement."
    }
    return when (kind) {
        EditKind.TRIM -> {
            require(before.sources == after.sources) { "TRIM cannot change the source catalog." }
            beforeClip != afterClip
        }
        EditKind.RELINK -> {
            val source = after.videoSources.single()
            require(source.displayName.isNotBlank()) { "The replacement source has no usable display name." }
            val reset = beforeClip.sourceStartUs >= source.durationUs
            val expectedClip = beforeClip.copy(
                sourceStartUs = if (reset) 0 else beforeClip.sourceStartUs,
                sourceEndUs = if (reset) source.durationUs else minOf(beforeClip.sourceEndUs, source.durationUs),
            )
            require(afterClip == expectedClip) { "RELINK must use the confirmed source duration/clamp/reset policy." }
            before.sources != after.sources
        }
        EditKind.SPLIT, EditKind.VISUAL, EditKind.TITLE, EditKind.AUDIO -> error("Unsupported replacement was rejected.")
    }
}

internal fun visualProject(before: EditProject, change: VisualChange): EditProject {
    require(change.clips.keys.all { id -> before.sequence.clips.any { it.id == id } }) { "Visual change references a missing clip." }
    val sequence = before.sequence
    val clips = sequence.clips.map { it.copy(visual = change.clips[it.id] ?: it.visual) }
    val canvas = change.canvas ?: sequence.canvas ?: if (clips.any { it.visual != ClipVisual() }) CanvasVisual() else null
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, clips, canvas, sequence.staticTitle, sequence.musicTrack,
    ))
}

private fun validateVisualReplacement(before: EditProject, after: EditProject): Boolean {
    require(before.copy(sequence = after.sequence) == after && before.sequence.id == after.sequence.id &&
        before.sources == after.sources && before.sequence.clips.size == after.sequence.clips.size &&
        before.sequence.staticTitle == after.sequence.staticTitle && before.sequence.musicTrack == after.sequence.musicTrack) {
        "Visual history changes project identity, sources or metadata."
    }
    before.sequence.clips.zip(after.sequence.clips).forEach { (original, changed) ->
        require(changed.copy(visual = original.visual) == original) { "Visual history changes clip identity or timing." }
    }
    return before != after
}

private fun validateTitleReplacement(before: EditProject, after: EditProject): Boolean {
    require(before.copy(sequence = after.sequence) == after &&
        before.sequence.id == after.sequence.id && before.sources == after.sources &&
        before.sequence.clips == after.sequence.clips && before.sequence.musicTrack == after.sequence.musicTrack) {
        "Title history changes identity, sources, clips or metadata."
    }
    val expected = titleProject(before, TitleChange(
        after.sequence.staticTitle,
        if (before.sequence.canvas == null && after.sequence.staticTitle != null) after.sequence.canvas else null,
    ))
    require(expected == after) { "Title history changes unsupported canvas or title identity." }
    return before != after
}

private fun validateReceipt(state: ProjectEditState, receipt: EditReceipt, lastSplitIndex: Int) {
    when (val action = receipt.action) {
        is EditAction.SelectClip -> {
            requireStableId(action.clipId)
            require(state.selectedClipId == action.clipId) { "Selection receipt does not match the selected clip." }
            require(state.history.none { it.operationId == receipt.operationId }) {
                "Selection receipt reuses an edit operation identity."
            }
        }
        is EditAction.SplitClip, is EditAction.ReplaceProject, is EditAction.SetVisuals, is EditAction.SetTitle, is EditAction.SetAudio -> {
            require(state.cursor > 0 && state.cursor == state.history.size) {
                "Edit receipt does not identify the end of the accepted history."
            }
            val entry = state.history.last()
            require(entry.operationId == receipt.operationId) { "Edit receipt and history operation identities differ." }
            require(state.selectedClipId == entry.afterSelection) { "Edit receipt does not match its accepted selection." }
            when (action) {
                is EditAction.SplitClip -> {
                    require(entry.kind == EditKind.SPLIT && lastSplitIndex >= 0) {
                        "Split receipt does not match history."
                    }
                    val original = entry.before.sequence.clips[lastSplitIndex]
                    val right = entry.after.sequence.clips[lastSplitIndex + 1]
                    require(action.clipId == original.id && action.projectTimeUs == right.projectStartUs &&
                        action.rightClipId == right.id) { "Split receipt does not match history." }
                }
                is EditAction.ReplaceProject -> require(action.kind != EditKind.SPLIT &&
                    entry.kind == action.kind && entry.after == action.project) {
                    "Replacement receipt does not match history."
                }
                is EditAction.SetVisuals -> require(entry.kind == EditKind.VISUAL &&
                    entry.after == visualProject(entry.before, action.change)) {
                    "Visual receipt does not match history."
                }
                is EditAction.SetTitle -> require(entry.kind == EditKind.TITLE &&
                    entry.after == titleProject(entry.before, action.change)) {
                    "Title receipt does not match history."
                }
                is EditAction.SetAudio -> require(entry.kind == EditKind.AUDIO &&
                    entry.after == audioProject(entry.before, action.change)) {
                    "Audio receipt does not match history."
                }
                else -> error("Unexpected edit action.")
            }
        }
        EditAction.Undo, EditAction.Redo, EditAction.ResetHistory -> {
            require(state.history.none { it.operationId == receipt.operationId }) {
                "History navigation receipt reuses an edit operation identity."
            }
            when (action) {
                EditAction.Undo -> {
                    require(state.cursor < state.history.size) { "Undo receipt has no undone entry." }
                    require(state.selectedClipId == state.history[state.cursor].beforeSelection) {
                        "Undo receipt does not restore the entry's selection."
                    }
                }
                EditAction.Redo -> {
                    require(state.cursor > 0) { "Redo receipt has no redone entry." }
                    require(state.selectedClipId == state.history[state.cursor - 1].afterSelection) {
                        "Redo receipt does not restore the entry's selection."
                    }
                    require(state.revision >= 2L * state.history.size - state.cursor + 2) {
                        "Redo receipt precedes the required undo and redo transitions."
                    }
                }
                EditAction.ResetHistory -> require(state.history.isEmpty() && state.cursor == 0) {
                    "Reset receipt retains history."
                }
                else -> error("Unexpected navigation action.")
            }
        }
    }
}

internal fun requireLegacySelectionCoherence(state: ProjectEditState) {
    require(state.lastOperation?.action !is EditAction.SelectClip) { "Legacy records cannot contain selection navigation." }
    state.history.zipWithNext().forEach { (before, after) ->
        require(before.afterSelection == after.beforeSelection) { "Legacy history selection chain is incoherent." }
    }
    if (state.history.isNotEmpty()) {
        val selection = if (state.cursor == 0) state.history.first().beforeSelection
            else state.history[state.cursor - 1].afterSelection
        require(state.selectedClipId == selection) { "Legacy selection does not match the history cursor." }
    }
}
