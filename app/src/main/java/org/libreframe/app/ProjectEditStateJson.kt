package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject
import java.nio.CharBuffer

/** Project records evolve independently from immutable schema-3 export snapshots. */
internal object ProjectEditStateJson {
    const val VERSION = 8
    const val MAX_RECORD_BYTES = 8 * 1024 * 1024

    fun decode(text: String): ProjectEditState = decodeRecord(text).second

    fun decodeRecord(text: String): Pair<Long, ProjectEditState> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_RECORD_BYTES) { "Project record exceeds the 8 MiB limit." }
        val json = JSONObject(text)
        val version = json.longValue("schemaVersion")
        val state = when (version) {
            1L, 2L, 3L -> ProjectEditState(ProjectJson.decode(json))
            4L, 5L, 6L, 7L, VERSION.toLong() -> {
                json.requireOnlyKeys("schemaVersion", "project", "revision", "history", "cursor", "selectedClipId", "lastOperation")
                val history = json.getJSONArray("history")
                require(history.length() <= EditCommands.MAX_HISTORY_ENTRIES) { "Project history exceeds the entry limit." }
                ProjectEditState(
                    project = snapshot(json.getJSONObject("project"), version),
                    revision = json.longValue("revision"),
                    history = (0 until history.length()).map { index ->
                        val entry = history.getJSONObject(index)
                        entry.requireOnlyKeys("operationId", "kind", "before", "after", "beforeSelection", "afterSelection")
                        EditHistoryEntry(
                            entry.stringValue("operationId"),
                            kind(entry.stringValue("kind")).also {
                                require(version >= 5 || it != EditKind.VISUAL) { "Legacy history cannot contain visual commands." }
                                require(version >= 6 || it != EditKind.TITLE) { "Legacy history cannot contain title commands." }
                                require(version >= 7 || it != EditKind.AUDIO) { "Legacy history cannot contain audio commands." }
                            },
                            snapshot(entry.getJSONObject("before"), version),
                            snapshot(entry.getJSONObject("after"), version),
                            entry.nullableString("beforeSelection"),
                            entry.nullableString("afterSelection"),
                        )
                    },
                    cursor = json.longValue("cursor").let {
                        require(it in 0..history.length().toLong()) { "Invalid history cursor." }
                        it.toInt()
                    },
                    selectedClipId = json.nullableString("selectedClipId"),
                    lastOperation = if (json.get("lastOperation") == JSONObject.NULL) null else {
                        val receipt = json.getJSONObject("lastOperation")
                        receipt.requireOnlyKeys("operationId", "expectedRevision", "action")
                        EditReceipt(
                            receipt.stringValue("operationId"), receipt.longValue("expectedRevision"),
                            action(receipt.getJSONObject("action"), version).also {
                                require(version >= 5 || it !is EditAction.SetVisuals) { "Legacy receipt cannot contain visual commands." }
                                require(version >= 6 || it !is EditAction.SetTitle) { "Legacy receipt cannot contain title commands." }
                                require(version >= 7 || it !is EditAction.SetAudio) { "Legacy receipt cannot contain audio commands." }
                            },
                        )
                    },
                ).also {
                    requireReceipt(it)
                    if (version < 8) requireLegacySelectionCoherence(it)
                }
            }
            else -> throw IllegalArgumentException(
                "Unsupported project schema $version. Supported versions: 1-$VERSION. Original kept unchanged.",
            )
        }
        return version to state
    }

    fun encode(state: ProjectEditState): String {
        requireReceipt(state)
        val snapshots = HashMap<EditProject, JSONObject>()
        fun encodedSnapshot(project: EditProject): JSONObject = snapshots.getOrPut(project) {
            AudioProjectJson.encodeObject(project)
        }
        val text = JSONObject()
            .put("schemaVersion", VERSION)
            .put("project", encodedSnapshot(state.project))
            .put("revision", state.revision)
            .put("history", JSONArray(state.history.map { entry ->
                JSONObject()
                    .put("operationId", entry.operationId).put("kind", entry.kind.name)
                    .put("before", encodedSnapshot(entry.before))
                    .put("after", encodedSnapshot(entry.after))
                    .put("beforeSelection", entry.beforeSelection ?: JSONObject.NULL)
                    .put("afterSelection", entry.afterSelection ?: JSONObject.NULL)
            }))
            .put("cursor", state.cursor)
            .put("selectedClipId", state.selectedClipId ?: JSONObject.NULL)
            .put("lastOperation", state.lastOperation?.let { receipt ->
                JSONObject().put("operationId", receipt.operationId)
                    .put("expectedRevision", receipt.expectedRevision)
                    .put("action", encodeAction(receipt.action, ::encodedSnapshot))
            } ?: JSONObject.NULL)
            .toString()
        require(Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text)).remaining() <= MAX_RECORD_BYTES) {
            "Proposed project record exceeds the 8 MiB limit. History was not pruned; the accepted draft is unchanged."
        }
        return text
    }

    private fun snapshot(json: JSONObject, recordVersion: Long): EditProject {
        val content = json.longValue("schemaVersion")
        require(content in 3L..when { recordVersion >= 7 -> 6L; recordVersion >= 6 -> 5L; recordVersion >= 5 -> 4L; else -> 3L }) {
            "Command snapshot content exceeds its record schema. Original kept unchanged."
        }
        return AudioProjectJson.decode(json)
    }

    private fun kind(value: String): EditKind = EditKind.entries.firstOrNull { it.name == value }
        ?: throw IllegalArgumentException("Unsupported edit kind: $value. Original kept unchanged.")

    private fun action(json: JSONObject, recordVersion: Long): EditAction = when (val type = json.stringValue("type")) {
        "SELECT_CLIP" -> {
            require(recordVersion >= 8) { "Legacy records cannot contain selection navigation." }
            json.requireOnlyKeys("type", "clipId")
            EditAction.SelectClip(json.stringValue("clipId"))
        }
        "SPLIT" -> {
            json.requireOnlyKeys("type", "clipId", "projectTimeUs", "rightClipId")
            EditAction.SplitClip(json.stringValue("clipId"), json.longValue("projectTimeUs"), json.stringValue("rightClipId"))
        }
        "REPLACE_PROJECT" -> {
            json.requireOnlyKeys("type", "project", "kind")
            EditAction.ReplaceProject(snapshot(json.getJSONObject("project"), recordVersion), kind(json.stringValue("kind")).also {
                require(it in setOf(EditKind.TRIM, EditKind.RELINK)) { "Replace receipt must use TRIM or RELINK." }
            })
        }
        "SET_VISUALS" -> {
            require(recordVersion >= 5) { "Legacy records cannot contain visual commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetVisuals(VisualProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "SET_TITLE" -> {
            require(recordVersion >= 6) { "Legacy records cannot contain title commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetTitle(TitleProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "SET_AUDIO" -> {
            require(recordVersion >= 7) { "Legacy records cannot contain audio commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetAudio(AudioProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "UNDO" -> { json.requireOnlyKeys("type"); EditAction.Undo }
        "REDO" -> { json.requireOnlyKeys("type"); EditAction.Redo }
        "RESET_HISTORY" -> { json.requireOnlyKeys("type"); EditAction.ResetHistory }
        else -> throw IllegalArgumentException("Unsupported edit action: $type. Original kept unchanged.")
    }

    private fun encodeAction(action: EditAction, snapshot: (EditProject) -> JSONObject): JSONObject = when (action) {
        is EditAction.SelectClip -> JSONObject().put("type", "SELECT_CLIP").put("clipId", action.clipId)
        is EditAction.SplitClip -> JSONObject().put("type", "SPLIT").put("clipId", action.clipId)
            .put("projectTimeUs", action.projectTimeUs).put("rightClipId", action.rightClipId)
        is EditAction.ReplaceProject -> JSONObject().put("type", "REPLACE_PROJECT").put("kind", action.kind.name)
            .put("project", snapshot(action.project))
        is EditAction.SetVisuals -> JSONObject().put("type", "SET_VISUALS").put("change", VisualProjectJson.change(action.change))
        is EditAction.SetTitle -> JSONObject().put("type", "SET_TITLE").put("change", TitleProjectJson.change(action.change))
        is EditAction.SetAudio -> JSONObject().put("type", "SET_AUDIO").put("change", AudioProjectJson.change(action.change))
        EditAction.Undo -> JSONObject().put("type", "UNDO")
        EditAction.Redo -> JSONObject().put("type", "REDO")
        EditAction.ResetHistory -> JSONObject().put("type", "RESET_HISTORY")
    }

    private fun JSONObject.nullableString(key: String): String? =
        if (get(key) == JSONObject.NULL) null else stringValue(key)

    private fun requireReceipt(state: ProjectEditState) {
        require((state.revision == 0L) == (state.lastOperation == null)) {
            "The saved revision and operation receipt are inconsistent."
        }
    }
}
