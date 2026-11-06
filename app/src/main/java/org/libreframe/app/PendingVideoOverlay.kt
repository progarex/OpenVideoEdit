package org.libreframe.app

import android.content.Intent
import org.json.JSONObject

internal data class VideoOverlayPickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val requestId: String,
    val operationId: String,
    val nodeId: String,
    val sourceId: String,
    val selectedClipId: String,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    val projectStartUs: Long,
    val centerX: Double = .75,
    val centerY: Double = .25,
    val sizeFraction: Double = .35,
    val opacity: Double = 1.0,
    val visible: Boolean = true,
    val audio: ClipAudio = ClipAudio(muted = true),
) {
    init {
        listOf(projectId, requestId, operationId, nodeId, sourceId, selectedClipId).forEach(::requireStableId)
        require(expectedRevision >= 0 && nodeId != selectedClipId)
        require(sourceEndUs == 0L || sourceEndUs > sourceStartUs) { "Invalid pending overlay source proposal." }
        VideoOverlay(nodeId, sourceId, sourceStartUs,
            if (sourceEndUs == 0L) Math.addExact(sourceStartUs, 33_334L) else sourceEndUs,
            projectStartUs, centerX, centerY, sizeFraction, opacity, visible, audio)
    }

    fun overlay(): VideoOverlay = VideoOverlay(nodeId, sourceId, sourceStartUs, sourceEndUs, projectStartUs,
        centerX, centerY, sizeFraction, opacity, visible, audio)
}

internal data class PendingVideoOverlaySelection(
    val context: VideoOverlayPickerContext,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val source: ProjectSource? = null,
) {
    init {
        require(uri.startsWith("content://")) { "Pending PiP requires a document-provider video URI." }
        require(offeredFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
            offeredFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) { "Pending PiP lacks persistent read-access flags." }
        require(source == null || source.id == context.sourceId && source.uri == uri) {
            "Pending PiP metadata belongs to another request or URI."
        }
    }
}

internal data class PendingVideoOverlayEdit(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val change: VideoOverlayChange,
) {
    init {
        listOf(projectId, operationId).forEach(::requireStableId)
        require(expectedRevision >= 0)
        require(change.source == null || change.overlay?.sourceId == change.source.id) {
            "Pending PiP source and node identities differ."
        }
    }
}

internal object VideoOverlayJournalJson {
    fun context(value: VideoOverlayPickerContext): JSONObject = JSONObject()
        .put("projectId", value.projectId).put("expectedRevision", value.expectedRevision)
        .put("requestId", value.requestId).put("operationId", value.operationId).put("nodeId", value.nodeId)
        .put("sourceId", value.sourceId).put("selectedClipId", value.selectedClipId)
        .put("sourceStartUs", value.sourceStartUs).put("sourceEndUs", value.sourceEndUs)
        .put("projectStartUs", value.projectStartUs).put("centerX", value.centerX).put("centerY", value.centerY)
        .put("sizeFraction", value.sizeFraction).put("opacity", value.opacity).put("visible", value.visible)
        .put("audio", AudioProjectJson.audio(value.audio))

    fun context(json: JSONObject, version: Long = 12): VideoOverlayPickerContext {
        val keys = arrayOf("projectId", "expectedRevision", "requestId", "operationId", "nodeId", "sourceId",
            "selectedClipId", "sourceStartUs", "sourceEndUs", "projectStartUs", "centerX", "centerY",
            "sizeFraction", "opacity", "visible")
        json.requireOnlyKeys(*if (version >= 12) keys + "audio" else keys)
        val visible = json.get("visible")
        require(visible is Boolean)
        return VideoOverlayPickerContext(json.stringValue("projectId"), json.longValue("expectedRevision"),
            json.stringValue("requestId"), json.stringValue("operationId"), json.stringValue("nodeId"),
            json.stringValue("sourceId"), json.stringValue("selectedClipId"), json.longValue("sourceStartUs"),
            json.longValue("sourceEndUs"), json.longValue("projectStartUs"),
            VideoOverlayProjectJson.number(json, "centerX"), VideoOverlayProjectJson.number(json, "centerY"),
            VideoOverlayProjectJson.number(json, "sizeFraction"), VideoOverlayProjectJson.number(json, "opacity"), visible,
            if (version >= 12) AudioProjectJson.decodeAudio(json.getJSONObject("audio")) else ClipAudio(muted = true))
    }

    fun selection(value: PendingVideoOverlaySelection): JSONObject = JSONObject().put("context", context(value.context))
        .put("uri", value.uri).put("offeredFlags", value.offeredFlags).put("hadReadGrant", value.hadReadGrant)
        .put("source", value.source?.let(VideoOverlayProjectJson::source) ?: JSONObject.NULL)

    fun selection(json: JSONObject, version: Long = 12): PendingVideoOverlaySelection {
        json.requireOnlyKeys("context", "uri", "offeredFlags", "hadReadGrant", "source")
        val flags = json.longValue("offeredFlags")
        require(flags in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        val previous = json.get("hadReadGrant")
        require(previous is Boolean)
        return PendingVideoOverlaySelection(context(json.getJSONObject("context"), version), json.stringValue("uri"),
            flags.toInt(), previous, if (json.get("source") == JSONObject.NULL) null else
                VideoOverlayProjectJson.decodeSource(json.getJSONObject("source")))
    }

    fun edit(value: PendingVideoOverlayEdit): JSONObject = JSONObject().put("projectId", value.projectId)
        .put("expectedRevision", value.expectedRevision).put("operationId", value.operationId)
        .put("change", FourLaneAudioProjectJson.overlayChange(value.change))

    fun edit(json: JSONObject, version: Long = 12): PendingVideoOverlayEdit {
        json.requireOnlyKeys("projectId", "expectedRevision", "operationId", "change")
        return PendingVideoOverlayEdit(json.stringValue("projectId"), json.longValue("expectedRevision"),
            json.stringValue("operationId"), if (version >= 12) FourLaneAudioProjectJson.decodeOverlayChange(json.getJSONObject("change"))
                else VideoOverlayProjectJson.decodeChange(json.getJSONObject("change")))
    }
}
