package org.libreframe.app

import org.json.JSONObject

internal object CompletedOutputReceiptJson {
    fun encode(value: CompletedOutputReceipt): JSONObject = JSONObject()
        .put("jobId", value.jobId).put("uri", value.uri).put("mimeType", value.mimeType)
        .put("byteCount", value.byteCount).put("sha256", value.sha256)

    fun decode(json: JSONObject): CompletedOutputReceipt {
        json.requireOnlyKeys("jobId", "uri", "mimeType", "byteCount", "sha256")
        return CompletedOutputReceipt(
            json.stringValue("jobId"), json.stringValue("uri"), json.stringValue("mimeType"),
            json.longValue("byteCount"), json.stringValue("sha256"),
        )
    }
}
