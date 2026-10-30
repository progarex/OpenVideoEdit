package org.libreframe.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class ExportApproval(
    val project: EditProject,
    val effectiveStartUs: Long,
    val effectiveEndUs: Long,
    val sourceFingerprint: String,
    val confirmed: Boolean = false,
) {
    init {
        require(effectiveStartUs >= 0 && effectiveEndUs > effectiveStartUs)
        require(effectiveStartUs <= project.trimStartUs && effectiveEndUs >= project.trimEndUs) {
            "The effective sample-copy range must contain the requested trim."
        }
        require(sourceFingerprint.isNotBlank())
    }

    val boundsText: String get() =
        "Requested: ${project.trimStartUs} - ${project.trimEndUs} us\n" +
            "Effective sample-copy range: $effectiveStartUs - $effectiveEndUs us"
}

internal enum class ExportJobState {
    QUEUED, RUNNING, CANCELLING, COMPLETE, FAILED, CANCELLED, INTERRUPTED;

    val active: Boolean get() = this == QUEUED || this == RUNNING || this == CANCELLING
}

internal data class ExportJobRecord(
    val id: String,
    val approval: ExportApproval,
    val destination: String,
    val state: ExportJobState,
    val message: String,
    val ownedDestinationFlags: Int = 0,
) {
    init {
        require(ownedDestinationFlags in 0..3) { "Invalid export destination permission ownership." }
    }
}

internal data class ExportJobSnapshot(
    val record: ExportJobRecord? = null,
    val usedDestinations: Set<String> = emptySet(),
)

internal object ExportApprovalJson {
    fun encode(value: ExportApproval): JSONObject = JSONObject()
        .put("project", JSONObject(ProjectJson.encode(value.project)))
        .put("effectiveStartUs", value.effectiveStartUs)
        .put("effectiveEndUs", value.effectiveEndUs)
        .put("sourceFingerprint", value.sourceFingerprint)
        .put("confirmed", value.confirmed)

    fun decode(json: JSONObject): ExportApproval {
        val confirmed = json.get("confirmed")
        require(confirmed is Boolean) { "Invalid export approval." }
        return ExportApproval(
            ProjectJson.decode(json.getJSONObject("project").toString()),
            json.longValue("effectiveStartUs"), json.longValue("effectiveEndUs"),
            json.stringValue("sourceFingerprint"), confirmed,
        )
    }
}

internal class ExportJobStore(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "export-job.json"))

    fun load(): ExportJobSnapshot {
        val text = file.read() ?: return ExportJobSnapshot()
        val json = JSONObject(text)
        val version = json.longValue("schemaVersion")
        require(version in 1..2) { "Unsupported export-job schema. Original kept." }
        require(json.has("record")) { "Export-job journal is missing its job state." }
        val destinations = json.getJSONArray("usedDestinations")
        val used = (0 until destinations.length()).map {
            val value = destinations.get(it)
            require(value is String && value.isNotBlank()) { "Invalid export destination history." }
            value
        }.toSet()
        val record = if (json.isNull("record")) null else json.getJSONObject("record").let {
            val id = it.stringValue("id")
            require(UUID.fromString(id).toString() == id) { "Invalid export job identity." }
            ExportJobRecord(
                id, ExportApprovalJson.decode(it.getJSONObject("approval")), it.stringValue("destination"),
                ExportJobState.valueOf(it.stringValue("state")), it.stringValue("message"),
                if (version == 1L) 0 else it.longValue("ownedDestinationFlags").let { flags ->
                    require(flags in 0..3) { "Invalid export destination permission ownership." }
                    flags.toInt()
                },
            )
        }
        require(record == null || record.destination in used) { "Export destination history is incomplete." }
        require(record == null || record.approval.confirmed) { "An unapproved export cannot be a job." }
        return ExportJobSnapshot(record, used)
    }

    fun save(value: ExportJobSnapshot) {
        val record = value.record?.let {
            JSONObject().put("id", it.id).put("approval", ExportApprovalJson.encode(it.approval))
                .put("destination", it.destination).put("state", it.state.name).put("message", it.message)
                .put("ownedDestinationFlags", it.ownedDestinationFlags)
        }
        file.write(
            JSONObject().put("schemaVersion", 2).put("record", record ?: JSONObject.NULL)
                .put("usedDestinations", JSONArray(value.usedDestinations.toList())).toString(),
        )
    }

    fun resetKeepingCopy() {
        file.readBytes()?.let {
            AtomicTextFile(File(file.file.parentFile, "export-job-${UUID.randomUUID()}.recovery.json")).writeBytes(it)
        }
        save(ExportJobSnapshot())
    }
}
