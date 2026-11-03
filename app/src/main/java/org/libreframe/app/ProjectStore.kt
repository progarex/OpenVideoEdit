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
        exportJobs.pinSourceUris(pinId, proposed.project.sources.map { it.uri }.toSet())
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
        val proposed = try { EditCommands.apply(existing, expectedRevision, operationId, action) }
        catch (error: IllegalArgumentException) {
            return AudioReview(id, expectedRevision, operationId, change, null, null, null,
                listOf("AUDIO_STRUCTURE: ${error.message}"), false, false, false, "Saved audio is unchanged.")
        }
        val changed = proposed != existing
        if (changed && change.music == MusicEdit.Remove && proposed.project.sequence.clips == existing.project.sequence.clips) {
            return AudioReview(id, expectedRevision, operationId, change, proposed.project, null, null,
                emptyList(), changed, false, false, "Remove music as one reversible metadata edit. Video, source mute/gain, canvas and title remain unchanged; missing media is not needed.")
        }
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
        }
    }

    internal fun commitAudio(review: AudioReview): ProjectEditState {
        val existing = synchronized(storageAccess) { read(projectFile(review.projectId)) ?: throw IOException("Project file is missing.") }
        val action = EditAction.SetAudio(review.change)
        if (acceptedAudioRetry(existing, review.expectedRevision, review.operationId, action)) return existing
        check(existing.revision == review.expectedRevision) { "Stale audio commit. Review the retained proposal again." }
        require(review.canApply && review.candidate != null) { "Audio review has blocking diagnostics." }
        val proposed = EditCommands.apply(existing, review.expectedRevision, review.operationId, action)
        require(proposed != existing && proposed.project == review.candidate) { "Audio candidate changed after review." }
        val pinStore = ExportJobStore(context)
        val pinId = "audio-commit-${UUID.randomUUID()}"
        pinStore.pinSourceUris(pinId, proposed.project.sources.map { it.uri }.toSet())
        try {
            if (review.change.music == MusicEdit.Remove && proposed.project.sequence.clips == existing.project.sequence.clips) {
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

    private fun acceptedAudioRetry(
        state: ProjectEditState, expectedRevision: Long, operationId: String, action: EditAction.SetAudio,
    ): Boolean {
        val receipt = state.lastOperation?.takeIf { it.operationId == operationId } ?: return false
        require(receipt.expectedRevision == expectedRevision && receipt.action == action) {
            "Audio operation identity was accepted with different data; allocate a new operation identity."
        }
        return true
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
                pending.exportApproval?.project?.sources?.any { it.uri == uri } == true ||
                pending.renderApproval?.project?.sources?.any { it.uri == uri } == true
            ) return@synchronized SourceUsage.USED
        } catch (_: Exception) {
            uncertain = true
        }
        if (uncertain) SourceUsage.UNCERTAIN else SourceUsage.UNUSED
    }

    private fun referencedUris(state: ProjectEditState): Set<String> = buildSet {
        addAll(state.project.sources.map { it.uri })
        state.history.forEach { entry ->
            addAll(entry.before.sources.map { it.uri })
            addAll(entry.after.sources.map { it.uri })
        }
    }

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
