package org.libreframe.app

import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

internal enum class GalleryDeliveryUiPhase {
    COMPLETE, CHECKING, SAVING, CANCELLING, SAVED, INTERRUPTED, CLEANUP_REQUIRED, UNAVAILABLE, CANCELLED, FAILED,
}

internal data class GalleryDeliveryUiState(
    val visible: Boolean = false,
    val jobId: String? = null,
    val phase: GalleryDeliveryUiPhase = GalleryDeliveryUiPhase.COMPLETE,
    val message: String = "",
    val canSave: Boolean = false,
    val canCancel: Boolean = false,
    val canRetry: Boolean = false,
    val retryReading: Boolean = false,
    val working: Boolean = false,
)

internal interface GalleryDeliveryActions {
    val record: StateFlow<GalleryDeliveryRecord?>
    val busy: StateFlow<Boolean>
    val recoveryError: String?
    fun restore()
    fun preflight(jobId: String): CompletedOutputReceipt
    fun start(jobId: String, canStart: () -> Boolean): GalleryDeliveryRecord
    fun cancel(ownerOperationId: String): Boolean
    fun retry(ownerOperationId: String, canStart: () -> Boolean): GalleryDeliveryRecord
}

internal class LocalGalleryDeliveryActions(context: Context) : GalleryDeliveryActions {
    private val jobs = GalleryDeliveryJobs.get(context)
    override val record get() = jobs.record
    override val busy get() = jobs.busy
    override val recoveryError get() = jobs.recoveryError
    override fun restore() = jobs.restore()
    override fun preflight(jobId: String) = jobs.preflight(jobId)
    override fun start(jobId: String, canStart: () -> Boolean) = jobs.start(jobId, canStart = canStart)
    override fun cancel(ownerOperationId: String) = jobs.cancel(ownerOperationId)
    override fun retry(ownerOperationId: String, canStart: () -> Boolean) = jobs.retry(ownerOperationId, canStart)
}

internal class GalleryDeliveryController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val actions: GalleryDeliveryActions = LocalGalleryDeliveryActions(context),
) {
    private class Request(val job: ExportJobRecord, val retryOperationId: String?) {
        val cancelled = AtomicBoolean(false)
    }

    private var currentJob: ExportJobRecord? = null
    private var exportBusy = false
    private var loaded = false
    private var loading = false
    private var request: Request? = null
    private var cancellingOwner: String? = null
    private var localMessage: String? = null
    private var unavailable = false
    private var recoveryError: String? = null
    private var restored: Bundle? = null
    private val mutableState = MutableStateFlow(GalleryDeliveryUiState())
    val state = mutableState.asStateFlow()
    val isBusy: Boolean get() = loading || request != null || cancellingOwner != null || actions.busy.value

    init {
        scope.launch { actions.record.collect { publish() } }
        scope.launch { actions.busy.collect { publish() } }
    }

    fun updateJob(job: ExportJobRecord?, busy: Boolean) {
        if (job?.id != currentJob?.id || job?.completedOutput != currentJob?.completedOutput) {
            request?.cancelled?.set(true)
            localMessage = null
            unavailable = false
        }
        currentJob = job
        exportBusy = busy
        if (busy) request?.cancelled?.set(true)
        applyRestored()
        publish()
    }

    fun readStatus() {
        if (actions.busy.value && !loading && request == null) {
            loaded = true
            recoveryError = actions.recoveryError
            publish()
            return
        }
        if (isBusy) return
        loading = true
        loaded = false
        recoveryError = null
        publish()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { actions.restore() }
                recoveryError = actions.recoveryError
                loaded = recoveryError == null
                applyRestored()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                recoveryError = context.getString(R.string.delivery_gallery_read_error, detail(error))
            } finally {
                loading = false
                publish()
            }
        }
    }

    fun save(canStart: () -> Boolean) = begin(null, canStart)

    fun retry(canStart: () -> Boolean) {
        if (state.value.retryReading) {
            readStatus()
            return
        }
        val saved = matchingRecord() ?: return
        if (state.value.canRetry) begin(saved.operationId, canStart)
    }

    private fun begin(retryOperationId: String?, canStart: () -> Boolean) {
        if (isBusy || exportBusy || !canStart()) return
        if (retryOperationId == null && !state.value.canSave) return
        val job = currentJob ?: return
        val attempt = Request(job, retryOperationId)
        request = attempt
        localMessage = null
        unavailable = false
        publish()
        scope.launch {
            try {
                val receipt = withContext(Dispatchers.IO) { actions.preflight(job.id) }
                if (!matches(attempt) || attempt.cancelled.get() || exportBusy || !canStart()) {
                    stopped(attempt)
                    return@launch
                }
                check(receipt == job.completedOutput) { "The completed output receipt changed. Re-export to a fresh destination." }
                val result = withContext(Dispatchers.IO) {
                    if (retryOperationId == null)
                        actions.start(job.id) { !attempt.cancelled.get() }
                    else {
                        check(!attempt.cancelled.get()) { "The gallery retry was cancelled before queuing." }
                        actions.retry(retryOperationId) { !attempt.cancelled.get() }
                    }
                }
                if (attempt.cancelled.get() && result.state.active) {
                    withContext(Dispatchers.IO) { actions.cancel(result.operationId) }
                }
            } catch (cancelled: CancellationException) {
                stopped(attempt)
                throw cancelled
            } catch (error: Exception) {
                if (matches(attempt)) {
                    if (attempt.cancelled.get()) stopped(attempt)
                    else {
                        unavailable = true
                        localMessage = context.getString(R.string.delivery_gallery_error, detail(error))
                    }
                }
            } finally {
                if (request === attempt) request = null
                publish()
            }
        }
    }

    fun cancel() {
        request?.cancelled?.set(true)
        val active = matchingRecord()?.takeIf { it.state.active }
        if (active != null && cancellingOwner == null) {
            cancellingOwner = active.operationId
            scope.launch {
                try {
                    val accepted = withContext(Dispatchers.IO) { actions.cancel(active.operationId) }
                    if (!accepted && currentJob?.id == active.jobId) {
                        localMessage = context.getString(R.string.delivery_gallery_error,
                            "This gallery operation no longer owns cancellation. Follow its current status.")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (currentJob?.id == active.jobId)
                        localMessage = context.getString(R.string.delivery_gallery_error, detail(error))
                } finally {
                    if (cancellingOwner == active.operationId) cancellingOwner = null
                    publish()
                }
            }
        }
        publish()
    }

    fun leaveForeground() {
        // A queued copy belongs to the service; only an unqueued request is abandoned here.
        if (matchingRecord()?.state?.active != true) request?.cancelled?.set(true)
        publish()
    }

    private fun stopped(attempt: Request) {
        if (matches(attempt)) {
            unavailable = false
            localMessage = context.getString(R.string.delivery_gallery_stopped)
        }
    }

    private fun matches(attempt: Request): Boolean =
        currentJob?.id == attempt.job.id && currentJob?.completedOutput == attempt.job.completedOutput

    private fun matchingRecord(): GalleryDeliveryRecord? = actions.record.value?.takeIf {
        it.jobId == currentJob?.id && it.receipt == currentJob?.completedOutput
    }

    fun capture(): Bundle = Bundle().apply {
        putString("jobId", currentJob?.id)
        putString("receiptSha256", currentJob?.completedOutput?.sha256)
        putString("receiptUri", currentJob?.completedOutput?.uri)
        putString("receiptMimeType", currentJob?.completedOutput?.mimeType)
        putLong("receiptByteCount", currentJob?.completedOutput?.byteCount ?: 0)
        putString("message", localMessage)
        putBoolean("unavailable", unavailable)
    }

    fun restore(saved: Bundle?) {
        if (request != null || localMessage != null) return
        restored = saved
        applyRestored()
        publish()
    }

    private fun applyRestored() {
        val saved = restored ?: return
        if (currentJob == null) return
        restored = null
        if (saved.getString("jobId") != currentJob?.id ||
            saved.getString("receiptSha256") != currentJob?.completedOutput?.sha256 ||
            saved.getString("receiptUri") != currentJob?.completedOutput?.uri ||
            saved.getString("receiptMimeType") != currentJob?.completedOutput?.mimeType ||
            saved.getLong("receiptByteCount") != currentJob?.completedOutput?.byteCount) return
        localMessage = saved.getString("message")
        unavailable = saved.getBoolean("unavailable")
    }

    private fun publish() {
        val job = currentJob
        val complete = job?.state == ExportJobState.COMPLETE
        val eligible = complete && job?.completedOutput?.mimeType == "video/mp4"
        val saved = matchingRecord()
        val working = isBusy
        val phase = when {
            recoveryError != null -> GalleryDeliveryUiPhase.UNAVAILABLE
            working && (cancellingOwner != null || request?.cancelled?.get() == true ||
                saved?.state == GalleryDeliveryState.CANCELLING) ->
                GalleryDeliveryUiPhase.CANCELLING
            actions.busy.value -> GalleryDeliveryUiPhase.SAVING
            request != null || loading -> GalleryDeliveryUiPhase.CHECKING
            saved?.state == GalleryDeliveryState.INTERRUPTED -> GalleryDeliveryUiPhase.INTERRUPTED
            saved?.state == GalleryDeliveryState.CLEANUP_REQUIRED -> GalleryDeliveryUiPhase.CLEANUP_REQUIRED
            saved?.state == GalleryDeliveryState.UNAVAILABLE -> GalleryDeliveryUiPhase.UNAVAILABLE
            saved?.state == GalleryDeliveryState.CANCELLED -> GalleryDeliveryUiPhase.CANCELLED
            saved?.state == GalleryDeliveryState.FAILED -> GalleryDeliveryUiPhase.FAILED
            saved?.state?.active == true -> GalleryDeliveryUiPhase.SAVING
            unavailable -> GalleryDeliveryUiPhase.UNAVAILABLE
            saved?.state == GalleryDeliveryState.SAVED -> GalleryDeliveryUiPhase.SAVED
            else -> GalleryDeliveryUiPhase.COMPLETE
        }
        var message = when {
            recoveryError != null -> context.getString(R.string.delivery_gallery_read_error, recoveryError)
            !eligible -> context.getString(R.string.delivery_gallery_missing_receipt)
            loading || !loaded -> context.getString(R.string.delivery_gallery_reading)
            localMessage != null && !working -> localMessage!!
            phase == GalleryDeliveryUiPhase.SAVED -> context.getString(R.string.delivery_gallery_saved_detail, saved?.displayName.orEmpty())
            saved != null -> saved.message
            else -> context.getString(R.string.delivery_gallery_ready)
        }
        if (phase == GalleryDeliveryUiPhase.UNAVAILABLE && recoveryError == null)
            message += "\n" + context.getString(R.string.delivery_gallery_missing)
        if (phase == GalleryDeliveryUiPhase.CLEANUP_REQUIRED && saved?.rowUri != null)
            message += "\n" + context.getString(R.string.delivery_gallery_surviving, saved.rowUri)
        val retryable = saved?.state in setOf(GalleryDeliveryState.INTERRUPTED, GalleryDeliveryState.CLEANUP_REQUIRED,
            GalleryDeliveryState.CANCELLED, GalleryDeliveryState.FAILED)
        mutableState.value = GalleryDeliveryUiState(
            visible = complete || saved != null || recoveryError != null,
            jobId = job?.id,
            phase = phase,
            message = message,
            canSave = eligible && loaded && !working && !exportBusy && recoveryError == null && !unavailable &&
                (saved == null || saved.state == GalleryDeliveryState.SAVED),
            canCancel = cancellingOwner == null && (request != null && request?.cancelled?.get() != true ||
                saved?.state?.active == true && saved.state != GalleryDeliveryState.CANCELLING),
            canRetry = !working && !exportBusy && (recoveryError != null || eligible && retryable),
            retryReading = recoveryError != null,
            working = working,
        )
    }

    private fun detail(error: Exception): String = error.message ?: error.javaClass.simpleName
}
