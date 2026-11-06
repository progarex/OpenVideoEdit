package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

internal object GraphicJson {
    fun encodeChange(change: GraphicChange): JSONObject = GraphicProjectJson.change(change)
    fun decodeChange(json: JSONObject): GraphicChange = GraphicProjectJson.decodeChange(json)
}

/** Content 8 retains the entire retimed graph and a bounded authorized PNG catalog. */
internal object GraphicProjectJson {
    const val VERSION = 8

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen graphic content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen graphic content cannot discard them." }
        val sequence = project.sequence
        val previous = project.copy(sequence = EditSequence(sequence.id, sequence.sources, sequence.clips,
            sequence.canvas, sequence.staticTitle, sequence.musicTrack))
        return RetimeProjectJson.encodeObject(previous).put("schemaVersion", VERSION).also { json ->
            json.getJSONObject("sequence")
                .put("graphicAssets", JSONArray(sequence.graphicAssets.map(::asset)))
                .put("graphicOverlays", JSONArray(sequence.graphicOverlays.map(::overlay)))
        }
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..7L) return RetimeProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported graphic content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack", "graphicAssets", "graphicOverlays")
        val change = decodeLists(sequence)
        val previous = JSONObject(json.toString()).put("schemaVersion", 7)
        previous.getJSONObject("sequence").also { it.remove("graphicAssets"); it.remove("graphicOverlays") }
        return graphicProject(RetimeProjectJson.decode(previous), change)
    }

    fun asset(value: GraphicAsset): JSONObject = JSONObject()
        .put("id", value.id).put("uri", value.uri).put("displayName", value.displayName)
        .put("width", value.width).put("height", value.height).put("encodedBytes", value.encodedBytes)
        .put("sha256", value.sha256).put("rightsConfirmed", value.rightsConfirmed)

    fun decodeAsset(json: JSONObject): GraphicAsset {
        json.requireOnlyKeys("id", "uri", "displayName", "width", "height", "encodedBytes", "sha256", "rightsConfirmed")
        return GraphicAsset(json.stringValue("id"), json.stringValue("uri"), json.stringValue("displayName"),
            json.renderInt("width"), json.renderInt("height"), json.longValue("encodedBytes"), json.stringValue("sha256"),
            json.graphicBoolean("rightsConfirmed"))
    }

    fun overlay(value: GraphicOverlay): JSONObject = JSONObject()
        .put("id", value.id).put("assetId", value.assetId).put("startUs", value.startUs).put("endUs", value.endUs)
        .put("centerX", value.centerX).put("centerY", value.centerY).put("sizeFraction", value.sizeFraction)
        .put("rotationDegrees", value.rotationDegrees).put("opacity", value.opacity).put("visible", value.visible)

    fun decodeOverlay(json: JSONObject): GraphicOverlay {
        json.requireOnlyKeys("id", "assetId", "startUs", "endUs", "centerX", "centerY", "sizeFraction", "rotationDegrees", "opacity", "visible")
        return GraphicOverlay(json.stringValue("id"), json.stringValue("assetId"), json.longValue("startUs"),
            json.longValue("endUs"), json.graphicNumber("centerX"), json.graphicNumber("centerY"),
            json.graphicNumber("sizeFraction"), json.renderInt("rotationDegrees"), json.graphicNumber("opacity"),
            json.graphicBoolean("visible"))
    }

    fun change(value: GraphicChange): JSONObject = JSONObject()
        .put("graphicAssets", JSONArray(value.assets.map(::asset)))
        .put("graphicOverlays", JSONArray(value.overlays.map(::overlay)))

    fun decodeChange(json: JSONObject): GraphicChange {
        json.requireOnlyKeys("graphicAssets", "graphicOverlays")
        return decodeLists(json)
    }

    private fun decodeLists(json: JSONObject): GraphicChange {
        val assets = json.getJSONArray("graphicAssets")
        val overlays = json.getJSONArray("graphicOverlays")
        require(assets.length() <= 3 && overlays.length() <= 3) { "Graphic catalog exceeds three layers." }
        return GraphicChange(
            (0 until assets.length()).map { decodeAsset(assets.getJSONObject(it)) },
            (0 until overlays.length()).map { decodeOverlay(overlays.getJSONObject(it)) },
        )
    }
}

private fun JSONObject.graphicBoolean(key: String): Boolean {
    val value = get(key)
    require(value is Boolean) { "$key must be a boolean." }
    return value
}

private fun JSONObject.graphicNumber(key: String): Double {
    val value = get(key)
    require(value is Number && value.toDouble().isFinite()) { "$key must be a finite number." }
    return value.toDouble()
}
