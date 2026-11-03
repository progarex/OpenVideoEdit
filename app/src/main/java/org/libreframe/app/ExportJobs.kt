package org.libreframe.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal fun preflightRenderSources(context: Context, project: EditProject, isCancelled: () -> Boolean = { false }) {
    val access = MediaAccess(context)
    project.sources.forEach { source ->
        checkExportCancellation(isCancelled)
        val uri = Uri.parse(source.uri)
        require(uri.scheme == "content") { "Service-owned renders require durable document-provider sources." }
        val actual = if (source.id == project.sequence.musicTrack?.sourceId) access.probeMusic(uri) else access.probe(uri)
        require(actual.displayName == source.displayName && actual.durationUs == source.durationUs) {
            "Source ${source.id} changed name or duration. Relink and confirm it before rendering."
        }
    }
}

internal class ExportJobs(
    context: Context,
    private val render: ((RenderApproval, Uri, RenderWorkspace, () -> Boolean) -> Unit)? = null,
    private val cleanupRender: ((RenderWorkspace) -> Unit)? = null,
) {
    private val context = if (context is android.app.Activity) context.applicationContext else context
    private val store = ExportJobStore(context)
    private var snapshot = ExportJobSnapshot()
    private val mutableRecord = MutableStateFlow<ExportJobRecord?>(null)
    val record = mutableRecord.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    var recoveryError: String? = null
        private set
    private var executingId: String? = null
    private var cleaningDestinationAccess = false
    private var cancellation = AtomicBoolean(false)
    val isBusy: Boolean
        @Synchronized get() = snapshot.record?.state?.active == true || executingId != null || cleaningDestinationAccess

    init {
        restore()
    }

    @Synchronized
    fun restore() {
        check(executingId == null) { "An export is still stopping." }
        try {
            var restored = store.load()
            val job = restored.record
            if (job?.state?.active == true) {
                restored = restored.copy(record = job.copy(
                    state = ExportJobState.INTERRUPTED,
                    message = "Export interrupted (${job.approval.modeLabel()}). Check partial output: ${job.destination}. Restart into a new destination.",
                ))
                store.save(restored)
            }
            snapshot = restored
            mutableRecord.value = restored.record
            mutableBusy.value = isBusy
            recoveryError = null
            if (cleanupWorkspace()) releaseDestinationAccess()
        } catch (error: Exception) {
            recoveryError = "Export-job recovery failed: ${error.message}. Recover or explicitly reset the job journal."
        }
    }

    @Synchronized
    fun resetKeepingCopy() {
        check(!isBusy) { "Wait for the export to stop before resetting job state." }
        check(snapshot.record?.workspace == null && (snapshot.record?.ownedDestinationFlags ?: 0) == 0) {
            "Retry owned export-resource cleanup before resetting job state."
        }
        store.resetKeepingCopy()
        restore()
    }

    @Synchronized
    fun submit(
        approval: JobApproval,
        destination: Uri,
        ownedDestinationFlags: Int = 0,
        acquireDestinationAccess: () -> Unit = {},
    ): ExportJobRecord {
        check(recoveryError == null) { requireNotNull(recoveryError) }
        check(!isBusy) { "An export is already queued, running, or stopping." }
        require(approval.confirmed) { "Review and confirm the export approval first." }
        require(destination.scheme == "content") { "Select a new document-provider destination." }
        val key = destination.normalizeScheme().toString()
        val identities = documentIdentities(destination)
        require(identities.none { it in snapshot.usedDestinations }) {
            "This destination was already used. Select a fresh document, never an interrupted/previous output."
        }
        require(approval.project.sources.none { source ->
            documentIdentities(Uri.parse(source.uri)).any { it in identities }
        }) { "An original source or its alias cannot be an export destination." }
        val id = UUID.randomUUID().toString()
        val job = ExportJobRecord(
            id, approval, key, ExportJobState.QUEUED,
            "${approval.modeLabel()} queued. ${approval.boundsText}\nDestination: $key",
            ownedDestinationFlags,
            if (approval is RenderApproval) RenderWorkspace(id, approval.project.sources.map { it.id }) else null,
        )
        cancellation = AtomicBoolean(false)
        synchronized(ProjectStore.storageAccess) {
            if (approval is RenderApproval) {
                val current = ProjectStore(context).readEditState(approval.project.id)
                check(current != null && current.project == approval.project && current.revision == approval.projectRevision) {
                    "The project revision changed. Review export again and select a fresh destination."
                }
            }
            persist(snapshot.copy(record = job, usedDestinations = snapshot.usedDestinations + identities))
        }
        try {
            // Ownership is durable before permission acquisition, including a kill in between.
            acquireDestinationAccess()
            ContextCompat.startForegroundService(
                context, Intent(context, ExportService::class.java).setAction(ExportService.ACTION_START)
                    .putExtra(ExportService.EXTRA_JOB_ID, job.id),
            )
        } catch (error: Exception) {
            val cleaned = cleanupWorkspace()
            finish(job.id, ExportJobState.FAILED, "${approval.modeLabel()} could not start: ${error.message}. Check destination: $key", cleaned)
            throw IOException("${approval.modeLabel()} could not start: ${error.message}. Check destination: $key", error)
        }
        return job
    }

    @Synchronized
    fun cancel(): Boolean {
        val job = snapshot.record ?: return false
        if (!job.state.active) return false
        cancellation.set(true)
        persist(snapshot.copy(record = job.copy(
            state = ExportJobState.CANCELLING,
            message = "Cancellation requested; waiting for ${job.approval.modeLabel().lowercase()} and output cleanup. Destination: ${job.destination}",
        )))
        return true
    }

    fun execute(id: String) {
        val job: ExportJobRecord
        val flag: AtomicBoolean
        synchronized(this) {
            val current = snapshot.record ?: error("No export job was recovered.")
            check(current.id == id && current.state.active) { "This export job is stale or already finished." }
            check(executingId == null) { "An export worker is already active." }
            executingId = id
            store.pinSources(current)
            job = current
            flag = cancellation
        }
        try {
            var failure: Throwable? = null
            try {
                checkCancelled(flag)
                when (val approval = job.approval) {
                    is ExportApproval -> {
                        MediaAccess(context).preflight(approval.project)
                        val plan = ExportPlanner(context).plan(approval.project, flag::get)
                        check(plan.effectiveStartUs == approval.effectiveStartUs &&
                            plan.effectiveEndUs == approval.effectiveEndUs &&
                            plan.sourceFingerprint == approval.sourceFingerprint) {
                            "The approved source or effective bounds changed. Review again and select a fresh destination."
                        }
                        checkCancelled(flag)
                        markRunning(id)
                        TrimExporter(context).export(approval.project, Uri.parse(job.destination), flag::get, plan)
                    }
                    is RenderApproval -> {
                        checkCancelled(flag)
                        markRunning(id)
                        val workspace = requireNotNull(job.workspace) { "The render job is missing its staging ownership." }
                        val renderer = render
                        if (renderer != null) {
                            renderer(approval, Uri.parse(job.destination), workspace, flag::get)
                        } else {
                            preflightRenderSources(context, approval.project, flag::get)
                            Media3SequenceRenderer(context).execute(approval, Uri.parse(job.destination), workspace, flag::get)
                        }
                    }
                }
            } catch (error: Throwable) {
                failure = error
            }
            val cleaned = synchronized(this) { cleanupWorkspace() }
            if (!cleaned) {
                val cleanup = IOException(requireNotNull(recoveryError))
                failure?.let(cleanup::addSuppressed)
                failure = cleanup
            }
            val error = failure
            val state = when (error) {
                null -> ExportJobState.COMPLETE
                is CancellationException -> ExportJobState.CANCELLED
                else -> ExportJobState.FAILED
            }
            val message = if (error == null) {
                "${job.approval.modeLabel()} complete.\n${job.approval.boundsText}\nDestination: ${job.destination}"
            } else {
                "${job.approval.modeLabel()} ${if (error is CancellationException) "cancelled" else "failed"}: " +
                    "${error.message ?: error.javaClass.simpleName}\nDestination: ${job.destination}"
            }
            finish(id, state, message, cleaned)
        } finally {
            synchronized(this) {
                try {
                    if (snapshot.record?.workspace == null) releaseDestinationAccess()
                } finally {
                    store.unpinSources(id)
                    executingId = null
                    mutableBusy.value = isBusy
                }
            }
        }
    }

    @Synchronized
    fun interrupted(id: String, reason: String) {
        val job = snapshot.record ?: return
        if (job.id != id || !job.state.active) return
        cleaningDestinationAccess = executingId == null && job.ownedDestinationFlags != 0
        cancellation.set(true)
        finish(id, ExportJobState.INTERRUPTED, "${job.approval.modeLabel()}: $reason. Partial output may remain: ${job.destination}. Restart into a new destination.")
        if (executingId == null && cleanupWorkspace()) releaseDestinationAccess()
    }

    @Synchronized
    private fun markRunning(id: String) {
        val job = requireNotNull(snapshot.record)
        if (job.id == id && job.state == ExportJobState.QUEUED) {
            persist(snapshot.copy(record = job.copy(
                state = ExportJobState.RUNNING,
                message = "${job.approval.modeLabel()} in foreground service; no estimated percentage.\n${job.approval.boundsText}",
            )))
        }
    }

    @Synchronized
    private fun finish(id: String, state: ExportJobState, message: String, workspaceCleaned: Boolean = false) {
        val job = snapshot.record ?: return
        if (job.id != id || !job.state.active) return
        try {
            persist(snapshot.copy(record = job.copy(
                state = state, message = message,
                workspace = if (workspaceCleaned) null else job.workspace,
            )))
        } catch (error: Exception) {
            recoveryError = "Export result could not be saved: ${error.message}. Check destination: ${job.destination}"
            val interrupted = job.copy(state = ExportJobState.INTERRUPTED, message = "$message\n${requireNotNull(recoveryError)}")
            snapshot = snapshot.copy(record = interrupted)
            mutableRecord.value = interrupted
            mutableBusy.value = isBusy
            Log.e("ExportJobs", requireNotNull(recoveryError), error)
        }
        if (executingId == null && snapshot.record?.workspace == null) releaseDestinationAccess()
    }

    private fun cleanupWorkspace(): Boolean {
        val job = snapshot.record ?: return true
        val workspace = job.workspace ?: return true
        return try {
            val cleaner = cleanupRender
            if (cleaner != null) cleaner(workspace) else Media3SequenceRenderer(context).cleanup(workspace)
            val current = snapshot.record
            if (current?.id == job.id && !current.state.active) {
                persist(snapshot.copy(record = current.copy(workspace = null)))
            }
            true
        } catch (error: Throwable) {
            val warning = "Render staging cleanup failed: ${error.message}. Owned job: ${job.id}; destination: ${job.destination}. Retry export-job recovery."
            recoveryError = warning
            val current = snapshot.record
            if (current?.id == job.id) {
                val warned = snapshot.copy(record = current.copy(message =
                    "${current.message.substringBefore("\nRender staging cleanup failed:")}\n$warning"))
                try {
                    persist(warned)
                } catch (saveError: Exception) {
                    snapshot = warned
                    mutableRecord.value = warned.record
                    Log.e("ExportJobs", "Render cleanup warning could not be saved.", saveError)
                }
            }
            Log.e("ExportJobs", warning, error)
            false
        }
    }

    private fun releaseDestinationAccess() {
        val job = snapshot.record ?: return
        if (job.state.active || job.ownedDestinationFlags == 0) return
        val baseMessage = job.message.substringBefore("\nExport destination permission cleanup failed:")
        cleaningDestinationAccess = true
        mutableBusy.value = true
        try {
            val resolver = context.contentResolver
            val uri = Uri.parse(job.destination)
            val held = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
            val heldFlags = (if (held?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (held?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            var release = heldFlags and job.ownedDestinationFlags
            synchronized(ProjectStore.storageAccess) {
                if (release and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                    // An unreadable editor journal keeps ownership pending rather than guessing which grant it needs.
                    EditorJournal(context).load()
                    if (ProjectStore(context).sourceUsage(job.destination) != SourceUsage.UNUSED) {
                        release = release and Intent.FLAG_GRANT_READ_URI_PERMISSION.inv()
                    }
                }
                if (release != 0) {
                    resolver.releasePersistableUriPermission(uri, release)
                    val remaining = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
                    check(release and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 || remaining?.isReadPermission != true) {
                        "Output read permission was not released."
                    }
                    check(release and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0 || remaining?.isWritePermission != true) {
                        "Output write permission was not released."
                    }
                }
            }
            persist(snapshot.copy(record = job.copy(ownedDestinationFlags = 0, message = baseMessage)))
        } catch (error: Exception) {
            recoveryError = "Export destination permission cleanup failed: ${error.message}. " +
                "Retry export-job recovery before exporting again. Destination: ${job.destination}"
            Log.e("ExportJobs", requireNotNull(recoveryError), error)
            val warned = snapshot.copy(record = job.copy(message = "$baseMessage\n${requireNotNull(recoveryError)}"))
            try {
                persist(warned)
            } catch (saveError: Exception) {
                snapshot = warned
                mutableRecord.value = warned.record
                Log.e("ExportJobs", "Permission-cleanup warning could not be saved.", saveError)
            }
        } finally {
            cleaningDestinationAccess = false
            mutableBusy.value = isBusy
        }
    }

    private fun persist(value: ExportJobSnapshot) {
        synchronized(ProjectStore.storageAccess) {
            store.save(value)
            snapshot = value
            mutableRecord.value = value.record
            mutableBusy.value = isBusy
        }
    }

    private fun documentIdentities(uri: Uri): Set<String> = buildSet {
        add(uri.normalizeScheme().toString())
        context.contentResolver.canonicalize(uri)?.let { add(it.normalizeScheme().toString()) }
        if (DocumentsContract.isDocumentUri(context, uri)) {
            add("document:${uri.authority}:${DocumentsContract.getDocumentId(uri)}")
        }
    }

    private fun checkCancelled(flag: AtomicBoolean) {
        if (flag.get()) throw CancellationException("Cancelled before writing output; the selected empty document may remain.")
    }

    internal fun JobApproval.modeLabel(): String = when (mode) {
        ExportMode.COPY -> "Sample-copy export"
        ExportMode.RENDER -> "Rendered export"
    }

    companion object {
        private val instances = mutableMapOf<String, ExportJobs>()

        @Synchronized
        fun get(context: Context): ExportJobs = instances.getOrPut(context.filesDir.absolutePath) { ExportJobs(context) }
    }
}
