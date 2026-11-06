package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject
import java.nio.CharBuffer

/** Project records evolve independently from immutable export snapshots. */
internal object ProjectEditStateJson {
    const val VERSION = 21
    const val MAX_RECORD_BYTES = 8 * 1024 * 1024

    fun decode(text: String): ProjectEditState = decodeRecord(text).second

    fun decodeRecord(text: String): Pair<Long, ProjectEditState> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_RECORD_BYTES) { "Project record exceeds the 8 MiB limit." }
        val json = JSONObject(text)
        val version = json.longValue("schemaVersion")
        val state = when (version) {
            1L, 2L, 3L -> ProjectEditState(ProjectJson.decode(json))
            4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L, VERSION.toLong() -> {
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
                                require(version >= 9 || it != EditKind.SPEED) { "Legacy history cannot contain speed commands." }
                                require(version >= 10 || it != EditKind.GRAPHIC) { "Legacy history cannot contain graphic commands." }
                                require(version >= 11 || it != EditKind.DELETE) { "Legacy history cannot contain delete commands." }
                                require(version >= 12 || it != EditKind.MOVE) { "Legacy history cannot contain move commands." }
                                require(version >= 13 || it != EditKind.DUPLICATE) { "Legacy history cannot contain duplicate commands." }
                                require(version >= 14 || it != EditKind.TRIM_CLIP) { "Legacy history cannot contain selected trim commands." }
                                require(version >= 15 || it != EditKind.APPEND_VIDEO) { "Legacy history cannot contain append commands." }
                                require(version >= 16 || it != EditKind.MERGE) { "Legacy history cannot contain merge commands." }
                                require(version >= 17 || it != EditKind.CAPTIONS) { "Legacy history cannot contain caption commands." }
                                require(version >= 18 || it != EditKind.TRANSITION) { "Legacy history cannot contain transition commands." }
                                require(version >= 19 || it != EditKind.VIDEO_OVERLAY) { "Legacy history cannot contain video overlay commands." }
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
                                require(version >= 9 || it !is EditAction.SetSpeed) { "Legacy receipt cannot contain speed commands." }
                                require(version >= 10 || it !is EditAction.SetGraphics) { "Legacy receipt cannot contain graphic commands." }
                                require(version >= 11 || it !is EditAction.DeleteClip) { "Legacy receipt cannot contain delete commands." }
                                require(version >= 12 || it !is EditAction.MoveClip) { "Legacy receipt cannot contain move commands." }
                                require(version >= 13 || it !is EditAction.DuplicateClip) { "Legacy receipt cannot contain duplicate commands." }
                                require(version >= 14 || it !is EditAction.TrimClip) { "Legacy receipt cannot contain selected trim commands." }
                                require(version >= 15 || it !is EditAction.AppendVideo) { "Legacy receipt cannot contain append commands." }
                                require(version >= 16 || it !is EditAction.MergeNextClip) { "Legacy receipt cannot contain merge commands." }
                                require(version >= 17 || it !is EditAction.SetCaptions) { "Legacy receipt cannot contain caption commands." }
                                require(version >= 18 || it !is EditAction.SetTransition) { "Legacy receipt cannot contain transition commands." }
                                require(version >= 19 || it !is EditAction.SetVideoOverlay) { "Legacy receipt cannot contain video overlay commands." }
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
            LayeredVideoProjectJson.encodeObject(project)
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
        require(content in 3L..when { recordVersion >= 21 -> 13L; recordVersion >= 20 -> 12L; recordVersion >= 19 -> 11L; recordVersion >= 18 -> 10L; recordVersion >= 17 -> 9L; recordVersion >= 10 -> 8L; recordVersion >= 9 -> 7L; recordVersion >= 7 -> 6L; recordVersion >= 6 -> 5L; recordVersion >= 5 -> 4L; else -> 3L }) {
            "Command snapshot content exceeds its record schema. Original kept unchanged."
        }
        return LayeredVideoProjectJson.decode(json)
    }

    private fun kind(value: String): EditKind = EditKind.entries.firstOrNull { it.name == value }
        ?: throw IllegalArgumentException("Unsupported edit kind: $value. Original kept unchanged.")

    private fun action(json: JSONObject, recordVersion: Long): EditAction = when (val type = json.stringValue("type")) {
        "SET_VIDEO_OVERLAY" -> {
            require(recordVersion >= 19) { "Legacy records cannot contain video overlay commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetVideoOverlay(if (recordVersion >= 20) FourLaneAudioProjectJson.decodeOverlayChange(json.getJSONObject("change"))
                else VideoOverlayProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "SET_TRANSITION" -> {
            require(recordVersion >= 18) { "Legacy records cannot contain transition commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetTransition(TransitionProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "SET_CAPTIONS" -> {
            require(recordVersion >= 17) { "Legacy records cannot contain caption commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetCaptions(CaptionProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "MERGE_NEXT_CLIP" -> {
            require(recordVersion >= 16) { "Legacy records cannot contain merge commands." }
            json.requireOnlyKeys("type", "clipId", "rightClipId")
            EditAction.MergeNextClip(json.stringValue("clipId"), json.stringValue("rightClipId"))
        }
        "APPEND_VIDEO" -> {
            require(recordVersion >= 15) { "Legacy records cannot contain append commands." }
            json.requireOnlyKeys("type", "source", "clipId")
            val source = json.getJSONObject("source")
            source.requireOnlyKeys("id", "uri", "displayName", "durationUs")
            EditAction.AppendVideo(ProjectSource(source.stringValue("id"), source.stringValue("uri"),
                source.stringValue("displayName"), source.longValue("durationUs")), json.stringValue("clipId"))
        }
        "TRIM_CLIP" -> {
            require(recordVersion >= 14) { "Legacy records cannot contain selected trim commands." }
            json.requireOnlyKeys("type", "clipId", "sourceStartUs", "sourceEndUs")
            EditAction.TrimClip(json.stringValue("clipId"), json.longValue("sourceStartUs"), json.longValue("sourceEndUs"))
        }
        "DUPLICATE_CLIP" -> {
            require(recordVersion >= 13) { "Legacy records cannot contain duplicate commands." }
            json.requireOnlyKeys("type", "clipId", "duplicateClipId")
            EditAction.DuplicateClip(json.stringValue("clipId"), json.stringValue("duplicateClipId"))
        }
        "SELECT_CLIP" -> {
            require(recordVersion >= 8) { "Legacy records cannot contain selection navigation." }
            json.requireOnlyKeys("type", "clipId")
            EditAction.SelectClip(json.stringValue("clipId"))
        }
        "SPLIT" -> {
            json.requireOnlyKeys("type", "clipId", "projectTimeUs", "rightClipId")
            EditAction.SplitClip(json.stringValue("clipId"), json.longValue("projectTimeUs"), json.stringValue("rightClipId"))
        }
        "DELETE_CLIP" -> {
            require(recordVersion >= 11) { "Legacy records cannot contain delete commands." }
            json.requireOnlyKeys("type", "clipId")
            EditAction.DeleteClip(json.stringValue("clipId"))
        }
        "MOVE_CLIP" -> {
            require(recordVersion >= 12) { "Legacy records cannot contain move commands." }
            json.requireOnlyKeys("type", "clipId", "targetIndex")
            val index = json.longValue("targetIndex")
            require(index in 0..Int.MAX_VALUE.toLong()) { "Invalid move target position." }
            EditAction.MoveClip(json.stringValue("clipId"), index.toInt())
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
            EditAction.SetAudio(if (recordVersion >= 20) FourLaneAudioProjectJson.decodeChange(json.getJSONObject("change"))
                else AudioProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "SET_SPEED" -> {
            require(recordVersion >= 9) { "Legacy records cannot contain speed commands." }
            json.requireOnlyKeys("type", "clipId", "speedNumerator", "speedDenominator")
            EditAction.SetSpeed(json.stringValue("clipId"), RetimeProjectJson.decodeSpeed(json))
        }
        "SET_GRAPHICS" -> {
            require(recordVersion >= 10) { "Legacy records cannot contain graphic commands." }
            json.requireOnlyKeys("type", "change")
            EditAction.SetGraphics(GraphicProjectJson.decodeChange(json.getJSONObject("change")))
        }
        "UNDO" -> { json.requireOnlyKeys("type"); EditAction.Undo }
        "REDO" -> { json.requireOnlyKeys("type"); EditAction.Redo }
        "RESET_HISTORY" -> { json.requireOnlyKeys("type"); EditAction.ResetHistory }
        else -> throw IllegalArgumentException("Unsupported edit action: $type. Original kept unchanged.")
    }

    private fun encodeAction(action: EditAction, snapshot: (EditProject) -> JSONObject): JSONObject = when (action) {
        is EditAction.SetVideoOverlay -> JSONObject().put("type", "SET_VIDEO_OVERLAY").put("change", FourLaneAudioProjectJson.overlayChange(action.change))
        is EditAction.SetTransition -> JSONObject().put("type", "SET_TRANSITION").put("change", TransitionProjectJson.change(action.change))
        is EditAction.SetCaptions -> JSONObject().put("type", "SET_CAPTIONS").put("change", CaptionProjectJson.change(action.change))
        is EditAction.MergeNextClip -> JSONObject().put("type", "MERGE_NEXT_CLIP").put("clipId", action.clipId)
            .put("rightClipId", action.rightClipId)
        is EditAction.AppendVideo -> JSONObject().put("type", "APPEND_VIDEO").put("clipId", action.clipId)
            .put("source", JSONObject().put("id", action.source.id).put("uri", action.source.uri)
                .put("displayName", action.source.displayName).put("durationUs", action.source.durationUs))
        is EditAction.TrimClip -> JSONObject().put("type", "TRIM_CLIP").put("clipId", action.clipId)
            .put("sourceStartUs", action.sourceStartUs).put("sourceEndUs", action.sourceEndUs)
        is EditAction.SelectClip -> JSONObject().put("type", "SELECT_CLIP").put("clipId", action.clipId)
        is EditAction.SplitClip -> JSONObject().put("type", "SPLIT").put("clipId", action.clipId)
            .put("projectTimeUs", action.projectTimeUs).put("rightClipId", action.rightClipId)
        is EditAction.DeleteClip -> JSONObject().put("type", "DELETE_CLIP").put("clipId", action.clipId)
        is EditAction.DuplicateClip -> JSONObject().put("type", "DUPLICATE_CLIP").put("clipId", action.clipId)
            .put("duplicateClipId", action.duplicateClipId)
        is EditAction.MoveClip -> JSONObject().put("type", "MOVE_CLIP").put("clipId", action.clipId)
            .put("targetIndex", action.targetIndex)
        is EditAction.ReplaceProject -> JSONObject().put("type", "REPLACE_PROJECT").put("kind", action.kind.name)
            .put("project", snapshot(action.project))
        is EditAction.SetVisuals -> JSONObject().put("type", "SET_VISUALS").put("change", VisualProjectJson.change(action.change))
        is EditAction.SetTitle -> JSONObject().put("type", "SET_TITLE").put("change", TitleProjectJson.change(action.change))
        is EditAction.SetAudio -> JSONObject().put("type", "SET_AUDIO").put("change", FourLaneAudioProjectJson.change(action.change))
        is EditAction.SetSpeed -> JSONObject().put("type", "SET_SPEED").put("clipId", action.clipId)
            .put("speedNumerator", action.speed.numerator).put("speedDenominator", action.speed.denominator)
        is EditAction.SetGraphics -> JSONObject().put("type", "SET_GRAPHICS").put("change", GraphicProjectJson.change(action.change))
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
