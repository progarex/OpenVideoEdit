package org.libreframe.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal interface OutputDeliveryActions {
    fun load(): OutputDeliveryRecord?
    fun prepare(jobId: String, operationId: String, isCancelled: () -> Boolean): PreparedOutputShare
    fun chooserIntent(prepared: PreparedOutputShare): Intent
    fun markChooserOpened(prepared: PreparedOutputShare): OutputDeliveryRecord
    fun markUnavailable(prepared: PreparedOutputShare, message: String): OutputDeliveryRecord
}

internal class LocalOutputDeliveryActions(context: Context) : OutputDeliveryActions {
    private val sharing = CompletedOutputSharing(context)
    override fun load() = sharing.load()
    override fun prepare(jobId: String, operationId: String, isCancelled: () -> Boolean) =
        sharing.prepare(jobId, operationId, isCancelled)
    override fun chooserIntent(prepared: PreparedOutputShare) = sharing.chooserIntent(prepared)
    override fun markChooserOpened(prepared: PreparedOutputShare) = sharing.markChooserOpened(prepared)
    override fun markUnavailable(prepared: PreparedOutputShare, message: String) = sharing.markUnavailable(prepared, message)
}

internal class OutputDeliveryController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val actions: OutputDeliveryActions = LocalOutputDeliveryActions(context),
) {
    private class Request(val job: ExportJobRecord, val operationId: String) {
        val cancelled = AtomicBoolean(false)
        var worker: Job? = null
        var opened = false
    }

    private val io = Mutex()
    private var currentJob: ExportJobRecord? = null
    private var exportBusy = false
    private var delivery: OutputDeliveryRecord? = null
    private var loaded = false
    private var loading = false
    private var recoveryError: String? = null
    private var request: Request? = null
    private var localPhase: OutputDeliveryPhase? = null
    private var localMessage: String? = null
    private var restored: Bundle? = null
    private val mutableState = MutableStateFlow(OutputDeliveryUiState())
    val state = mutableState.asStateFlow()

    fun updateJob(job: ExportJobRecord?, busy: Boolean) {
        if (job?.id != currentJob?.id || job?.completedOutput != currentJob?.completedOutput) {
            cancelPreparation()
            localPhase = null
            localMessage = null
        }
        currentJob = job
        exportBusy = busy
        if (busy) cancelPreparation()
        publish()
    }

    fun retryReading() {
        if (loading || request != null) return
        loading = true
        loaded = false
        recoveryError = null
        publish()
        scope.launch {
            try {
                delivery = withContext(Dispatchers.IO) { io.withLock { actions.load() } }
                loaded = true
                recoveryError = null
                applyRestored()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                recoveryError = context.getString(R.string.delivery_journal_failed, detail(error))
            } finally {
                loading = false
                publish()
            }
        }
    }

    fun share(canLaunch: () -> Boolean, launchChooser: (Intent) -> Unit) {
        if (!state.value.canShare || request != null || !canLaunch()) return
        val job = currentJob ?: return
        val attempt = Request(job, UUID.randomUUID().toString())
        request = attempt
        localPhase = OutputDeliveryPhase.PREPARING
        localMessage = context.getString(R.string.delivery_verify)
        publish()
        attempt.worker = scope.launch {
            var prepared: PreparedOutputShare? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    io.withLock {
                        val output = actions.prepare(job.id, attempt.operationId) { attempt.cancelled.get() }
                        output to actions.chooserIntent(output)
                    }
                }
                prepared = result.first
                if (!isCurrent(attempt) || !canLaunch()) {
                    interrupted(attempt)
                    return@launch
                }
                launchChooser(result.second)
                attempt.opened = true
                localPhase = OutputDeliveryPhase.CHOOSER_OPENED
                localMessage = context.getString(R.string.delivery_chooser_opened)
                publish()
                try {
                    val acknowledged = withContext(NonCancellable + Dispatchers.IO) {
                        io.withLock { actions.markChooserOpened(result.first) }
                    }
                    delivery = acknowledged
                } catch (error: Exception) {
                    if (matches(attempt)) {
                        localMessage = context.getString(R.string.delivery_ack_failed, detail(error))
                        recoveryError = localMessage
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!attempt.opened) interrupted(attempt)
                throw cancelled
            } catch (error: Exception) {
                if (matches(attempt) && !attempt.cancelled.get()) {
                    val message = if (error is ActivityNotFoundException)
                        context.getString(R.string.delivery_no_handler)
                    else context.getString(R.string.delivery_failed, detail(error))
                    localPhase = OutputDeliveryPhase.UNAVAILABLE
                    localMessage = message
                    val output = prepared
                    if (output != null) {
                        try {
                            delivery = withContext(NonCancellable + Dispatchers.IO) {
                                io.withLock { actions.markUnavailable(output, message) }
                            }
                        } catch (ackError: Exception) {
                            if (matches(attempt))
                                recoveryError = context.getString(R.string.delivery_journal_failed, detail(ackError))
                        }
                    } else {
                        try {
                            delivery = withContext(NonCancellable + Dispatchers.IO) {
                                io.withLock { actions.load() }
                            }
                        } catch (readError: Exception) {
                            if (matches(attempt))
                                recoveryError = context.getString(R.string.delivery_journal_failed, detail(readError))
                        }
                    }
                }
            } finally {
                if (request === attempt) request = null
                publish()
            }
        }
    }

    fun cancelPreparation() {
        val active = request ?: return
        if (active.opened) return
        active.cancelled.set(true)
        interrupted(active)
        active.worker?.cancel()
        publish()
    }

    private fun interrupted(active: Request) {
        if (matches(active)) {
            localPhase = OutputDeliveryPhase.COMPLETE
            localMessage = context.getString(R.string.delivery_interrupted)
        }
    }

    private fun matches(active: Request): Boolean =
        currentJob?.id == active.job.id && currentJob?.completedOutput == active.job.completedOutput

    private fun isCurrent(active: Request): Boolean =
        request === active && !active.cancelled.get() && !exportBusy &&
            currentJob?.state == ExportJobState.COMPLETE && matches(active)

    fun capture(): Bundle = Bundle().apply {
        putString("jobId", currentJob?.id)
        putString("phase", localPhase?.name)
        putString("message", localMessage)
    }

    fun restore(saved: Bundle?) {
        if (localPhase != null || request != null) return
        restored = saved
        if (loaded) applyRestored()
        publish()
    }

    private fun applyRestored() {
        val saved = restored ?: return
        restored = null
        if (saved.getString("jobId") != currentJob?.id || recoveryError != null ||
            matchingDelivery()?.state == OutputDeliveryState.CHOOSER_OPENED) return
        val phase = saved.getString("phase")?.let {
            runCatching { OutputDeliveryPhase.valueOf(it) }.getOrNull()
        } ?: return
        localPhase = if (phase == OutputDeliveryPhase.PREPARING) OutputDeliveryPhase.COMPLETE else phase
        localMessage = if (phase == OutputDeliveryPhase.PREPARING)
            context.getString(R.string.delivery_interrupted) else saved.getString("message")
    }

    private fun matchingDelivery(): OutputDeliveryRecord? = delivery?.takeIf {
        it.jobId == currentJob?.id && it.receipt == currentJob?.completedOutput
    }

    private fun publish() {
        val job = currentJob
        val complete = job?.state == ExportJobState.COMPLETE
        val eligible = complete && job?.completedOutput?.mimeType == "video/mp4"
        val saved = matchingDelivery()
        val phase = when {
            recoveryError != null -> OutputDeliveryPhase.UNAVAILABLE
            localPhase != null -> localPhase!!
            saved?.state == OutputDeliveryState.CHOOSER_OPENED -> OutputDeliveryPhase.CHOOSER_OPENED
            saved?.state == OutputDeliveryState.UNAVAILABLE -> OutputDeliveryPhase.UNAVAILABLE
            else -> OutputDeliveryPhase.COMPLETE
        }
        val message = when {
            recoveryError != null -> recoveryError!!
            complete && !eligible -> context.getString(R.string.delivery_missing_receipt)
            loading || !loaded -> context.getString(R.string.delivery_reading)
            localMessage != null -> localMessage!!
            saved?.state == OutputDeliveryState.READY -> context.getString(R.string.delivery_ready_recovered)
            saved?.state == OutputDeliveryState.CHOOSER_OPENED -> context.getString(R.string.delivery_chooser_opened)
            saved?.state == OutputDeliveryState.UNAVAILABLE -> saved.message
            eligible -> context.getString(R.string.delivery_verify)
            else -> context.getString(R.string.delivery_history)
        }
        mutableState.value = OutputDeliveryUiState(
            visible = complete || recoveryError != null,
            jobId = job?.id,
            phase = phase,
            message = message,
            canShare = eligible && !exportBusy && loaded && !loading && recoveryError == null && request == null,
            working = request != null,
            canRetry = recoveryError != null,
        )
    }

    private fun detail(error: Exception): String = error.message ?: error.javaClass.simpleName
}
