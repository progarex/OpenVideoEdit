package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

/** Content 12 keeps the complete frozen content 11 graph inside an explicit audio wrapper. */
internal object FourLaneAudioProjectJson {
    const val VERSION = 12

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyLayeredVideoContent()
        val s = project.sequence
        val base = project.copy(sequence = EditSequence(s.id, legacySources(s), s.clips, s.canvas, s.staticTitle,
            s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve,
            s.videoOverlay?.copy(audio = ClipAudio(muted = true))))
        return JSONObject().put("schemaVersion", VERSION)
            .put("project", VideoOverlayProjectJson.encodeObject(base))
            .put("sources", JSONArray(s.sources.map(AudioProjectJson::source)))
            .put("overlayAudio", s.videoOverlay?.audio?.let(AudioProjectJson::audio) ?: JSONObject.NULL)
            .put("secondMusicTrack", s.secondMusicTrack?.let(AudioProjectJson::music) ?: JSONObject.NULL)
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 1L..2L) return ProjectJson.decode(json)
        if (json.longValue("schemaVersion") in 1L..11L) return VideoOverlayProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported four-lane audio content; original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "project", "sources", "overlayAudio", "secondMusicTrack")
        val baseJson = json.getJSONObject("project")
        require(baseJson.longValue("schemaVersion") == 11L) { "Four-lane audio requires complete frozen content 11." }
        val base = VideoOverlayProjectJson.decode(baseJson)
        val sources = json.getJSONArray("sources")
        val catalog = (0 until sources.length()).map { AudioProjectJson.decodeSource(sources.getJSONObject(it)) }
        val audio = if (json.get("overlayAudio") == JSONObject.NULL) null else
            AudioProjectJson.decodeAudio(json.getJSONObject("overlayAudio"))
        require((base.sequence.videoOverlay == null) == (audio == null)) { "PiP audio requires exactly one existing PiP node." }
        val second = if (json.get("secondMusicTrack") == JSONObject.NULL) null else
            AudioProjectJson.decodeMusic(json.getJSONObject("secondMusicTrack"))
        val s = base.sequence
        val sequence = EditSequence(s.id, catalog, s.clips, s.canvas, s.staticTitle, s.musicTrack,
            s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve,
            s.videoOverlay?.copy(audio = requireNotNull(audio)), second)
        require(legacySources(sequence) == s.sources) { "Four-lane audio wrapper changes unrelated catalog metadata or order." }
        return base.copy(sequence = sequence).also { it.requireLegacyLayeredVideoContent() }
    }

    private fun legacySources(s: EditSequence): List<ProjectSource> = s.sources.filterNot { source ->
        source.id == s.secondMusicTrack?.sourceId && source.id != s.musicTrack?.sourceId &&
            source.id != s.videoOverlay?.sourceId && s.clips.none { it.sourceId == source.id }
    }

    fun change(value: AudioChange): JSONObject = JSONObject()
        .put("base", AudioProjectJson.change(AudioChange(value.clips, value.music)))
        .put("overlayAudio", value.overlayAudio?.let(AudioProjectJson::audio) ?: JSONObject.NULL)
        .put("secondMusic", AudioProjectJson.change(AudioChange(music = value.secondMusic)).getJSONObject("music"))

    fun decodeChange(json: JSONObject): AudioChange {
        json.requireOnlyKeys("base", "overlayAudio", "secondMusic")
        val base = AudioProjectJson.decodeChange(json.getJSONObject("base"))
        val second = AudioProjectJson.decodeChange(JSONObject().put("clips", JSONObject())
            .put("music", json.getJSONObject("secondMusic"))).music
        return AudioChange(base.clips, base.music,
            if (json.get("overlayAudio") == JSONObject.NULL) null else AudioProjectJson.decodeAudio(json.getJSONObject("overlayAudio")), second)
    }

    fun overlayChange(value: VideoOverlayChange): JSONObject = JSONObject()
        .put("base", VideoOverlayProjectJson.change(value.copy(overlay = value.overlay?.copy(audio = ClipAudio(muted = true)))))
        .put("overlayAudio", value.overlay?.audio?.let(AudioProjectJson::audio) ?: JSONObject.NULL)

    fun decodeOverlayChange(json: JSONObject): VideoOverlayChange {
        json.requireOnlyKeys("base", "overlayAudio")
        val base = VideoOverlayProjectJson.decodeChange(json.getJSONObject("base"))
        val audio = if (json.get("overlayAudio") == JSONObject.NULL) null else
            AudioProjectJson.decodeAudio(json.getJSONObject("overlayAudio"))
        require((base.overlay == null) == (audio == null)) { "PiP proposal audio has no matching node." }
        return base.copy(overlay = base.overlay?.copy(audio = requireNotNull(audio)))
    }
}

internal fun EditProject.requireLegacyAudioContent() {
    require(!hasFourLaneAudio) { "PiP audio and the second music slot require content schema 12; frozen content cannot discard them." }
}
