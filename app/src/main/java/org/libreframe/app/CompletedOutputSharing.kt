package org.libreframe.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.IOException
import java.util.concurrent.CancellationException

internal data class PreparedOutputShare internal constructor(
    val receipt: CompletedOutputReceipt,
    val operationId: String,
) {
    init { requireStableId(operationId) }
}

internal class CompletedOutputSharing(
    context: Context,
    private val readback: CompletedOutputReadback = AndroidCompletedOutputReadback(context),
) {
    private val jobs = ExportJobStore(context)
    private val delivery = AtomicDeliveryStore(context)

    fun load(): OutputDeliveryRecord? = delivery.load()

    fun prepare(
        jobId: String, operationId: String, isCancelled: () -> Boolean = { false },
    ): PreparedOutputShare {
        requireStableId(jobId)
        requireStableId(operationId)
        checkExportCancellation(isCancelled)
        val previous = delivery.load()
        val receipt = synchronized(ProjectStore.storageAccess) { currentReceipt(jobId) }
        require(previous == null || previous.operationId != operationId || previous.receipt == receipt) {
            "This operation belongs to a different completed output. Start a new share operation."
        }
        try {
            val bytes = readback.read(receipt.uri, receipt.byteCount, true, isCancelled)
            checkExportCancellation(isCancelled)
            require(bytes.byteCount == receipt.byteCount && bytes.sha256 == receipt.sha256) {
                "Completed output bytes changed. Sharing is unavailable; export a fresh MP4."
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            checkExportCancellation(isCancelled)
            try {
                delivery.save(OutputDeliveryRecord(operationId, jobId, receipt, OutputDeliveryState.UNAVAILABLE,
                    "Sharing unavailable: ${error.message}. Check read access or export a fresh MP4.".take(4096)))
            } catch (save: Exception) {
                throw IOException("Sharing is unavailable and its delivery status could not be saved: ${save.message}. " +
                    "The existing delivery journal and output were retained.", error).also { it.addSuppressed(save) }
            }
            throw error
        }
        return synchronized(ProjectStore.storageAccess) {
            checkExportCancellation(isCancelled)
            require(currentReceipt(jobId) == receipt) {
                "The completed export changed during preparation. Prepare sharing for the current export."
            }
            delivery.save(OutputDeliveryRecord(operationId, jobId, receipt, OutputDeliveryState.READY,
                "Prepared for Android sharing. No chooser has opened and no delivery is confirmed."))
            PreparedOutputShare(receipt, operationId)
        }
    }

    fun chooserIntent(prepared: PreparedOutputShare): Intent {
        synchronized(ProjectStore.storageAccess) {
            require(currentReceipt(prepared.receipt.jobId) == prepared.receipt) {
                "The prepared export was superseded. Prepare sharing again."
            }
            val record = delivery.load()
            require(record?.operationId == prepared.operationId && record.receipt == prepared.receipt &&
                record.state == OutputDeliveryState.READY) { "Prepare the exact completed output before opening the chooser." }
        }
        val uri = Uri.parse(prepared.receipt.uri)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = CompletedOutputReceipt.MP4_MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData(ClipDescription("Completed MP4", arrayOf(CompletedOutputReceipt.MP4_MIME)),
                ClipData.Item(uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share completed MP4").apply {
            clipData = send.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun markChooserOpened(prepared: PreparedOutputShare): OutputDeliveryRecord =
        delivery.update(prepared, OutputDeliveryState.CHOOSER_OPENED,
            "Android chooser opened. A target selection, delivery or upload is not confirmed.")

    fun markUnavailable(prepared: PreparedOutputShare, message: String): OutputDeliveryRecord =
        delivery.update(prepared, OutputDeliveryState.UNAVAILABLE, message)

    private fun currentReceipt(jobId: String): CompletedOutputReceipt {
        val current = jobs.load().record
        require(current?.id == jobId && current.state == ExportJobState.COMPLETE) {
            "Only the current completed export can be shared. Export a fresh MP4."
        }
        return current.completedOutput
            ?: throw IOException("This completed export has no verified output receipt. Reopen its metadata or export a fresh MP4 to share.")
    }
}
