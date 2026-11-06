package org.libreframe.app

import java.util.Collections

internal enum class EditKind { SPLIT, TRIM, RELINK, VISUAL, TITLE, AUDIO, SPEED, GRAPHIC, DELETE, MOVE, DUPLICATE, TRIM_CLIP, APPEND_VIDEO, MERGE, CAPTIONS, TRANSITION, VIDEO_OVERLAY }

internal sealed interface EditAction {
    data class SelectClip(val clipId: String) : EditAction
    data class SplitClip(val clipId: String, val projectTimeUs: Long, val rightClipId: String) : EditAction
    data class DeleteClip(val clipId: String) : EditAction
    data class MoveClip(val clipId: String, val targetIndex: Int) : EditAction
    data class DuplicateClip(val clipId: String, val duplicateClipId: String) : EditAction
    data class TrimClip(val clipId: String, val sourceStartUs: Long, val sourceEndUs: Long) : EditAction
    data class AppendVideo(val source: ProjectSource, val clipId: String) : EditAction
    data class MergeNextClip(val clipId: String, val rightClipId: String) : EditAction
    data class ReplaceProject(val project: EditProject, val kind: EditKind) : EditAction
    data class SetVisuals(val change: VisualChange) : EditAction
    data class SetTitle(val change: TitleChange) : EditAction
    data class SetCaptions(val change: CaptionChange) : EditAction
    data class SetTransition(val change: TransitionChange) : EditAction
    data class SetVideoOverlay(val change: VideoOverlayChange) : EditAction
    data class SetAudio(val change: AudioChange) : EditAction
    data class SetSpeed(val clipId: String, val speed: ClipSpeed) : EditAction
    data class SetGraphics(val change: GraphicChange) : EditAction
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
    val referencedMedia: Set<ProjectMediaReference> get() = buildSet {
        addAll(project.referencedMedia)
        history.forEach { entry ->
            addAll(entry.before.referencedMedia)
            addAll(entry.after.referencedMedia)
        }
    }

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
                EditKind.CAPTIONS -> {
                    require(validateCaptionReplacement(entry.before, entry.after)) { "Caption history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Caption history changes clip selection." }
                }
                EditKind.VIDEO_OVERLAY -> {
                    require(validateVideoOverlayReplacement(entry.before, entry.after)) { "Video overlay history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Video overlay history changes base selection." }
                }
                EditKind.TRANSITION -> {
                    require(validateTransitionReplacement(entry.before, entry.after)) { "Transition history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Transition history changes clip selection." }
                    require(entry.after.sequence.crossDissolve == null ||
                        entry.after.sequence.crossDissolve.outgoingClipId == entry.beforeSelection) {
                        "Transition history must start at the selected outgoing segment."
                    }
                }
                EditKind.AUDIO -> {
                    require(validateAudioReplacement(entry.before, entry.after)) { "Audio history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Audio history changes selection." }
                }
                EditKind.SPEED -> {
                    val target = validateSpeedReplacement(entry.before, entry.after)
                    require(entry.beforeSelection == target && entry.afterSelection == target) {
                        "Speed history must retain the selected target clip."
                    }
                }
                EditKind.GRAPHIC -> {
                    require(validateGraphicReplacement(entry.before, entry.after)) { "Graphic history contains a no-op." }
                    require(entry.beforeSelection == entry.afterSelection) { "Graphic history changes clip selection." }
                }
                EditKind.DELETE -> {
                    val removed = validateDeleteReplacement(entry.before, entry.after)
                    require(entry.beforeSelection == removed &&
                        entry.afterSelection == deleteSelection(entry.before, removed)) {
                        "Delete history must remove the selected clip and select its next or previous survivor."
                    }
                }
                EditKind.MOVE -> {
                    val target = requireNotNull(entry.beforeSelection) { "Move history requires a selected clip." }
                    require(entry.afterSelection == target) { "Move history must retain the selected clip." }
                    val targetIndex = entry.after.sequence.clips.indexOfFirst { it.id == target }
                    require(moveProject(entry.before, target, targetIndex) == entry.after) {
                        "Move history changes unsupported source, timing, metadata or clip properties."
                    }
                }
                EditKind.DUPLICATE -> {
                    val target = requireNotNull(entry.beforeSelection) { "Duplicate history requires a selected clip." }
                    val duplicate = requireNotNull(entry.afterSelection) { "Duplicate history must select the new clip." }
                    require(this.history.take(index).none { previous ->
                        previous.before.sequence.clips.any { it.id == duplicate } ||
                            previous.after.sequence.clips.any { it.id == duplicate }
                    }) { "Duplicate history reuses a retained clip identity." }
                    require(duplicateProject(entry.before, target, duplicate) == entry.after) {
                        "Duplicate history changes unsupported source, timing, metadata or clip properties."
                    }
                }
                EditKind.TRIM_CLIP -> {
                    val target = requireNotNull(entry.beforeSelection) { "Trim history requires a selected clip." }
                    require(entry.afterSelection == target) { "Trim history must retain the selected clip." }
                    val clip = entry.after.sequence.clips.single { it.id == target }
                    require(trimClipProject(entry.before, target, clip.sourceStartUs, clip.sourceEndUs) == entry.after) {
                        "Trim history changes unsupported source, timing, metadata or clip properties."
                    }
                }
                EditKind.MERGE -> {
                    val target = requireNotNull(entry.beforeSelection) { "Merge history requires a selected left clip." }
                    require(entry.afterSelection == target) { "Merge history must retain the selected left clip." }
                    val targetIndex = entry.before.sequence.clips.indexOfFirst { it.id == target }
                    val right = requireNotNull(entry.before.sequence.clips.getOrNull(targetIndex + 1)) {
                        "Merge history requires the immediate next clip."
                    }
                    require(mergeNextProject(entry.before, target, right.id) == entry.after) {
                        "Merge history changes unsupported sources, timing, metadata or clip properties."
                    }
                }
                EditKind.APPEND_VIDEO -> {
                    val clip = entry.after.sequence.clips.last()
                    val source = entry.after.sources.single { it.id == clip.sourceId }
                    require(entry.afterSelection == clip.id &&
                        appendVideoProject(entry.before, source, clip.id) == entry.after) {
                        "Append history must add exactly one whole neutral source and select its new clip."
                    }
                    require(this.history.take(index).none { previous ->
                        listOf(previous.before, previous.after).any { project ->
                            project.referencedMedia.any { it.id == source.id || it.id == clip.id } ||
                                project.sequence.clips.any { it.id == clip.id || it.id == source.id }
                        }
                    }) { "Append history reuses a retained source or clip identity." }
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

    fun applySelectedSound(
        state: ProjectEditState,
        expectedRevision: Long,
        operationId: String,
        clipId: String,
        audio: ClipAudio,
    ): ProjectEditState {
        val action = EditAction.SetAudio(AudioChange(mapOf(clipId to audio), MusicEdit.Keep))
        if (state.lastOperation?.operationId == operationId) {
            return apply(state, expectedRevision, operationId, action)
        }
        require(expectedRevision == state.revision) {
            "Stale sound revision. Reload the accepted draft; the selected sound was not saved."
        }
        requireStableId(clipId)
        require(state.selectedClipId == clipId) { "AUDIO_SELECTION: Sound target is not the selected segment." }
        return apply(state, expectedRevision, operationId, action)
    }

    fun applySelectedPicture(
        state: ProjectEditState,
        expectedRevision: Long,
        operationId: String,
        clipId: String,
        visual: ClipVisual,
        adoptDefaultCanvas: Boolean = false,
    ): ProjectEditState {
        val action = EditAction.SetVisuals(VisualChange(
            canvas = CanvasVisual().takeIf { adoptDefaultCanvas }, clips = mapOf(clipId to visual)))
        if (state.lastOperation?.operationId == operationId) {
            return apply(state, expectedRevision, operationId, action)
        }
        require(expectedRevision == state.revision) {
            "Stale picture revision. Reload the accepted draft; the selected picture was not saved."
        }
        require(state.selectedClipId == clipId) { "PICTURE_SELECTION: Picture target is not the selected segment." }
        if (adoptDefaultCanvas) {
            require(state.project.sequence.canvas == null) {
                "PICTURE_CANVAS_ALREADY_SET: Selected-picture adoption cannot replace an existing canvas."
            }
        } else require(state.project.sequence.canvas != null) {
            "PICTURE_CANVAS_REQUIRED: Explicitly confirm the default landscape canvas before changing a legacy picture; no canvas was adopted."
        }
        return apply(state, expectedRevision, operationId, action)
    }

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
                require(state.project.sequence.clips.none { it.id == action.rightClipId } &&
                    state.history.none { entry ->
                        entry.before.sequence.clips.any { it.id == action.rightClipId } ||
                            entry.after.sequence.clips.any { it.id == action.rightClipId }
                    }) {
                    "Right clip identity is already present in retained history. Allocate a new clip identity."
                }
                val after = splitProject(state.project, action)
                append(state, operationId, EditKind.SPLIT, after, action.rightClipId, receipt)
            }
            is EditAction.DeleteClip -> {
                val after = deleteProject(state.project, action.clipId)
                require(state.selectedClipId == action.clipId) { "DELETE_SELECTION: Delete target is not the selected segment." }
                append(state, operationId, EditKind.DELETE, after, deleteSelection(state.project, action.clipId), receipt)
            }
            is EditAction.MoveClip -> {
                require(state.selectedClipId == action.clipId) { "MOVE_SELECTION: Move target is not the selected segment." }
                val after = moveProject(state.project, action.clipId, action.targetIndex)
                append(state, operationId, EditKind.MOVE, after, state.selectedClipId, receipt)
            }
            is EditAction.DuplicateClip -> {
                require(state.selectedClipId == action.clipId) { "DUPLICATE_SELECTION: Duplicate target is not the selected segment." }
                require(state.project.sequence.clips.none { it.id == action.duplicateClipId } &&
                    state.history.none { entry ->
                        entry.before.sequence.clips.any { it.id == action.duplicateClipId } ||
                            entry.after.sequence.clips.any { it.id == action.duplicateClipId }
                    }) {
                    "Duplicate clip identity is already present in retained history. Allocate a new clip identity."
                }
                val after = duplicateProject(state.project, action.clipId, action.duplicateClipId)
                append(state, operationId, EditKind.DUPLICATE, after, action.duplicateClipId, receipt)
            }
            is EditAction.TrimClip -> {
                require(state.selectedClipId == action.clipId) { "TRIM_SELECTION: Trim target is not the selected segment." }
                val after = trimClipProject(state.project, action.clipId, action.sourceStartUs, action.sourceEndUs)
                append(state, operationId, EditKind.TRIM_CLIP, after, state.selectedClipId, receipt)
            }
            is EditAction.MergeNextClip -> {
                require(state.selectedClipId == action.clipId) { "MERGE_SELECTION: Merge target is not the selected left segment." }
                val after = mergeNextProject(state.project, action.clipId, action.rightClipId)
                append(state, operationId, EditKind.MERGE, after, action.clipId, receipt)
            }
            is EditAction.AppendVideo -> {
                require(state.referencedMedia.none { it.id == action.source.id || it.id == action.clipId } &&
                    (listOf(state.project) + state.history.flatMap { listOf(it.before, it.after) })
                        .none { project -> project.sequence.clips.any { it.id == action.clipId } ||
                            project.sources.any { it.id == action.clipId } ||
                            project.sequence.clips.any { it.id == action.source.id } }) {
                    "APPEND_IDENTITY: Allocate new source and clip identities outside retained history."
                }
                val after = appendVideoProject(state.project, action.source, action.clipId)
                append(state, operationId, EditKind.APPEND_VIDEO, after, action.clipId, receipt)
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
            is EditAction.SetCaptions -> {
                val after = captionProject(state.project, action.change)
                if (!validateCaptionReplacement(state.project, after)) return state
                append(state, operationId, EditKind.CAPTIONS, after, state.selectedClipId, receipt)
            }
            is EditAction.SetVideoOverlay -> {
                val after = videoOverlayProject(state.project, action.change)
                if (!validateVideoOverlayReplacement(state.project, after)) return state
                append(state, operationId, EditKind.VIDEO_OVERLAY, after, state.selectedClipId, receipt)
            }
            is EditAction.SetTransition -> {
                require(action.change.transition == null ||
                    action.change.transition.outgoingClipId == state.selectedClipId) {
                    "TRANSITION_SELECTION: Select the outgoing segment before adding its transition to the next segment."
                }
                val after = transitionProject(state.project, action.change)
                if (!validateTransitionReplacement(state.project, after)) return state
                append(state, operationId, EditKind.TRANSITION, after, state.selectedClipId, receipt)
            }
            is EditAction.SetAudio -> {
                val after = audioProject(state.project, action.change)
                if (!validateAudioReplacement(state.project, after)) return state
                append(state, operationId, EditKind.AUDIO, after, state.selectedClipId, receipt)
            }
            is EditAction.SetSpeed -> {
                require(state.selectedClipId == action.clipId) { "Speed target is not the selected clip." }
                val after = speedProject(state.project, action.clipId, action.speed)
                if (after == state.project) return state
                append(state, operationId, EditKind.SPEED, after, state.selectedClipId, receipt)
            }
            is EditAction.SetGraphics -> {
                val after = graphicProject(state.project, action.change)
                if (!validateGraphicReplacement(state.project, after)) return state
                append(state, operationId, EditKind.GRAPHIC, after, state.selectedClipId, receipt)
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
    val sourceTimeUs = clip.exactSourceTimeUs(action.projectTimeUs)
    val left = clip.copy(sourceEndUs = sourceTimeUs)
    val right = clip.copy(
        id = action.rightClipId, sourceStartUs = sourceTimeUs, projectStartUs = action.projectTimeUs,
    )
    val clips = sequence.clips.take(index) + listOf(left, right) + sequence.clips.drop(index + 1)
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips, sequence.canvas, sequence.staticTitle,
        sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

private fun validateSplit(before: EditProject, after: EditProject): Int {
    require(before.id == after.id && before.name == after.name &&
        before.createdAtEpochMillis == after.createdAtEpochMillis &&
        before.updatedAtEpochMillis == after.updatedAtEpochMillis &&
        before.sequence.id == after.sequence.id && before.sources == after.sources &&
        before.sequence.canvas == after.sequence.canvas && before.sequence.staticTitle == after.sequence.staticTitle &&
        before.sequence.captionTrack == after.sequence.captionTrack &&
        before.sequence.crossDissolve == after.sequence.crossDissolve &&
        before.sequence.videoOverlay == after.sequence.videoOverlay &&
        before.sequence.musicTrack == after.sequence.musicTrack &&
        before.sequence.secondMusicTrack == after.sequence.secondMusicTrack && sameGraphics(before, after)) {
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
    val sourceTimeUs = original.exactSourceTimeUs(right.projectStartUs)
    require(left.id == original.id && left.sourceId == original.sourceId &&
        left.sourceStartUs == original.sourceStartUs && left.sourceEndUs == sourceTimeUs &&
        left.projectStartUs == original.projectStartUs && right.sourceId == original.sourceId &&
        right.sourceStartUs == sourceTimeUs && right.sourceEndUs == original.sourceEndUs &&
        left.visual == original.visual && right.visual == original.visual &&
        left.audio == original.audio && right.audio == original.audio &&
        left.speed == original.speed && right.speed == original.speed &&
        left.durationUs + right.durationUs == original.durationUs) {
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
        before.sequence.captionTrack == after.sequence.captionTrack &&
        before.sequence.crossDissolve == after.sequence.crossDissolve &&
        before.sequence.videoOverlay == after.sequence.videoOverlay &&
        before.sequence.musicTrack == after.sequence.musicTrack &&
        before.sequence.secondMusicTrack == after.sequence.secondMusicTrack && sameGraphics(before, after)) {
        "Replacement must preserve project identity, name, creation time and sequence identity."
    }
    val beforeClip = before.sequence.clips.single()
    val afterClip = after.sequence.clips.single()
    require(beforeClip.id == afterClip.id && beforeClip.sourceId == afterClip.sourceId &&
        beforeClip.projectStartUs == afterClip.projectStartUs && before.videoSources.single().id == after.videoSources.single().id &&
        beforeClip.visual == afterClip.visual && beforeClip.audio == afterClip.audio && beforeClip.speed == afterClip.speed &&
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
        EditKind.SPLIT, EditKind.VISUAL, EditKind.TITLE, EditKind.AUDIO, EditKind.SPEED, EditKind.GRAPHIC,
        EditKind.DELETE, EditKind.MOVE, EditKind.DUPLICATE, EditKind.TRIM_CLIP, EditKind.APPEND_VIDEO,
        EditKind.MERGE, EditKind.CAPTIONS, EditKind.TRANSITION, EditKind.VIDEO_OVERLAY -> error("Unsupported replacement was rejected.")
    }
}

internal fun mergeNextProject(before: EditProject, clipId: String, rightClipId: String): EditProject {
    requireStableId(clipId)
    requireStableId(rightClipId)
    require(clipId != rightClipId) { "MERGE_IDENTITY: Merge requires two distinct segment identities." }
    val sequence = before.sequence
    val index = sequence.clips.indexOfFirst { it.id == clipId }
    require(index >= 0) { "MERGE_MISSING: The selected left segment is absent." }
    val left = sequence.clips[index]
    val right = requireNotNull(sequence.clips.getOrNull(index + 1)) { "MERGE_LAST: There is no next segment to merge." }
    require(right.id == rightClipId) { "MERGE_ADJACENCY: The next segment identity changed; review again." }
    require(left.sourceId == right.sourceId) { "MERGE_SOURCE: Both segments must use the same original source." }
    require(left.sourceEndUs == right.sourceStartUs) { "MERGE_RANGE: The original source ranges must be contiguous." }
    require(left.speed == ClipSpeed.NORMAL && right.speed == ClipSpeed.NORMAL) {
        "MERGE_SPEED: Only 1× segments can merge. Retimed audio trim edges are not sample-equivalent."
    }
    require(left.visual == right.visual && left.audio == right.audio) {
        "MERGE_SETTINGS: Both segments must have identical picture and sound settings."
    }
    val clips = sequence.clips.take(index) + left.copy(sourceEndUs = right.sourceEndUs) +
        sequence.clips.drop(index + 2)
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

internal fun deleteProject(before: EditProject, clipId: String): EditProject {
    requireStableId(clipId)
    val sequence = before.sequence
    require(sequence.clips.any { it.id == clipId }) { "DELETE_MISSING: The segment is absent; there is no delete change to save." }
    require(sequence.clips.size > 1) { "DELETE_FINAL_CLIP: The final segment cannot be deleted." }
    var nextStartUs = 0L
    val clips = sequence.clips.filterNot { it.id == clipId }.map { clip ->
        clip.copy(projectStartUs = nextStartUs).also { nextStartUs = it.projectEndUs }
    }
    require(sequence.staticTitle?.let { it.endUs <= nextStartUs } != false) {
        "DELETE_TITLE_RANGE: The unchanged project-clock title exceeds the shortened project. Review or remove it first."
    }
    require(sequence.musicTracks.all { it.projectEndUs <= nextStartUs }) {
        "DELETE_MUSIC_RANGE: The unchanged project-clock music exceeds the shortened project. Review or remove it first."
    }
    require(sequence.graphicOverlays.all { it.endUs <= nextStartUs }) {
        "DELETE_GRAPHIC_RANGE: An unchanged project-clock PNG exceeds the shortened project. Review or remove it first."
    }
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

private fun deleteSelection(before: EditProject, clipId: String): String {
    val clips = before.sequence.clips
    val index = clips.indexOfFirst { it.id == clipId }
    require(index >= 0 && clips.size > 1) { "Delete selection requires a present target and a surviving segment." }
    return clips.getOrNull(index + 1)?.id ?: clips[index - 1].id
}

private fun validateDeleteReplacement(before: EditProject, after: EditProject): String {
    require(before.sequence.clips.size == after.sequence.clips.size + 1) { "Delete history must remove exactly one segment." }
    val removed = before.sequence.clips.filter { clip -> after.sequence.clips.none { it.id == clip.id } }
    require(removed.size == 1) { "Delete history must retain every surviving segment identity." }
    val clipId = removed.single().id
    require(deleteProject(before, clipId) == after) {
        "Delete history changes unsupported source, timing, metadata or survivor properties."
    }
    return clipId
}

internal fun moveProject(before: EditProject, clipId: String, targetIndex: Int): EditProject {
    requireStableId(clipId)
    val sequence = before.sequence
    val index = sequence.clips.indexOfFirst { it.id == clipId }
    require(index >= 0) { "MOVE_MISSING: The segment to move is absent." }
    require(targetIndex in sequence.clips.indices) { "MOVE_BOUNDARY: The target position is outside the sequence." }
    require(targetIndex != index) { "MOVE_NO_CHANGE: The segment is already at the target position." }
    val reordered = sequence.clips.toMutableList()
    reordered.add(targetIndex, reordered.removeAt(index))
    var nextStartUs = 0L
    val clips = reordered.map { clip ->
        clip.copy(projectStartUs = nextStartUs).also { nextStartUs = it.projectEndUs }
    }
    check(nextStartUs == before.outputDurationUs) { "Move must preserve the complete project duration." }
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

internal fun duplicateProject(before: EditProject, clipId: String, duplicateClipId: String): EditProject {
    requireStableId(clipId)
    requireStableId(duplicateClipId)
    val sequence = before.sequence
    val index = sequence.clips.indexOfFirst { it.id == clipId }
    require(index >= 0) { "Duplicate target segment is missing." }
    require(sequence.clips.none { it.id == duplicateClipId }) { "Duplicate clip identity already exists." }
    val inserted = sequence.clips.toMutableList()
    inserted.add(index + 1, sequence.clips[index].copy(id = duplicateClipId))
    var nextStartUs = 0L
    val clips = inserted.map { clip ->
        clip.copy(projectStartUs = nextStartUs).also { nextStartUs = it.projectEndUs }
    }
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

internal fun appendVideoProject(before: EditProject, source: ProjectSource, clipId: String): EditProject {
    requireStableId(clipId)
    require(source.uri.startsWith("content://") && source.displayName.isNotBlank()) {
        "APPEND_SOURCE: Append requires the explicit identity of a local document-provider video."
    }
    require(source.id != clipId && before.renderSourceIds.none { it == source.id || it == clipId } &&
        before.sequence.clips.none { it.id == clipId || it.id == source.id }) {
        "APPEND_IDENTITY: The appended source and segment require distinct new identities."
    }
    require(source.uri !in before.renderSourceUris) {
        "APPEND_EXISTING_URI: This document is already in the project. Use Duplicate for an existing segment."
    }
    val baseSourceCount = if (before.hasVideoOverlay) before.sequence.clips.map { it.sourceId }.distinct().size
        else before.videoSources.size
    require(baseSourceCount < 2 && before.sequence.clips.size < 10) {
        "APPEND_GRAPH_CAP: At most two base video sources and ten segments are supported; PiP retains its independent role and the unchanged media-source cap."
    }
    require(source.durationUs in 1..10_000_000L &&
        Math.addExact(before.outputDurationUs, source.durationUs) <= 10_000_000L) {
        "APPEND_DURATION_CAP: The entire incoming source and resulting project must be at most ten seconds; no silent trim."
    }
    val sequence = before.sequence
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources + source,
        sequence.clips + SequenceClip(clipId, source.id, 0, source.durationUs, before.outputDurationUs),
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

internal fun speedProject(before: EditProject, clipId: String, speed: ClipSpeed): EditProject {
    requireStableId(clipId)
    val sequence = before.sequence
    require(sequence.clips.any { it.id == clipId }) { "Speed target clip is missing." }
    if (sequence.clips.single { it.id == clipId }.speed == speed) return before
    var nextStartUs = 0L
    val clips = sequence.clips.map { clip ->
        clip.copy(projectStartUs = nextStartUs, speed = if (clip.id == clipId) speed else clip.speed)
            .also { nextStartUs = it.projectEndUs }
    }
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

internal fun trimClipProject(before: EditProject, clipId: String, sourceStartUs: Long, sourceEndUs: Long): EditProject {
    requireStableId(clipId)
    val sequence = before.sequence
    val target = requireNotNull(sequence.clips.singleOrNull { it.id == clipId }) { "TRIM_MISSING: The segment is absent." }
    val source = sequence.sources.single { it.id == target.sourceId }
    require(sourceStartUs >= 0 && sourceStartUs < sourceEndUs && sourceEndUs <= source.durationUs) {
        "TRIM_SOURCE_RANGE: Use a positive end-exclusive range within the unchanged original source."
    }
    require(sourceStartUs != target.sourceStartUs || sourceEndUs != target.sourceEndUs) {
        "TRIM_NO_CHANGE: The selected source range is already saved."
    }
    val duration = target.speed.outputDurationUs(sourceEndUs - sourceStartUs)
    require(duration > 0) { "TRIM_DURATION: The selected output range must be positive." }
    var nextStartUs = 0L
    val clips = sequence.clips.map { clip ->
        val changed = if (clip.id == clipId) clip.copy(sourceStartUs = sourceStartUs, sourceEndUs = sourceEndUs,
            projectStartUs = nextStartUs) else clip.copy(projectStartUs = nextStartUs)
        nextStartUs = changed.projectEndUs
        changed
    }
    require(sequence.staticTitle?.endUs?.let { it <= nextStartUs } != false) {
        "TRIM_TITLE_RANGE: The unchanged project-clock title exceeds the shortened project. Review or remove it first."
    }
    require(sequence.musicTracks.all { it.projectEndUs <= nextStartUs }) {
        "TRIM_MUSIC_RANGE: Unchanged project-clock music exceeds the shortened project. Review or remove it first."
    }
    require(sequence.graphicOverlays.all { it.endUs <= nextStartUs }) {
        "TRIM_GRAPHIC_RANGE: An unchanged project-clock PNG exceeds the shortened project. Review or remove it first."
    }
    return before.copy(sequence = EditSequence(sequence.id, sequence.sources, clips,
        sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack))
}

private fun validateSpeedReplacement(before: EditProject, after: EditProject): String {
    require(before.sequence.clips.size == after.sequence.clips.size) { "Speed history changes clip counts." }
    val targets = before.sequence.clips.zip(after.sequence.clips).filter { (a, b) -> a.speed != b.speed }
    require(targets.size == 1) { "Speed history must change exactly one clip's speed." }
    val target = targets.single()
    require(speedProject(before, target.first.id, target.second.speed) == after) {
        "Speed history changes unsupported identity, source, metadata or downstream placement."
    }
    return target.first.id
}

internal fun visualProject(before: EditProject, change: VisualChange): EditProject {
    require(change.clips.keys.all { id -> before.sequence.clips.any { it.id == id } }) { "Visual change references a missing clip." }
    val sequence = before.sequence
    val clips = sequence.clips.map { it.copy(visual = change.clips[it.id] ?: it.visual) }
    val canvas = change.canvas ?: sequence.canvas ?: if (clips.any { it.visual != ClipVisual() }) CanvasVisual() else null
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, clips, canvas, sequence.staticTitle, sequence.musicTrack,
        sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack,
    ))
}

private fun validateVisualReplacement(before: EditProject, after: EditProject): Boolean {
    require(before.copy(sequence = after.sequence) == after && before.sequence.id == after.sequence.id &&
        before.sources == after.sources && before.sequence.clips.size == after.sequence.clips.size &&
        before.sequence.staticTitle == after.sequence.staticTitle && before.sequence.musicTrack == after.sequence.musicTrack &&
        before.sequence.secondMusicTrack == after.sequence.secondMusicTrack &&
        before.sequence.captionTrack == after.sequence.captionTrack &&
        before.sequence.crossDissolve == after.sequence.crossDissolve &&
        before.sequence.videoOverlay == after.sequence.videoOverlay &&
        sameGraphics(before, after)) {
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
        before.sequence.clips == after.sequence.clips && before.sequence.musicTrack == after.sequence.musicTrack &&
        before.sequence.secondMusicTrack == after.sequence.secondMusicTrack &&
        before.sequence.captionTrack == after.sequence.captionTrack &&
        before.sequence.crossDissolve == after.sequence.crossDissolve &&
        before.sequence.videoOverlay == after.sequence.videoOverlay &&
        sameGraphics(before, after)) {
        "Title history changes identity, sources, clips or metadata."
    }
    val expected = titleProject(before, TitleChange(
        after.sequence.staticTitle,
        if (before.sequence.canvas == null && after.sequence.staticTitle != null) after.sequence.canvas else null,
    ))
    require(expected == after) { "Title history changes unsupported canvas or title identity." }
    return before != after
}

private fun sameGraphics(before: EditProject, after: EditProject): Boolean =
    before.sequence.graphicAssets == after.sequence.graphicAssets &&
        before.sequence.graphicOverlays == after.sequence.graphicOverlays

private fun validateCaptionReplacement(before: EditProject, after: EditProject): Boolean {
    val expected = captionProject(before, CaptionChange(
        after.sequence.captionTrack,
        if (before.sequence.canvas == null && after.sequence.captionTrack != null) after.sequence.canvas else null,
    ))
    require(expected == after) { "Caption history changes unrelated clips, sources, title, graphics, sound or metadata." }
    return before != after
}

private fun validateTransitionReplacement(before: EditProject, after: EditProject): Boolean {
    require(transitionProject(before, TransitionChange(after.sequence.crossDissolve)) == after) {
        "Transition history changes unrelated clips, sources, timing, captions, title, graphics, sound or canvas."
    }
    return before != after
}

private fun validateVideoOverlayReplacement(before: EditProject, after: EditProject): Boolean {
    val overlay = after.sequence.videoOverlay
    val source = overlay?.let { node -> after.sources.single { it.id == node.sourceId } }
    val changedSource = source?.takeIf { it !in before.sources }
    require(videoOverlayProject(before, VideoOverlayChange(overlay, changedSource)) == after) {
        "Video overlay history changes unrelated clips, timing, title, graphics, captions, sound or canvas."
    }
    return before != after
}

private fun validateGraphicReplacement(before: EditProject, after: EditProject): Boolean {
    require(graphicProject(before, GraphicChange(after.sequence.graphicAssets, after.sequence.graphicOverlays)) == after) {
        "Graphic history changes unrelated video, music, title, canvas or project metadata."
    }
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
        is EditAction.SplitClip, is EditAction.ReplaceProject, is EditAction.SetVisuals, is EditAction.SetTitle, is EditAction.SetCaptions, is EditAction.SetTransition, is EditAction.SetVideoOverlay,
        is EditAction.SetAudio, is EditAction.SetSpeed, is EditAction.SetGraphics, is EditAction.DeleteClip,
        is EditAction.MoveClip, is EditAction.DuplicateClip, is EditAction.TrimClip, is EditAction.AppendVideo,
        is EditAction.MergeNextClip -> {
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
                is EditAction.SetCaptions -> require(entry.kind == EditKind.CAPTIONS &&
                    entry.after == captionProject(entry.before, action.change)) {
                    "Caption receipt does not match history."
                }
                is EditAction.SetVideoOverlay -> require(entry.kind == EditKind.VIDEO_OVERLAY &&
                    entry.after == videoOverlayProject(entry.before, action.change)) {
                    "Video overlay receipt does not match history."
                }
                is EditAction.SetTransition -> require(entry.kind == EditKind.TRANSITION &&
                    entry.after == transitionProject(entry.before, action.change)) {
                    "Transition receipt does not match history."
                }
                is EditAction.SetAudio -> require(entry.kind == EditKind.AUDIO &&
                    entry.after == audioProject(entry.before, action.change)) {
                    "Audio receipt does not match history."
                }
                is EditAction.SetSpeed -> require(entry.kind == EditKind.SPEED &&
                    action.clipId == entry.beforeSelection &&
                    entry.after == speedProject(entry.before, action.clipId, action.speed)) {
                    "Speed receipt does not match history."
                }
                is EditAction.SetGraphics -> require(entry.kind == EditKind.GRAPHIC &&
                    entry.after == graphicProject(entry.before, action.change)) {
                    "Graphic receipt does not match history."
                }
                is EditAction.DeleteClip -> require(entry.kind == EditKind.DELETE &&
                    action.clipId == entry.beforeSelection && entry.after == deleteProject(entry.before, action.clipId)) {
                    "Delete receipt does not match history."
                }
                is EditAction.MoveClip -> require(entry.kind == EditKind.MOVE &&
                    action.clipId == entry.beforeSelection &&
                    entry.after == moveProject(entry.before, action.clipId, action.targetIndex)) {
                    "Move receipt does not match history."
                }
                is EditAction.DuplicateClip -> require(entry.kind == EditKind.DUPLICATE &&
                    action.clipId == entry.beforeSelection && action.duplicateClipId == entry.afterSelection &&
                    entry.after == duplicateProject(entry.before, action.clipId, action.duplicateClipId)) {
                    "Duplicate receipt does not match history."
                }
                is EditAction.TrimClip -> require(entry.kind == EditKind.TRIM_CLIP &&
                    action.clipId == entry.beforeSelection &&
                    entry.after == trimClipProject(entry.before, action.clipId, action.sourceStartUs, action.sourceEndUs)) {
                    "Trim receipt does not match history."
                }
                is EditAction.MergeNextClip -> require(entry.kind == EditKind.MERGE &&
                    action.clipId == entry.beforeSelection && action.clipId == entry.afterSelection &&
                    entry.after == mergeNextProject(entry.before, action.clipId, action.rightClipId)) {
                    "Merge receipt does not match history."
                }
                is EditAction.AppendVideo -> require(entry.kind == EditKind.APPEND_VIDEO &&
                    action.clipId == entry.afterSelection &&
                    entry.after == appendVideoProject(entry.before, action.source, action.clipId)) {
                    "Append receipt does not match history."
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
