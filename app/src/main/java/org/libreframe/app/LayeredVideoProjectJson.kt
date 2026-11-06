package org.libreframe.app

import org.json.JSONObject

/** Content 13 retains complete frozen content 12 and adds back the independent PiP role. */
internal object LayeredVideoProjectJson {
    const val VERSION = 13

    fun encode(project: EditProject): String = encodeObject(project).toString()

    fun encodeObject(project: EditProject): JSONObject {
        val s = project.sequence
        val base = project.copy(sequence = EditSequence(s.id, s.sources, s.clips, s.canvas, s.staticTitle,
            s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve, null, s.secondMusicTrack))
        return JSONObject().put("schemaVersion", VERSION)
            .put("project", FourLaneAudioProjectJson.encodeObject(base))
            .put("videoOverlay", s.videoOverlay?.let {
                VideoOverlayProjectJson.overlay(it.copy(audio = ClipAudio(muted = true)))
            } ?: JSONObject.NULL)
            .put("overlayAudio", s.videoOverlay?.audio?.let(AudioProjectJson::audio) ?: JSONObject.NULL)
    }

    fun decode(text: String): EditProject = decode(JSONObject(text))

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") in 1L..12L) return FourLaneAudioProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) {
            "Unsupported layered video content; original kept unchanged."
        }
        json.requireOnlyKeys("schemaVersion", "project", "videoOverlay", "overlayAudio")
        val baseJson = json.getJSONObject("project")
        require(baseJson.longValue("schemaVersion") == 12L) { "Layered video requires complete frozen content 12." }
        val base = FourLaneAudioProjectJson.decode(baseJson)
        require(base.sequence.videoOverlay == null) { "Layered video must declare its sole PiP role in the outer wrapper." }
        val overlay = if (json.get("videoOverlay") == JSONObject.NULL) null else
            VideoOverlayProjectJson.decodeOverlay(json.getJSONObject("videoOverlay"))
        val audio = if (json.get("overlayAudio") == JSONObject.NULL) null else
            AudioProjectJson.decodeAudio(json.getJSONObject("overlayAudio"))
        require((overlay == null) == (audio == null)) { "Layered PiP audio requires exactly one matching PiP node." }
        val s = base.sequence
        return base.copy(sequence = EditSequence(s.id, s.sources, s.clips, s.canvas, s.staticTitle, s.musicTrack,
            s.graphicAssets, s.graphicOverlays, s.captionTrack, s.crossDissolve,
            overlay?.copy(audio = requireNotNull(audio)), s.secondMusicTrack))
    }
}

internal fun EditProject.requireLegacyLayeredVideoContent() {
    require(!requiresLayeredVideoRender) {
        "Combined dissolve/PiP and sequential-base PiP require content schema 13; frozen content cannot flatten or discard them."
    }
}
