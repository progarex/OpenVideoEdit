package org.libreframe.app

import org.json.JSONObject

internal object TitleProofJson {
    fun encode(value: TitleRenderProof): JSONObject = JSONObject()
        .put("profile", value.profile).put("titleFingerprint", value.titleFingerprint)
        .put("width", value.width).put("height", value.height).put("sdkInt", value.sdkInt)
        .put("buildFingerprint", value.buildFingerprint).put("fontDescriptor", value.fontDescriptor)
        .put("fallbackStatus", value.fallbackStatus).put("layoutFingerprint", value.layoutFingerprint)
        .put("rasterSha256", value.rasterSha256).put("lineCount", value.lineCount)
        .put("inkLeft", value.inkLeft).put("inkTop", value.inkTop).put("inkRight", value.inkRight).put("inkBottom", value.inkBottom)
        .also {
            if (value.profile == TITLE_RENDER_PROFILE) it
                .put("layoutPaddingLeft", value.layoutPaddingLeft).put("layoutPaddingRight", value.layoutPaddingRight)
        }

    fun decode(json: JSONObject): TitleRenderProof {
        val profile = json.stringValue("profile")
        val keys = arrayOf("profile", "titleFingerprint", "width", "height", "sdkInt", "buildFingerprint",
            "fontDescriptor", "fallbackStatus", "layoutFingerprint", "rasterSha256", "lineCount", "inkLeft", "inkTop", "inkRight", "inkBottom")
        if (profile == TITLE_RENDER_PROFILE) json.requireOnlyKeys(*keys, "layoutPaddingLeft", "layoutPaddingRight")
        else json.requireOnlyKeys(*keys)
        return TitleRenderProof(
            json.stringValue("profile"), json.stringValue("titleFingerprint"), json.renderInt("width"), json.renderInt("height"),
            json.renderInt("sdkInt"), json.stringValue("buildFingerprint"), json.stringValue("fontDescriptor"),
            json.stringValue("fallbackStatus"), json.stringValue("layoutFingerprint"), json.stringValue("rasterSha256"),
            json.renderInt("lineCount"), json.renderInt("inkLeft"), json.renderInt("inkTop"), json.renderInt("inkRight"), json.renderInt("inkBottom"),
            if (profile == TITLE_RENDER_PROFILE) json.renderInt("layoutPaddingLeft") else 0,
            if (profile == TITLE_RENDER_PROFILE) json.renderInt("layoutPaddingRight") else 0,
        )
    }
}
