package org.libreframe.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class MediaOperationState(
    val label: String? = null,
    val message: String? = null,
    val failed: Boolean = false,
)

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    val projects = ProjectStore(application)
    internal val media = ProjectMedia(projects, MediaAccess(application))
    private val journal = EditorJournal(application)
    internal val exportJobs = ExportJobs.get(application)
    @Volatile internal var session = EditorSession()
        private set
    private var editorRecoveryError: String? = null
    internal val recoveryError: String? get() = editorRecoveryError ?: exportJobs.recoveryError
    private val mutableStatus = MutableStateFlow("")
    val status = mutableStatus.asStateFlow()
    private val mutableMediaOperation = MutableStateFlow(MediaOperationState())
    internal val mediaOperation = mutableMediaOperation.asStateFlow()
    internal val isMediaBusy: Boolean get() = mediaOperation.value.label != null
    private var foreground = false
    val isExporting: Boolean get() = exportJobs.isBusy

    init {
        restore()
        viewModelScope.launch {
            exportJobs.record.collect { record -> if (record != null) mutableStatus.value = record.message }
        }
    }

    internal fun restore() {
        try {
            var restored = journal.load()
            val record = restored.export
            if (record?.state == ExportState.RUNNING) {
                restored = restored.copy(export = record.copy(
                    state = ExportState.INTERRUPTED,
                    message = "Export interrupted. Partial output may remain at ${record.destination}. Restart into a new destination.",
                ))
                journal.save(restored)
            }
            session = restored
            mutableStatus.value = exportJobs.record.value?.message ?: restored.export?.message.orEmpty()
            editorRecoveryError = null
            if (exportJobs.recoveryError != null) exportJobs.restore()
        } catch (error: Exception) {
            editorRecoveryError = "Editor recovery failed: ${error.message}. Saved project files have not been changed."
        }
    }

    internal fun resetSession() {
        check(!isExporting) { "Wait for export cancellation before resetting editor state." }
        journal.resetKeepingCopy()
        if (exportJobs.recoveryError != null) exportJobs.resetKeepingCopy()
        restore()
    }

    @Synchronized
    internal fun updateSession(value: EditorSession) {
        check(recoveryError == null) { "Recover or explicitly reset the editor journal before changing it." }
        journal.save(value)
        session = value
    }

    internal fun runMediaOperation(label: String, action: (EditorViewModel) -> String) {
        check(!isMediaBusy && !isExporting) { "Wait for the current media/export operation to finish." }
        mutableMediaOperation.value = MediaOperationState(label = label)
        viewModelScope.launch {
            try {
                val message = withContext(Dispatchers.IO) { action(this@EditorViewModel) }
                mutableMediaOperation.value = MediaOperationState(message = message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableMediaOperation.value = MediaOperationState(
                    message = "$label: ${error.message ?: error.javaClass.simpleName}", failed = true,
                )
            }
        }
    }

    internal fun consumeMediaOutcome() {
        if (!isMediaBusy) mutableMediaOperation.value = MediaOperationState()
    }

    @Synchronized
    internal fun setForeground(value: Boolean) {
        foreground = value
    }

    internal fun importSource(uri: Uri, flags: Int): EditProject {
        checkMediaOperation()
        val source = media.select(uri, flags)
        val project = media.import(source)
        updateSession(session.copy(projectId = project.id, exportApproval = null))
        return project
    }

    internal fun prepareRelink(projectId: String, uri: Uri, flags: Int) {
        checkMediaOperation()
        check(projects.get(projectId) != null) { "The project awaiting relink is missing." }
        val source = media.select(uri, flags)
        try {
            updateSession(session.copy(relink = PendingRelink(projectId, source)))
        } catch (error: Exception) {
            media.failWithCleanup(uri, error)
        }
    }

    internal fun refreshRelink(): PendingRelink {
        val pending = session.relink ?: error("No source replacement is pending.")
        val fresh = pending.copy(source = media.access.probe(Uri.parse(pending.source.uri)))
        updateSession(session.copy(relink = fresh))
        return fresh
    }

    internal fun confirmRelink(expected: EditProject, reviewed: PendingRelink): Pair<EditProject, GrantCleanup> {
        check(!isExporting && session.picker == null) { "Finish the current export or document selection first." }
        check(session.relink == reviewed) { "The pending source changed. Review it again." }
        check(projects.get(reviewed.projectId) == expected) { "The project changed. Review the replacement again." }
        val actual = media.access.probe(Uri.parse(reviewed.source.uri))
        if (actual != reviewed.source) {
            updateSession(session.copy(relink = reviewed.copy(source = actual)))
            error("The replacement media changed after review. Review it again before confirming.")
        }
        val updated = expected.withSource(reviewed.source.uri, reviewed.source.displayName, reviewed.source.durationUs)
        projects.save(updated)
        updateSession(session.copy(projectId = updated.id, relink = null, exportApproval = null))
        val cleanup = try {
            media.releaseUnused(Uri.parse(expected.sourceUri))
        } catch (error: Exception) {
            throw java.io.IOException("Source replacement saved. Old read-access cleanup failed: ${error.message}", error)
        }
        return updated to cleanup
    }

    internal fun cancelRelink(): GrantCleanup {
        val pending = session.relink ?: error("No source replacement is pending.")
        updateSession(session.copy(relink = null))
        return media.releaseUnused(Uri.parse(pending.source.uri))
    }

    internal fun deleteProject(id: String): String {
        checkMediaOperation()
        if (session.projectId == id || session.exportApproval?.project?.id == id) {
            updateSession(session.copy(
                projectId = session.projectId.takeUnless { it == id },
                exportApproval = session.exportApproval.takeUnless { it?.project?.id == id },
            ))
        }
        return media.delete(id)
    }

    private fun checkMediaOperation() {
        check(!isExporting) { "Wait for export cancellation before changing projects or sources." }
        check(session.picker == null && session.relink == null) { "Finish or cancel the pending source/document selection first." }
    }

    internal fun prepareExport(project: EditProject): ExportApproval {
        checkMediaOperation()
        check(projects.get(project.id) == project) { "The saved project changed. Review it again." }
        media.access.preflight(project)
        val plan = ExportPlanner(getApplication()).plan(project)
        val approval = ExportApproval(project, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint)
        updateSession(session.copy(exportApproval = approval))
        return approval
    }

    internal fun confirmExport(approval: ExportApproval) {
        check(!isExporting && !isMediaBusy && session.picker == null) { "Finish the current operation first." }
        check(session.exportApproval == approval) { "Export review changed. Review again." }
        check(projects.get(approval.project.id) == approval.project) { "The project changed. Review export again." }
        updateSession(session.copy(exportApproval = approval.copy(confirmed = true)))
    }

    @Synchronized
    fun startExport(project: EditProject, destination: Uri, flags: Int = 0) {
        check(foreground) { "Export was not started because the editor left the foreground. Check the new destination: $destination" }
        check(!isExporting) { "An export is already running." }
        check(session.relink == null) { "Confirm or cancel the pending source replacement first." }
        val approval = session.exportApproval ?: error("Review and confirm effective export bounds first.")
        check(approval.confirmed && approval.project == project && projects.get(project.id) == project) {
            "The project or export approval changed. Review again and select a fresh destination."
        }
        val resolver = getApplication<Application>().contentResolver
        val readWrite = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        val previous = resolver.persistedUriPermissions.firstOrNull { it.uri == destination }
        val previousFlags = (if (previous?.isReadPermission == true) android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (previous?.isWritePermission == true) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        val ownedFlags = readWrite and previousFlags.inv()
        if (ownedFlags != 0) {
            require(flags and readWrite == readWrite && flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
                "The provider did not offer persistent read/write output access. Select another provider."
            }
        }
        exportJobs.submit(approval, destination, ownedFlags) {
            if (ownedFlags != 0) {
                resolver.takePersistableUriPermission(destination, readWrite)
                check(resolver.persistedUriPermissions.any { it.uri == destination && it.isReadPermission && it.isWritePermission }) {
                    "The output read/write grant was not retained."
                }
            }
        }
        try {
            updateSession(session.copy(exportApproval = null, picker = null, pendingProjectId = null))
        } catch (error: Exception) {
            throw java.io.IOException(
                "Export was queued, but editor-state cleanup failed: ${error.message}. Follow export status; destination: $destination",
                error,
            )
        }
    }

    fun cancelExport(): Boolean = exportJobs.cancel()
}
