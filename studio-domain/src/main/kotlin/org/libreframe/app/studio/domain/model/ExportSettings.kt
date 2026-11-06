package org.libreframe.app.studio.domain.model

enum class ExportResolution(val label: String, val shortSide: Int) {
    P720("720p", 720),
    P1080("1080p", 1080),
    P2160("4K", 2160),
}

enum class ExportCodec(val label: String, val mimeType: String) {
    H264("H.264", "video/avc"),
    H265("H.265 (HEVC)", "video/hevc"),
}

data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.P1080,
    val frameRate: Int = 30,
    val codec: ExportCodec = ExportCodec.H264,
) {
    companion object {
        val FRAME_RATES = listOf(24, 30, 60)
    }
}

/**
 * Transient, history-free overrides for one clip while a slider or gesture is still being dragged.
 * The preview engine renders them without re-preparing the composition; the final value is committed with a real
 * [org.libreframe.app.studio.domain.edit.EditCommand].
 */
data class LiveClipParams(
    val transform: Transform? = null,
    val effects: ClipEffects? = null,
    val volume: Float? = null,
    val text: TextContent? = null,
)
