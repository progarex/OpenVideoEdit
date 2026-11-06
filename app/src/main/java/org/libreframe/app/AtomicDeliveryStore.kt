package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File

internal enum class OutputDeliveryState { READY, CHOOSER_OPENED, UNAVAILABLE }

internal data class OutputDeliveryRecord(
    val operationId: String,
    val jobId: String,
    val receipt: CompletedOutputReceipt,
    val state: OutputDeliveryState,
    val message: String,
) {
    init {
        requireStableId(operationId)
        require(jobId == receipt.jobId) { "Delivery belongs to a different completed job." }
        require(message.isNotBlank() && message.length <= 4096) { "Invalid delivery status." }
    }
}

internal class AtomicDeliveryStore(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "output-delivery.json"))

    fun load(): OutputDeliveryRecord? = synchronized(access) { read() }

    fun save(value: OutputDeliveryRecord) = synchronized(access) {
        val previous = read()
        require(previous == null || previous.operationId != value.operationId ||
            (previous.jobId == value.jobId && previous.receipt == value.receipt)) {
            "A delivery operation cannot change its completed-output identity."
        }
        write(value)
    }

    fun update(prepared: PreparedOutputShare, state: OutputDeliveryState, message: String): OutputDeliveryRecord =
        synchronized(access) {
            val current = requireNotNull(read()) { "No output delivery was prepared." }
            require(current.operationId == prepared.operationId && current.receipt == prepared.receipt) {
                "This delivery operation was superseded. Prepare sharing again."
            }
            require(state != OutputDeliveryState.CHOOSER_OPENED || current.state != OutputDeliveryState.UNAVAILABLE) {
                "Prepare sharing again before opening the chooser."
            }
            current.copy(state = state, message = message).also(::write)
        }

    private fun read(): OutputDeliveryRecord? {
        val text = file.read() ?: return null
        val json = JSONObject(text)
        json.requireOnlyKeys("schemaVersion", "record")
        require(json.longValue("schemaVersion") == 1L) { "Unsupported output-delivery schema. Original kept." }
        val record = json.getJSONObject("record")
        record.requireOnlyKeys("operationId", "jobId", "receipt", "state", "message")
        return OutputDeliveryRecord(
            record.stringValue("operationId"), record.stringValue("jobId"),
            CompletedOutputReceiptJson.decode(record.getJSONObject("receipt")),
            OutputDeliveryState.valueOf(record.stringValue("state")), record.stringValue("message"),
        )
    }

    private fun write(value: OutputDeliveryRecord) {
        val record = JSONObject().put("operationId", value.operationId).put("jobId", value.jobId)
            .put("receipt", CompletedOutputReceiptJson.encode(value.receipt))
            .put("state", value.state.name).put("message", value.message)
        file.write(JSONObject().put("schemaVersion", 1).put("record", record).toString())
    }

    private companion object {
        val access = Any()
    }
}
