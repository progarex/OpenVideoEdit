package org.libreframe.app

import org.json.JSONObject

/** Content v4 is separate from frozen content-v3 COPY and render approvals. */
internal object VisualProjectJson {
    const val VERSION = 4

    fun encodeObject(project: EditProject): JSONObject {
        project.requireLegacyAudioContent()
        require(!project.hasVideoOverlay) { "Video overlays require content schema 11; frozen content cannot discard them." }
        require(!project.hasTransition) { "Transitions require content schema 10; frozen visual content cannot discard them." }
        require(!project.hasCaptions) { "Manual captions require content schema 9; frozen visual content cannot discard them." }
        require(!project.hasGraphics) { "Graphics require content schema 8; frozen visual content cannot discard them." }
        require(!project.hasRetime) { "Speed edits require content schema 7; frozen visual content cannot discard them." }
        require(!project.hasAudioEdits) { "Audio edits require content schema 6; frozen visual content cannot discard them." }
        require(project.sequence.staticTitle == null) { "Title edits require content schema 5; frozen visual content cannot discard them." }
        val legacy = project.copy(sequence = EditSequence(
            project.sequence.id, project.sources, project.sequence.clips.map { it.copy(visual = ClipVisual()) },
        ))
        val json = ProjectJson.encodeObject(legacy).put("schemaVersion", VERSION)
        val sequence = json.getJSONObject("sequence")
        sequence.put("canvas", project.sequence.canvas?.let(::canvas) ?: JSONObject.NULL)
        val clips = sequence.getJSONArray("clips")
        project.sequence.clips.forEachIndexed { index, clip -> clips.getJSONObject(index).put("visual", visual(clip.visual)) }
        return json
    }

    fun decode(json: JSONObject): EditProject {
        if (json.longValue("schemaVersion") == 3L) return ProjectJson.decode(json)
        require(json.longValue("schemaVersion") == VERSION.toLong()) { "Unsupported visual content schema. Original kept unchanged." }
        json.requireOnlyKeys("schemaVersion", "timeBase", "id", "name", "sequence", "createdAtEpochMillis", "updatedAtEpochMillis")
        val sequence = json.getJSONObject("sequence")
        sequence.requireOnlyKeys("id", "sources", "clips", "canvas")
        val canvas = if (sequence.get("canvas") == JSONObject.NULL) null else decodeCanvas(sequence.getJSONObject("canvas"))
        val clips = sequence.getJSONArray("clips")
        val visuals = (0 until clips.length()).map { index ->
            val clip = clips.getJSONObject(index)
            clip.requireOnlyKeys("id", "sourceId", "sourceStartUs", "sourceEndUs", "projectStartUs", "visual")
            decodeVisual(clip.getJSONObject("visual"))
        }
        val legacy = JSONObject(json.toString()).put("schemaVersion", 3)
        legacy.getJSONObject("sequence").remove("canvas")
        val legacyClips = legacy.getJSONObject("sequence").getJSONArray("clips")
        repeat(legacyClips.length()) { legacyClips.getJSONObject(it).remove("visual") }
        val project = ProjectJson.decode(legacy)
        return project.copy(sequence = EditSequence(
            project.sequence.id, project.sources,
            project.sequence.clips.mapIndexed { index, clip -> clip.copy(visual = visuals[index]) }, canvas,
        ))
    }

    fun canvas(value: CanvasVisual): JSONObject = JSONObject().put("aspect", value.aspect.name).put("rgb", value.rgb)

    fun decodeCanvas(json: JSONObject): CanvasVisual {
        json.requireOnlyKeys("aspect", "rgb")
        return CanvasVisual(CanvasAspect.valueOf(json.stringValue("aspect")), json.renderInt("rgb"))
    }

    fun visual(value: ClipVisual): JSONObject = JSONObject()
        .put("crop", JSONObject().put("left", value.crop.left).put("top", value.crop.top)
            .put("right", value.crop.right).put("bottom", value.crop.bottom))
        .put("rotationDegrees", value.rotationDegrees).put("mirrorX", value.mirrorX).put("mirrorY", value.mirrorY)
        .put("positionX", value.positionX).put("positionY", value.positionY).put("scale", value.scale)
        .put("fitMode", value.fitMode.name).put("exposureEv", value.exposureEv)
        .put("contrast", value.contrast).put("saturation", value.saturation)

    fun decodeVisual(json: JSONObject): ClipVisual {
        json.requireOnlyKeys("crop", "rotationDegrees", "mirrorX", "mirrorY", "positionX", "positionY",
            "scale", "fitMode", "exposureEv", "contrast", "saturation")
        val crop = json.getJSONObject("crop")
        crop.requireOnlyKeys("left", "top", "right", "bottom")
        return ClipVisual(
            NormalizedCrop(crop.visualNumber("left"), crop.visualNumber("top"), crop.visualNumber("right"), crop.visualNumber("bottom")),
            json.renderInt("rotationDegrees"), json.visualBoolean("mirrorX"), json.visualBoolean("mirrorY"),
            json.visualNumber("positionX"), json.visualNumber("positionY"), json.visualNumber("scale"),
            VisualFitMode.valueOf(json.stringValue("fitMode")), json.visualNumber("exposureEv"),
            json.visualNumber("contrast"), json.visualNumber("saturation"),
        )
    }

    fun change(value: VisualChange): JSONObject = JSONObject()
        .put("canvas", value.canvas?.let(::canvas) ?: JSONObject.NULL)
        .put("clips", JSONObject().also { clips -> value.clips.forEach { (id, value) -> clips.put(id, visual(value)) } })

    fun decodeChange(json: JSONObject): VisualChange {
        json.requireOnlyKeys("canvas", "clips")
        val clips = json.getJSONObject("clips")
        return VisualChange(
            if (json.get("canvas") == JSONObject.NULL) null else decodeCanvas(json.getJSONObject("canvas")),
            clips.keys().asSequence().associateWith { decodeVisual(clips.getJSONObject(it)) },
        )
    }
}

private fun JSONObject.visualNumber(key: String): Double {
    val value = get(key)
    require(value is Number) { "$key must be a number." }
    return value.toDouble().also { require(it.isFinite()) { "$key must be finite." } }
}

private fun JSONObject.visualBoolean(key: String): Boolean {
    val value = get(key)
    require(value is Boolean) { "$key must be a boolean." }
    return value
}
