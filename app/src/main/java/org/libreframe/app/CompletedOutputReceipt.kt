package org.libreframe.app

import java.net.URI
import java.net.URISyntaxException

internal data class CompletedOutputReceipt(
    val jobId: String,
    val uri: String,
    val mimeType: String,
    val byteCount: Long,
    val sha256: String,
) {
    init {
        requireStableId(jobId)
        val parsed = try { URI(uri) } catch (error: URISyntaxException) {
            throw IllegalArgumentException("A completed output must identify one exact content URI.", error)
        }
        require(parsed.scheme == "content" && !parsed.rawAuthority.isNullOrBlank() &&
            !parsed.rawPath.isNullOrBlank() && parsed.rawUserInfo == null && parsed.rawFragment == null) {
            "A completed output must identify one exact content URI."
        }
        require(mimeType == MP4_MIME) { "Unsupported completed-output MIME type." }
        require(byteCount > 0) { "A completed output cannot be empty." }
        requireRenderHash(sha256)
    }

    companion object {
        const val MP4_MIME = "video/mp4"
    }
}
