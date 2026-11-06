package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

/** Content 7 reconstructs retimed placements directly, never through a legacy 1x graph. */
internal object RetimeProjectJson {
    const val VERSION = 7

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen speed content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen speed content cannot discard them." }
        require(!project.hasGraphics) { "Graphics require content schema 8; frozen speed content cannot discard them." }
        return JSONObject()
        .put("schemaVersion", VERSION).put("timeBase", "microseconds")
        .put("id", project.id).put("name", project.name)
        .put("createdAtEpochMillis", project.createdAtEpochMillis)
        .put("updatedAtEpochMillis", project.updatedAtEpochMillis)
        .put("sequence", JSONObject().put("id", project.sequence.id)
            .put("sources", JSONArray(project.sources.map(AudioProjectJson::source)))
            .put("clips", JSONArray(project.sequence.clips.map { clip ->
                JSONObject().put("id", clip.id).put("sourceId", clip.sourceId)
                    .put("sourceStartUs", clip.sourceStartUs).put("sourceEndUs", clip.sourceEndUs)
                    .put("projectStartUs", clip.projectStartUs)
                    .put("speedNumerator", clip.speed.numerator).put("speedDenominator", clip.speed.denominator)
                    .put("visual", VisualProjectJson.visual(clip.visual))
                    .put("audio", AudioProjectJson.audio(clip.audio))
            }))
            .put("canvas", project.sequence.canvas?.let(VisualProjectJson::canvas) ?: JSONObject.NULL)
            .put("staticTitle", project.sequence.staticTitle?.let(TitleProjectJson::title) ?: JSONObject.NULL)
            .put("musicTrack", project.sequence.musicTrack?.let(AudioProjectJson::music) ?: JSONObject.NULL))
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..6L) return AudioProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported retime content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        require(json.stringValue("timeBase") == "microseconds") { "Unsupported project time base." }
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack")
        val sources = sequence.getJSONArray("sources")
        val clips = sequence.getJSONArray("clips")
        return EditProject(
            json.stringValue("id"), json.stringValue("name"),
            EditSequence(
                sequence.stringValue("id"),
                (0 until sources.length()).map { AudioProjectJson.decodeSource(sources.getJSONObject(it)) },
                (0 until clips.length()).map { index ->
                    val clip = clips.getJSONObject(index)
                    clip.requireOnlyKeys("id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs",
                        "visual", "audio", "speedNumerator", "speedDenominator")
                    SequenceClip(clip.stringValue("id"), clip.stringValue("sourceId"),
                        clip.longValue("sourceStartUs"), clip.longValue("sourceEndUs"), clip.longValue("projectStartUs"),
                        VisualProjectJson.decodeVisual(clip.getJSONObject("visual")),
                        AudioProjectJson.decodeAudio(clip.getJSONObject("audio")), decodeSpeed(clip))
                },
                if (sequence.get("canvas") == JSONObject.NULL) null else VisualProjectJson.decodeCanvas(sequence.getJSONObject("canvas")),
                if (sequence.get("staticTitle") == JSONObject.NULL) null else TitleProjectJson.decodeTitle(sequence.getJSONObject("staticTitle")),
                if (sequence.get("musicTrack") == JSONObject.NULL) null else AudioProjectJson.decodeMusic(sequence.getJSONObject("musicTrack")),
            ),
            json.longValue("createdAtEpochMillis"), json.longValue("updatedAtEpochMillis"),
        )
    }

    fun decodeSpeed(json: JSONObject): ClipSpeed {
        val numerator = json.longValue("speedNumerator")
        val denominator = json.longValue("speedDenominator")
        return ClipSpeed.entries.singleOrNull { it.numerator.toLong() == numerator && it.denominator.toLong() == denominator }
            ?: throw IllegalArgumentException("Unsupported speed ratio. Only canonical 1/2, 1/1 and 2/1 are supported.")
    }
}
