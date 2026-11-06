package org.libreframe.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class ExportApproval(
    override val project: EditProject,
    val effectiveStartUs: Long,
    val effectiveEndUs: Long,
    val sourceFingerprint: String,
    override val confirmed: Boolean = false,
    override val projectRevision: Long = 0,
) : JobApproval {
    override val mode: ExportMode get() = ExportMode.COPY
    init {
        project.requireSingleClipWorkflow()
        require(!project.requiresRenderedExport) { "Sample-copy approval cannot omit accepted visual edits, titles or audio edits; review a rendered export." }
        require(projectRevision >= 0) { "Invalid export approval revision." }
        require(effectiveStartUs >= 0 && effectiveEndUs > effectiveStartUs)
        require(effectiveStartUs <= project.trimStartUs && effectiveEndUs >= project.trimEndUs) {
            "The effective sample-copy range must contain the requested trim."
        }
        require(sourceFingerprint.isNotBlank())
    }

    override val boundsText: String get() =
        "Requested: ${project.trimStartUs} - ${project.trimEndUs} us\n" +
            "Effective sample-copy range: $effectiveStartUs - $effectiveEndUs us"
}

internal enum class ExportJobState {
    QUEUED, RUNNING, CANCELLING, COMPLETE, FAILED, CANCELLED, INTERRUPTED;

    val active: Boolean get() = this == QUEUED || this == RUNNING || this == CANCELLING
}

internal data class ExportJobRecord(
    val id: String,
    val approval: JobApproval,
    val destination: String,
    val state: ExportJobState,
    val message: String,
    val ownedDestinationFlags: Int = 0,
    val workspace: RenderWorkspace? = null,
    val completedOutput: CompletedOutputReceipt? = null,
) {
    init {
        require(ownedDestinationFlags in 0..3) { "Invalid export destination permission ownership." }
        require(approval is RenderApproval || workspace == null) { "A non-render job cannot own render staging." }
        require(approval !is RenderApproval || !state.active || workspace != null) {
            "An active render job is missing its staging ownership."
        }
        workspace?.let {
            require(it.jobId == id && it.sourceIds == approval.project.renderSourceIds.toList()) {
                "Render staging belongs to a different job or source set."
            }
        }
        completedOutput?.let {
            require(state == ExportJobState.COMPLETE && it.jobId == id && it.uri == destination) {
                "A completed-output receipt must belong to this exact completed job and destination."
            }
            require(approval.mode != ExportMode.SIDECAR && it.uri !in approval.project.renderSourceUris) {
                "A completed MP4 receipt cannot refer to a subtitle or an original source."
            }
        }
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
        .put("projectRevision", value.projectRevision)

    fun decode(json: JSONObject): ExportApproval {
        json.requireOnlyKeys("project", "effectiveStartUs", "effectiveEndUs", "sourceFingerprint", "confirmed", "projectRevision")
        val confirmed = json.get("confirmed")
        require(confirmed is Boolean) { "Invalid export approval." }
        return ExportApproval(
            ProjectJson.decode(json.getJSONObject("project").toString()),
            json.longValue("effectiveStartUs"), json.longValue("effectiveEndUs"),
            json.stringValue("sourceFingerprint"), confirmed,
            if (json.has("projectRevision")) json.longValue("projectRevision") else 0,
        )
    }
}

internal class ExportJobStore(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "export-job.json"))
    private val ownerKey = context.filesDir.canonicalPath

    fun load(): ExportJobSnapshot {
        val text = file.read() ?: return ExportJobSnapshot()
        return decode(JSONObject(text))
    }

    private fun decode(json: JSONObject): ExportJobSnapshot {
        json.requireOnlyKeys("schemaVersion", "record", "usedDestinations")
        val version = json.longValue("schemaVersion")
        require(version in 1..5) { "Unsupported export-job schema. Original kept." }
        require(json.has("record")) { "Export-job journal is missing its job state." }
        val destinations = json.getJSONArray("usedDestinations")
        val used = (0 until destinations.length()).map {
            val value = destinations.get(it)
            require(value is String && value.isNotBlank()) { "Invalid export destination history." }
            value
        }.toSet()
        val record = if (json.isNull("record")) null else json.getJSONObject("record").let {
            it.requireOnlyKeys("id", "approval", "destination", "state", "message", "ownedDestinationFlags", "mode", "workspace", "completedOutput")
            require(version >= 5 || !it.has("completedOutput") || it.isNull("completedOutput")) {
                "Legacy jobs cannot contain completed-output receipts. Original kept."
            }
            require(version < 5 || it.has("completedOutput")) { "Export job is missing its completed-output state." }
            val id = it.stringValue("id")
            require(UUID.fromString(id).toString() == id) { "Invalid export job identity." }
            val mode = if (version < 3) {
                require(!it.has("mode") || it.stringValue("mode") == ExportMode.COPY.name) {
                    "Legacy export jobs cannot contain render approvals."
                }
                require(!it.has("workspace") || it.isNull("workspace")) { "Legacy jobs cannot own render staging." }
                ExportMode.COPY
            } else ExportMode.valueOf(it.stringValue("mode"))
            require(version >= 4 || mode != ExportMode.SIDECAR) { "Legacy jobs cannot contain subtitle approvals." }
            val approval = when (mode) {
                ExportMode.COPY -> ExportApprovalJson.decode(it.getJSONObject("approval"))
                ExportMode.RENDER -> RenderApprovalJson.decode(it.getJSONObject("approval"))
                ExportMode.SIDECAR -> SubtitleApprovalJson.decode(it.getJSONObject("approval"))
            }
            require(version < 3 || it.has("workspace")) { "Export job is missing staging ownership." }
            val workspace = if (version < 3 || it.isNull("workspace")) null else {
                RenderWorkspaceJson.decode(it.getJSONObject("workspace"))
            }
            require(version != 1L || !it.has("ownedDestinationFlags") || it.longValue("ownedDestinationFlags") == 0L) {
                "Legacy job contains unsupported destination ownership; original kept."
            }
            ExportJobRecord(
                id, approval, it.stringValue("destination"),
                ExportJobState.valueOf(it.stringValue("state")), it.stringValue("message"),
                if (version == 1L) 0 else it.longValue("ownedDestinationFlags").let { flags ->
                    require(flags in 0..3) { "Invalid export destination permission ownership." }
                    flags.toInt()
                },
                workspace,
                if (version < 5 || it.isNull("completedOutput")) null
                else CompletedOutputReceiptJson.decode(it.getJSONObject("completedOutput")),
            )
        }
        require(record == null || record.destination in used) { "Export destination history is incomplete." }
        require(record == null || record.approval.confirmed) { "An unapproved export cannot be a job." }
        return ExportJobSnapshot(record, used)
    }

    fun save(value: ExportJobSnapshot) {
        require(value.record == null || value.record.destination in value.usedDestinations) {
            "Export destination history is incomplete."
        }
        require(value.record == null || value.record.approval.confirmed) { "An unapproved export cannot be a job." }
        val original = file.readBytes()
        if (original != null) {
            val json = JSONObject(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(original)).toString())
            decode(json)
            val version = json.longValue("schemaVersion")
            if (version < 5) preserveJournalMigration(file, version, original)
        }
        val record = value.record?.let {
            val approval = when (val approved = it.approval) {
                is ExportApproval -> ExportApprovalJson.encode(approved)
                is RenderApproval -> JSONObject(RenderApprovalJson.encode(approved))
                is SubtitleApproval -> SubtitleApprovalJson.encodeObject(approved)
            }
            JSONObject().put("id", it.id).put("mode", it.approval.mode.name).put("approval", approval)
                .put("destination", it.destination).put("state", it.state.name).put("message", it.message)
                .put("ownedDestinationFlags", it.ownedDestinationFlags)
                .put("workspace", it.workspace?.let(RenderWorkspaceJson::encodeObject) ?: JSONObject.NULL)
                .put("completedOutput", it.completedOutput?.let(CompletedOutputReceiptJson::encode) ?: JSONObject.NULL)
        }
        val encoded = JSONObject().put("schemaVersion", 5).put("record", record ?: JSONObject.NULL)
            .put("usedDestinations", JSONArray(value.usedDestinations.toList()))
        decode(encoded)
        file.write(encoded.toString())
    }

    fun resetKeepingCopy() {
        file.readBytes()?.let {
            AtomicTextFile(File(file.file.parentFile, "export-job-${UUID.randomUUID()}.recovery.json")).writeBytes(it)
        }
        file.write(JSONObject().put("schemaVersion", 5).put("record", JSONObject.NULL)
            .put("usedDestinations", JSONArray()).toString())
    }

    internal fun sourceUsage(uri: String): SourceUsage = synchronized(ProjectStore.storageAccess) {
        if (liveSources[ownerKey]?.values?.any { uri in it } == true) return@synchronized SourceUsage.USED
        try {
            val job = load().record
            if (job != null && (job.state.active || job.workspace != null) &&
                uri in job.approval.project.renderSourceUris
            ) {
                SourceUsage.USED
            } else SourceUsage.UNUSED
        } catch (_: Exception) {
            SourceUsage.UNCERTAIN
        }
    }

    internal fun pinSources(job: ExportJobRecord): Unit = synchronized(ProjectStore.storageAccess) {
        liveSources.getOrPut(ownerKey) { mutableMapOf() }[job.id] = job.approval.project.renderSourceUris
    }

    internal fun pinSourceUris(ownerId: String, uris: Set<String>): Unit = synchronized(ProjectStore.storageAccess) {
        require(ownerId.isNotBlank() && uris.isNotEmpty() && uris.none(String::isBlank)) { "Invalid active source-read ownership." }
        check(liveSources[ownerKey]?.containsKey(ownerId) != true) { "This source-read owner is already active." }
        liveSources.getOrPut(ownerKey) { mutableMapOf() }[ownerId] = uris.toSet()
    }

    internal fun unpinSources(id: String): Unit = synchronized(ProjectStore.storageAccess) {
        liveSources[ownerKey]?.let {
            it.remove(id)
            if (it.isEmpty()) liveSources.remove(ownerKey)
        }
    }

    private companion object {
        val liveSources = mutableMapOf<String, MutableMap<String, Set<String>>>()
    }
}

internal fun preserveJournalMigration(file: AtomicTextFile, version: Long, original: ByteArray) {
    val copy = AtomicTextFile(File(file.file.parentFile, "${file.file.name}.v$version"))
    val previous = copy.readBytes()
    if (previous == null) copy.writeBytes(original) else {
        require(previous.contentEquals(original)) { "Journal migration recovery copy differs. Original kept unchanged." }
    }
}
