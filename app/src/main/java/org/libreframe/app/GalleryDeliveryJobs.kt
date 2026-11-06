package org.libreframe.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal class GalleryDeliveryJobs(
    context: Context,
    private val backend: GalleryMediaBackend = AndroidGalleryMediaStore(context),
    private val readback: CompletedOutputReadback = AndroidCompletedOutputReadback(context),
    private val launchService: ((String) -> Unit)? = null,
) {
    private val context = if (context is android.app.Activity) context.applicationContext else context
    private val store = GalleryDeliveryStore(this.context)
    private val mutableRecord = MutableStateFlow<GalleryDeliveryRecord?>(null)
    val record = mutableRecord.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    @Volatile private var admittedOperationId: String? = null
    @Volatile private var executingId: String? = null
    private var cancellation = AtomicBoolean(false)
    private var stopReason: String? = null
    var recoveryError: String? = null
        private set
    val isBusy: Boolean
        get() = admittedOperationId != null || executingId != null || record.value?.state?.active == true

    init {
        try {
            val loaded = store.load()
            mutableRecord.value = loaded
            if (loaded?.state?.active == true) {
                persist(loaded.copy(state = GalleryDeliveryState.INTERRUPTED,
                    message = "Gallery copy interrupted. Retry or check status explicitly; no copying or publication will resume."))
            }
        } catch (error: Exception) {
            recoveryError = "Gallery metadata unavailable: ${error.message}. Original journal retained."
        }
    }

    @Synchronized
    fun restore() {
        if (executingId != null || admittedOperationId != null) return
        try {
            val loaded = store.load()
            mutableRecord.value = loaded
            recoveryError = null
            if (loaded != null && loaded.state != GalleryDeliveryState.SAVED &&
                loaded.state != GalleryDeliveryState.UNAVAILABLE && loaded.phase != GalleryDeliveryPhase.CLEANED) {
                val owned = locatePending(loaded)
                val row = owned.rowUri?.let(backend::query)
                if (row != null && !row.isPending) {
                    if (owned.phase == GalleryDeliveryPhase.VERIFIED) {
                        acknowledgeSaved(owned, backend.verify(owned, false) { false })
                    } else {
                        persist(owned.copy(state = GalleryDeliveryState.CLEANUP_REQUIRED,
                            message = "An unverified gallery row is already published. It was not changed or deleted: ${owned.rowUri}"))
                    }
                } else if (loaded.state.active || owned.rowUri != loaded.rowUri) {
                    persist(owned.copy(state = GalleryDeliveryState.INTERRUPTED,
                        message = "Gallery copy interrupted. Nothing will resume or publish automatically. " +
                            "Retry explicitly to clean only its pending row and create a fresh copy. Row: ${owned.rowUri ?: "not inserted"}"))
                }
            }
        } catch (error: Exception) {
            recoveryError = "Gallery recovery unavailable: ${error.message}. Journal and exact row references were retained."
        } finally {
            mutableBusy.value = isBusy
        }
    }

    fun preflight(jobId: String): CompletedOutputReceipt = synchronized(ProjectStore.storageAccess) {
        requireStableId(jobId)
        val current = ExportJobStore(context).load().record
        require(current?.id == jobId && current.state == ExportJobState.COMPLETE) {
            "Save to gallery requires the current completed MP4 export."
        }
        val receipt = current.completedOutput
            ?: throw IOException("This export has no verified completed-output receipt. Export a fresh MP4; no legacy hash was generated.")
        require(receipt.jobId == current.id && receipt.uri == current.destination) { "Completed-output job binding changed." }
        receipt
    }

    @Synchronized
    fun start(
        jobId: String, displayName: String = "", canStart: () -> Boolean = { true },
    ): GalleryDeliveryRecord {
        check(recoveryError == null) { requireNotNull(recoveryError) }
        check(!isBusy) { "A gallery copy is already queued, running or stopping." }
        val receipt = preflight(jobId)
        val previous = store.load()
        require(previous?.jobId != jobId || previous.receipt == receipt) {
            "This job's completed-output receipt changed. The previous gallery identity was retained; no duplicate was created."
        }
        if (previous?.receipt == receipt && previous.savedIdentity != null) {
            require(canReuseGalleryCopy(previous, receipt)) {
                "The saved gallery copy is unavailable. It will not be silently duplicated. ${previous.message}"
            }
            try {
                val verified = backend.verify(previous, false) { !canStart() }
                require(verified == previous.savedIdentity) { "Saved gallery identity changed." }
                return previous
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                persist(previous.copy(state = GalleryDeliveryState.UNAVAILABLE,
                    message = status("The saved gallery copy is missing, changed or unreadable. No duplicate was created; " +
                        "explicit replacement is not supported. Row: ${previous.rowUri}. ${error.message}")))
                throw IOException(requireNotNull(record.value).message, error)
            }
        }
        require(previous == null || previous.state != GalleryDeliveryState.CLEANUP_REQUIRED &&
            (previous.rowUri == null || previous.savedIdentity != null || previous.phase == GalleryDeliveryPhase.CLEANED)) {
            "Retry the previous operation to resolve its exact pending row before another gallery save."
        }
        require(previous?.receipt != receipt || previous.state == GalleryDeliveryState.SAVED) {
            "Use explicit Retry for this failed or interrupted gallery operation."
        }
        val operation = UUID.randomUUID().toString()
        val prepared = GalleryDeliveryRecord(operation, jobId, receipt, GalleryDeliveryState.QUEUED,
            galleryPendingName(operation), galleryDisplayName(displayName.ifBlank { completedName(receipt) }),
            message = "Gallery copy queued. The verified completed original will not be modified.")
        return admit(prepared, canStart)
    }

    @Synchronized
    fun retry(ownerOperationId: String, canStart: () -> Boolean = { true }): GalleryDeliveryRecord {
        requireStableId(ownerOperationId)
        check(recoveryError == null) { requireNotNull(recoveryError) }
        check(!isBusy) { "Wait for gallery copying to stop before retrying." }
        val previous = requireNotNull(record.value) { "There is no gallery operation to retry." }
        require(previous.operationId == ownerOperationId) { "This gallery retry belongs to a stale operation." }
        require(previous.state in setOf(GalleryDeliveryState.INTERRUPTED, GalleryDeliveryState.FAILED,
            GalleryDeliveryState.CANCELLED, GalleryDeliveryState.CLEANUP_REQUIRED)) {
            "A saved or unavailable gallery copy cannot be silently replaced."
        }
        require(previous.savedIdentity == null) { "A saved gallery row cannot be replaced by Retry." }
        check(canStart()) { "Gallery retry was cancelled before pending cleanup." }
        val cleaned = try {
            cleanPending(previous)
        } catch (error: Exception) {
            cleanupRequired(error)
            throw error
        }
        persist(cleaned.copy(state = GalleryDeliveryState.CANCELLED,
            message = "Previous pending copy cleanup confirmed. A fresh gallery operation may now be queued."))
        require(preflight(previous.jobId) == previous.receipt) { "The completed source export changed. Pending-row cleanup was retained." }
        val operation = UUID.randomUUID().toString()
        return admit(GalleryDeliveryRecord(operation, previous.jobId, previous.receipt, GalleryDeliveryState.QUEUED,
            galleryPendingName(operation), previous.displayName,
            message = "Fresh gallery copy queued after confirmed pending-row cleanup."), canStart)
    }

    @Synchronized
    fun cancel(): Boolean = record.value?.operationId?.let(::cancel) ?: false

    @Synchronized
    fun cancel(ownerOperationId: String): Boolean {
        val current = record.value ?: return false
        if (current.operationId != ownerOperationId || !current.state.active) return false
        cancellation.set(true)
        persist(current.copy(state = GalleryDeliveryState.CANCELLING,
            message = "Stopping gallery copy. Pending-row cleanup is not acknowledged yet."))
        if (executingId == null) {
            try {
                val cleaned = cleanPending(requireNotNull(record.value))
                persist(cleaned.copy(state = GalleryDeliveryState.CANCELLED,
                    message = "Gallery copy cancelled before execution. Owned pending-row cleanup confirmed."))
            } catch (error: Exception) {
                cleanupRequired(error)
            } finally {
                admittedOperationId = null
                mutableBusy.value = isBusy
            }
        }
        return true
    }

    @Synchronized
    fun interrupted(operationId: String, reason: String) {
        val current = record.value ?: return
        if (current.operationId != operationId || !current.state.active) return
        stopReason = reason
        cancellation.set(true)
        if (executingId != null) {
            persist(current.copy(state = GalleryDeliveryState.CANCELLING,
                message = status("Stopping interrupted gallery worker: $reason. Cleanup not yet acknowledged.")))
        } else {
            admittedOperationId = null
            persist(current.copy(state = GalleryDeliveryState.INTERRUPTED,
                message = status("Gallery service could not continue: $reason. Retry explicitly; nothing auto-resumes.")))
        }
    }

    fun execute(operationId: String) {
        val flag: AtomicBoolean
        synchronized(this) {
            val current = requireNotNull(record.value)
            require(current.operationId == operationId && current.state.active) { "Stale gallery service request." }
            check(executingId == null) { "A gallery worker already owns execution." }
            executingId = operationId
            flag = cancellation
            mutableBusy.value = true
        }
        try {
            checkExportCancellation(flag::get)
            val source = synchronized(this) { requireNotNull(record.value) }
            require(preflight(source.jobId) == source.receipt) { "The completed export was superseded." }
            val bytes = readback.read(source.receipt.uri, source.receipt.byteCount, true, flag::get)
            require(bytes.byteCount == source.receipt.byteCount && bytes.sha256 == source.receipt.sha256) {
                "Completed output bytes changed. Export a fresh MP4."
            }
            synchronized(this) {
                checkExportCancellation(flag::get)
                val current = requireNotNull(record.value)
                persist(current.copy(state = GalleryDeliveryState.RUNNING, message = "Creating a fresh pending gallery row."))
            }
            val uri = backend.insert(requireNotNull(record.value))
            synchronized(this) {
                val current = requireNotNull(record.value)
                persist(current.copy(rowUri = uri, phase = GalleryDeliveryPhase.ROW_OWNED,
                    message = "Pending row ownership saved before copying any bytes: $uri"))
                checkExportCancellation(flag::get)
                persist(requireNotNull(record.value).copy(phase = GalleryDeliveryPhase.COPYING,
                    message = "Copying the exact completed MP4 into the owned pending gallery row."))
            }
            backend.copy(requireNotNull(record.value), flag::get)
            backend.verify(requireNotNull(record.value), true, flag::get)
            synchronized(this) {
                checkExportCancellation(flag::get)
                synchronized(ProjectStore.storageAccess) {
                    val current = requireNotNull(record.value)
                    require(preflight(current.jobId) == current.receipt) { "The completed export changed before publication." }
                    persist(current.copy(phase = GalleryDeliveryPhase.VERIFIED,
                        message = "Full gallery bytes and SHA-256 verified. Publication is not yet acknowledged."))
                    checkExportCancellation(flag::get)
                    backend.publish(requireNotNull(record.value))
                    val verified = backend.verify(requireNotNull(record.value), false) { false }
                    acknowledgeSaved(requireNotNull(record.value), verified)
                }
            }
        } catch (error: Exception) {
            synchronized(this) {
                try {
                    val current = requireNotNull(record.value)
                    val owned = locatePending(current)
                    val row = owned.rowUri?.let(backend::query)
                    if (row != null && !row.isPending) {
                        // Publication may have committed even if the provider update threw.
                        if (owned.phase == GalleryDeliveryPhase.VERIFIED) {
                            acknowledgeSaved(owned, backend.verify(owned, false) { false })
                        } else {
                            throw IOException("Published row was not verified. It was never deleted: ${owned.rowUri}", error)
                        }
                    } else {
                        val cleaned = cleanPending(owned)
                        val state = when {
                            stopReason != null -> GalleryDeliveryState.INTERRUPTED
                            flag.get() || error is CancellationException -> GalleryDeliveryState.CANCELLED
                            else -> GalleryDeliveryState.FAILED
                        }
                        persist(cleaned.copy(state = state,
                            message = status("Gallery copy ${state.name.lowercase()}. Owned pending-row cleanup confirmed. " +
                                "Completed original unchanged. ${stopReason ?: error.message}")))
                    }
                } catch (cleanup: Exception) {
                    cleanupRequired(cleanup)
                }
            }
        } finally {
            synchronized(this) {
                executingId = null
                admittedOperationId = null
                mutableBusy.value = isBusy
            }
        }
    }

    private fun admit(value: GalleryDeliveryRecord, canStart: () -> Boolean): GalleryDeliveryRecord {
        synchronized(ProjectStore.storageAccess) {
            require(preflight(value.jobId) == value.receipt) { "The completed export changed before queueing." }
            check(canStart()) { "Gallery save request was cancelled before queueing." }
            persist(value)
            admittedOperationId = value.operationId
            cancellation = AtomicBoolean(false)
            stopReason = null
            mutableBusy.value = true
        }
        try {
            val launch = launchService
            if (launch != null) launch(value.operationId)
            else ContextCompat.startForegroundService(context,
                Intent(context, GalleryDeliveryService::class.java).setAction(GalleryDeliveryService.ACTION_START)
                    .putExtra(GalleryDeliveryService.EXTRA_OPERATION_ID, value.operationId))
        } catch (error: Exception) {
            admittedOperationId = null
            persist(value.copy(state = GalleryDeliveryState.FAILED,
                message = status("Gallery service could not start: ${error.message}. No gallery bytes were written.")))
            throw IOException("Gallery service could not start. Original and gallery journal retained.", error)
        }
        return value
    }

    private fun completedName(receipt: CompletedOutputReceipt): String {
        val cursor = context.contentResolver.query(Uri.parse(receipt.uri),
            arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        return cursor?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Corto.mp4"
    }

    private fun locatePending(value: GalleryDeliveryRecord): GalleryDeliveryRecord {
        if (value.rowUri != null || value.phase == GalleryDeliveryPhase.CLEANED) return value
        val row = backend.findPending(value) ?: return value
        return value.copy(rowUri = row.uri, phase = GalleryDeliveryPhase.ROW_OWNED).also(::persist)
    }

    private fun cleanPending(value: GalleryDeliveryRecord): GalleryDeliveryRecord {
        val owned = locatePending(value)
        if (owned.phase == GalleryDeliveryPhase.CLEANED || owned.rowUri == null) return owned
        backend.deletePending(owned)
        return owned.copy(phase = GalleryDeliveryPhase.CLEANED)
    }

    private fun acknowledgeSaved(value: GalleryDeliveryRecord, identity: GallerySavedIdentity) {
        persist(value.copy(state = GalleryDeliveryState.SAVED, savedIdentity = identity,
            message = "Saved to gallery: ${identity.displayName}. Exact completed MP4 verified; original unchanged."))
    }

    private fun cleanupRequired(error: Exception) {
        val current = record.value ?: return
        val warning = status("Gallery cleanup or publication is unconfirmed: ${error.message}. " +
            "Do not delete a published video. Retained exact row: ${current.rowUri ?: "pending token ${current.pendingDisplayName}"}.")
        try {
            persist(current.copy(state = GalleryDeliveryState.CLEANUP_REQUIRED, message = warning))
        } catch (save: Exception) {
            recoveryError = "$warning Status could not be durably saved: ${save.message}. Original journal retained."
        }
    }

    private fun persist(value: GalleryDeliveryRecord) {
        store.save(value)
        mutableRecord.value = value
        mutableBusy.value = isBusy
    }

    private fun status(value: String): String = value.take(4096)

    companion object {
        private val instances = mutableMapOf<String, GalleryDeliveryJobs>()

        @Synchronized
        fun get(context: Context): GalleryDeliveryJobs =
            instances.getOrPut(context.filesDir.absolutePath) { GalleryDeliveryJobs(context) }
    }
}
