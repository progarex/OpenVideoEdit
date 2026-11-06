package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject

internal object RenderApprovalJson {
    const val VERSION = 11

    fun encode(approval: RenderApproval): String = encodeObject(approval).toString().also {
        require(it.toByteArray(Charsets.UTF_8).size <= SequenceRenderLimits.MAX_RECORD_BYTES)
    }

    fun encodeObject(approval: RenderApproval): JSONObject = JSONObject()
        .put("schemaVersion", renderApprovalVersion(approval.project))
        .put("mode", "RENDER").put("confirmed", approval.confirmed)
        .put("project", if (approval.plan.layeredVideoProof != null) LayeredVideoProjectJson.encodeObject(approval.project) else if (approval.project.hasFourLaneAudio) FourLaneAudioProjectJson.encodeObject(approval.project) else if (approval.plan.videoOverlayProof != null) VideoOverlayProjectJson.encodeObject(approval.project) else if (approval.plan.transitionProof != null) TransitionProjectJson.encodeObject(approval.project) else if (approval.project.sequence.captionTrack != null) CaptionProjectJson.encodeObject(approval.project) else if (approval.project.hasGraphics) GraphicProjectJson.encodeObject(approval.project) else if (approval.project.hasRetime) RetimeProjectJson.encodeObject(approval.project) else if (approval.project.hasAudioEdits) AudioProjectJson.encodeObject(approval.project) else if (approval.project.sequence.staticTitle != null) TitleProjectJson.encodeObject(approval.project) else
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
            if (approval.plan.videoOverlayProof != null || approval.plan.transitionProof != null || approval.project.requiresPcmPreparation || approval.project.hasGraphics || approval.project.sequence.captionTrack != null) {
                if (!json.has("titleProof")) json.put("titleProof", JSONObject.NULL)
                json.put("musicSource", approval.plan.musicSource?.let {
                    JSONObject().put("sourceId", it.sourceId).put("uri", it.uri).put("durationUs", it.durationUs)
                        .put("byteCount", it.byteCount).put("sha256", it.sha256).put("formatFingerprint", it.formatFingerprint)
                        .put("channels", it.channels).put("sampleRate", it.sampleRate)
                } ?: JSONObject.NULL)
                json.put("audioMixProof", approval.plan.audioMixProof?.let(AudioProofJson::encode) ?: JSONObject.NULL)
            }
            if (approval.plan.layeredVideoProof != null || approval.project.hasFourLaneAudio || approval.plan.videoOverlayProof != null || approval.plan.transitionProof != null || approval.project.hasGraphics || approval.project.sequence.captionTrack != null)
                json.put("graphicProofs", JSONArray(approval.plan.graphicProofs.map(GraphicProofJson::encode)))
            approval.plan.captionProof?.let { json.put("captionProof", CaptionProofJson.encode(it)) }
            approval.plan.transitionProof?.let {
                if (!json.has("captionProof")) json.put("captionProof", JSONObject.NULL)
                json.put("transitionProof", TransitionRenderProofJson.encode(it))
            }
            approval.plan.videoOverlayProof?.let {
                if (!json.has("captionProof")) json.put("captionProof", JSONObject.NULL)
                json.put("videoOverlayProof", VideoOverlayRenderProofJson.encode(it))
            }
            if (approval.plan.layeredVideoProof != null) {
                json.put("secondMusicSource", approval.plan.secondMusicSource?.let(::encodeMusic) ?: JSONObject.NULL)
                if (!json.has("captionProof")) json.put("captionProof", JSONObject.NULL)
                json.put("layeredVideoProof", LayeredVideoRenderProofJson.encode(approval.plan.layeredVideoProof))
            } else if (approval.project.hasFourLaneAudio) {
                json.put("secondMusicSource", approval.plan.secondMusicSource?.let(::encodeMusic) ?: JSONObject.NULL)
                if (!json.has("captionProof")) json.put("captionProof", JSONObject.NULL)
                if (!json.has("videoOverlayProof")) json.put("videoOverlayProof", JSONObject.NULL)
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
        else if (version < 6L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof")
        else if (version == 6L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof", "graphicProofs")
        else if (version == 7L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof", "graphicProofs", "captionProof")
        else if (version == 8L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof", "graphicProofs", "captionProof", "transitionProof")
        else if (version == 9L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "audioMixProof", "graphicProofs", "captionProof", "videoOverlayProof")
        else if (version == 10L) json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "secondMusicSource", "audioMixProof", "graphicProofs", "captionProof", "videoOverlayProof")
        else json.requireOnlyKeys("schemaVersion", "mode", "confirmed", "project", "projectRevision", "profile", "fingerprint", "sources",
            "titleProof", "musicSource", "secondMusicSource", "audioMixProof", "graphicProofs", "captionProof", "layeredVideoProof")
        val confirmation = json.get("confirmed")
        require(confirmation is Boolean) { "confirmed must be a boolean." }
        val profile = SequenceRenderProfile.valueOf(json.stringValue("profile"))
        val array = json.getJSONArray("sources")
        require(array.length() in 1..(if (version == 11L) 3 else 2))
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
        } else if (version == 4L) {
            require(projectJson.longValue("schemaVersion") == 6L) { "Audio approvals require frozen content schema 6." }
            AudioProjectJson.decode(projectJson).also { require(it.hasAudioEdits) { "Audio approval has no audio edits." } }
        } else if (version == 5L) {
            require(projectJson.longValue("schemaVersion") == 7L) { "Retiming approvals require frozen content schema 7." }
            RetimeProjectJson.decode(projectJson).also { require(it.hasRetime) { "Retiming approval has no speed edits." } }
        } else if (version == 6L) {
            require(projectJson.longValue("schemaVersion") == 8L) { "Graphic approvals require frozen content schema 8." }
            GraphicProjectJson.decode(projectJson).also { require(it.hasGraphics) { "Graphic approval has no graphics." } }
        } else if (version == 7L) {
            require(projectJson.longValue("schemaVersion") == 9L) { "Caption approvals require complete content schema 9." }
            CaptionProjectJson.decode(projectJson).also { require(it.sequence.captionTrack != null) { "Caption approval has no captions." } }
        } else if (version == 8L) {
            require(projectJson.longValue("schemaVersion") == TransitionProjectJson.VERSION.toLong())
            TransitionProjectJson.decode(projectJson).also {
                require(it.sequence.crossDissolve != null) { "Transition approval is missing its complete saved node." }
            }
        } else if (version == 9L) {
            require(projectJson.longValue("schemaVersion") == VideoOverlayProjectJson.VERSION.toLong())
            VideoOverlayProjectJson.decode(projectJson).also {
                require(it.sequence.videoOverlay != null && it.sequence.crossDissolve == null) {
                    "PiP approval requires its complete saved node, without simultaneous dissolve."
                }
            }
        } else if (version == 10L) {
            require(projectJson.longValue("schemaVersion") == FourLaneAudioProjectJson.VERSION.toLong())
            FourLaneAudioProjectJson.decode(projectJson).also {
                require(it.hasFourLaneAudio && it.sequence.crossDissolve == null) {
                    "Four-lane approval requires the complete new audio graph, without simultaneous dissolve."
                }
            }
        } else {
            require(projectJson.longValue("schemaVersion") == LayeredVideoProjectJson.VERSION.toLong())
            LayeredVideoProjectJson.decode(projectJson).also { require(it.requiresLayeredVideoRender) }
        }
        val music = if (version < 4 || json.get("musicSource") == JSONObject.NULL) null else {
            val source = json.getJSONObject("musicSource")
            source.requireOnlyKeys("sourceId", "uri", "durationUs", "byteCount", "sha256", "formatFingerprint", "channels", "sampleRate")
            SequenceMusicSourceSnapshot(source.stringValue("sourceId"), source.stringValue("uri"), source.longValue("durationUs"),
                source.longValue("byteCount"), source.stringValue("sha256"), source.stringValue("formatFingerprint"),
                source.renderInt("channels"), source.renderInt("sampleRate"))
        }
        val secondMusic = if (version < 10 || json.get("secondMusicSource") == JSONObject.NULL) null
            else decodeMusic(json.getJSONObject("secondMusicSource"))
        val title = if (version >= 3 && json.get("titleProof") != JSONObject.NULL) TitleProofJson.decode(json.getJSONObject("titleProof")) else null
        val audio = if (version >= 4L && json.get("audioMixProof") != JSONObject.NULL)
            AudioProofJson.decode(json.getJSONObject("audioMixProof")) else null
        val graphics = if (version < 6L) emptyList() else json.getJSONArray("graphicProofs").let { proofs ->
                    require(proofs.length() in (if (version >= 7L) 0 else 1)..GraphicLimits.ASSETS)
                    (0 until proofs.length()).map { GraphicProofJson.decode(proofs.getJSONObject(it)) }
                }
        val caption = if (version >= 7L && json.get("captionProof") != JSONObject.NULL)
            CaptionProofJson.decode(json.getJSONObject("captionProof")) else null
        if (version == 7L) require(caption != null)
        val transition = if (version == 8L) {
            val baseline = SequenceRenderPlan(transitionProject(project, TransitionChange(null)),
                json.longValue("projectRevision"), profile, sources, titleProof = title, musicSource = music,
                audioMixProof = audio, graphicProofs = graphics, captionProof = caption)
            TransitionRenderProofJson.decode(json.getJSONObject("transitionProof"), project, baseline)
        } else null
        val overlay = if (version in 9L..10L && project.hasVideoOverlay) {
            val baseProject = videoOverlayBaselineProject(project)
            val overlayJson = json.getJSONObject("videoOverlayProof")
            val baselineAudio = if (version == 10L) {
                if (overlayJson.get("baselineAudioMixProof") == JSONObject.NULL) null
                else AudioProofJson.decode(overlayJson.getJSONObject("baselineAudioMixProof"))
            } else audio
            val baseline = SequenceRenderPlan(baseProject, json.longValue("projectRevision"), profile,
                sources.filter { proof -> baseProject.videoSources.any { it.id == proof.sourceId } },
                titleProof = title, musicSource = music, audioMixProof = baselineAudio, graphicProofs = graphics, captionProof = caption)
            VideoOverlayRenderProofJson.decode(overlayJson, project, baseline, sources, secondMusic)
        } else null
        val layered = if (version == 11L) {
            val baseProject = layeredVideoBaselineProject(project)
            val proofJson = json.getJSONObject("layeredVideoProof")
            val baselineAudio = if (proofJson.get("baselineAudioMixProof") == JSONObject.NULL) null
                else AudioProofJson.decode(proofJson.getJSONObject("baselineAudioMixProof"))
            val baseline = SequenceRenderPlan(baseProject, json.longValue("projectRevision"), profile,
                sources.filter { proof -> baseProject.videoSources.any { it.id == proof.sourceId } },
                titleProof = title, musicSource = music, audioMixProof = baselineAudio,
                graphicProofs = graphics, captionProof = caption)
            LayeredVideoRenderProofJson.decode(proofJson, project, baseline, sources, secondMusic)
        } else null
        if (version == 10L && !project.hasVideoOverlay) require(json.get("videoOverlayProof") == JSONObject.NULL)
        return RenderApproval(
            SequenceRenderPlan(
                project, json.longValue("projectRevision"), profile, sources,
                titleProof = title, musicSource = music, audioMixProof = audio, graphicProofs = graphics,
                captionProof = caption, transitionProof = transition, videoOverlayProof = overlay,
                secondMusicSource = secondMusic,
                layeredVideoProof = layered,
                fingerprint = json.stringValue("fingerprint"),
            ),
            confirmation,
        )
    }

    private fun encodeMusic(source: SequenceMusicSourceSnapshot): JSONObject = JSONObject()
        .put("sourceId", source.sourceId).put("uri", source.uri).put("durationUs", source.durationUs)
        .put("byteCount", source.byteCount).put("sha256", source.sha256).put("formatFingerprint", source.formatFingerprint)
        .put("channels", source.channels).put("sampleRate", source.sampleRate)

    private fun decodeMusic(source: JSONObject): SequenceMusicSourceSnapshot {
        source.requireOnlyKeys("sourceId", "uri", "durationUs", "byteCount", "sha256", "formatFingerprint", "channels", "sampleRate")
        return SequenceMusicSourceSnapshot(source.stringValue("sourceId"), source.stringValue("uri"), source.longValue("durationUs"),
            source.longValue("byteCount"), source.stringValue("sha256"), source.stringValue("formatFingerprint"),
            source.renderInt("channels"), source.renderInt("sampleRate"))
    }
}

internal fun renderApprovalVersion(project: EditProject): Int =
    if (project.requiresLayeredVideoRender) 11 else if (project.hasFourLaneAudio) 10 else if (project.sequence.videoOverlay != null) 9 else if (project.sequence.crossDissolve != null) 8 else if (project.sequence.captionTrack != null) 7
    else if (project.hasGraphics) 6 else if (project.hasRetime) 5 else if (project.hasAudioEdits) 4
    else if (project.sequence.staticTitle != null) 3 else if (project.hasVisualEdits) 2 else 1

internal fun JSONObject.renderInt(key: String): Int = longValue(key).also {
    require(it in Int.MIN_VALUE..Int.MAX_VALUE)
}.toInt()
