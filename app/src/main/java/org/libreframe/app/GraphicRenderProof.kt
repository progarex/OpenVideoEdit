package org.libreframe.app

import org.json.JSONObject

internal const val GRAPHIC_RENDER_PROFILE = "static-png-v1-premultiplied-srgb-linear709-nearest-frame-start"

internal data class GraphicRenderProof(
    val assetId: String,
    val encodedSha256: String,
    val decodedPixelSha256: String,
    val width: Int,
    val height: Int,
    val colorProfile: String,
    val sdkInt: Int,
    val buildFingerprint: String,
    val rowBytes: Int,
    val profile: String = GRAPHIC_RENDER_PROFILE,
) {
    init {
        requireStableId(assetId)
        requireRenderHash(encodedSha256); requireRenderHash(decodedPixelSha256)
        require(width in 1..GraphicLimits.DIMENSION && height in 1..GraphicLimits.DIMENSION &&
            width.toLong() * height <= GraphicLimits.PIXELS)
        require(rowBytes >= width * 4 && rowBytes.toLong() * height <= GraphicLimits.PIXELS * 4)
        require(colorProfile in setOf("sRGB-explicit-8-v1", "sRGB-untagged-8-v1"))
        require(sdkInt >= 29 && buildFingerprint.isNotBlank() && buildFingerprint.length <= 4096)
        require(profile == GRAPHIC_RENDER_PROFILE)
    }
    internal fun fields(): List<Any> = listOf(assetId, encodedSha256, decodedPixelSha256, width, height,
        colorProfile, sdkInt, buildFingerprint, rowBytes, profile)
    val receiptText: String get() = "$width×$height $colorProfile, encoded SHA-256 $encodedSha256, " +
        "native premultiplied pixels $decodedPixelSha256, SDK $sdkInt/build $buildFingerprint. " +
        "Normal alpha in linear BT.709; nearest sampling, project-frame-start intervals (end exclusive). " +
        "sRGB RGB unpremultiplied once before transfer decoding; alpha×opacity applied once. $profile."
}

internal object GraphicProofJson {
    fun encode(proof: GraphicRenderProof): JSONObject = JSONObject()
        .put("assetId", proof.assetId).put("encodedSha256", proof.encodedSha256)
        .put("decodedPixelSha256", proof.decodedPixelSha256).put("width", proof.width).put("height", proof.height)
        .put("colorProfile", proof.colorProfile).put("sdkInt", proof.sdkInt).put("buildFingerprint", proof.buildFingerprint)
        .put("rowBytes", proof.rowBytes).put("profile", proof.profile)
    fun decode(json: JSONObject): GraphicRenderProof {
        json.requireOnlyKeys("assetId", "encodedSha256", "decodedPixelSha256", "width", "height",
            "colorProfile", "sdkInt", "buildFingerprint", "rowBytes", "profile")
        return GraphicRenderProof(json.stringValue("assetId"), json.stringValue("encodedSha256"),
            json.stringValue("decodedPixelSha256"), json.renderInt("width"), json.renderInt("height"),
            json.stringValue("colorProfile"), json.renderInt("sdkInt"), json.stringValue("buildFingerprint"),
            json.renderInt("rowBytes"), json.stringValue("profile"))
    }
}

internal data class RenderOriginalSnapshot(
    val sourceId: String, val uri: String, val byteCount: Long, val sha256: String, val isGraphic: Boolean,
)
