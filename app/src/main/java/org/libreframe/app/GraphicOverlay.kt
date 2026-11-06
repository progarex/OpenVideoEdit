package org.libreframe.app

import java.util.Collections

/** An authorized user-supplied PNG; the native probe revalidates the encoded fingerprint. */
data class GraphicAsset(
    val id: String,
    val uri: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val encodedBytes: Long,
    val sha256: String,
    val rightsConfirmed: Boolean = true,
) {
    init {
        requireStableId(id)
        require(uri.isNotBlank() && displayName.isNotBlank()) { "A graphic needs its source URI and display name." }
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE) { "PNG dimensions must be at most 1024 pixels per side." }
        require(encodedBytes in 1..MAX_ENCODED_BYTES) { "A PNG must contain at most 4 MiB of encoded data." }
        require(sha256.matches(Regex("[0-9a-f]{64}"))) { "A graphic needs a canonical SHA-256 fingerprint." }
        require(rightsConfirmed) { "Confirm permission to use this graphic before saving it." }
    }

    companion object {
        const val MAX_SIDE = 1024
        const val MAX_ENCODED_BYTES = 4L * 1024 * 1024
    }
}

/** Static project-clock layer. Order in the sequence is bottom to top, below the title. */
data class GraphicOverlay(
    val id: String,
    val assetId: String,
    val startUs: Long,
    val endUs: Long,
    val centerX: Double = .5,
    val centerY: Double = .5,
    val sizeFraction: Double = .25,
    val rotationDegrees: Int = 0,
    val opacity: Double = 1.0,
    val visible: Boolean = true,
) {
    init {
        requireStableId(id)
        requireStableId(assetId)
        require(startUs >= 0 && endUs > startUs) { "A graphic needs a positive end-exclusive project interval." }
        require(centerX.isFinite() && centerX in 0.0..1.0 && centerY.isFinite() && centerY in 0.0..1.0) {
            "Graphic centers must be normalized canvas coordinates."
        }
        require(sizeFraction.isFinite() && sizeFraction in .05..1.0) { "Graphic size must be .05–1 of the canvas box." }
        require(rotationDegrees in setOf(0, 90, 180, 270)) { "Graphic rotation must use a supported quarter turn." }
        require(opacity.isFinite() && opacity in 0.0..1.0) { "Graphic opacity must be 0–1." }
    }

    internal fun canonical() = copy(
        centerX = graphicZero(centerX), centerY = graphicZero(centerY), opacity = graphicZero(opacity),
    )

    fun visibleAt(projectTimeUs: Long): Boolean =
        visible && opacity > 0 && projectTimeUs >= startUs && projectTimeUs < endUs
}

/** Complete candidate catalogs make insertion, replacement, removal and ordering one edit. */
class GraphicChange(assets: List<GraphicAsset>, overlays: List<GraphicOverlay>) {
    val assets: List<GraphicAsset> = Collections.unmodifiableList(assets.toList())
    val overlays: List<GraphicOverlay> = Collections.unmodifiableList(overlays.toList())

    init { requireGraphicCatalog(this.assets, this.overlays) }

    override fun equals(other: Any?): Boolean =
        other is GraphicChange && assets == other.assets && overlays == other.overlays
    override fun hashCode(): Int = 31 * assets.hashCode() + overlays.hashCode()
}

internal data class GraphicReview(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val change: GraphicChange,
    val candidate: EditProject?,
    val plan: SequenceRenderPlan?,
    val diagnostics: List<String>,
    val canApply: Boolean,
    val reviewText: String,
    val alreadyAccepted: Boolean = false,
)

internal fun requireGraphicCatalog(assets: List<GraphicAsset>, overlays: List<GraphicOverlay>) {
    require(assets.size <= 3 && overlays.size <= 3) { "At most three static PNG layers are supported." }
    require(assets.map { it.id }.distinct().size == assets.size) { "Duplicate graphic asset identity." }
    require(overlays.map { it.id }.distinct().size == overlays.size) { "Duplicate graphic layer identity." }
    require(assets.map { it.id }.toSet() == overlays.map { it.assetId }.toSet()) {
        "Graphic assets must exactly match referenced layers; missing or orphaned assets are not accepted."
    }
    require(overlays.all { it == it.canonical() }) { "Graphic values must use canonical zero." }
}

internal fun graphicProject(before: EditProject, change: GraphicChange): EditProject {
    val sequence = before.sequence
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
        change.assets, change.overlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack,
    ))
}

private fun graphicZero(value: Double): Double = if (value == 0.0) 0.0 else value
