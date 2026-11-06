package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File

internal class GalleryDeliveryStore(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "gallery-delivery.json"))

    fun load(): GalleryDeliveryRecord? = synchronized(ProjectStore.storageAccess) { read() }

    fun save(value: GalleryDeliveryRecord) = synchronized(ProjectStore.storageAccess) {
        val previous = read()
        if (previous?.operationId == value.operationId) {
            requireGalleryTransition(previous.state, value.state)
            require(previous.jobId == value.jobId && previous.receipt == value.receipt &&
                previous.pendingDisplayName == value.pendingDisplayName && previous.displayName == value.displayName &&
                (previous.rowUri == null || previous.rowUri == value.rowUri) &&
                value.phase.ordinal >= previous.phase.ordinal &&
                (previous.savedIdentity == null || previous.savedIdentity == value.savedIdentity)) {
                "A gallery operation cannot change its source, ownership or verified result."
            }
        } else if (previous != null) {
            require(!previous.state.active && previous.state != GalleryDeliveryState.CLEANUP_REQUIRED &&
                (previous.rowUri == null || previous.savedIdentity != null || previous.phase == GalleryDeliveryPhase.CLEANED)) {
                "Resolve the previous gallery operation's owned row before starting another copy."
            }
            require(previous.receipt != value.receipt || previous.savedIdentity == null) {
                "A saved gallery result must be rechecked, never silently duplicated."
            }
        }
        file.write(GalleryDeliveryJson.encode(value).toString())
    }

    private fun read(): GalleryDeliveryRecord? = file.read()?.let { GalleryDeliveryJson.decode(JSONObject(it)) }
}

internal object GalleryDeliveryJson {
    fun encode(value: GalleryDeliveryRecord): JSONObject {
        val saved = value.savedIdentity?.let {
            JSONObject().put("uri", it.uri).put("displayName", it.displayName)
                .put("byteCount", it.byteCount).put("sha256", it.sha256)
        }
        val record = JSONObject().put("operationId", value.operationId).put("jobId", value.jobId)
            .put("receipt", CompletedOutputReceiptJson.encode(value.receipt)).put("state", value.state.name)
            .put("pendingDisplayName", value.pendingDisplayName).put("displayName", value.displayName)
            .put("rowUri", value.rowUri ?: JSONObject.NULL).put("phase", value.phase.name)
            .put("savedIdentity", saved ?: JSONObject.NULL).put("message", value.message)
        return JSONObject().put("schemaVersion", 1).put("record", record)
    }

    fun decode(json: JSONObject): GalleryDeliveryRecord {
        json.requireOnlyKeys("schemaVersion", "record")
        require(json.longValue("schemaVersion") == 1L) { "Unsupported gallery-delivery schema. Original kept." }
        val record = json.getJSONObject("record")
        record.requireOnlyKeys("operationId", "jobId", "receipt", "state", "pendingDisplayName",
            "displayName", "rowUri", "phase", "savedIdentity", "message")
        require(record.has("rowUri") && record.has("savedIdentity")) { "Incomplete gallery delivery record. Original kept." }
        val saved = if (record.isNull("savedIdentity")) null else record.getJSONObject("savedIdentity").let {
            it.requireOnlyKeys("uri", "displayName", "byteCount", "sha256")
            GallerySavedIdentity(it.stringValue("uri"), it.stringValue("displayName"),
                it.longValue("byteCount"), it.stringValue("sha256"))
        }
        return GalleryDeliveryRecord(record.stringValue("operationId"), record.stringValue("jobId"),
            CompletedOutputReceiptJson.decode(record.getJSONObject("receipt")),
            GalleryDeliveryState.valueOf(record.stringValue("state")), record.stringValue("pendingDisplayName"),
            record.stringValue("displayName"), if (record.isNull("rowUri")) null else record.stringValue("rowUri"),
            GalleryDeliveryPhase.valueOf(record.stringValue("phase")), saved, record.stringValue("message"))
    }
}
