package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

internal object AudioProjectJson {
    const val VERSION = 6
    fun encode(project: EditProject): String = encodeObject(project).toString()
    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen audio content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen audio content cannot discard them." }
        require(!project.hasGraphics) { "Graphics require content schema 8; frozen audio content cannot discard them." }
        require(!project.hasRetime) { "Speed edits require content schema 7; frozen audio content cannot discard them." }
        val sequence = project.sequence
        val legacy = project.copy(sequence = EditSequence(sequence.id, project.videoSources,
            sequence.clips.map { it.copy(audio = ClipAudio()) }, sequence.canvas, sequence.staticTitle))
        val json = TitleProjectJson.encodeObject(legacy).put("schemaVersion", VERSION)
        val output = json.getJSONObject("sequence")
        output.put("sources", JSONArray(project.sources.map(::source)))
        output.put("musicTrack", sequence.musicTrack?.let(::music) ?: JSONObject.NULL)
        val clips = output.getJSONArray("clips")
        sequence.clips.forEachIndexed { index, clip -> clips.getJSONObject(index).put("audio", audio(clip.audio)) }
        return json
    }
    fun decode(text: String): EditProject = decode(JSONObject(text))
    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 3L..5L) return TitleProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported audio content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas", "staticTitle", "musicTrack")
        val track = if (sequence.get("musicTrack") == JSONObject.NULL) null else decodeMusic(sequence.getJSONObject("musicTrack"))
        val sources = sequence.getJSONArray("sources")
        val catalog = (0 until sources.length()).map { decodeSource(sources.getJSONObject(it)) }
        val clips = sequence.getJSONArray("clips")
        val audio = (0 until clips.length()).map {
            clips.getJSONObject(it).requireOnlyKeys("id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs", "visual", "audio")
            decodeAudio(clips.getJSONObject(it).getJSONObject("audio"))
        }
        val legacy = JSONObject(json.toString()).put("schemaVersion", 5)
        val old = legacy.getJSONObject("sequence")
        old.remove("musicTrack")
        old.put("sources", JSONArray(catalog.filterNot { it.id == track?.sourceId }.map(::source)))
        repeat(clips.length()) { old.getJSONArray("clips").getJSONObject(it).remove("audio") }
        val project = TitleProjectJson.decode(legacy)
        return project.copy(sequence = EditSequence(project.sequence.id, catalog,
            project.sequence.clips.mapIndexed { i, clip -> clip.copy(audio = audio[i]) },
            project.sequence.canvas, project.sequence.staticTitle, track))
    }
    fun source(value: ProjectSource): JSONObject = JSONObject().put("id", value.id).put("uri", value.uri)
        .put("displayName", value.displayName).put("durationUs", value.durationUs)
    fun decodeSource(json: JSONObject): ProjectSource {
        json.requireOnlyKeys("id", "uri", "displayName", "durationUs")
        return ProjectSource(json.stringValue("id"), json.stringValue("uri"), json.stringValue("displayName"), json.longValue("durationUs"))
    }
    fun audio(value: ClipAudio): JSONObject = JSONObject().put("muted", value.muted).put("gainMilliDb", value.gainMilliDb)
    fun decodeAudio(json: JSONObject): ClipAudio {
        json.requireOnlyKeys("muted", "gainMilliDb")
        val muted = json.get("muted")
        require(muted is Boolean)
        return ClipAudio(muted, json.renderInt("gainMilliDb"))
    }
    fun music(value: MusicTrack): JSONObject = JSONObject().put("id", value.id).put("sourceId", value.sourceId)
        .put("sourceStartUs", value.sourceStartUs).put("sourceEndUs", value.sourceEndUs)
        .put("projectStartUs", value.projectStartUs).put("gainMilliDb", value.gainMilliDb)
        .put("fadeInUs", value.fadeInUs).put("fadeOutUs", value.fadeOutUs)
    fun decodeMusic(json: JSONObject): MusicTrack {
        json.requireOnlyKeys("id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs", "gainMilliDb", "fadeInUs", "fadeOutUs")
        return MusicTrack(json.stringValue("id"), json.stringValue("sourceId"), json.longValue("sourceStartUs"),
            json.longValue("sourceEndUs"), json.longValue("projectStartUs"), json.renderInt("gainMilliDb"),
            json.longValue("fadeInUs"), json.longValue("fadeOutUs"))
    }
    fun change(value: AudioChange): JSONObject {
        require(value.overlayAudio == null && value.secondMusic == MusicEdit.Keep) { "Extended audio changes require record schema 20." }
        return JSONObject()
        .put("clips", JSONObject().also { json -> value.clips.forEach { (id, value) -> json.put(id, audio(value)) } })
        .put("music", when (val edit = value.music) {
            MusicEdit.Keep -> JSONObject().put("type", "KEEP")
            MusicEdit.Remove -> JSONObject().put("type", "REMOVE")
            is MusicEdit.Put -> JSONObject().put("type", "PUT").put("source", source(edit.source)).put("track", music(edit.track))
        })
    }
    fun decodeChange(json: JSONObject): AudioChange {
        json.requireOnlyKeys("clips", "music")
        val clips = json.getJSONObject("clips")
        val music = json.getJSONObject("music")
        val edit = when (music.stringValue("type")) {
            "KEEP" -> { music.requireOnlyKeys("type"); MusicEdit.Keep }
            "REMOVE" -> { music.requireOnlyKeys("type"); MusicEdit.Remove }
            "PUT" -> {
                music.requireOnlyKeys("type", "source", "track")
                MusicEdit.Put(decodeSource(music.getJSONObject("source")), decodeMusic(music.getJSONObject("track")))
            }
            else -> error("Unsupported music change. Original kept unchanged.")
        }
        return AudioChange(clips.keys().asSequence().associateWith { decodeAudio(clips.getJSONObject(it)) }, edit)
    }
}
