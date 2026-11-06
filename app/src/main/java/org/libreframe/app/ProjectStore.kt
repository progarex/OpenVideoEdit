package org.libreframe.app

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CancellationException

data class ProjectReadFailure(val fileName: String, val reason: String)
data class ProjectListing(val projects: List<EditProject>, val failures: List<ProjectReadFailure>)
internal enum class SourceUsage { USED, UNUSED, UNCERTAIN }

class ProjectStore(private val context: Context) {
    private val directory = File(context.filesDir, "projects")
    private val exportJobs = ExportJobStore(context)
    private val editorJournal = EditorJournal(context)

    internal fun <T> withSourceReferenceLock(action: () -> T): T = synchronized(storageAccess) { action() }

    fun list(): ProjectListing = synchronized(storageAccess) {
        ensureDirectory()
        val files = directory.listFiles() ?: throw IOException("Cannot read the project directory.")
        val names = files.map { it.name.removeSuffix(".bak") }.filter { it.endsWith(".json") }.distinct()
        val projects = mutableListOf<EditProject>()
        val failures = mutableListOf<ProjectReadFailure>()
        names.forEach { name ->
            try {
                projects += read(File(directory, name))!!.project
            } catch (error: Exception) {
                failures += ProjectReadFailure(name, error.message ?: error.javaClass.simpleName)
            }
        }
        ProjectListing(projects.sortedByDescending(EditProject::updatedAtEpochMillis), failures)
    }

    fun get(id: String): EditProject? = synchronized(storageAccess) {
        read(projectFile(id))?.project
    }

    internal fun readEditState(id: String): ProjectEditState? = synchronized(storageAccess) {
        read(projectFile(id))
    }

    fun readVisualState(id: String): VisualSnapshot? = synchronized(storageAccess) {
        read(projectFile(id))?.visualSnapshot()
    }

    internal fun selectClip(
        id: String, expectedRevision: Long, operationId: String, clipId: String,
    ): ProjectEditState = commit(id, expectedRevision, operationId, EditAction.SelectClip(clipId))

    internal fun reviewSelectedPicture(
        id: String, expectedRevision: Long, operationId: String, clipId: String, visual: ClipVisual,
        adoptDefaultCanvas: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): SelectedPictureReview {
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(id)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetVisuals(VisualChange(
            canvas = CanvasVisual().takeIf { adoptDefaultCanvas }, clips = mapOf(clipId to visual)))
        val canonicalVisual = action.change.clips.getValue(clipId)
        if (acceptedSelectedPictureRetry(existing, expectedRevision, operationId, action)) {
            return SelectedPictureReview(id, expectedRevision, operationId, clipId, canonicalVisual, existing.project,
                null, null, emptyList(), true,
                "This exact selected-picture operation is already saved locally; no duplicate history or media retry is needed.",
                alreadyAccepted = true, adoptDefaultCanvas = adoptDefaultCanvas)
        }
        check(existing.revision == expectedRevision) { "Stale picture review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            SelectedPictureReview(id, expectedRevision, operationId, clipId, canonicalVisual, candidate,
                null, null, listOf(message), false,
                "Picture proposal was not saved. All clip timing, audio, graphics, title, music and the global canvas remain unchanged.",
                adoptDefaultCanvas = adoptDefaultCanvas)
        if (existing.selectedClipId != clipId) return blocked("PICTURE_SELECTION: Select the saved target segment before reviewing its picture.")
        if (adoptDefaultCanvas && existing.project.sequence.canvas != null) return blocked(
            "PICTURE_CANVAS_ALREADY_SET: Selected-picture adoption cannot replace an existing canvas.")
        if (!adoptDefaultCanvas && existing.project.sequence.canvas == null) return blocked(
            "PICTURE_CANVAS_REQUIRED: Explicitly confirm the default landscape canvas first; no canvas was adopted.")
        val proposed = try {
            EditCommands.applySelectedPicture(existing, expectedRevision, operationId, clipId, canonicalVisual, adoptDefaultCanvas)
                .also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("PICTURE_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("PICTURE_STRUCTURE: The edit revision overflows; the accepted draft is unchanged.")
        }
        if (proposed == existing) return blocked("PICTURE_NO_CHANGE: The selected picture values are already saved.", existing.project)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSelectedPictureFrame(plan, clipId)
            SelectedPictureReview(id, expectedRevision, operationId, clipId, canonicalVisual, proposed.project,
                plan, frameIndex, emptyList(), true,
                (if (adoptDefaultCanvas) "Explicit adoption: default landscape 1280×720 black canvas; picture and canvas save as one undoable edit. "
                    else "The accepted global canvas remains unchanged. ") +
                    "Only the selected segment's crop, quarter turn, mirrors, position, scale, fit/fill and exposure/contrast/saturation change. " +
                    "All source/project ranges, speed, audio, PNG layers, title and music remain unchanged. " +
                    "Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}.",
                adoptDefaultCanvas = adoptDefaultCanvas)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("PICTURE_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitSelectedPicture(review: SelectedPictureReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetVisuals(VisualChange(
            canvas = CanvasVisual().takeIf { review.adoptDefaultCanvas }, clips = mapOf(review.clipId to review.visual)))
        if (acceptedSelectedPictureRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale picture commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null && review.frameIndex != null && review.candidate != null) {
            "Picture review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.applySelectedPicture(existing, review.expectedRevision, review.operationId,
            review.clipId, review.visual, review.adoptDefaultCanvas)
        require(proposed != existing && proposed.project == review.candidate) { "Selected-picture candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "picture-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSelectedPictureFrame(fresh, review.clipId) == review.frameIndex) {
                "Picture source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedSelectedPictureRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during picture revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedSelectedPictureRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetVisuals,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Picture operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewGraphics(
        id: String, expectedRevision: Long, operationId: String, change: GraphicChange,
        isCancelled: () -> Boolean = { false },
    ): GraphicReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(id)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetGraphics(change)
        if (acceptedGraphicRetry(existing, expectedRevision, operationId, action)) {
            return GraphicReview(id, expectedRevision, operationId, change, existing.project, null, emptyList(), true,
                "This exact graphic operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale graphic review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            GraphicReview(id, expectedRevision, operationId, change, candidate, null, listOf(message), false,
                "Graphic proposal was not saved. Source media, layers, title and audio remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("GRAPHIC_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("GRAPHIC_STRUCTURE: The edit revision overflows; the accepted draft is unchanged.")
        }
        if (proposed == existing) return blocked("GRAPHIC_NO_CHANGE: The proposed graphic layers are already accepted.", existing.project)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            GraphicReview(id, expectedRevision, operationId, change, proposed.project, plan, emptyList(), true,
                "${change.overlays.size} static PNG layers, bottom to top in saved order; video below and the existing title above. " +
                    "Intervals use fixed end-exclusive project microseconds, including hidden layers. " +
                    "Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("GRAPHIC_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitGraphics(review: GraphicReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetGraphics(review.change)
        if (acceptedGraphicRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale graphic commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null && review.candidate != null) {
            "Graphic review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Graphic candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "graphic-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan) { "Graphic/source/font/audio proof changed after review. The accepted draft is unchanged." }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedGraphicRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during graphic revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedGraphicRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetGraphics,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Graphic operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewTrimClip(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        sourceStartUs: Long, sourceEndUs: Long, isCancelled: () -> Boolean = { false },
    ): SequenceTrimReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.TrimClip(clipId, sourceStartUs, sourceEndUs)
        if (acceptedTrimClipRetry(existing, expectedRevision, operationId, action)) {
            return SequenceTrimReview(projectId, expectedRevision, operationId, clipId, sourceStartUs, sourceEndUs,
                existing.project, null, null, emptyList(), true,
                "This exact selected trim is already saved locally; no duplicate history or media retry is needed.",
                alreadyAccepted = true)
        }
        check(existing.revision == expectedRevision) { "TRIM_STALE: Reload the accepted draft; the segment was not trimmed." }
        requireStableId(clipId)
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceTrimReview(projectId, expectedRevision, operationId, clipId, sourceStartUs, sourceEndUs,
                candidate, null, null, listOf(message), false,
                "Trim proposal was not saved. Original media, accepted ranges and fixed project-clock title, music and PNG remain unchanged.")
        if (existing.project.sequence.clips.none { it.id == clipId }) return blocked("TRIM_MISSING: The selected segment is absent.")
        if (existing.selectedClipId != clipId) return blocked("TRIM_SELECTION: Select the saved target segment before trimming.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("TRIM_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("TRIM_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceTrimFrame(plan, clipId)
            SequenceTrimReview(projectId, expectedRevision, operationId, clipId, sourceStartUs, sourceEndUs,
                proposed.project, plan, frameIndex, emptyList(), true,
                sequenceTrimSummary(existing.project, proposed.project, clipId) +
                    "\nOriginal media is never changed. Reviewed output ${plan.profile.width}×${plan.profile.height}, " +
                    "30/1 SDR AVC, profile ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("TRIM_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitTrimClip(review: SequenceTrimReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.TrimClip(review.clipId, review.sourceStartUs, review.sourceEndUs)
        if (acceptedTrimClipRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "TRIM_STALE: Review the retained trim proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Trim review has blocking diagnostics or no complete native candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "TRIM_SELECTION: Trim target is not the selected segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate && proposed.selectedClipId == review.clipId) {
            "Trim candidate or selected identity changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "trim-clip-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceTrimFrame(fresh, review.clipId) == review.frameIndex) {
                "Trim source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedTrimClipRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during trim revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedTrimClipRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.TrimClip,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Trim operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewAppendVideo(
        projectId: String, expectedRevision: Long, operationId: String, source: ProjectSource, clipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceAppendReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.AppendVideo(source, clipId)
        if (acceptedAppendRetry(existing, expectedRevision, operationId, action)) {
            return SequenceAppendReview(projectId, expectedRevision, operationId, source, clipId, existing.project,
                null, null, emptyList(), true,
                "This exact append is already saved locally; no duplicate source or media retry is needed.\n" +
                    sequenceAppendSummary(existing.project, source, clipId), alreadyAccepted = true)
        }
        check(existing.revision == expectedRevision) { "APPEND_STALE: Reload the accepted draft; no video was appended." }
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceAppendReview(projectId, expectedRevision, operationId, source, clipId, candidate, null, null,
                listOf(message), false, "Append proposal was not saved. All original media and the accepted graph remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("APPEND_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("APPEND_STRUCTURE: Revision or project clock overflows; accepted draft unchanged.")
        }
        return try {
            val pinId = "append-review-${UUID.randomUUID()}"
            exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
            val plan = try {
                preflightRenderSources(context, proposed.project, isCancelled)
                SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            } finally { exportJobs.unpinSources(pinId) }
            val frame = requireSequenceAppendFrame(plan, clipId)
            SequenceAppendReview(projectId, expectedRevision, operationId, source, clipId, proposed.project, plan, frame,
                emptyList(), true, sequenceAppendSummary(proposed.project, source, clipId) +
                    "\nReviewed complete graph: ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("APPEND_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitAppendVideo(review: SequenceAppendReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.AppendVideo(review.source, review.clipId)
        if (acceptedAppendRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "APPEND_STALE: Review the retained append again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Append review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed.project == review.candidate && proposed.selectedClipId == review.clipId) {
            "Append candidate changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "append-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            preflightRenderSources(context, proposed.project)
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceAppendFrame(fresh, review.clipId) == review.frameIndex) {
                "Append source/graphic/font/audio/frame proof changed after review. Accepted draft unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedAppendRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during append revalidation. Review again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedAppendRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.AppendVideo,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Append operation identity was accepted with different data; retain the saved draft and allocate a new identity."
        }
        return true
    }

    internal fun reviewMergeNext(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, rightClipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceMergeReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.MergeNextClip(clipId, rightClipId)
        if (acceptedMergeRetry(existing, expectedRevision, operationId, action)) {
            return SequenceMergeReview(projectId, expectedRevision, operationId, clipId, rightClipId, existing.project,
                null, null, emptyList(), true,
                "This exact merge is already saved locally; no second merge or media retry is needed.\n" +
                    sequenceMergeSummary(existing.project, clipId, rightClipId), alreadyAccepted = true)
        }
        check(existing.revision == expectedRevision) { "MERGE_STALE: Reload the accepted draft; no segments were merged." }
        requireStableId(clipId)
        requireStableId(rightClipId)
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceMergeReview(projectId, expectedRevision, operationId, clipId, rightClipId, candidate, null, null,
                listOf(message), false,
                "Merge proposal was not saved. All original media and the accepted graph remain unchanged.")
        if (existing.selectedClipId != clipId) return blocked("MERGE_SELECTION: Select the saved left segment before merging.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("MERGE_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("MERGE_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        val pinId = "merge-review-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            return try {
                val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
                val frameIndex = requireSequenceMergeFrame(plan, clipId)
                SequenceMergeReview(projectId, expectedRevision, operationId, clipId, rightClipId, proposed.project, plan, frameIndex,
                    emptyList(), true, sequenceMergeSummary(proposed.project, clipId, rightClipId) +
                        "\nOriginal media is never changed. Reviewed output ${plan.profile.width}×${plan.profile.height}, " +
                        "30/1 SDR AVC, profile ${plan.profile.name}.")
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                blocked("MERGE_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun commitMergeNext(review: SequenceMergeReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.MergeNextClip(review.clipId, review.rightClipId)
        if (acceptedMergeRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "MERGE_STALE: Review the retained merge proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Merge review has blocking diagnostics or no complete native candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "MERGE_SELECTION: Merge target is not the selected left segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate && proposed.selectedClipId == review.clipId) {
            "Merge candidate or resulting selection changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "merge-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceMergeFrame(fresh, review.clipId) == review.frameIndex) {
                "Merge source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedMergeRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during merge revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedMergeRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.MergeNextClip,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Merge operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewDuplicate(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, duplicateClipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceDuplicateReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.DuplicateClip(clipId, duplicateClipId)
        if (acceptedDuplicateRetry(existing, expectedRevision, operationId, action)) {
            return SequenceDuplicateReview(projectId, expectedRevision, operationId, clipId, duplicateClipId, existing.project,
                null, null, emptyList(), true,
                "This exact duplication is already saved locally; no second duplicate or media retry is needed.\n" +
                    sequenceDuplicateSummary(existing.project, duplicateClipId), alreadyAccepted = true)
        }
        check(existing.revision == expectedRevision) { "DUPLICATE_STALE: Reload the accepted draft; the segment was not duplicated." }
        requireStableId(clipId)
        requireStableId(duplicateClipId)
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceDuplicateReview(projectId, expectedRevision, operationId, clipId, duplicateClipId, candidate, null, null,
                listOf(message), false,
                "Duplicate proposal was not saved. All original media, accepted order and project-clock title, music and PNG timing remain unchanged.")
        if (existing.project.sequence.clips.none { it.id == clipId }) return blocked("DUPLICATE_MISSING: The segment is absent.")
        if (existing.selectedClipId != clipId) return blocked("DUPLICATE_SELECTION: Select the saved target segment before duplicating.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("DUPLICATE_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("DUPLICATE_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceDuplicateFrame(plan, duplicateClipId)
            SequenceDuplicateReview(projectId, expectedRevision, operationId, clipId, duplicateClipId, proposed.project, plan, frameIndex,
                emptyList(), true, sequenceDuplicateSummary(proposed.project, duplicateClipId) +
                    "\nOriginal media is never changed. Reviewed output ${plan.profile.width}×${plan.profile.height}, " +
                    "30/1 SDR AVC, profile ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("DUPLICATE_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitDuplicate(review: SequenceDuplicateReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.DuplicateClip(review.clipId, review.duplicateClipId)
        if (acceptedDuplicateRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "DUPLICATE_STALE: Review the retained duplicate proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Duplicate review has blocking diagnostics or no complete native candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "DUPLICATE_SELECTION: Duplicate target is not the selected segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate && proposed.selectedClipId == review.duplicateClipId) {
            "Duplicate candidate or resulting selection changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "duplicate-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceDuplicateFrame(fresh, review.duplicateClipId) == review.frameIndex) {
                "Duplicate source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedDuplicateRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during duplicate revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedDuplicateRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.DuplicateClip,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Duplicate operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewMove(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, targetIndex: Int,
        isCancelled: () -> Boolean = { false },
    ): SequenceMoveReview {
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.MoveClip(clipId, targetIndex)
        if (acceptedMoveRetry(existing, expectedRevision, operationId, action)) {
            return SequenceMoveReview(projectId, expectedRevision, operationId, clipId, targetIndex, existing.project,
                null, null, emptyList(), true,
                "This exact move is already saved locally; no duplicate history or media retry is needed.\n" +
                    sequenceMoveSummary(existing.project, clipId), alreadyAccepted = true)
        }
        check(existing.revision == expectedRevision) { "MOVE_STALE: Reload the accepted draft; the segment was not moved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceMoveReview(projectId, expectedRevision, operationId, clipId, targetIndex, candidate, null, null,
                listOf(message), false,
                "Move proposal was not saved. All original media, accepted order and project-clock title, music and PNG timing remain unchanged.")
        if (existing.project.sequence.clips.none { it.id == clipId }) return blocked("MOVE_MISSING: The segment is absent.")
        if (existing.selectedClipId != clipId) return blocked("MOVE_SELECTION: Select the saved target segment before reviewing its move.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("MOVE_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("MOVE_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceMoveFrame(plan, clipId)
            SequenceMoveReview(projectId, expectedRevision, operationId, clipId, targetIndex, proposed.project, plan, frameIndex,
                emptyList(), true,
                sequenceMoveSummary(proposed.project, clipId) + "\nOnly segment order and gap-free project starts change. " +
                    "Every stable ID, source range, speed, picture and sound is unchanged. " +
                    "Title, music and PNG layers retain fixed project-clock timing and order. Original media is never changed. " +
                    "Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("MOVE_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitMove(review: SequenceMoveReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.MoveClip(review.clipId, review.targetIndex)
        if (acceptedMoveRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "MOVE_STALE: Review the retained move proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Move review has blocking diagnostics or no complete native candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "MOVE_SELECTION: Move target is not the selected segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate && proposed.selectedClipId == review.clipId) {
            "Move candidate or resulting selection changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "move-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceMoveFrame(fresh, review.clipId) == review.frameIndex) {
                "Move source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedMoveRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during move revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedMoveRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.MoveClip,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Move operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewDelete(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String,
        isCancelled: () -> Boolean = { false },
    ): SequenceDeleteReview {
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.DeleteClip(clipId)
        if (acceptedDeleteRetry(existing, expectedRevision, operationId, action)) {
            return SequenceDeleteReview(projectId, expectedRevision, operationId, clipId, existing.project,
                null, null, emptyList(), true,
                "This exact delete operation is already saved locally; no duplicate history or media retry is needed.",
                alreadyAccepted = true, selectedClipId = existing.selectedClipId)
        }
        check(existing.revision == expectedRevision) { "DELETE_STALE: Reload the accepted draft; the segment was not deleted." }
        fun blocked(message: String, candidate: EditProject? = null, selectedClipId: String? = null) =
            SequenceDeleteReview(projectId, expectedRevision, operationId, clipId, candidate, null, null,
                listOf(message), false,
                "Delete proposal was not saved. All original media, accepted segments and project-clock title, music and PNG timing remain unchanged.",
                selectedClipId = selectedClipId)
        if (existing.project.sequence.clips.none { it.id == clipId }) return blocked(
            "DELETE_MISSING: The segment is absent; there is no delete change to save.")
        if (existing.selectedClipId != clipId) return blocked(
            "DELETE_SELECTION: Select the saved target segment before reviewing deletion.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("DELETE_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("DELETE_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceDeleteFrame(plan, requireNotNull(proposed.selectedClipId))
            SequenceDeleteReview(projectId, expectedRevision, operationId, clipId, proposed.project, plan, frameIndex,
                emptyList(), true,
                "Delete the selected segment and close its ${existing.project.outputDurationUs - proposed.project.outputDurationUs} us gap. " +
                    "Complete project ${existing.project.outputDurationUs} → ${proposed.project.outputDurationUs} us. " +
                    "Select the next segment to the right, or the previous segment at the end. " +
                    "Every surviving source range, speed, picture and sound is unchanged. Title, music and PNG layers retain fixed project-clock timing; none was trimmed or retimed. " +
                    "Original media is never changed. Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}.",
                selectedClipId = proposed.selectedClipId)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("DELETE_RENDER_UNAVAILABLE: ${error.message}", proposed.project, proposed.selectedClipId)
        }
    }

    internal fun commitDelete(review: SequenceDeleteReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.DeleteClip(review.clipId)
        if (acceptedDeleteRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "DELETE_STALE: Review the retained delete proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null && review.selectedClipId != null) {
            "Delete review has blocking diagnostics or no complete native candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "DELETE_SELECTION: Delete target is not the selected segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate && proposed.selectedClipId == review.selectedClipId) {
            "Delete candidate or resulting selection changed after review."
        }
        ProjectEditStateJson.encode(proposed)
        val pinId = "delete-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceDeleteFrame(fresh, review.selectedClipId) == review.frameIndex) {
                "Delete source/graphic/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedDeleteRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during delete revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedDeleteRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.DeleteClip,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Delete operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewSpeed(
        id: String, expectedRevision: Long, operationId: String, clipId: String, speed: ClipSpeed,
        isCancelled: () -> Boolean = { false },
    ): SequenceSpeedReview {
        requireStableId(clipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(id)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetSpeed(clipId, speed)
        if (acceptedSpeedRetry(existing, expectedRevision, operationId, action)) {
            return SequenceSpeedReview(id, expectedRevision, operationId, clipId, speed, existing.project,
                null, null, emptyList(), true,
                "This exact speed operation is already saved locally; no duplicate history or native review is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale speed review. Reload the accepted draft; the proposed speed was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            SequenceSpeedReview(id, expectedRevision, operationId, clipId, speed, candidate, null, null,
                listOf(message), false, "Speed proposal was not saved. Source media, title and music timing remain unchanged.")
        if (existing.selectedClipId != clipId) return blocked("SPEED_SELECTION: Select the saved target segment before reviewing speed.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("SPEED_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("SPEED_STRUCTURE: The edit revision or clock overflows; the accepted draft is unchanged.")
        }
        if (proposed == existing) return blocked("SPEED_NO_CHANGE: The selected speed is already accepted.", existing.project)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceSpeedFrame(plan, clipId)
            val beforeClip = existing.project.sequence.clips.single { it.id == clipId }
            val afterClip = proposed.project.sequence.clips.single { it.id == clipId }
            SequenceSpeedReview(id, expectedRevision, operationId, clipId, speed, proposed.project, plan, frameIndex,
                emptyList(), true,
                "Selected segment speed ${speed.numerator}/${speed.denominator}x: source ${afterClip.sourceStartUs}–${afterClip.sourceEndUs} us; " +
                    "output ${beforeClip.durationUs} → ${afterClip.durationUs} us. Complete project ${proposed.project.outputDurationUs} us; " +
                    "downstream segments move gap-free. Source audio follows speed with natural pitch shift, not pitch preservation. " +
                    "Title and music retain fixed project-clock timing; neither was trimmed or retimed. " +
                    "Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("SPEED_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        }
    }

    internal fun commitSpeed(review: SequenceSpeedReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetSpeed(review.clipId, review.speed)
        if (acceptedSpeedRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale speed commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null && review.frameIndex != null) {
            "Speed review has blocking diagnostics or no complete candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "Speed target is not the selected segment." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Speed candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "speed-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireSequenceSpeedFrame(fresh, review.clipId) == review.frameIndex) {
                "Speed source/font/audio/frame proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedSpeedRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during speed revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedSpeedRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetSpeed,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Speed operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewSplit(
        id: String, expectedRevision: Long, operationId: String, rightClipId: String,
        projectSplitUs: Long, isCancelled: () -> Boolean = { false },
    ): SequenceSplitReview {
        requireStableId(rightClipId)
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) { read(projectFile(id)) ?: throw IOException("Project file is missing.") }
        acceptedSplitRetry(existing, expectedRevision, operationId, rightClipId, projectSplitUs)?.let { action ->
            return SequenceSplitReview(id, expectedRevision, operationId, action.clipId, rightClipId, projectSplitUs,
                existing.project.sequence.clips.single { it.id == rightClipId }.sourceStartUs,
                null, existing.project, null, emptyList(), true,
                "This exact split is already saved locally; no duplicate history or native review is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale split review. Reload the accepted draft; the retained split was not saved." }
        val clipId = existing.selectedClipId
        fun blocked(message: String, candidate: EditProject? = null, sourceSplitUs: Long? = null) =
            SequenceSplitReview(id, expectedRevision, operationId, clipId, rightClipId, projectSplitUs,
                sourceSplitUs, null, candidate, null, listOf(message), false,
                "Split proposal was not saved. Original media, duration, canvas, title and audio remain unchanged.")
        if (clipId == null) return blocked("SPLIT_SELECTION: Select a saved segment before reviewing a split.")
        val action = EditAction.SplitClip(clipId, projectSplitUs, rightClipId)
        val proposed = try {
            require(existing.project.sequence.clips.size < 10) { "RENDER_GRAPH_CAP: A split cannot create clip eleven; the existing ten-clip profile is unchanged." }
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("SPLIT_STRUCTURE: ${error.message}")
        }
        val sourceSplitUs = existing.project.sequence.clips.single { it.id == clipId }.sourceTimeUs(projectSplitUs)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frameIndex = requireSequenceSplitFrame(plan, action, sourceSplitUs)
            val left = proposed.project.sequence.clips.single { it.id == clipId }
            val right = proposed.project.sequence.clips.single { it.id == rightClipId }
            SequenceSplitReview(id, expectedRevision, operationId, clipId, rightClipId, projectSplitUs,
                sourceSplitUs, frameIndex, proposed.project, plan, emptyList(), true,
                "Split selected segment $clipId at project $projectSplitUs us / source $sourceSplitUs us, " +
                    "scheduled frame $frameIndex. Left ${left.durationUs} us; right ${right.durationUs} us. " +
                    "Complete duration ${proposed.project.outputDurationUs} us and downstream placement are unchanged. " +
                    "Reviewed output ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC, profile ${plan.profile.name}. " +
                    (if (existing.project.sequence.canvas == null)
                        "Legacy null canvas uses the existing landscape FIT render profile; no canvas was adopted. " else
                        "The accepted canvas and profile are unchanged. ") +
                    "Clip visuals/audio are inherited; project-clock title and music timing are unchanged.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("SPLIT_RENDER_UNAVAILABLE: ${error.message}", proposed.project, sourceSplitUs)
        }
    }

    internal fun commitSplit(review: SequenceSplitReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        acceptedSplitRetry(existing, review.expectedRevision, review.operationId, review.rightClipId, review.projectSplitUs)?.let {
            require(review.clipId == it.clipId) { "Accepted split target differs from the retained review." }
            return existing
        }
        check(existing.revision == review.expectedRevision) { "Stale split commit. Review the retained split again." }
        require(!review.alreadyAccepted && review.canApply && review.clipId != null && review.plan != null) {
            "Split review has blocking diagnostics or no complete candidate proof."
        }
        require(existing.selectedClipId == review.clipId) { "Split target is not the currently selected segment." }
        require(existing.project.sequence.clips.size < 10) { "RENDER_GRAPH_CAP: A split cannot create clip eleven." }
        val action = EditAction.SplitClip(review.clipId, review.projectSplitUs, review.rightClipId)
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed.project == review.candidate) { "Split candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val sourceSplitUs = existing.project.sequence.clips.single { it.id == review.clipId }.sourceTimeUs(review.projectSplitUs)
        require(sourceSplitUs == review.sourceSplitUs) { "Split source mapping changed after review." }
        val pinId = "split-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan &&
                requireSequenceSplitFrame(fresh, action, sourceSplitUs) == review.frameIndex) {
                "Split source/font/audio/frame proof changed after review. The saved draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                acceptedSplitRetry(current, review.expectedRevision, review.operationId, review.rightClipId, review.projectSplitUs)?.let {
                    require(it == action) { "Accepted split differs from the retained review." }
                    return@synchronized current
                }
                check(current == existing) { "Selection or revision changed during split revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun acceptedSplitRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String,
        rightClipId: String, projectSplitUs: Long,
    ): EditAction.SplitClip? {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return null
        val action = receipt.action
        require(receipt.expectedRevision == expectedRevision && action is EditAction.SplitClip &&
            action.rightClipId == rightClipId && action.projectTimeUs == projectSplitUs) {
            "Split operation identity was accepted with different data; retain the saved draft and allocate a new operation identity."
        }
        return action
    }

    internal fun reviewSelectedSound(
        projectId: String, expectedRevision: Long, operationId: String, clipId: String, audio: ClipAudio,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        val existing = synchronized(storageAccess) { read(projectFile(projectId)) ?: throw IOException("Project file is missing.") }
        val change = AudioChange(mapOf(clipId to audio), MusicEdit.Keep)
        val action = EditAction.SetAudio(change)
        if (acceptedAudioRetry(existing, expectedRevision, operationId, action)) {
            return AudioReview(projectId, expectedRevision, operationId, change, existing.project,
                null, null, emptyList(), true, false, false,
                "This exact selected-sound operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale sound review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            AudioReview(projectId, expectedRevision, operationId, change, candidate, null, null,
                listOf(message), false, false, false,
                "Sound proposal was not saved. Other clips, timing, speed, pictures, canvas, PNG layers, title and music remain unchanged.")
        if (existing.selectedClipId != clipId) return blocked("AUDIO_SELECTION: Select the saved target segment before reviewing its source sound.")
        val proposed = try {
            EditCommands.applySelectedSound(existing, expectedRevision, operationId, clipId, audio)
                .also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("AUDIO_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("AUDIO_STRUCTURE: The edit revision overflows; the accepted draft is unchanged.")
        }
        val changed = proposed != existing
        val unchanged = if (changed) emptyList() else listOf("AUDIO_NO_CHANGE: The selected source mute/gain values are already saved.")
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val analysis = plan.audioMixProof?.analysis
            val clipped = analysis?.hasClipping == true
            AudioReview(projectId, expectedRevision, operationId, change, proposed.project, plan, analysis,
                unchanged + if (clipped) listOf("AUDIO_CLIPPING: ${analysis!!.clippingSampleCount} overrange channel-samples. Save is allowed; reduce gains before Listen/export.")
                else emptyList(), changed, analysis != null && analysis.outputChannels > 0 && !clipped, !clipped,
                (if (!changed) "Accepted audio is unchanged; Listen needs no duplicate save/history. " else "") +
                    "Only the selected segment's source mute/gain changes. Other clips, source/project ranges, speed, pictures, canvas, PNG layers, title and music remain unchanged. " +
                    "Source video ${plan.videoSources.joinToString { "${it.width}×${it.height}" }} → " +
                    "qualified rendered profile ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC Baseline L3.1; " +
                    (plan.audioMixProof?.receiptText ?: "Default source audio restored; export still requires independent review."))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            AudioReview(projectId, expectedRevision, operationId, change, proposed.project, null, null,
                unchanged + "AUDIO_REVIEW_UNAVAILABLE: ${error.message}", false, false, false,
                "Audio proposal was not saved. Unsupported/missing media was not omitted or converted.")
        }
    }

    internal fun commitSelectedSound(review: AudioReview): ProjectEditState {
        require(review.change.clips.size == 1 && review.change.music == MusicEdit.Keep &&
            review.change.secondMusic == MusicEdit.Keep && review.change.overlayAudio == null) {
            "Selected sound must change exactly one segment's source audio and keep music unchanged."
        }
        val clipId = review.change.clips.keys.single()
        val audio = review.change.clips.getValue(clipId)
        val action = EditAction.SetAudio(review.change)
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        if (acceptedAudioRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale sound commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.candidate != null && review.plan != null) {
            "Sound review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.applySelectedSound(existing, review.expectedRevision, review.operationId, clipId, audio)
        require(proposed != existing && proposed.project == review.candidate) { "Selected-sound candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "selected-sound-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && fresh.audioMixProof?.analysis == review.analysis) {
                "Sound source/graphic/font/decoder/PCM proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedAudioRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during sound revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun reviewSequenceMusic(
        projectId: String, expectedRevision: Long, operationId: String, change: AudioChange,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        requireSequenceMusic(change)
        val existing = synchronized(storageAccess) {
            read(projectFile(projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetAudio(change)
        if (acceptedAudioRetry(existing, expectedRevision, operationId, action)) {
            return AudioReview(projectId, expectedRevision, operationId, change, existing.project,
                null, null, emptyList(), true, false, false,
                "This exact project-music operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale project-music review. The retained proposal was not saved." }
        fun blocked(reason: String, candidate: EditProject? = null) =
            AudioReview(projectId, expectedRevision, operationId, change, candidate, null, null,
                listOf(reason), false, false, false,
                "Music was not saved. All clips, source sound, timing, speed, pictures, PNG layers, title and canvas remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("AUDIO_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("AUDIO_STRUCTURE: The edit revision overflows.")
        }
        if (metadataOnlyMusicRemoval(existing.project, proposed.project, change)) {
            return reviewAudio(projectId, expectedRevision, operationId, change, isCancelled)
        }
        val pinId = "sequence-music-review-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val analysis = plan.audioMixProof?.analysis
            val clipped = analysis?.hasClipping == true
            return AudioReview(projectId, expectedRevision, operationId, change, proposed.project, plan, analysis,
                if (clipped) listOf("AUDIO_CLIPPING: ${analysis!!.clippingSampleCount} overrange channel-samples. Save is allowed; reduce gains before Listen/export.")
                else emptyList(), proposed != existing,
                analysis != null && analysis.outputChannels > 0 && !clipped, !clipped,
                "Two independent fixed project-clock music slots; not linked to the selected segment. " +
                    "All clips, timing, speed, source sound, pictures, PNG layers, title and canvas remain unchanged. " +
                    (plan.audioMixProof?.receiptText ?: "Default source audio restored; export still requires independent review."))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            return blocked("AUDIO_REVIEW_UNAVAILABLE: ${error.message}", proposed.project)
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun commitSequenceMusic(review: AudioReview): ProjectEditState {
        requireSequenceMusic(review.change)
        if (review.plan == null && review.analysis == null) return commitAudio(review)
        val existing = synchronized(storageAccess) {
            read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetAudio(review.change)
        if (acceptedAudioRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale project-music commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.candidate != null && review.plan != null) {
            "Music review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Project-music candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "sequence-music-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && fresh.audioMixProof?.analysis == review.analysis) {
                "Project-music source/graphic/font/decoder/PCM proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedAudioRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during project-music revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun requireSequenceMusic(change: AudioChange) {
        require(change.clips.isEmpty() && change.overlayAudio == null &&
            (change.music != MusicEdit.Keep || change.secondMusic != MusicEdit.Keep)) {
            "Project music changes only its fixed imported-audio slots; base and PiP source audio must remain unchanged."
        }
    }

    internal fun reviewAudio(
        id: String, expectedRevision: Long, operationId: String, change: AudioChange,
        isCancelled: () -> Boolean = { false },
    ): AudioReview {
        val existing = synchronized(storageAccess) { read(projectFile(id)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetAudio(change)
        if (acceptedAudioRetry(existing, expectedRevision, operationId, action)) {
            return AudioReview(id, expectedRevision, operationId, change, existing.project,
                null, null, emptyList(), true, false, false,
                "This exact audio operation is already saved locally; no duplicate history is needed.", true)
        }
        check(expectedRevision == existing.revision) { "Stale audio review. Reload the accepted draft; proposed audio was not saved." }
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        }
        catch (error: IllegalArgumentException) {
            return AudioReview(id, expectedRevision, operationId, change, null, null, null,
                listOf("AUDIO_STRUCTURE: ${error.message}"), false, false, false, "Saved audio is unchanged.")
        }
        val changed = proposed != existing
        if (changed && metadataOnlyMusicRemoval(existing.project, proposed.project, change)) {
            return AudioReview(id, expectedRevision, operationId, change, proposed.project, null, null,
                emptyList(), changed, false, false, "Remove only the specified music slot as one reversible metadata edit. Other sound lanes, video, canvas and title remain unchanged; missing media is not needed.")
        }
        val pinId = "audio-review-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val analysis = plan.audioMixProof?.analysis
            val clipped = analysis?.hasClipping == true
            AudioReview(id, expectedRevision, operationId, change, proposed.project, plan, analysis,
                if (clipped) listOf("AUDIO_CLIPPING: ${analysis!!.clippingSampleCount} overrange channel-samples. Save is allowed; reduce gains before Listen/export.")
                else emptyList(), changed, analysis != null && analysis.outputChannels > 0 && !clipped, !clipped,
                (if (!changed) "Accepted audio is unchanged; Listen needs no duplicate save/history. " else "") +
                    "Source video ${plan.videoSources.joinToString { "${it.width}×${it.height}" }} → " +
                    "qualified rendered profile ${plan.profile.width}×${plan.profile.height}, 30/1 SDR AVC Baseline L3.1; " +
                    "the existing canvas is unchanged. " + (plan.audioMixProof?.receiptText ?: "Default source audio restored; export still requires independent review."))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            AudioReview(id, expectedRevision, operationId, change, proposed.project, null, null,
                listOf("AUDIO_REVIEW_UNAVAILABLE: ${error.message}"), false, false, false,
                "Audio proposal was not saved. Unsupported/missing media was not omitted or converted.")
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun commitAudio(review: AudioReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetAudio(review.change)
        if (acceptedAudioRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale audio commit. Review the retained proposal again." }
        require(review.canApply && review.candidate != null) { "Audio review has blocking diagnostics." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Audio candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinStore = ExportJobStore(context)
        val pinId = "audio-commit-${UUID.randomUUID()}"
        pinStore.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            if (metadataOnlyMusicRemoval(existing.project, proposed.project, review.change)) {
                require(review.plan == null && review.analysis == null) { "Metadata removal cannot carry an unrelated proof." }
            } else {
                val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
                require(fresh == review.plan && fresh.audioMixProof?.analysis == review.analysis) {
                    "Audio source/decoder/PCM proof changed after review. The saved draft is unchanged."
                }
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedAudioRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Audio revision changed during native revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { pinStore.unpinSources(pinId) }
    }

    private fun metadataOnlyMusicRemoval(before: EditProject, after: EditProject, change: AudioChange): Boolean =
        before.sequence.clips == after.sequence.clips && before.sequence.videoOverlay == after.sequence.videoOverlay &&
            listOf(change.music, change.secondMusic).all { it == MusicEdit.Keep || it == MusicEdit.Remove } &&
            listOf(change.music, change.secondMusic).any { it == MusicEdit.Remove }

    private fun acceptedAudioRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetAudio,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Audio operation identity was accepted with different data; allocate a new operation identity."
        }
        return true
    }

    internal fun reviewVideoOverlay(
        projectId: String, expectedRevision: Long, operationId: String, change: VideoOverlayChange,
        isCancelled: () -> Boolean = { false },
    ): VideoOverlayReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) {
            read(projectFile(projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetVideoOverlay(change)
        if (acceptedVideoOverlayRetry(existing, expectedRevision, operationId, action)) {
            return VideoOverlayReview(projectId, expectedRevision, operationId, change, existing.project, null, null,
                emptyList(), true, "This exact PiP operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale PiP review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            VideoOverlayReview(projectId, expectedRevision, operationId, change, candidate, null, null, listOf(message),
                false, "The PiP proposal was not saved. All accepted clips, timing, captions, sound, PNG layers, title and canvas remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked("VIDEO_OVERLAY_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("VIDEO_OVERLAY_STRUCTURE: The edit revision or interval overflows; the accepted draft is unchanged.")
        }
        if (proposed == existing) return blocked("VIDEO_OVERLAY_NO_CHANGE: The proposed PiP is already saved.", existing.project)
        val pinId = "video-overlay-review-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris + existing.project.renderSourceUris)
        try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frame = requireVideoOverlayFrame(plan, existing)
            val analysis = plan.audioMixProof?.analysis
            val diagnostics = if (analysis?.hasClipping == true) listOf(
                "AUDIO_CLIPPING: ${analysis.clippingSampleCount} overrange channel-samples. Save is allowed; Listen/export are blocked until gains are reduced and the mix is reviewed again."
            ) else emptyList()
            return VideoOverlayReview(projectId, expectedRevision, operationId, change, proposed.project, plan, frame,
                diagnostics, true, (if (change.overlay == null) "Remove PiP and its source sound; restore the unchanged base picture. "
                    else "One independent project-clock video overlay. ${videoOverlayAudioReceipt(change.overlay.audio)} ") +
                    "Sequence duration, base picture/audio, both imported-audio slots, all PNG layers, captions, title and canvas remain unchanged. " +
                    (if (proposed.project.requiresLayeredVideoRender)
                        "A normal sequential base and independent PiP require the native layered source-PTS/capacity proof; " +
                            "a simultaneous dissolve admits at most three video decoder roles and one video encoder. "
                    else "One normal-speed base and one normal-speed overlay retain the existing two-decoder profile. ") +
                    (plan.audioMixProof?.receiptText ?: "Default source audio is retained; Listen/export still requires an independent audio review."))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            return blocked("VIDEO_OVERLAY_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun commitVideoOverlay(review: VideoOverlayReview): ProjectEditState {
        val existing = synchronized(storageAccess) {
            read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetVideoOverlay(review.change)
        if (acceptedVideoOverlayRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale PiP commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "PiP review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "PiP candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "video-overlay-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris + existing.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireVideoOverlayFrame(fresh, existing) == review.frameIndex) {
                "PiP source/graphic/audio/font/native proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedVideoOverlayRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during PiP revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun requireVideoOverlayFrame(plan: SequenceRenderPlan, previous: ProjectEditState): Int {
        val overlay = plan.project.sequence.videoOverlay
        if (overlay != null) {
            plan.layeredVideoProof?.let { proof ->
                proof.requireMatches(plan)
                val middle = overlay.projectStartUs + overlay.durationUs / 2
                return (0 until proof.mapping.frameCount).filter {
                    val time = proof.mapping.frame(it).projectTimeUs
                    time >= overlay.projectStartUs && time < overlay.projectEndUs
                }.minByOrNull { kotlin.math.abs(proof.mapping.frame(it).projectTimeUs - middle) }
                    ?: throw IllegalArgumentException("VIDEO_OVERLAY_FRAME_GRID: The overlay has no admitted layered output frame.")
            }
            val proof = requireNotNull(plan.videoOverlayProof) { "The native PiP source-PTS proof is missing." }
            proof.requireMatches(plan)
            val middle = overlay.projectStartUs + overlay.durationUs / 2
            return (0 until proof.mapping.frameCount).filter {
                val time = proof.mapping.frame(it).projectTimeUs
                time >= overlay.projectStartUs && time < overlay.projectEndUs
            }.minByOrNull { kotlin.math.abs(proof.mapping.frame(it).projectTimeUs - middle) }
                ?: throw IllegalArgumentException("VIDEO_OVERLAY_FRAME_GRID: The overlay has no admitted output frame.")
        }
        require(plan.videoOverlayProof == null && plan.layeredVideoProof == null) { "PiP removal cannot carry an unrelated overlay proof." }
        val boundary = previous.project.sequence.videoOverlay?.projectStartUs ?: 0L
        return (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).projectTimeUs >= boundary }
            ?: throw IllegalArgumentException("VIDEO_OVERLAY_FRAME_GRID: Removal has no admitted base hard-cut frame.")
    }

    private fun acceptedVideoOverlayRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetVideoOverlay,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "PiP operation identity was accepted with different data; retain the saved graph and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewTransition(
        projectId: String, expectedRevision: Long, operationId: String, change: TransitionChange,
        isCancelled: () -> Boolean = { false },
    ): TransitionReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) {
            read(projectFile(projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetTransition(change)
        if (acceptedTransitionRetry(existing, expectedRevision, operationId, action)) {
            return TransitionReview(projectId, expectedRevision, operationId, change, existing.project, null, null,
                emptyList(), true,
                "This exact transition operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale transition review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(message: String, candidate: EditProject? = null) =
            TransitionReview(projectId, expectedRevision, operationId, change, candidate, null, null, listOf(message), false,
                "The transition proposal was not saved. All accepted clips, timing, captions, sound, PNG layers, title and canvas remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: TransitionHandleBoundsException) {
            val transition = requireNotNull(change.transition)
            val diagnostic = try {
                val baseline = transitionProject(existing.project, TransitionChange(null))
                val plan = SequenceRenderPlanner(context).plan(baseline, existing.revision, isCancelled = isCancelled)
                CrossDissolveMapping(baseline, plan.videoSources, transition.outgoingClipId, transition.incomingClipId)
                "TRANSITION_STRUCTURE: ${error.message}"
            } catch (cancelled: CancellationException) { throw cancelled } catch (proofError: Exception) {
                if (proofError is CrossDissolveHandleException) proofError.message!!
                else "TRANSITION_STRUCTURE: ${error.message}\nTRANSITION_HANDLE_REVIEW_UNAVAILABLE: ${proofError.message}"
            }
            return blocked(diagnostic)
        } catch (error: IllegalArgumentException) {
            return blocked("TRANSITION_STRUCTURE: ${error.message}")
        } catch (error: ArithmeticException) {
            return blocked("TRANSITION_STRUCTURE: The edit revision overflows; the accepted draft is unchanged.")
        }
        if (proposed == existing) return blocked("TRANSITION_NO_CHANGE: The proposed transition is already saved.", existing.project)
        val pinId = "transition-review-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris + existing.project.renderSourceUris)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frame = requireTransitionFrame(plan, existing)
            TransitionReview(projectId, expectedRevision, operationId, change, proposed.project, plan, frame, emptyList(), true,
                (if (change.transition == null) "Remove the cross-dissolve; restore the unchanged visual hard cut. "
                    else "Fixed six-frame (0.2 s) centered cross-dissolve using three explicitly admitted source-handle frames on each side. ") +
                    "Sequence duration, every source/project range and the hard-cut audio remain unchanged. " +
                    "The complete picture, independent PiP, PNG, caption, title and both imported-audio slots are retained. " +
                    "No canvas, source size, source clock or catalog capacity was changed.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked("TRANSITION_RENDER_UNAVAILABLE: ${error.message}", proposed.project)
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun commitTransition(review: TransitionReview): ProjectEditState {
        val existing = synchronized(storageAccess) {
            read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetTransition(review.change)
        if (acceptedTransitionRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale transition commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Transition review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Transition candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "transition-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris + existing.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireTransitionFrame(fresh, existing) == review.frameIndex) {
                "Transition source/handle/graphic/audio/font/native proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedTransitionRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during transition revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun requireTransitionFrame(plan: SequenceRenderPlan, previous: ProjectEditState): Int {
        plan.layeredVideoProof?.let { proof ->
            proof.requireMatches(plan)
            val transition = plan.project.sequence.crossDissolve
            if (transition != null) return requireNotNull(proof.mapping.seamFrame) {
                "TRANSITION_FRAME_GRID: The layered proof has no admitted dissolve midpoint."
            }
            val incomingId = transition?.incomingClipId ?: previous.project.sequence.crossDissolve?.incomingClipId
            val boundary = plan.project.sequence.clips.firstOrNull { it.id == incomingId }?.projectStartUs
                ?: plan.project.sequence.clips.firstOrNull { it.id == previous.selectedClipId }?.projectStartUs
                ?: throw IllegalArgumentException("TRANSITION_FRAME_GRID: Layered review has no retained seam or selected segment.")
            return (0 until proof.mapping.frameCount).minByOrNull {
                kotlin.math.abs(proof.mapping.frame(it).projectTimeUs - boundary)
            } ?: throw IllegalArgumentException("TRANSITION_FRAME_GRID: Layered review has no admitted output frame.")
        }
        plan.project.sequence.crossDissolve?.let { transition ->
            val proof = requireNotNull(plan.transitionProof) { "The native cross-dissolve source-handle proof is missing." }
            require(proof.mapping.outgoingClip.id == transition.outgoingClipId &&
                proof.mapping.incomingClip.id == transition.incomingClipId) {
                "The native cross-dissolve proof does not match the candidate seam."
            }
            return proof.mapping.seamFrame
        }
        require(plan.transitionProof == null) { "Transition removal cannot carry an unrelated transition proof." }
        val oldIncoming = previous.project.sequence.crossDissolve?.incomingClipId
        return (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == oldIncoming }
            ?: (0 until plan.schedule.frameCount).firstOrNull { plan.schedule.frame(it).clipId == previous.selectedClipId }
            ?: throw IllegalArgumentException("TRANSITION_FRAME_GRID: Removal has no admitted seam or selected-segment frame.")
    }

    private fun acceptedTransitionRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetTransition,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Transition operation identity was accepted with different data; retain the saved graph and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewCaptions(
        projectId: String, expectedRevision: Long, operationId: String, change: CaptionChange,
        isCancelled: () -> Boolean = { false },
    ): CaptionReview {
        require(operationId.isNotBlank() && expectedRevision >= 0)
        val existing = synchronized(storageAccess) {
            read(projectFile(projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetCaptions(change)
        if (acceptedCaptionRetry(existing, expectedRevision, operationId, action)) {
            return CaptionReview(projectId, expectedRevision, operationId, change, existing.project, null, null,
                emptyList(), true,
                "This exact manual-caption operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale caption review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(diagnostics: List<String>, candidate: EditProject? = null) =
            CaptionReview(projectId, expectedRevision, operationId, change, candidate, null, null, diagnostics, false,
                "Manual captions were not saved. All source media, accepted cues, clips, timing, sound, PNG layers, title and canvas remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked(listOf("CAPTION_STRUCTURE: ${error.message}"))
        } catch (error: ArithmeticException) {
            return blocked(listOf("CAPTION_STRUCTURE: The edit revision overflows; the accepted draft is unchanged."))
        }
        if (proposed == existing) return blocked(listOf("CAPTION_NO_CHANGE: The proposed manual captions are already accepted."), existing.project)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val frame = requireCaptionFrame(plan, change.track)
            val warnings = buildList {
                if (plan.audioMixProof?.analysis?.hasClipping == true)
                    add("AUDIO_CLIPPING: Source/music overrange samples remain in the complete graph. Reduce sound gains before export.")
            }
            CaptionReview(projectId, expectedRevision, operationId, change, proposed.project, plan, frame, warnings, true,
                (if (existing.project.sequence.canvas == null && change.track != null)
                    "Explicit adoption: default landscape 1280×720 black canvas; captions and canvas save as one undoable edit. " else "") +
                    (plan.captionProof?.receiptText ?: "Remove manual captions; retain the accepted canvas and complete native graph. ") +
                    "User-written cues use non-overlapping end-exclusive project microseconds and one shared basic style. " +
                    "Stack: video, PNG layers, captions, existing title. All clips, source/project ranges, speed, sound, graphics and title remain unchanged.")
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked(if (error is TitleLayoutException) error.diagnostics
                else listOf("CAPTION_RENDER_UNAVAILABLE: ${error.message}"), proposed.project)
        }
    }

    internal fun commitCaptions(review: CaptionReview): ProjectEditState {
        val existing = synchronized(storageAccess) {
            read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetCaptions(review.change)
        if (acceptedCaptionRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale caption commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null &&
            review.frameIndex != null && review.candidate != null) {
            "Caption review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Caption candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "caption-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && requireCaptionFrame(fresh, review.change.track) == review.frameIndex) {
                "Caption source/graphic/audio/font/layout/raster proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedCaptionRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during caption revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    private fun requireCaptionFrame(plan: SequenceRenderPlan, track: CaptionTrack?): Int {
        require(plan.project.sequence.captionTrack == track) { "Caption candidate and native graph differ." }
        if (track == null) {
            require(plan.captionProof == null) { "Caption removal cannot carry a caption proof." }
            require(plan.schedule.frameCount > 0) { "Caption removal has no native output frame." }
            return 0
        }
        val proof = requireNotNull(plan.captionProof) { "The native caption font/layout/raster proof is missing." }
        require(proof.cues.map { it.cueId } == track.cues.map { it.id }) { "Native caption proof does not cover every ordered cue." }
        val visibleFrames = track.cues.map { cue ->
            (0 until plan.schedule.frameCount).firstOrNull {
                val time = renderFrameTimeUs(it)
                time >= cue.startUs && time < cue.endUs
            } ?: throw IllegalArgumentException("Caption interval contains no admitted output frame; text was not omitted.")
        }
        return visibleFrames.first()
    }

    private fun acceptedCaptionRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetCaptions,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Caption operation identity was accepted with different data; retain the saved captions and allocate a new operation identity."
        }
        return true
    }

    internal fun reviewSequenceTitle(
        projectId: String, expectedRevision: Long, operationId: String, change: TitleChange,
        isCancelled: () -> Boolean = { false },
    ): TitleReview {
        val existing = synchronized(storageAccess) {
            read(projectFile(projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetTitle(change)
        if (acceptedTitleRetry(existing, expectedRevision, operationId, action)) {
            return TitleReview(projectId, expectedRevision, operationId, change, existing.project,
                null, null, emptyList(), true,
                "This exact project-title operation is already saved locally; no duplicate history or media retry is needed.", true)
        }
        check(existing.revision == expectedRevision) { "Stale project-title review. Reload the accepted draft; the proposal was not saved." }
        fun blocked(diagnostics: List<String>, candidate: EditProject? = null) =
            TitleReview(projectId, expectedRevision, operationId, change, candidate, null, null, diagnostics, false,
                "Project title was not saved. All clips, source/project ranges, speed, sound, PNG layers, music and canvas remain unchanged.")
        val proposed = try {
            EditCommands.apply(existing, expectedRevision, operationId, action).also { ProjectEditStateJson.encode(it) }
        } catch (error: IllegalArgumentException) {
            return blocked(listOf("TITLE_STRUCTURE: ${error.message}"))
        } catch (error: ArithmeticException) {
            return blocked(listOf("TITLE_STRUCTURE: The edit revision overflows; the accepted draft is unchanged."))
        }
        if (proposed == existing) return blocked(listOf("TITLE_NO_CHANGE: No project-title change to save."), existing.project)
        return try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val proof = plan.titleProof
            if (change.title != null) {
                requireNotNull(proof) { "The native project-title font/layout/raster proof is missing." }
                require((0 until plan.schedule.frameCount).any {
                    change.title.visibleAt(plan.schedule.frame(it).projectTimeUs)
                }) { "The project-title interval contains no output frame. Choose a visible project interval; text was not omitted." }
            }
            val warnings = buildList {
                if (proof != null && (proof.inkLeft < proof.width * .05 || proof.inkTop < proof.height * .05 ||
                        proof.inkRight > proof.width * .95 || proof.inkBottom > proof.height * .95))
                    add("TITLE_SAFE_AREA_WARNING: Title ink lies outside the 5% guide; the guide does not crop output.")
                if (plan.audioMixProof?.analysis?.hasClipping == true)
                    add("AUDIO_CLIPPING: Source/music overrange samples remain in the complete graph. Reduce sound gains before export.")
            }
            TitleReview(projectId, expectedRevision, operationId, change, proposed.project, plan, proof, warnings, true,
                (if (existing.project.sequence.canvas == null && change.title != null)
                    "Explicit adoption: default landscape 1280×720 black canvas; title and canvas save as one undoable edit. " else "") +
                    "One global project-clock static title; not linked to the selected segment. " +
                    "All clips, timing, speed, source sound, PNG layers and music remain unchanged. " +
                    (proof?.receiptText ?: "Remove the project title; retain the accepted canvas and the complete native graph."))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            blocked(if (error is TitleLayoutException) error.diagnostics
                else listOf("TITLE_RENDER_UNAVAILABLE: ${error.message}"), proposed.project)
        }
    }

    internal fun commitSequenceTitle(review: TitleReview): ProjectEditState {
        val existing = synchronized(storageAccess) {
            read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        }
        val action = EditAction.SetTitle(review.change)
        if (acceptedTitleRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale project-title commit. Review the retained proposal again." }
        require(!review.alreadyAccepted && review.canApply && review.plan != null && review.candidate != null) {
            "Project-title review has blocking diagnostics or no complete native candidate proof."
        }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Project-title candidate changed after review." }
        ProjectEditStateJson.encode(proposed)
        val pinId = "sequence-title-commit-${UUID.randomUUID()}"
        exportJobs.pinSourceUris(pinId, proposed.project.renderSourceUris)
        try {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && fresh.titleProof == review.proof) {
                "Project-title source/graphic/audio/font/layout/raster proof changed after review. The accepted draft is unchanged."
            }
            return synchronized(storageAccess) {
                val current = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
                if (acceptedTitleRetry(current, review.expectedRevision, review.operationId, action)) return@synchronized current
                check(current == existing) { "Selection or revision changed during project-title revalidation. Review the retained proposal again." }
                commit(review.projectId, review.expectedRevision, review.operationId, action)
            }
        } finally { exportJobs.unpinSources(pinId) }
    }

    internal fun reviewTitle(
        id: String, expectedRevision: Long, operationId: String, change: TitleChange,
        isCancelled: () -> Boolean = { false },
    ): TitleReview = synchronized(storageAccess) {
        val existing = read(projectFile(id)) ?: throw IOException("Project file is missing.")
        val action = EditAction.SetTitle(change)
        if (acceptedTitleRetry(existing, expectedRevision, operationId, action)) {
            return@synchronized TitleReview(id, expectedRevision, operationId, change, existing.project,
                null, null, emptyList(), true, "This exact title operation is already saved locally; no duplicate edit is needed.")
        }
        check(expectedRevision == existing.revision) {
            "Stale title review: expected revision $expectedRevision, current ${existing.revision}. Reload the accepted draft; proposed text was not saved."
        }
        val proposed = try { EditCommands.apply(existing, expectedRevision, operationId, action) } catch (error: IllegalArgumentException) {
            return@synchronized TitleReview(id, expectedRevision, operationId, change, null, null, null,
                listOf("TITLE_STRUCTURE: ${error.message}"), false, "Title proposal is not accepted. The saved project is unchanged.")
        }
        if (proposed == existing) return@synchronized TitleReview(id, expectedRevision, operationId, change,
            proposed.project, null, null, listOf("TITLE_NO_CHANGE: No title change to save."), false, "The saved project is unchanged.")
        if (change.title == null) return@synchronized TitleReview(id, expectedRevision, operationId, change,
            proposed.project, null, null, emptyList(), true, "Remove the saved title. The accepted canvas and source media are retained.")
        try {
            val plan = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision, isCancelled = isCancelled)
            val proof = requireNotNull(plan.titleProof)
            val warnings = if (proof.inkLeft < proof.width * .05 || proof.inkTop < proof.height * .05 ||
                proof.inkRight > proof.width * .95 || proof.inkBottom > proof.height * .95)
                listOf("TITLE_SAFE_AREA_WARNING: Title ink lies outside the 5% guide; the guide does not crop output.")
            else emptyList()
            TitleReview(id, expectedRevision, operationId, change, proposed.project, plan, proof, warnings, true,
                (if (existing.project.sequence.canvas == null)
                    "Explicit adoption: default landscape 1280×720 black canvas; title and canvas save as one undoable edit. " else "") +
                    proof.receiptText)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            TitleReview(id, expectedRevision, operationId, change, proposed.project, null, null,
                if (error is TitleLayoutException) error.diagnostics else listOf("TITLE_RENDER_UNAVAILABLE: ${error.message}"),
                false, "Title proposal is not accepted. The saved project and exact text are unchanged.")
        }
    }

    internal fun commitTitle(review: TitleReview): ProjectEditState = synchronized(storageAccess) {
        val existing = read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.")
        val action = EditAction.SetTitle(review.change)
        if (acceptedTitleRetry(existing, review.expectedRevision, review.operationId, action)) return@synchronized existing
        check(existing.revision == review.expectedRevision) {
            "Stale title commit: expected revision ${review.expectedRevision}, current ${existing.revision}. Review the retained proposal again."
        }
        require(review.canApply) { "Title review has blocking diagnostics. Proposed Unicode text was not saved or changed." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed.project == review.candidate && proposed != existing) { "Title candidate changed. Review the retained proposal again." }
        if (review.change.title != null) {
            val fresh = SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
            require(fresh == review.plan && fresh.titleProof == review.proof) {
                "Title source/font/layout proof changed after review. Review again before Apply; the saved project is unchanged."
            }
        } else require(review.plan == null && review.proof == null) { "Removal cannot carry a title render proof." }
        commit(review.projectId, review.expectedRevision, review.operationId, action)
    }

    private fun acceptedTitleRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetTitle,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Title operation identity was already accepted with a different revision or payload. Keep the saved title and allocate a new operation identity."
        }
        return true
    }

    internal fun commitVisuals(
        id: String, expectedRevision: Long, operationId: String, change: VisualChange,
    ): ProjectEditState = synchronized(storageAccess) {
        val existing = read(projectFile(id)) ?: throw IOException("Project file is missing.")
        val action = EditAction.SetVisuals(change)
        val proposed = EditCommands.apply(existing, expectedRevision, operationId, action)
        if (proposed == existing) return@synchronized existing
        // Validate the bounded source/color/frame/crop profile before creating migration copies or acknowledging Apply.
        SequenceRenderPlanner(context).plan(proposed.project, proposed.revision)
        commit(id, expectedRevision, operationId, action)
    }

    internal fun create(project: EditProject): ProjectEditState = synchronized(storageAccess) {
        val file = projectFile(project.id)
        require(read(file) == null) { "The project already exists. Use a revision-checked command to update it." }
        val state = ProjectEditState(project)
        AtomicTextFile(file).write(ProjectEditStateJson.encode(state))
        state
    }

    /** Compatibility for import callers only; never discards an existing command record. */
    fun save(project: EditProject): Unit = synchronized(storageAccess) {
        val file = projectFile(project.id)
        val existing = read(file)
        if (existing == null) {
            create(project)
        } else {
            require(existing.project == project) {
                "Unchecked project overwrite refused. Use a revision-checked command to update the draft."
            }
        }
    }

    internal fun commit(
        projectId: String,
        expectedRevision: Long,
        operationId: String,
        action: EditAction,
    ): ProjectEditState = synchronized(storageAccess) {
        val file = projectFile(projectId)
        val original = readRecordBytes(file) ?: throw IOException("Project file is missing.")
        val (version, existing) = decodeRecord(file, original)
        val proposed = EditCommands.apply(existing, expectedRevision, operationId, action)
        if (proposed == existing) return@synchronized existing
        // Budget rejection must happen before even a migration recovery copy is created.
        val encoded = ProjectEditStateJson.encode(proposed)
        if (version < ProjectEditStateJson.VERSION) {
            val migrationCopy = AtomicTextFile(File(directory, "${file.name}.v$version"))
            val preserved = readRecordBytes(migrationCopy.file)
            if (preserved == null) {
                migrationCopy.writeBytes(original)
            } else {
                require(preserved.contentEquals(original)) {
                    "Migration recovery copy differs. Original project kept unchanged."
                }
            }
        }
        // AtomicTextFile syncs and verifies byte-exact readback before returning.
        AtomicTextFile(file).write(encoded)
        proposed
    }

    fun original(fileName: String): ByteArray = synchronized(storageAccess) {
        require(File(fileName).name == fileName && fileName.endsWith(".json")) { "Invalid project filename." }
        AtomicTextFile(File(directory, fileName)).readBytes() ?: throw IOException("Project file is missing.")
    }

    fun delete(id: String): Set<String> = synchronized(storageAccess) {
        val state = readEditState(id) ?: throw IOException("The project is already missing.")
        val base = projectFile(id)
        val sourceUris = referencedUris(state).toMutableSet()
        for (version in 1 until ProjectEditStateJson.VERSION) {
            readRecordBytes(File(directory, "${base.name}.v$version"))?.let {
                val snapshot = ProjectEditStateJson.decode(decodeUtf8(it))
                require(snapshot.project.id == id) { "Migration copy identity mismatch; project kept." }
                sourceUris += referencedUris(snapshot)
            }
        }
        val suffixes = (1 until ProjectEditStateJson.VERSION).flatMap { listOf(".v$it.new", ".v$it.bak", ".v$it") } +
            listOf(".new", ".bak", "")
        val files = suffixes
            .map { File(directory, "${base.name}$it") }
        for (file in files) {
            if (file.exists() && !file.delete()) throw IOException("Cannot delete project metadata: ${file.name}. Original media is unchanged.")
        }
        check(files.none(File::exists)) { "Project metadata deletion could not be verified." }
        sourceUris
    }

    internal fun sourceUsage(uri: String): SourceUsage = synchronized(storageAccess) {
        ensureDirectory()
        val files = directory.listFiles() ?: throw IOException("Cannot inspect source references.")
        var uncertain = false
        val projects = files.map { it.name.removeSuffix(".bak") }.filter { it.endsWith(".json") }.distinct()
        for (name in projects) {
            try {
                val state = read(File(directory, name)) ?: throw IOException("Project file is missing.")
                if (uri in referencedUris(state)) return@synchronized SourceUsage.USED
            } catch (_: Exception) {
                uncertain = true
            }
        }
        val snapshots = files.map { it.name.removeSuffix(".bak") }
            .filter { name -> (1 until ProjectEditStateJson.VERSION).any { name.endsWith(".json.v$it") } }.distinct()
        for (name in snapshots) {
            try {
                val bytes = readRecordBytes(File(directory, name)) ?: throw IOException("Recovery copy is missing.")
                val snapshot = ProjectEditStateJson.decode(decodeUtf8(bytes))
                require((1 until ProjectEditStateJson.VERSION).any { name == "${snapshot.project.id}.json.v$it" }) { "Recovery identity mismatch." }
                if (uri in referencedUris(snapshot)) return@synchronized SourceUsage.USED
            } catch (_: Exception) {
                uncertain = true
            }
        }
        when (exportJobs.sourceUsage(uri)) {
            SourceUsage.USED -> return@synchronized SourceUsage.USED
            SourceUsage.UNCERTAIN -> uncertain = true
            SourceUsage.UNUSED -> Unit
        }
        try {
            val pending = editorJournal.load()
            if (pending.pendingMusic?.uri == uri || pending.relink?.source?.uri == uri ||
                pending.pendingGraphicSelection?.uri == uri || pending.pendingVideoAppend?.uri == uri ||
                pending.pendingVideoOverlaySelection?.uri == uri ||
                pending.pendingVideoOverlayEdit?.change?.source?.uri == uri ||
                pending.pendingSubtitleImport?.uri == uri ||
                pending.pendingGraphicEdit?.change?.assets?.any { it.uri == uri } == true ||
                pending.exportApproval?.project?.renderSourceUris?.contains(uri) == true ||
                pending.renderApproval?.project?.renderSourceUris?.contains(uri) == true ||
                pending.subtitleApproval?.project?.renderSourceUris?.contains(uri) == true
            ) return@synchronized SourceUsage.USED
        } catch (_: Exception) {
            uncertain = true
        }
        if (uncertain) SourceUsage.UNCERTAIN else SourceUsage.UNUSED
    }

    private fun referencedUris(state: ProjectEditState): Set<String> = state.referencedMedia.map { it.uri }.toSet()

    private fun read(file: File): ProjectEditState? = readRecordBytes(file)?.let { decodeRecord(file, it).second }

    private fun decodeRecord(file: File, bytes: ByteArray): Pair<Long, ProjectEditState> {
        val record = ProjectEditStateJson.decodeRecord(decodeUtf8(bytes))
        val state = record.second
        require(file.name == "${state.project.id}.json") { "Project identity does not match its filename." }
        return record
    }

    private fun readRecordBytes(file: File): ByteArray? {
        val backup = File(file.parentFile, "${file.name}.bak")
        val recoverable = if (backup.exists()) backup else file
        require(recoverable.length() <= ProjectEditStateJson.MAX_RECORD_BYTES) { "Project record exceeds the 8 MiB limit." }
        return AtomicTextFile(file).readBytes()?.also {
            require(it.size <= ProjectEditStateJson.MAX_RECORD_BYTES) { "Project record exceeds the 8 MiB limit." }
        }
    }

    private fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()

    private fun projectFile(id: String): File {
        require(UUID.fromString(id).toString() == id) { "Invalid project identity." }
        return File(directory, "$id.json")
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot open project storage.")
    }

    internal companion object {
        val storageAccess = Any()
    }
}
