package org.libreframe.app

import org.json.JSONObject

/** Complete content 10 wrapped without changing its frozen shape. */
internal object VideoOverlayProjectJson {
    const val VERSION = 11

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyLayeredVideoContent()
        project.requireLegacyAudioContent()
        val s = project.sequence
        val previous = project.copy(sequence = EditSequence(s.id, s.sources, s.clips, s.canvas, s.staticTitle,
            s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve))
        return TransitionProjectJson.encodeObject(previous).put("schemaVersion", VERSION).also {
            it.getJSONObject("sequence").put("videoOverlay", s.videoOverlay?.let(::overlay) ?: JSONObject.NULL)
        }
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 1L..10L) return TransitionProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported video overlay content; original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val s = json.getJSONObject("sequence")
        s.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack", "graphicAssets",
            "graphicOverlays", "captionTrack", "crossDissolve", "videoOverlay")
        val overlay = if (s.get("videoOverlay") == JSONObject.NULL) null else decodeOverlay(s.getJSONObject("videoOverlay"))
        val previous = JSONObject(json.toString()).put("schemaVersion", 10)
        previous.getJSONObject("sequence").remove("videoOverlay")
        val project = TransitionProjectJson.decode(previous)
        val old = project.sequence
        return project.copy(sequence = EditSequence(old.id, old.sources, old.clips, old.canvas, old.staticTitle,
            old.musicTrack, old.graphicAssets, old.graphicOverlays, old.captionTrack, old.crossDissolve, overlay))
            .also { it.requireLegacyLayeredVideoContent() }
    }

    fun overlay(value: VideoOverlay): JSONObject {
        require(value.audio == ClipAudio(muted = true)) { "PiP audio requires content schema 12." }
        return JSONObject()
        .put("schemaVersion", 1).put("id", value.id).put("sourceId", value.sourceId)
        .put("sourceStartUs", value.sourceStartUs).put("sourceEndUs", value.sourceEndUs)
        .put("projectStartUs", value.projectStartUs).put("centerX", value.centerX).put("centerY", value.centerY)
        .put("sizeFraction", value.sizeFraction).put("opacity", value.opacity).put("visible", value.visible)
    }

    fun decodeOverlay(json: JSONObject): VideoOverlay {
        json.requireOnlyKeys("schemaVersion", "id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs",
            "centerX", "centerY", "sizeFraction", "opacity", "visible")
        require(json.longValue("schemaVersion") == 1L) { "Unsupported video overlay version." }
        val visible = json.get("visible")
        require(visible is Boolean) { "Overlay visibility must be boolean." }
        return VideoOverlay(json.stringValue("id"), json.stringValue("sourceId"), json.longValue("sourceStartUs"),
            json.longValue("sourceEndUs"), json.longValue("projectStartUs"), number(json, "centerX"),
            number(json, "centerY"), number(json, "sizeFraction"), number(json, "opacity"), visible)
    }

    internal fun number(json: JSONObject, key: String): Double {
        val value = json.get(key)
        require(value is Number && value.toDouble().isFinite()) { "$key must be a finite number." }
        return value.toDouble()
    }

    fun source(value: ProjectSource): JSONObject = JSONObject().put("id", value.id).put("uri", value.uri)
        .put("displayName", value.displayName).put("durationUs", value.durationUs)

    fun decodeSource(json: JSONObject): ProjectSource {
        json.requireOnlyKeys("id", "uri", "displayName", "durationUs")
        return ProjectSource(json.stringValue("id"), json.stringValue("uri"), json.stringValue("displayName"), json.longValue("durationUs"))
    }

    fun change(value: VideoOverlayChange): JSONObject = JSONObject()
        .put("overlay", value.overlay?.let(::overlay) ?: JSONObject.NULL)
        .put("source", value.source?.let(::source) ?: JSONObject.NULL)

    fun decodeChange(json: JSONObject): VideoOverlayChange {
        json.requireOnlyKeys("overlay", "source")
        return VideoOverlayChange(if (json.get("overlay") == JSONObject.NULL) null else decodeOverlay(json.getJSONObject("overlay")),
            if (json.get("source") == JSONObject.NULL) null else decodeSource(json.getJSONObject("source")))
    }
}
