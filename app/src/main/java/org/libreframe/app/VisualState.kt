package org.libreframe.app

import java.util.Collections

enum class CanvasAspect(val width: Int, val height: Int) {
    LANDSCAPE(1280, 720), SQUARE(720, 720), PORTRAIT(720, 1280),
}

/** Opaque nonlinear BT.709 RGB code values; the shared effect converts solids into its linear working space. */
data class CanvasVisual(val aspect: CanvasAspect = CanvasAspect.LANDSCAPE, val rgb: Int = 0) {
    init { require(rgb in 0..0xffffff) { "Background RGB must be an opaque 24-bit color." } }
}

enum class VisualFitMode { FIT, FILL }

data class NormalizedCrop(
    val left: Double = 0.0,
    val top: Double = 0.0,
    val right: Double = 1.0,
    val bottom: Double = 1.0,
) {
    init {
        require(listOf(left, top, right, bottom).all { it.isFinite() }) { "Crop coordinates must be finite." }
        require(left >= 0 && right <= 1 && left < right) { "Crop left/right must define a positive range inside 0..1." }
        require(top >= 0 && bottom <= 1 && top < bottom) { "Crop top/bottom must define a positive range inside 0..1." }
    }
}

/** Crop is in the oriented source. Position is displacement in full canvas widths/heights from center. */
data class ClipVisual(
    val crop: NormalizedCrop = NormalizedCrop(),
    val rotationDegrees: Int = 0,
    val mirrorX: Boolean = false,
    val mirrorY: Boolean = false,
    val positionX: Double = 0.0,
    val positionY: Double = 0.0,
    val scale: Double = 1.0,
    val fitMode: VisualFitMode = VisualFitMode.FIT,
    val exposureEv: Double = 0.0,
    val contrast: Double = 1.0,
    val saturation: Double = 1.0,
) {
    init {
        require(rotationDegrees in setOf(0, 90, 180, 270)) { "Rotation must be 0, 90, 180 or 270 clockwise degrees." }
        visualRange("Position X", positionX, -1.0, 1.0)
        visualRange("Position Y", positionY, -1.0, 1.0)
        visualRange("Scale", scale, 0.1, 4.0)
        visualRange("Exposure EV", exposureEv, -2.0, 2.0)
        visualRange("Contrast", contrast, 0.0, 2.0)
        visualRange("Saturation", saturation, 0.0, 2.0)
    }

    fun resetAdjustments(): ClipVisual = copy(exposureEv = 0.0, contrast = 1.0, saturation = 1.0)
}

class VisualChange(val canvas: CanvasVisual? = null, clips: Map<String, ClipVisual> = emptyMap()) {
    val clips: Map<String, ClipVisual> = Collections.unmodifiableMap(LinkedHashMap(clips.mapValues { it.value.canonical() }))
    init {
        require(canvas != null || this.clips.isNotEmpty()) { "Visual change must contain canvas or clip values." }
        this.clips.keys.forEach(::requireStableId)
    }
    override fun equals(other: Any?): Boolean = other is VisualChange && canvas == other.canvas && clips == other.clips
    override fun hashCode(): Int = 31 * (canvas?.hashCode() ?: 0) + clips.hashCode()
}

class VisualSnapshot(
    val revision: Long,
    val canvas: CanvasVisual,
    clips: Map<String, ClipVisual>,
    val selectedClip: String?,
    val explicitCanvas: Boolean,
) {
    val clips: Map<String, ClipVisual> = Collections.unmodifiableMap(LinkedHashMap(clips))
}

internal fun ProjectEditState.visualSnapshot(): VisualSnapshot = VisualSnapshot(
    revision, project.sequence.canvas ?: CanvasVisual(),
    project.sequence.clips.associate { it.id to it.visual }, selectedClipId, project.sequence.canvas != null,
)

internal fun visualRange(name: String, value: Double, min: Double, max: Double) {
    require(value.isFinite() && value in min..max) { "$name must be finite and in $min..$max." }
}

internal fun ClipVisual.canonical(): ClipVisual {
    fun zero(value: Double) = if (value == 0.0) 0.0 else value
    return copy(crop = crop.copy(left = zero(crop.left), top = zero(crop.top), right = zero(crop.right), bottom = zero(crop.bottom)),
        positionX = zero(positionX), positionY = zero(positionY), exposureEv = zero(exposureEv),
        contrast = zero(contrast), saturation = zero(saturation))
}
