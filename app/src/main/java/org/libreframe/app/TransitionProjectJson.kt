package org.libreframe.app

import org.json.JSONObject

/** Content 10 extends frozen content 9 without dropping any previous graph nodes. */
internal object TransitionProjectJson {
    const val VERSION = 10
    private const val TRANSITION_VERSION = 1
    private const val TYPE = "CROSS_DISSOLVE"

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        val sequence = project.sequence
        val previous = project.copy(sequence = EditSequence(
            sequence.id, sequence.sources, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack,
        ))
        return CaptionProjectJson.encodeObject(previous).put("schemaVersion", VERSION).also {
            it.getJSONObject("sequence").put("crossDissolve", sequence.crossDissolve?.let(::transition) ?: JSONObject.NULL)
        }
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..9L) return CaptionProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported transition content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack", "graphicAssets", "graphicOverlays", "captionTrack", "crossDissolve")
        val transition = if (sequence.get("crossDissolve") == JSONObject.NULL) null else
            decodeTransition(sequence.getJSONObject("crossDissolve"))
        val previous = JSONObject(json.toString()).put("schemaVersion", 9)
        previous.getJSONObject("sequence").remove("crossDissolve")
        val project = CaptionProjectJson.decode(previous)
        val old = project.sequence
        return project.copy(sequence = EditSequence(
            old.id, old.sources, old.clips, old.canvas, old.staticTitle, old.musicTrack,
            old.graphicAssets, old.graphicOverlays, old.captionTrack, transition,
        ))
    }

    fun transition(value: CrossDissolveTransition): JSONObject = JSONObject()
        .put("schemaVersion", TRANSITION_VERSION).put("type", TYPE).put("id", value.id)
        .put("outgoingClipId", value.outgoingClipId).put("incomingClipId", value.incomingClipId)
        .put("durationFrames", value.durationFrames)

    fun decodeTransition(json: JSONObject): CrossDissolveTransition {
        json.requireOnlyKeys("schemaVersion", "type", "id", "outgoingClipId", "incomingClipId", "durationFrames")
        require(json.longValue("schemaVersion") == TRANSITION_VERSION.toLong() && json.stringValue("type") == TYPE) {
            "Unsupported transition version or type. Original kept unchanged."
        }
        val frames = json.longValue("durationFrames")
        require(frames == 6L) { "TRANSITION_DURATION: Only the fixed six-frame (0.2 s) dissolve is supported." }
        return CrossDissolveTransition(json.stringValue("id"), json.stringValue("outgoingClipId"),
            json.stringValue("incomingClipId"), frames.toInt())
    }

    fun change(value: TransitionChange): JSONObject = JSONObject()
        .put("transition", value.transition?.let(::transition) ?: JSONObject.NULL)

    fun decodeChange(json: JSONObject): TransitionChange {
        json.requireOnlyKeys("transition")
        return TransitionChange(if (json.get("transition") == JSONObject.NULL) null else
            decodeTransition(json.getJSONObject("transition")))
    }
}
