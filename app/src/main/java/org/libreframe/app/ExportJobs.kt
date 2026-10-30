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

internal class ExportJobs(private val context: Context) {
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
                    message = "Export interrupted. Check partial output: ${job.destination}. Restart into a new destination.",
                ))
                store.save(restored)
            }
            snapshot = restored
            mutableRecord.value = restored.record
            mutableBusy.value = isBusy
            recoveryError = null
            releaseDestinationAccess()
        } catch (error: Exception) {
            recoveryError = "Export-job recovery failed: ${error.message}. Recover or explicitly reset the job journal."
        }
    }

    @Synchronized
    fun resetKeepingCopy() {
        check(!isBusy) { "Wait for the export to stop before resetting job state." }
        store.resetKeepingCopy()
        restore()
    }

    @Synchronized
    fun submit(
        approval: ExportApproval,
        destination: Uri,
        ownedDestinationFlags: Int = 0,
        acquireDestinationAccess: () -> Unit = {},
    ): ExportJobRecord {
        check(recoveryError == null) { requireNotNull(recoveryError) }
        check(!isBusy) { "An export is already queued, running, or stopping." }
        require(approval.confirmed) { "Review and confirm effective export bounds first." }
        require(destination.scheme == "content") { "Select a new document-provider destination." }
        val key = destination.normalizeScheme().toString()
        val identities = buildSet {
            add(key)
            context.contentResolver.canonicalize(destination)?.let { add(it.normalizeScheme().toString()) }
            if (DocumentsContract.isDocumentUri(context, destination)) {
                add("document:${destination.authority}:${DocumentsContract.getDocumentId(destination)}")
            }
        }
        require(identities.none { it in snapshot.usedDestinations }) {
            "This destination was already used. Select a fresh document, never an interrupted/previous output."
        }
        require(key != approval.project.sourceUri) { "The original source cannot be an export destination." }
        val job = ExportJobRecord(
            UUID.randomUUID().toString(), approval, key, ExportJobState.QUEUED,
            "Export queued. ${approval.boundsText}\nDestination: $key",
            ownedDestinationFlags,
        )
        cancellation = AtomicBoolean(false)
        persist(snapshot.copy(record = job, usedDestinations = snapshot.usedDestinations + identities))
        try {
            // Ownership is durable before permission acquisition, including a kill in between.
            acquireDestinationAccess()
            ContextCompat.startForegroundService(
                context, Intent(context, ExportService::class.java).setAction(ExportService.ACTION_START)
                    .putExtra(ExportService.EXTRA_JOB_ID, job.id),
            )
        } catch (error: Exception) {
            finish(job.id, ExportJobState.FAILED, "Export could not start: ${error.message}. Check destination: $key")
            throw IOException("Export could not start: ${error.message}. Check destination: $key", error)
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
            message = "Cancellation requested; waiting for sample copy and output cleanup. Destination: ${job.destination}",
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
            job = current
            flag = cancellation
        }
        try {
            checkCancelled(flag)
            val approval = job.approval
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
            finish(id, ExportJobState.COMPLETE, "Export complete.\n${approval.boundsText}\nDestination: ${job.destination}")
        } catch (error: Exception) {
            val cancelled = error is CancellationException
            finish(
                id, if (cancelled) ExportJobState.CANCELLED else ExportJobState.FAILED,
                "${if (cancelled) "Export cancelled" else "Export failed"}: ${error.message}\nDestination: ${job.destination}",
            )
        } finally {
            synchronized(this) {
                try {
                    releaseDestinationAccess()
                } finally {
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
        finish(id, ExportJobState.INTERRUPTED, "$reason. Partial output may remain: ${job.destination}. Restart into a new destination.")
    }

    @Synchronized
    private fun markRunning(id: String) {
        val job = requireNotNull(snapshot.record)
        if (job.id == id && job.state == ExportJobState.QUEUED) {
            persist(snapshot.copy(record = job.copy(
                state = ExportJobState.RUNNING,
                message = "Exporting in foreground service; no estimated percentage.\n${job.approval.boundsText}",
            )))
        }
    }

    @Synchronized
    private fun finish(id: String, state: ExportJobState, message: String) {
        val job = snapshot.record ?: return
        if (job.id != id || !job.state.active) return
        try {
            persist(snapshot.copy(record = job.copy(state = state, message = message)))
        } catch (error: Exception) {
            recoveryError = "Export result could not be saved: ${error.message}. Check destination: ${job.destination}"
            val interrupted = job.copy(state = ExportJobState.INTERRUPTED, message = requireNotNull(recoveryError))
            snapshot = snapshot.copy(record = interrupted)
            mutableRecord.value = interrupted
            mutableBusy.value = isBusy
            Log.e("ExportJobs", requireNotNull(recoveryError), error)
        }
        if (executingId == null) releaseDestinationAccess()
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
            if (release and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                val session = EditorJournal(context).load()
                if (ProjectStore(context).sourceUsage(job.destination) != SourceUsage.UNUSED ||
                    session.relink?.source?.uri == job.destination ||
                    session.exportApproval?.project?.sourceUri == job.destination
                ) release = release and Intent.FLAG_GRANT_READ_URI_PERMISSION.inv()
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
        store.save(value)
        snapshot = value
        mutableRecord.value = value.record
        mutableBusy.value = isBusy
    }

    private fun checkCancelled(flag: AtomicBoolean) {
        if (flag.get()) throw CancellationException("Cancelled before writing output; the selected empty document may remain.")
    }

    companion object {
        private val instances = mutableMapOf<String, ExportJobs>()

        @Synchronized
        fun get(context: Context): ExportJobs = instances.getOrPut(context.filesDir.absolutePath) { ExportJobs(context) }
    }
}
