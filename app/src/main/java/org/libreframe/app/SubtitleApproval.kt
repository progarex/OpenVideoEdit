package org.libreframe.app

import java.security.MessageDigest

internal data class SubtitleApproval(
    override val project: EditProject,
    override val projectRevision: Long,
    val format: SubtitleFormat,
    override val confirmed: Boolean = false,
) : JobApproval {
    override val mode: ExportMode get() = ExportMode.SIDECAR
    val serialization: SubtitleSerialization
    val text: String get() = serialization.text
    val sha256: String

    init {
        require(projectRevision >= 0) { "Invalid subtitle approval revision." }
        serialization = SubtitleFormats.serialize(
            requireNotNull(project.sequence.captionTrack) { "Add manual captions before saving a subtitle file." }, format,
        )
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "Subtitle output exceeds the 256 KiB limit." }
        sha256 = subtitleSha256(bytes)
    }

    override val boundsText: String get() =
        "${format.name} UTF-8 plain-text subtitle file; ${project.sequence.captionTrack!!.cues.size} cues.\n" +
            "${serialization.roundedCueCount} cues rounded to nearest millisecond (ties up); " +
            "maximum timestamp change ${serialization.maxRoundingUs} us. Project timing is unchanged.\n" +
            serialization.styleLossText

    companion object { const val MAX_BYTES = 256 * 1024 }
}

internal fun subtitleSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
