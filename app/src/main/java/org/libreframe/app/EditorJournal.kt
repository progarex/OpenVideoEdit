package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal enum class Picker { IMPORT, EXPORT, RECOVERY, RELINK, MUSIC }
internal enum class ExportState { RUNNING, COMPLETE, FAILED, CANCELLED, INTERRUPTED }
internal enum class MusicPickerPurpose { ADD, REPLACE, RELINK }

internal data class MusicPickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val requestId: String,
    val purpose: MusicPickerPurpose,
    val existingMusicId: String? = null,
) {
    init {
        requireEditorIdentity(projectId)
        requireEditorIdentity(requestId)
        require(expectedRevision >= 0) { "Invalid music-picker revision." }
        existingMusicId?.let(::requireEditorIdentity)
        require((purpose == MusicPickerPurpose.ADD) == (existingMusicId == null)) {
            "Music replacement or relink requires its existing track identity."
        }
    }
}

internal data class PendingMusicSelection(
    val context: MusicPickerContext,
    val sourceId: String,
    val trackId: String,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val source: SourceMedia? = null,
) {
    init {
        requireEditorIdentity(sourceId)
        requireEditorIdentity(trackId)
        require(sourceId != trackId && uri.isNotBlank()) { "Invalid pending music identity or URI." }
        require(context.existingMusicId == null || context.existingMusicId == trackId) {
            "Pending music belongs to a different track."
        }
        require(source == null || source.uri == uri) { "Pending music metadata belongs to a different URI." }
    }
}

private fun requireEditorIdentity(value: String) {
    require(UUID.fromString(value).toString() == value) { "Editor identities must be canonical UUIDs." }
}

internal data class PendingSegmentSplit(
    val projectId: String,
    val expectedRevision: Long,
    val selectedClipId: String,
    val operationId: String,
    val rightClipId: String,
    val rawProjectTimeUs: String,
) {
    init {
        listOf(projectId, selectedClipId, operationId, rightClipId).forEach(::requireEditorIdentity)
        require(expectedRevision >= 0) { "Invalid pending split revision." }
        require(selectedClipId != rightClipId) { "A split must allocate a distinct right segment identity." }
        require(rawProjectTimeUs.length <= 128) { "Pending split input exceeds the recovery limit." }
    }
}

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
    val renderApproval: RenderApproval? = null,
    val musicPicker: MusicPickerContext? = null,
    val pendingMusic: PendingMusicSelection? = null,
    val pendingSegmentSplit: PendingSegmentSplit? = null,
) {
    init {
        require(exportApproval == null || renderApproval == null) { "Only one export review may be pending." }
        require((picker == Picker.MUSIC) == (musicPicker != null)) { "Music picker context is missing or orphaned." }
        require(musicPicker == null || pendingProjectId == musicPicker.projectId) {
            "Music picker belongs to a different pending project."
        }
        require(musicPicker == null || relink == null) { "Finish video relinking before selecting music." }
        require(pendingMusic == null || (picker == null && musicPicker == null && relink == null)) {
            "Finish the pending music selection before another document operation."
        }
        require((musicPicker == null && pendingMusic == null) || (exportApproval == null && renderApproval == null)) {
            "Music selection and export review cannot be pending together."
        }
        require(pendingSegmentSplit == null || (picker == null && relink == null &&
            musicPicker == null && pendingMusic == null && exportApproval == null && renderApproval == null)) {
            "Finish the pending segment split before another document or export operation."
        }
        require(pendingSegmentSplit == null || projectId == pendingSegmentSplit.projectId) {
            "Pending split belongs to a different editor project."
        }
    }
}

internal data class PendingRelink(val projectId: String, val source: SourceMedia)

internal class EditorJournal(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "editor-session.json"))

    fun load(): EditorSession {
        val text = file.read() ?: return EditorSession()
        return decode(JSONObject(text))
    }

    private fun decode(json: JSONObject): EditorSession {
        json.requireOnlyKeys("schemaVersion", "projectId", "picker", "pendingProjectId", "recoveryFile",
            "export", "relink", "exportApproval", "renderApproval", "musicPicker", "pendingMusic", "pendingSegmentSplit")
        val version = json.longValue("schemaVersion")
        require(version in 1..6) { "Unsupported editor session schema. Projects are unchanged." }
        require(json.has("export")) { "Editor session is missing export recovery state." }
        val export = if (json.isNull("export")) null else json.getJSONObject("export").let {
            it.requireOnlyKeys("projectId", "destination", "state", "message")
            ExportRecord(
                it.stringValue("projectId"), it.stringValue("destination"),
                ExportState.valueOf(it.stringValue("state")), it.stringValue("message"),
            )
        }
        val picker = json.nullableString("picker")?.let(Picker::valueOf)
        require(version == 1L || json.has("relink")) { "Editor session is missing replacement state." }
        require(version != 1L || !json.has("relink") || json.isNull("relink")) {
            "Legacy editor session contains unsupported replacement state."
        }
        val relink = if (version == 1L || json.isNull("relink")) null else json.getJSONObject("relink").let {
            it.requireOnlyKeys("projectId", "uri", "displayName", "durationUs", "sizeBytes")
            PendingRelink(
                it.stringValue("projectId"),
                SourceMedia(
                    it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"),
                    if (it.isNull("sizeBytes")) null else it.longValue("sizeBytes"),
                ),
            )
        }
        require(version < 3 || json.has("exportApproval")) { "Editor session is missing export approval state." }
        require(version >= 3 || !json.has("exportApproval") || json.isNull("exportApproval")) {
            "Legacy editor session contains unsupported export approval state."
        }
        val approval = if (version < 3 || json.isNull("exportApproval")) null else {
            ExportApprovalJson.decode(json.getJSONObject("exportApproval"))
        }
        require(version < 4 || json.has("renderApproval")) { "Editor session is missing render approval state." }
        require(version >= 4 || !json.has("renderApproval") || json.isNull("renderApproval")) {
            "Legacy editor session contains unsupported render approval state."
        }
        val renderApproval = if (version < 4 || json.isNull("renderApproval")) null else {
            RenderApprovalJson.decode(json.getJSONObject("renderApproval"))
        }
        for (key in listOf("musicPicker", "pendingMusic")) {
            require(version < 5 || json.has(key)) { "Editor session is missing music recovery state." }
            require(version >= 5 || !json.has(key) || json.isNull(key)) {
                "Legacy editor session contains unsupported music state."
            }
        }
        val musicPicker = if (version < 5 || json.isNull("musicPicker")) null
            else decodeMusicPicker(json.getJSONObject("musicPicker"))
        val pendingMusic = if (version < 5 || json.isNull("pendingMusic")) null else {
            val music = json.getJSONObject("pendingMusic")
            music.requireOnlyKeys("context", "sourceId", "trackId", "uri", "offeredFlags", "hadReadGrant", "source")
            require(music.has("source")) { "Pending music is missing its metadata-check state." }
            val hadReadGrant = music.get("hadReadGrant")
            require(hadReadGrant is Boolean) { "Invalid pending music grant ownership." }
            val flags = music.longValue("offeredFlags")
            require(flags in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "Invalid offered music grant flags." }
            val source = if (music.isNull("source")) null else music.getJSONObject("source").let {
                it.requireOnlyKeys("uri", "displayName", "durationUs", "sizeBytes")
                SourceMedia(
                    it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"),
                    if (it.isNull("sizeBytes")) null else it.longValue("sizeBytes"),
                )
            }
            PendingMusicSelection(
                decodeMusicPicker(music.getJSONObject("context")), music.stringValue("sourceId"),
                music.stringValue("trackId"), music.stringValue("uri"), flags.toInt(), hadReadGrant, source,
            )
        }
        require(version < 6 || json.has("pendingSegmentSplit")) { "Editor session is missing segment-split recovery state." }
        require(version >= 6 || !json.has("pendingSegmentSplit") || json.isNull("pendingSegmentSplit")) {
            "Legacy editor session contains unsupported segment-split state."
        }
        val pendingSplit = if (version < 6 || json.isNull("pendingSegmentSplit")) null else {
            val split = json.getJSONObject("pendingSegmentSplit")
            split.requireOnlyKeys("projectId", "expectedRevision", "selectedClipId", "operationId", "rightClipId", "rawProjectTimeUs")
            val raw = split.get("rawProjectTimeUs")
            require(raw is String) { "Invalid raw split input." }
            PendingSegmentSplit(
                split.stringValue("projectId"), split.longValue("expectedRevision"),
                split.stringValue("selectedClipId"), split.stringValue("operationId"),
                split.stringValue("rightClipId"), raw,
            )
        }
        val session = EditorSession(
            json.nullableString("projectId"), picker, json.nullableString("pendingProjectId"),
            json.nullableString("recoveryFile"), export, relink, approval, renderApproval, musicPicker, pendingMusic, pendingSplit,
        )
        require(picker != Picker.EXPORT || session.pendingProjectId != null) { "Export picker is missing its project." }
        require(picker != Picker.RELINK || session.pendingProjectId != null) { "Relink picker is missing its project." }
        require(picker != Picker.RECOVERY || session.recoveryFile != null) { "Recovery picker is missing its original file." }
        return session
    }

    private fun decodeMusicPicker(json: JSONObject): MusicPickerContext {
        json.requireOnlyKeys("projectId", "expectedRevision", "requestId", "purpose", "existingMusicId")
        return MusicPickerContext(
            json.stringValue("projectId"), json.longValue("expectedRevision"), json.stringValue("requestId"),
            MusicPickerPurpose.valueOf(json.stringValue("purpose")), json.nullableString("existingMusicId"),
        )
    }

    private fun encodeMusicPicker(value: MusicPickerContext): JSONObject = JSONObject()
        .put("projectId", value.projectId)
        .put("expectedRevision", value.expectedRevision)
        .put("requestId", value.requestId)
        .put("purpose", value.purpose.name)
        .put("existingMusicId", value.existingMusicId ?: JSONObject.NULL)

    fun save(session: EditorSession) {
        val original = file.readBytes()
        if (original != null) {
            val json = JSONObject(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(original)).toString())
            decode(json)
            val version = json.longValue("schemaVersion")
            if (version < 6) preserveJournalMigration(file, version, original)
        }
        write(session)
    }

    private fun write(session: EditorSession) {
        val export = session.export?.let {
            JSONObject().put("projectId", it.projectId).put("destination", it.destination)
                .put("state", it.state.name).put("message", it.message)
        }
        val relink = session.relink?.let {
            JSONObject().put("projectId", it.projectId).put("uri", it.source.uri)
                .put("displayName", it.source.displayName).put("durationUs", it.source.durationUs)
                .put("sizeBytes", it.source.sizeBytes ?: JSONObject.NULL)
        }
        val music = session.pendingMusic?.let { pending ->
            JSONObject()
                .put("context", encodeMusicPicker(pending.context))
                .put("sourceId", pending.sourceId)
                .put("trackId", pending.trackId)
                .put("uri", pending.uri)
                .put("offeredFlags", pending.offeredFlags)
                .put("hadReadGrant", pending.hadReadGrant)
                .put("source", pending.source?.let {
                    JSONObject().put("uri", it.uri).put("displayName", it.displayName)
                        .put("durationUs", it.durationUs).put("sizeBytes", it.sizeBytes ?: JSONObject.NULL)
                } ?: JSONObject.NULL)
        }
        val split = session.pendingSegmentSplit?.let {
            JSONObject().put("projectId", it.projectId).put("expectedRevision", it.expectedRevision)
                .put("selectedClipId", it.selectedClipId).put("operationId", it.operationId)
                .put("rightClipId", it.rightClipId).put("rawProjectTimeUs", it.rawProjectTimeUs)
        }
        val encoded = JSONObject().put("schemaVersion", 6)
                .put("projectId", session.projectId ?: JSONObject.NULL)
                .put("picker", session.picker?.name ?: JSONObject.NULL)
                .put("pendingProjectId", session.pendingProjectId ?: JSONObject.NULL)
                .put("recoveryFile", session.recoveryFile ?: JSONObject.NULL)
                .put("export", export ?: JSONObject.NULL)
                .put("relink", relink ?: JSONObject.NULL)
                .put("exportApproval", session.exportApproval?.let(ExportApprovalJson::encode) ?: JSONObject.NULL)
                .put("renderApproval", session.renderApproval?.let { JSONObject(RenderApprovalJson.encode(it)) } ?: JSONObject.NULL)
                .put("musicPicker", session.musicPicker?.let(::encodeMusicPicker) ?: JSONObject.NULL)
                .put("pendingMusic", music ?: JSONObject.NULL)
                .put("pendingSegmentSplit", split ?: JSONObject.NULL)
        decode(encoded)
        file.write(encoded.toString())
    }

    fun resetKeepingCopy() {
        file.readBytes()?.let {
            AtomicTextFile(File(file.file.parentFile, "editor-session-${UUID.randomUUID()}.recovery.json")).writeBytes(it)
        }
        write(EditorSession())
    }

    private fun JSONObject.nullableString(key: String): String? {
        require(has(key)) { "Editor session is missing $key." }
        return if (isNull(key)) null else stringValue(key)
    }
}
