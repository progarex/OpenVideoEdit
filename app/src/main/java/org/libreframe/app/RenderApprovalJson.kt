package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

internal object RenderApprovalJson {
    const val VERSION = 4

    fun encode(approval: RenderApproval): String = encodeObject(approval).toString().also {
        require(it.toByteArray(Charsets.UTF_8).size <= SequenceRenderLimits.MAX_RECORD_BYTES)
    }

    fun encodeObject(approval: RenderApproval): JSONObject = JSONObject()
        .put("schemaVersion", if (approval.project.hasAudioEdits) VERSION else if (approval.project.sequence.staticTitle != null) 3 else if (approval.project.hasVisualEdits) 2 else 1)
        .put("mode", "RENDER").put("confirmed", approval.confirmed)
        .put("project", if (approval.project.hasAudioEdits) AudioProjectJson.encodeObject(approval.project) else if (approval.project.sequence.staticTitle != null) TitleProjectJson.encodeObject(approval.project) else
            if (approval.project.hasVisualEdits) VisualProjectJson.encodeObject(approval.project) else ProjectJson.encodeObject(approval.project))
        .put("projectRevision", approval.projectRevision).put("profile", approval.plan.profile.name)
        .put("fingerprint", approval.plan.fingerprint)
        .put("sources", JSONArray(approval.plan.sources.map { source ->
            JSONObject().put("sourceId", source.sourceId).put("uri", source.uri).put("durationUs", source.durationUs)
                .put("byteCount", source.byteCount).put("sha256", source.sha256)
                .put("formatFingerprint", source.formatFingerprint).put("width", source.width).put("height", source.height)
                .put("rotationDegrees", source.rotationDegrees).put("audioChannels", source.audioChannels)
                .put("audioSampleRate", source.audioSampleRate)
                .put("videoPresentationTimesUs", JSONArray(source.videoPresentationTimesUs))
        })).also { json ->
            approval.plan.titleProof?.let { json.put("titleProof", TitleProofJson.encode(it)) }
            if (approval.project.hasAudioEdits) {
                if (!json.has("titleProof")) json.put("titleProof", JSONObject.NULL)
                json.put("musicSource", approval.plan.musicSource?.let {
                    JSONObject().put("sourceId", it.sourceId).put("uri", it.uri).put("durationUs", it.durationUs)
                        .put("byteCount", it.byteCount).put("sha256", it.sha256).put("formatFingerprint", it.formatFingerprint)
                        .put("channels", it.channels).put("sampleRate", it.sampleRate)
                } ?: JSONObject.NULL)
                json.put("audioMixProof", AudioProofJson.encode(requireNotNull(approval.plan.audioMixProof)))
            }
        }

    fun decode(text: String): RenderApproval {
        require(text.toByteArray(Charsets.UTF_8).size <= SequenceRenderLimits.MAX_RECORD_BYTES)
        return decode(JSONObject(text))
    }

    fun decode(json: JSONObject): RenderApproval {
        require(json.toString().toByteArray(Charsets.UTF_8).size <= SequenceRenderLimits.MAX_RECORD_BYTES)
        val version = json.longValue("schemaVersion")
        require(version in 1..VERSION.toLong() && json.stringValue("mode") == "RENDER")
        if (version < 3) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources")
        else if (version == 3L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources", "titleProof")
        else json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof")
        val confirmation = json.get("confirmed")
        require(confirmation is Boolean) { "confirmed must be a boolean." }
        val profile = SequenceRenderProfile.valueOf(json.stringValue("profile"))
        val array = json.getJSONArray("sources")
        require(array.length() in 1..2)
        val sources = (0 until array.length()).map { index ->
            val source = array.getJSONObject(index)
            source.requireOnlyKeys(
                "sourceId", "uri", "durationUs", "byteCount", "sha256", "formatFingerprint",
                "width", "height", "rotationDegrees", "audioChannels", "audioSampleRate", "videoPresentationTimesUs",
            )
            val times = source.getJSONArray("videoPresentationTimesUs")
            require(times.length() in 1..300)
            SequenceSourceSnapshot(
                source.stringValue("sourceId"), source.stringValue("uri"), source.longValue("durationUs"),
                source.longValue("byteCount"), source.stringValue("sha256"), source.stringValue("formatFingerprint"),
                source.renderInt("width"), source.renderInt("height"), source.renderInt("rotationDegrees"),
                (0 until times.length()).map { i ->
                    val time = times.get(i)
                    require(time is Long || time is Int)
                    (time as Number).toLong()
                },
                source.renderInt("audioChannels"), source.renderInt("audioSampleRate"),
            )
        }
        val projectJson = json.getJSONObject("project")
        val project = if (version == 1L) {
            require(projectJson.longValue("schemaVersion") == 3L) { "Legacy render approvals require frozen content schema 3." }
            ProjectJson.decode(projectJson)
        } else if (version == 2L) {
            require(projectJson.longValue("schemaVersion") == 4L) { "Visual approvals require frozen content schema 4." }
            VisualProjectJson.decode(projectJson).also { require(it.hasVisualEdits) { "Visual approval is missing its canvas." } }
        } else if (version == 3L) {
            require(projectJson.longValue("schemaVersion") == 5L) { "Title approvals require content schema 5." }
            TitleProjectJson.decode(projectJson).also { require(it.sequence.staticTitle != null) { "Title approval is missing its title." } }
        } else {
            require(projectJson.longValue("schemaVersion") == 6L) { "Audio approvals require frozen content schema 6." }
            AudioProjectJson.decode(projectJson).also { require(it.hasAudioEdits) { "Audio approval has no audio edits." } }
        }
        val music = if (version < 4 || json.get("musicSource") == JSONObject.NULL) null else {
            val source = json.getJSONObject("musicSource")
            source.requireOnlyKeys("sourceId", "uri", "durationUs", "byteCount", "sha256", "formatFingerprint", "channels", "sampleRate")
            SequenceMusicSourceSnapshot(source.stringValue("sourceId"), source.stringValue("uri"), source.longValue("durationUs"),
                source.longValue("byteCount"), source.stringValue("sha256"), source.stringValue("formatFingerprint"),
                source.renderInt("channels"), source.renderInt("sampleRate"))
        }
        return RenderApproval(
            SequenceRenderPlan(
                project, json.longValue("projectRevision"), profile, sources,
                titleProof = if (version >= 3 && json.get("titleProof") != JSONObject.NULL) TitleProofJson.decode(json.getJSONObject("titleProof")) else null,
                musicSource = music,
                audioMixProof = if (version == 4L) AudioProofJson.decode(json.getJSONObject("audioMixProof")) else null,
                fingerprint = json.stringValue("fingerprint"),
            ),
            confirmation,
        )
    }
}

internal fun JSONObject.renderInt(key: String): Int = longValue(key).also {
    require(it in Int.MIN_VALUE..Int.MAX_VALUE)
}.toInt()
