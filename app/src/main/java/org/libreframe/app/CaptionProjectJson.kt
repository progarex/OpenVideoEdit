package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

/** Content 9 wraps frozen content 8; legacy readers never silently discard captions. */
internal object CaptionProjectJson {
    const val VERSION = 9

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen caption content cannot discard them." }
        val sequence = project.sequence
        val previous = project.copy(sequence = EditSequence(
            sequence.id, sequence.sources, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays,
        ))
        return GraphicProjectJson.encodeObject(previous).put("schemaVersion", VERSION).also {
            it.getJSONObject("sequence").put("captionTrack", sequence.captionTrack?.let(::track) ?: JSONObject.NULL)
        }
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..8L) return GraphicProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported caption content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack", "graphicAssets", "graphicOverlays", "captionTrack")
        val captions = if (sequence.get("captionTrack") == JSONObject.NULL) null else decodeTrack(sequence.getJSONObject("captionTrack"))
        val previous = JSONObject(json.toString()).put("schemaVersion", 8)
        previous.getJSONObject("sequence").remove("captionTrack")
        val project = GraphicProjectJson.decode(previous)
        return project.copy(sequence = EditSequence(
            project.sequence.id, project.sources, project.sequence.clips, project.sequence.canvas, project.sequence.staticTitle,
            project.sequence.musicTrack, project.sequence.graphicAssets, project.sequence.graphicOverlays, captions,
        ))
    }

    fun cue(value: CaptionCue): JSONObject = JSONObject()
        .put("id", value.id).put("text", value.text).put("startUs", value.startUs).put("endUs", value.endUs)

    fun decodeCue(json: JSONObject): CaptionCue {
        json.requireOnlyKeys("id", "text", "startUs", "endUs")
        return CaptionCue(json.stringValue("id"), json.stringValue("text"), json.longValue("startUs"), json.longValue("endUs"))
    }

    fun style(value: CaptionStyle): JSONObject = JSONObject()
        .put("fontSize", value.fontSize).put("bold", value.bold).put("rgb", value.rgb).put("alignment", value.alignment.name)
        .put("box", JSONObject().put("left", value.box.left).put("top", value.box.top)
            .put("width", value.box.width).put("height", value.box.height))

    fun decodeStyle(json: JSONObject): CaptionStyle {
        json.requireOnlyKeys("fontSize", "bold", "rgb", "alignment", "box")
        val box = json.getJSONObject("box")
        box.requireOnlyKeys("left", "top", "width", "height")
        val bold = json.get("bold")
        require(bold is Boolean) { "Caption bold must be a boolean." }
        return CaptionStyle(json.captionNumber("fontSize"), bold, json.renderInt("rgb"),
            TitleAlignment.valueOf(json.stringValue("alignment")),
            TitleBox(box.captionNumber("left"), box.captionNumber("top"), box.captionNumber("width"), box.captionNumber("height")))
    }

    fun track(value: CaptionTrack): JSONObject = JSONObject()
        .put("id", value.id).put("cues", JSONArray(value.cues.map(::cue))).put("style", style(value.style))

    fun decodeTrack(json: JSONObject): CaptionTrack {
        json.requireOnlyKeys("id", "cues", "style")
        val encoded = json.getJSONArray("cues")
        require(encoded.length() in 1..CaptionTrack.MAX_CUES) { "Manual caption count must be 1–32." }
        val cues = (0 until encoded.length()).map { decodeCue(encoded.getJSONObject(it)) }
        return CaptionTrack(json.stringValue("id"), cues, decodeStyle(json.getJSONObject("style"))).also {
            require(it.cues == cues) { "Stored manual captions must be ordered by project start time. Original kept unchanged." }
        }
    }

    fun change(value: CaptionChange): JSONObject = JSONObject()
        .put("track", value.track?.let(::track) ?: JSONObject.NULL)
        .put("adoptCanvas", value.adoptCanvas?.let(VisualProjectJson::canvas) ?: JSONObject.NULL)

    fun decodeChange(json: JSONObject): CaptionChange {
        json.requireOnlyKeys("track", "adoptCanvas")
        return CaptionChange(
            if (json.get("track") == JSONObject.NULL) null else decodeTrack(json.getJSONObject("track")),
            if (json.get("adoptCanvas") == JSONObject.NULL) null else VisualProjectJson.decodeCanvas(json.getJSONObject("adoptCanvas")),
        )
    }
}

private fun JSONObject.captionNumber(key: String): Double {
    val value = get(key)
    require(value is Number && value.toDouble().isFinite()) { "$key must be a finite number." }
    return value.toDouble()
}
