package org.libreframe.app

import org.json.JSONObject

/** Content v5 adds one optional title; frozen content 3/4 never discards it. */
internal object TitleProjectJson {
    const val VERSION = 5

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen title content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen title content cannot discard them." }
        require(!project.hasGraphics) { "Graphics require content schema 8; frozen title content cannot discard them." }
        require(!project.hasRetime) { "Speed edits require content schema 7; frozen title content cannot discard them." }
        require(!project.hasAudioEdits) { "Audio edits require content schema 6; frozen title content cannot discard them." }
        val withoutTitle = project.copy(sequence = EditSequence(
            project.sequence.id, project.sources, project.sequence.clips, project.sequence.canvas,
        ))
        return VisualProjectJson.encodeObject(withoutTitle).put("schemaVersion", VERSION).also {
            it.getJSONObject("sequence").put("staticTitle", project.sequence.staticTitle?.let(::title) ?: JSONObject.NULL)
        }
    }

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..4L) return VisualProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported title content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle")
        val title = if (sequence.get("staticTitle") == JSONObject.NULL) null else decodeTitle(sequence.getJSONObject("staticTitle"))
        val previous = JSONObject(json.toString()).put("schemaVersion", 4)
        previous.getJSONObject("sequence").remove("staticTitle")
        val project = VisualProjectJson.decode(previous)
        return project.copy(sequence = EditSequence(
            project.sequence.id, project.sources, project.sequence.clips, project.sequence.canvas, title,
        ))
    }

    fun title(value: StaticTitle): JSONObject = JSONObject()
        .put("id", value.id).put("text", value.text).put("startUs", value.startUs).put("endUs", value.endUs)
        .put("fontSize", value.fontSize).put("bold", value.bold).put("rgb", value.rgb).put("alignment", value.alignment.name)
        .put("box", JSONObject().put("left", value.box.left).put("top", value.box.top)
            .put("width", value.box.width).put("height", value.box.height))

    fun decodeTitle(json: JSONObject): StaticTitle {
        json.requireOnlyKeys("id", "text", "startUs", "endUs", "fontSize", "bold", "rgb", "alignment", "box")
        val box = json.getJSONObject("box")
        box.requireOnlyKeys("left", "top", "width", "height")
        val bold = json.get("bold")
        require(bold is Boolean) { "Title bold must be a boolean." }
        return StaticTitle(
            json.stringValue("id"), json.stringValue("text"), json.longValue("startUs"), json.longValue("endUs"),
            json.titleNumber("fontSize"), bold, json.renderInt("rgb"), TitleAlignment.valueOf(json.stringValue("alignment")),
            TitleBox(box.titleNumber("left"), box.titleNumber("top"), box.titleNumber("width"), box.titleNumber("height")),
        )
    }

    fun change(value: TitleChange): JSONObject = JSONObject()
        .put("title", value.title?.let(::title) ?: JSONObject.NULL)
        .put("adoptCanvas", value.adoptCanvas?.let(VisualProjectJson::canvas) ?: JSONObject.NULL)

    fun decodeChange(json: JSONObject): TitleChange {
        json.requireOnlyKeys("title", "adoptCanvas")
        return TitleChange(
            if (json.get("title") == JSONObject.NULL) null else decodeTitle(json.getJSONObject("title")),
            if (json.get("adoptCanvas") == JSONObject.NULL) null else VisualProjectJson.decodeCanvas(json.getJSONObject("adoptCanvas")),
        )
    }
}

private fun JSONObject.titleNumber(key: String): Double {
    val value = get(key)
    require(value is Number) { "$key must be a number." }
    return value.toDouble().also { require(it.isFinite()) { "$key must be finite." } }
}
