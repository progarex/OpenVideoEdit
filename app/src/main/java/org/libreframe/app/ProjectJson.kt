package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

internal object ProjectJson {
    const val VERSION = 3

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        val version = json.longValue("schemaVersion")
        require(version in 1..VERSION.toLong()) {
            "Unsupported project schema $version. Supported versions: 1-$VERSION. Original kept unchanged."
        }
        if (version >= 2 || json.has("timeBase")) {
            require(json.stringValue("timeBase") == "microseconds") { "Unsupported project time base." }
        }
        val id = json.stringValue("id")
        requireStableId(id)
        if (version < VERSION) {
            json.requireOnlyKeys(
                "schemaVersion", "timeBase", "id", "name", "sourceUri", "sourceDisplayName",
                "sourceDurationUs", "trimStartUs", "trimEndUs", "createdAtEpochMillis", "updatedAtEpochMillis",
            )
            return EditProject.singleSource(
                id, json.stringValue("name"), json.stringValue("sourceUri"), json.stringValue("sourceDisplayName"),
                json.longValue("sourceDurationUs"), json.longValue("trimStartUs"), json.longValue("trimEndUs"),
                json.longValue("createdAtEpochMillis"), json.longValue("updatedAtEpochMillis"),
            )
        }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips")
        val sources = sequence.getJSONArray("sources")
        val clips = sequence.getJSONArray("clips")
        return EditProject(
            id = id,
            name = json.stringValue("name"),
            sequence = EditSequence(
                sequence.stringValue("id"),
                (0 until sources.length()).map { index ->
                    val source = sources.getJSONObject(index)
                    source.requireOnlyKeys("id", "uri", "displayName", "durationUs")
                    ProjectSource(
                        source.stringValue("id"), source.stringValue("uri"),
                        source.stringValue("displayName"), source.longValue("durationUs"),
                    )
                },
                (0 until clips.length()).map { index ->
                    val clip = clips.getJSONObject(index)
                    clip.requireOnlyKeys("id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs")
                    SequenceClip(
                        clip.stringValue("id"), clip.stringValue("sourceId"), clip.longValue("sourceStartUs"),
                        clip.longValue("sourceEndUs"), clip.longValue("projectStartUs"),
                    )
                },
            ),
            createdAtEpochMillis = json.longValue("createdAtEpochMillis"),
            updatedAtEpochMillis = json.longValue("updatedAtEpochMillis"),
        )
    }

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen content cannot discard them." }
        require(!project.hasGraphics) { "Graphics require content schema 8; frozen content cannot discard them." }
        require(!project.hasRetime) { "Speed edits require content schema 7; frozen content cannot discard them." }
        require(!project.hasVisualEdits && project.sequence.staticTitle == null && !project.hasAudioEdits) {
            "Visual/title/audio edits require their content codec; frozen content cannot discard them."
        }
        return JSONObject()
        .put("schemaVersion", VERSION)
        .put("timeBase", "microseconds")
        .put("id", project.id)
        .put("name", project.name)
        .put("sequence", JSONObject()
            .put("id", project.sequence.id)
            .put("sources", JSONArray(project.sources.map {
                JSONObject().put("id", it.id).put("uri", it.uri).put("displayName", it.displayName).put("durationUs", it.durationUs)
            }))
            .put("clips", JSONArray(project.sequence.clips.map {
                JSONObject().put("id", it.id).put("sourceId", it.sourceId)
                    .put("sourceStartUs", it.sourceStartUs).put("sourceEndUs", it.sourceEndUs).put("projectStartUs", it.projectStartUs)
            })))
        .put("createdAtEpochMillis", project.createdAtEpochMillis)
        .put("updatedAtEpochMillis", project.updatedAtEpochMillis)
    }
}

internal fun JSONObject.requireOnlyKeys(vararg allowed: String) {
    val unknown = keys().asSequence().filter { it !in allowed }.toList()
    require(unknown.isEmpty()) { "Unsupported project data: ${unknown.joinToString()}. Original kept unchanged." }
}

internal fun JSONObject.longValue(key: String): Long {
    val value = get(key)
    require(value is Long || value is Int) { "$key must be an integer." }
    return (value as Number).toLong()
}

internal fun JSONObject.stringValue(key: String): String {
    val value = get(key)
    require(value is String) { "$key must be text." }
    return value
}
