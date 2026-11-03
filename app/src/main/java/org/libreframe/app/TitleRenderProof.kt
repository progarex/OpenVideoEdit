package org.libreframe.app

import java.nio.ByteBuffer
import java.security.MessageDigest

internal const val LEGACY_TITLE_RENDER_PROFILE = "static-title-v1-srgb-linear709-frame-start"
internal const val TITLE_RENDER_PROFILE = "static-title-v2-srgb-linear709-ink-padding-frame-start"

internal data class TitleRenderProof(
    val profile: String,
    val titleFingerprint: String,
    val width: Int,
    val height: Int,
    val sdkInt: Int,
    val buildFingerprint: String,
    val fontDescriptor: String,
    val fallbackStatus: String,
    val layoutFingerprint: String,
    val rasterSha256: String,
    val lineCount: Int,
    val inkLeft: Int,
    val inkTop: Int,
    val inkRight: Int,
    val inkBottom: Int,
    val layoutPaddingLeft: Int = 0,
    val layoutPaddingRight: Int = 0,
) {
    init {
        require(profile in setOf(LEGACY_TITLE_RENDER_PROFILE, TITLE_RENDER_PROFILE))
        requireRenderHash(titleFingerprint); requireRenderHash(layoutFingerprint); requireRenderHash(rasterSha256)
        require(CanvasAspect.entries.any { it.width == width && it.height == height })
        require(sdkInt >= 29 && buildFingerprint.isNotBlank() && buildFingerprint.length <= 4096)
        require(fontDescriptor in setOf("sans-serif:NORMAL:root:FIRSTSTRONG_LTR", "sans-serif:BOLD:root:FIRSTSTRONG_LTR"))
        require(fallbackStatus == "UNKNOWN") { "Platform family selection is not actual fallback-face identification." }
        require(lineCount in 1..StaticTitle.MAX_TEXT_UNITS + 1)
        require(inkLeft >= 0 && inkTop >= 0 && inkRight > inkLeft && inkBottom > inkTop &&
            inkRight <= width && inkBottom <= height)
        require(layoutPaddingLeft >= 0 && layoutPaddingRight >= 0 &&
            layoutPaddingLeft.toLong() + layoutPaddingRight < width)
        require(profile != LEGACY_TITLE_RENDER_PROFILE || layoutPaddingLeft == 0 && layoutPaddingRight == 0) {
            "Legacy title proof cannot contain ink-aware layout padding."
        }
    }

    val receiptText: String get() =
        "Platform ${fontDescriptor.substringBefore(":root")} with native Unicode/BiDi shaping; " +
            "actual fallback faces UNKNOWN (not identified by the family name). " +
            "SDK $sdkInt, build $buildFingerprint. $width×$height, $lineCount line(s), " +
            "ink [$inkLeft,$inkTop,$inkRight,$inkBottom), layout $layoutFingerprint, raster $rasterSha256. " +
            "Layout profile $profile; measured horizontal bearing padding $layoutPaddingLeft/$layoutPaddingRight px. " +
            "Authored box, font size and text are unchanged; glyphs are not clipped or resized. " +
            "Opaque sRGB text/emoji coverage blended in linear BT.709; project-frame-start sampling, end exclusive. " +
            "Device/font changes require fresh review; no cross-device font identity promise."

    internal fun fields(): List<Any> = listOf(
        profile, titleFingerprint, width, height, sdkInt, buildFingerprint, fontDescriptor, fallbackStatus,
        layoutFingerprint, rasterSha256, lineCount, inkLeft, inkTop, inkRight, inkBottom,
    ) + if (profile == TITLE_RENDER_PROFILE) listOf(layoutPaddingLeft, layoutPaddingRight) else emptyList()
}

internal fun titleFingerprint(title: StaticTitle, profile: String = TITLE_RENDER_PROFILE): String = titleFieldHash(listOf(
    profile, title.id, title.text, title.startUs, title.endUs, title.fontSize, title.bold,
    title.rgb, title.alignment.name, title.box.left, title.box.top, title.box.width, title.box.height,
))

internal fun titleFieldHash(fields: List<Any>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fields.forEach {
        val bytes = it.toString().toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return renderHex(digest.digest())
}
