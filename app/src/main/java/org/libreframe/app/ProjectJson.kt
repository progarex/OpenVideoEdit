package org.libreframe.app

import org.json.JSONObject
import java.util.UUID

internal object ProjectJson {
    const val VERSION = 2

    fun decode(text: String): EditProject {
        val json = JSONObject(text)
        val version = json.longValue("schemaVersion")
        require(version in 1..VERSION.toLong()) {
            "Unsupported project schema $version. Supported versions: 1-$VERSION. Original kept unchanged."
        }
        if (version == VERSION.toLong()) {
            require(json.stringValue("timeBase") == "microseconds") { "Unsupported project time base." }
        }
        val id = json.stringValue("id")
        require(UUID.fromString(id).toString() == id) { "Invalid project identity." }
        return EditProject(
            id = id,
            name = json.stringValue("name"),
            sourceUri = json.stringValue("sourceUri"),
            sourceDisplayName = json.stringValue("sourceDisplayName"),
            sourceDurationUs = json.longValue("sourceDurationUs"),
            trimStartUs = json.longValue("trimStartUs"),
            trimEndUs = json.longValue("trimEndUs"),
            createdAtEpochMillis = json.longValue("createdAtEpochMillis"),
            updatedAtEpochMillis = json.longValue("updatedAtEpochMillis"),
        )
    }

    fun encode(project: EditProject): String = JSONObject()
        .put("schemaVersion", VERSION)
        .put("timeBase", "microseconds")
        .put("id", project.id)
        .put("name", project.name)
        .put("sourceUri", project.sourceUri)
        .put("sourceDisplayName", project.sourceDisplayName)
        .put("sourceDurationUs", project.sourceDurationUs)
        .put("trimStartUs", project.trimStartUs)
        .put("trimEndUs", project.trimEndUs)
        .put("createdAtEpochMillis", project.createdAtEpochMillis)
        .put("updatedAtEpochMillis", project.updatedAtEpochMillis)
        .toString()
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
