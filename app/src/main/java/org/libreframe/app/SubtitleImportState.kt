package org.libreframe.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class SubtitlePickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val requestId: String,
    val operationId: String,
    val trackId: String,
    val format: SubtitleFormat,
    val cueIds: List<String>,
) {
    init {
        (listOf(projectId, requestId, operationId, trackId) + cueIds).forEach {
            require(UUID.fromString(it).toString() == it) { "Invalid subtitle request identity." }
        }
        require(expectedRevision >= 0 && cueIds.size == CaptionTrack.MAX_CUES &&
            cueIds.distinct().size == cueIds.size && trackId !in cueIds)
    }
}

internal data class PendingSubtitleImport(
    val context: SubtitlePickerContext,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val displayName: String? = null,
    val sha256: String? = null,
    val result: SubtitleParseResult? = null,
    val error: String? = null,
    val reviewConfirmed: Boolean = false,
) {
    init {
        require(uri.startsWith("content://"))
        require(offeredFlags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
            offeredFlags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
        require(displayName == null || displayName.length <= 1024)
        require(sha256 == null || sha256.matches(Regex("[a-f0-9]{64}")))
        require(error == null || error.length <= 4096)
        result?.let {
            require(it.cues.size <= CaptionTrack.MAX_CUES && it.diagnostics.size <= 1024)
            require(it.cues.sumOf { cue -> cue.text.length } <= CaptionTrack.MAX_TEXT_UNITS)
            it.cues.forEachIndexed { index, cue ->
                require(cue.line > 0 && (cue.identifier == null || cue.identifier.length <= CaptionCue.MAX_TEXT_UNITS))
                CaptionCue(context.cueIds[index], cue.text, cue.startUs, cue.endUs)
            }
            it.diagnostics.forEach { diagnostic ->
                require(diagnostic.line > 0 && (diagnostic.cueIndex == null || diagnostic.cueIndex > 0) &&
                    diagnostic.message.length <= 4096)
            }
            if (it.canImport) CaptionTrack(context.trackId, it.cues.mapIndexed { index, cue ->
                CaptionCue(context.cueIds[index], cue.text, cue.startUs, cue.endUs)
            })
        }
        require(!reviewConfirmed || result?.canImport == true && error == null)
    }

    fun track(existing: CaptionTrack?): CaptionTrack {
        check(error == null && result?.canImport == true) { "Only a nonempty, error-free subtitle ledger can be reviewed." }
        require(existing == null || existing.id == context.trackId) { "The saved caption ledger changed." }
        return CaptionTrack(context.trackId, checkNotNull(result).cues.mapIndexed { index, cue ->
            CaptionCue(context.cueIds[index], cue.text, cue.startUs, cue.endUs)
        }, existing?.style ?: CaptionStyle())
    }

    fun receipt(): String = buildString {
        append(displayName ?: uri)
        append("\n").append(context.format.name).append(" · ").append(result?.cues?.size ?: 0).append(" cues")
        append("\nSHA-256: ").append(sha256 ?: "unavailable; document not fully read")
        error?.let { append("\n").append(it) }
        result?.diagnostics?.forEach {
            append("\nLine ").append(it.line)
            it.cueIndex?.let { index -> append(" · cue ").append(index) }
            append(": ").append(it.message)
        }
        append("\n").append(uri)
    }
}

internal object SubtitleImportJson {
    fun context(value: SubtitlePickerContext) = JSONObject()
        .put("projectId", value.projectId).put("expectedRevision", value.expectedRevision)
        .put("requestId", value.requestId).put("operationId", value.operationId).put("trackId", value.trackId)
        .put("format", value.format.name).put("cueIds", JSONArray(value.cueIds))

    fun context(json: JSONObject): SubtitlePickerContext {
        json.requireOnlyKeys("projectId", "expectedRevision", "requestId", "operationId", "trackId", "format", "cueIds")
        val ids = json.getJSONArray("cueIds")
        require(ids.length() == CaptionTrack.MAX_CUES)
        return SubtitlePickerContext(json.stringValue("projectId"), json.longValue("expectedRevision"),
            json.stringValue("requestId"), json.stringValue("operationId"), json.stringValue("trackId"),
            SubtitleFormat.valueOf(json.stringValue("format")), (0 until ids.length()).map { ids.getString(it) })
    }

    fun encode(value: PendingSubtitleImport): JSONObject = JSONObject()
        .put("context", context(value.context)).put("uri", value.uri).put("offeredFlags", value.offeredFlags)
        .put("hadReadGrant", value.hadReadGrant).put("displayName", value.displayName ?: JSONObject.NULL)
        .put("sha256", value.sha256 ?: JSONObject.NULL).put("error", value.error ?: JSONObject.NULL)
        .put("reviewConfirmed", value.reviewConfirmed).put("result", value.result?.let { result ->
            JSONObject().put("cues", JSONArray(result.cues.map {
                JSONObject().put("identifier", it.identifier ?: JSONObject.NULL).put("text", it.text)
                    .put("startUs", it.startUs).put("endUs", it.endUs).put("line", it.line)
            })).put("diagnostics", JSONArray(result.diagnostics.map {
                JSONObject().put("line", it.line).put("cueIndex", it.cueIndex ?: JSONObject.NULL).put("message", it.message)
            }))
        } ?: JSONObject.NULL)

    fun decode(json: JSONObject): PendingSubtitleImport {
        json.requireOnlyKeys("context", "uri", "offeredFlags", "hadReadGrant", "displayName", "sha256", "error",
            "reviewConfirmed", "result")
        val result = if (json.isNull("result")) null else json.getJSONObject("result").let { item ->
            item.requireOnlyKeys("cues", "diagnostics")
            val cues = item.getJSONArray("cues")
            val diagnostics = item.getJSONArray("diagnostics")
            require(cues.length() <= CaptionTrack.MAX_CUES && diagnostics.length() <= 1024)
            SubtitleParseResult((0 until cues.length()).map { index ->
                cues.getJSONObject(index).let {
                    it.requireOnlyKeys("identifier", "text", "startUs", "endUs", "line")
                    SubtitleParsedCue(nullable(it, "identifier"), it.stringValue("text"), it.longValue("startUs"),
                        it.longValue("endUs"), integer(it, "line"))
                }
            }, (0 until diagnostics.length()).map { index ->
                diagnostics.getJSONObject(index).let {
                    it.requireOnlyKeys("line", "cueIndex", "message")
                    SubtitleDiagnostic(integer(it, "line"), if (it.isNull("cueIndex")) null else integer(it, "cueIndex"),
                        it.stringValue("message"))
                }
            })
        }
        val previous = json.get("hadReadGrant")
        val confirmed = json.get("reviewConfirmed")
        require(previous is Boolean && confirmed is Boolean)
        return PendingSubtitleImport(context(json.getJSONObject("context")), json.stringValue("uri"),
            integer(json, "offeredFlags"), previous, nullable(json, "displayName"), nullable(json, "sha256"),
            result, nullable(json, "error"), confirmed)
    }

    private fun nullable(json: JSONObject, key: String): String? {
        require(json.has(key))
        return if (json.isNull(key)) null else json.stringValue(key)
    }

    private fun integer(json: JSONObject, key: String): Int = json.longValue(key).also {
        require(it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
    }.toInt()
}
