package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal enum class Picker { IMPORT, EXPORT, RECOVERY, RELINK }
internal enum class ExportState { RUNNING, COMPLETE, FAILED, CANCELLED, INTERRUPTED }

internal data class ExportRecord(
    val projectId: String,
    val destination: String,
    val state: ExportState,
    val message: String,
)

internal data class EditorSession(
    val projectId: String? = null,
    val picker: Picker? = null,
    val pendingProjectId: String? = null,
    val recoveryFile: String? = null,
    val export: ExportRecord? = null,
    val relink: PendingRelink? = null,
    val exportApproval: ExportApproval? = null,
)

internal data class PendingRelink(val projectId: String, val source: SourceMedia)

internal class EditorJournal(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "editor-session.json"))

    fun load(): EditorSession {
        val text = file.read() ?: return EditorSession()
        val json = JSONObject(text)
        val version = json.longValue("schemaVersion")
        require(version in 1..3) { "Unsupported editor session schema. Projects are unchanged." }
        val export = if (json.isNull("export")) null else json.getJSONObject("export").let {
            ExportRecord(
                it.stringValue("projectId"), it.stringValue("destination"),
                ExportState.valueOf(it.stringValue("state")), it.stringValue("message"),
            )
        }
        val picker = json.nullableString("picker")?.let(Picker::valueOf)
        require(version == 1L || json.has("relink")) { "Editor session is missing replacement state." }
        val relink = if (version == 1L || json.isNull("relink")) null else json.getJSONObject("relink").let {
            PendingRelink(
                it.stringValue("projectId"),
                SourceMedia(
                    it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"),
                    if (it.isNull("sizeBytes")) null else it.longValue("sizeBytes"),
                ),
            )
        }
        require(version < 3 || json.has("exportApproval")) { "Editor session is missing export approval state." }
        val approval = if (version < 3 || json.isNull("exportApproval")) null else {
            ExportApprovalJson.decode(json.getJSONObject("exportApproval"))
        }
        val session = EditorSession(
            json.nullableString("projectId"), picker, json.nullableString("pendingProjectId"),
            json.nullableString("recoveryFile"), export, relink, approval,
        )
        require(picker != Picker.EXPORT || session.pendingProjectId != null) { "Export picker is missing its project." }
        require(picker != Picker.RELINK || session.pendingProjectId != null) { "Relink picker is missing its project." }
        require(picker != Picker.RECOVERY || session.recoveryFile != null) { "Recovery picker is missing its original file." }
        return session
    }

    fun save(session: EditorSession) {
        val export = session.export?.let {
            JSONObject().put("projectId", it.projectId).put("destination", it.destination)
                .put("state", it.state.name).put("message", it.message)
        }
        val relink = session.relink?.let {
            JSONObject().put("projectId", it.projectId).put("uri", it.source.uri)
                .put("displayName", it.source.displayName).put("durationUs", it.source.durationUs)
                .put("sizeBytes", it.source.sizeBytes ?: JSONObject.NULL)
        }
        file.write(
            JSONObject().put("schemaVersion", 3)
                .put("projectId", session.projectId ?: JSONObject.NULL)
                .put("picker", session.picker?.name ?: JSONObject.NULL)
                .put("pendingProjectId", session.pendingProjectId ?: JSONObject.NULL)
                .put("recoveryFile", session.recoveryFile ?: JSONObject.NULL)
                .put("export", export ?: JSONObject.NULL)
                .put("relink", relink ?: JSONObject.NULL)
                .put("exportApproval", session.exportApproval?.let(ExportApprovalJson::encode) ?: JSONObject.NULL).toString(),
        )
    }

    fun resetKeepingCopy() {
        file.readBytes()?.let {
            AtomicTextFile(File(file.file.parentFile, "editor-session-${UUID.randomUUID()}.recovery.json")).writeBytes(it)
        }
        save(EditorSession())
    }

    private fun JSONObject.nullableString(key: String): String? {
        require(has(key)) { "Editor session is missing $key." }
        return if (isNull(key)) null else stringValue(key)
    }
}
