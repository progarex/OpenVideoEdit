package org.libreframe.app

import org.json.JSONObject

internal object SubtitleApprovalJson {
    const val VERSION = 1

    fun encode(value: SubtitleApproval): String = encodeObject(value).toString()

    fun encodeObject(value: SubtitleApproval): JSONObject = JSONObject()
        .put("schemaVersion", VERSION).put("mode", ExportMode.SIDECAR.name)
        .put("project", if (value.project.requiresLayeredVideoRender) LayeredVideoProjectJson.encodeObject(value.project)
            else if (value.project.hasFourLaneAudio) FourLaneAudioProjectJson.encodeObject(value.project)
            else if (value.project.hasVideoOverlay) VideoOverlayProjectJson.encodeObject(value.project)
            else if (value.project.hasTransition) TransitionProjectJson.encodeObject(value.project)
            else CaptionProjectJson.encodeObject(value.project))
        .put("projectRevision", value.projectRevision).put("format", value.format.name)
        .put("text", value.text).put("sha256", value.sha256).put("confirmed", value.confirmed)
        .put("roundedCueCount", value.serialization.roundedCueCount)
        .put("maxRoundingUs", value.serialization.maxRoundingUs)
        .put("styleLossText", value.serialization.styleLossText)

    fun decode(text: String): SubtitleApproval = decode(JSONObject(text))

    fun decode(json: JSONObject): SubtitleApproval {
        json.requireOnlyKeys("schemaVersion", "mode", "project", "projectRevision", "format", "text", "sha256",
            "confirmed", "roundedCueCount", "maxRoundingUs", "styleLossText")
        require(json.longValue("schemaVersion") == VERSION.toLong() &&
            json.stringValue("mode") == ExportMode.SIDECAR.name) { "Unsupported subtitle approval; original kept." }
        val projectJson = json.getJSONObject("project")
        require(projectJson.longValue("schemaVersion") in setOf(9L, 10L, 11L, 12L, 13L)) {
            "Subtitle approvals require complete content schema 9, 10, 11, 12 or 13."
        }
        val confirmed = json.get("confirmed")
        require(confirmed is Boolean) { "Subtitle confirmation must be a boolean." }
        val approval = SubtitleApproval(
            LayeredVideoProjectJson.decode(projectJson), json.longValue("projectRevision"),
            SubtitleFormat.valueOf(json.stringValue("format")), confirmed,
        )
        require(json.stringValue("text") == approval.text && json.stringValue("sha256") == approval.sha256 &&
            json.longValue("roundedCueCount") == approval.serialization.roundedCueCount.toLong() &&
            json.longValue("maxRoundingUs") == approval.serialization.maxRoundingUs &&
            json.stringValue("styleLossText") == approval.serialization.styleLossText) {
            "Subtitle approval content, hash or rounding/style-loss receipt changed. Review again."
        }
        return approval
    }
}
