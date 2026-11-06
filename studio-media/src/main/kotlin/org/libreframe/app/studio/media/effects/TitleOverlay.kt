package org.libreframe.app.studio.media.effects

import android.graphics.Bitmap
import android.util.Pair as GlPair
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import kotlin.math.ln
import kotlin.math.pow
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.Transform

private const val MIN_RASTER_BIN = 1f / 16f
private const val MAX_RASTER_BIN = 16f
private val LN_2 = ln(2.0)

/**
 * Quantises the wanted on-screen scale (user scale x output/canvas ratio) to quarter octaves, so a pinch or scale-slider
 * drag re-rasterises a handful of times instead of on every frame, while minification stays within about 9%.
 */
internal fun titleRasterBin(idealScale: Float): Float {
    val ideal = if (idealScale.isNaN()) 1f else idealScale.coerceIn(MIN_RASTER_BIN, MAX_RASTER_BIN)
    val quarterOctaves = Math.round(4.0 * ln(ideal.toDouble()) / LN_2)
    return 2.0.pow(quarterOctaves / 4.0).toFloat()
}

/**
 * Where and how one title is drawn by Media3's overlay shader. Pure arithmetic so it can be checked on the JVM.
 * Anchors are NDC offsets of the title centre from the frame centre (y up); [rotationDegreesCcw] is Media3's
 * counter-clockwise convention; a negative scale mirrors the bitmap about its centre before it is rotated.
 */
internal data class OverlayPlacement(
    val alpha: Float,
    val anchorX: Float,
    val anchorY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val rotationDegreesCcw: Float,
) {
    companion object {
        val HIDDEN = OverlayPlacement(alpha = 0f, anchorX = 0f, anchorY = 0f, scaleX = 1f, scaleY = 1f, rotationDegreesCcw = 0f)

        /**
         * [transform] uses the domain convention (x/y fractions of the canvas, y down, clockwise rotation). One texel of the
         * title raster covers `pixelScale` output pixels, where the raster has [rasterPixelsPerRefUnit] texels per
         * reference unit and the output is [frameScale] times the canvas.
         */
        fun compute(
            transform: Transform,
            content: TextContent,
            localUs: Long,
            clipDurationUs: Long,
            canvasHeightPx: Int,
            frameScale: Float,
            rasterPixelsPerRefUnit: Float,
            anim: TitleAnimState,
        ): OverlayPlacement {
            TextAnimator.evaluate(content, localUs, clipDurationUs, anim)
            val userScale = finiteOr(transform.scale, 1f).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
            val pixelScale = userScale * frameScale * (canvasHeightPx / TITLE_REF_HEIGHT) / rasterPixelsPerRefUnit
            return place(transform, pixelScale, anim)
        }

        /**
         * A sticker or picture whose decoded bitmap is [bitmapWidthPx] x [bitmapHeightPx]. At `transform.scale == 1` it is
         * contain-fitted inside the canvas (the same convention as overlay videos), whatever resolution it was decoded at.
         */
        fun computeGraphic(
            transform: Transform,
            graphic: GraphicContent,
            localUs: Long,
            clipDurationUs: Long,
            canvasWidthPx: Int,
            canvasHeightPx: Int,
            frameScale: Float,
            bitmapWidthPx: Int,
            bitmapHeightPx: Int,
            anim: TitleAnimState,
        ): OverlayPlacement {
            if (bitmapWidthPx <= 0 || bitmapHeightPx <= 0 || canvasWidthPx <= 0 || canvasHeightPx <= 0) return HIDDEN
            TextAnimator.evaluate(
                graphic.animationIn,
                graphic.animationOut,
                graphic.animationDurationUs,
                localUs,
                clipDurationUs,
                anim,
            )
            val userScale = finiteOr(transform.scale, 1f).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
            val fit = minOf(canvasWidthPx.toFloat() / bitmapWidthPx, canvasHeightPx.toFloat() / bitmapHeightPx)
            return place(transform, userScale * frameScale * fit, anim)
        }

        /** Shared tail: [pixelScale] is output pixels per bitmap texel before the animation's own scale. */
        private fun place(transform: Transform, pixelScale: Float, anim: TitleAnimState): OverlayPlacement {
            val alpha = finiteOr(transform.opacity, 1f).coerceIn(0f, 1f) * anim.alpha
            if (alpha <= 0f) return HIDDEN
            val scale = pixelScale * anim.scale
            return OverlayPlacement(
                alpha = alpha,
                anchorX = 2f * finiteOr(transform.x, 0f),
                anchorY = -2f * (finiteOr(transform.y, 0f) + anim.slideY),
                scaleX = if (transform.flipHorizontal) -scale else scale,
                scaleY = if (transform.flipVertical) -scale else scale,
                rotationDegreesCcw = -finiteOr(transform.rotationDegrees, 0f),
            )
        }

        private fun finiteOr(value: Float, fallback: Float): Float = if (value.isNaN() || value.isInfinite()) fallback else value
    }
}

internal class PlacedSettings(private val placement: OverlayPlacement) : OverlaySettings {
    private val anchor = GlPair(placement.anchorX, placement.anchorY)
    private val scale = GlPair(placement.scaleX, placement.scaleY)

    override fun getAlphaScale(): Float = placement.alpha

    override fun getBackgroundFrameAnchor(): GlPair<Float, Float> = anchor

    override fun getScale(): GlPair<Float, Float> = scale

    override fun getRotationDegrees(): Float = placement.rotationDegreesCcw
}

/**
 * One title as a Media3 overlay. The glyphs are rasterised lazily, on the GL thread, the first time the clip window is
 * entered and again only when the glyph-relevant text fields or the quarter-octave raster scale change; position, scale,
 * rotation, opacity and the in/out animation are overlay settings recomputed every frame from [LiveParams] or the clip.
 * Outside `[startInTimelineUs, endInTimelineUs)` (composition time) the overlay has zero alpha.
 *
 * Media3 calls getTextureId (-> [getBitmap]) before getOverlaySettings for the same timestamp, and [getBitmap] snapshots
 * the live values so both calls agree. All methods run on the single GL thread.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class TitleOverlay(
    private val clip: Clip,
    private val canvasWidthPx: Int,
    private val canvasHeightPx: Int,
    private val live: LiveParams,
) : BitmapOverlay() {

    private class Rendered(val content: TextContent, val bin: Float, val raster: TitleRaster)

    private val clipDurationUs = clip.durationUs
    private val anim = TitleAnimState()
    private val hiddenSettings = PlacedSettings(OverlayPlacement.HIDDEN)

    private var frameScale = 1f
    private var current: Rendered? = null
    private var retired: Bitmap? = null
    private var placeholder: Bitmap? = null

    private var frameRendered: Rendered? = null
    private var frameContent: TextContent? = null
    private var frameTransform: Transform = clip.transform
    private var frameLocalUs = 0L

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        frameScale = if (canvasHeightPx > 0 && videoSize.height > 0) videoSize.height.toFloat() / canvasHeightPx else 1f
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        // The bitmap replaced during the previous frame has been re-uploaded by now and is no longer referenced.
        retired?.recycle()
        retired = null

        val params = live.params
        val content = params?.text ?: clip.text
        val transform = params?.transform ?: clip.transform
        val localUs = presentationTimeUs - clip.startInTimelineUs
        frameContent = content
        frameTransform = transform
        frameLocalUs = localUs
        frameRendered = null

        if (content == null || canvasWidthPx <= 0 || canvasHeightPx <= 0) return placeholderBitmap()
        val inWindow = localUs >= 0L && localUs < clipDurationUs
        var rendered = current
        if (rendered == null && !inWindow) return placeholderBitmap()

        if (inWindow) {
            val userScale = (if (transform.scale.isNaN()) 1f else transform.scale)
                .coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE)
            val bin = titleRasterBin(userScale * frameScale)
            if (rendered == null || rendered.bin != bin || !rendered.content.sameGlyphsAs(content)) {
                val fresh = try {
                    rasterise(content, bin)
                } catch (e: RuntimeException) {
                    throw VideoFrameProcessingException(e, presentationTimeUs)
                }
                retired = rendered?.raster?.bitmap
                current = fresh
                rendered = fresh
            }
        }
        frameRendered = rendered
        return checkNotNull(rendered).raster.bitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val rendered = frameRendered ?: return hiddenSettings
        val content = frameContent ?: return hiddenSettings
        val placement = OverlayPlacement.compute(
            transform = frameTransform,
            content = content,
            localUs = frameLocalUs,
            clipDurationUs = clipDurationUs,
            canvasHeightPx = canvasHeightPx,
            frameScale = frameScale,
            rasterPixelsPerRefUnit = rendered.raster.pixelsPerRefUnit,
            anim = anim,
        )
        return if (placement.alpha <= 0f) hiddenSettings else PlacedSettings(placement)
    }

    override fun release() {
        super.release()
        current?.raster?.bitmap?.recycle()
        current = null
        retired?.recycle()
        retired = null
        placeholder?.recycle()
        placeholder = null
        frameRendered = null
    }

    private fun rasterise(content: TextContent, bin: Float): Rendered {
        val layout = TextLayoutEngine.layout(content, canvasWidthPx, canvasHeightPx)
        val raster = TextLayoutEngine.rasterise(layout, bin * canvasHeightPx / TITLE_REF_HEIGHT)
        return Rendered(content, bin, raster)
    }

    private fun placeholderBitmap(): Bitmap {
        val existing = placeholder
        if (existing != null) return existing
        return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { placeholder = it }
    }
}
