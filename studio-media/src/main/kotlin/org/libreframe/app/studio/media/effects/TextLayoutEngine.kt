package org.libreframe.app.studio.media.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.libreframe.app.studio.domain.model.TextAlignment
import org.libreframe.app.studio.domain.model.TextContent

/** Titles are laid out in a reference space that is always this tall, whatever the canvas size. */
internal const val TITLE_REF_HEIGHT = 1000f

/** The fields that change the rendered glyph pixels; animation settings are deliberately excluded. */
internal fun TextContent.sameGlyphsAs(other: TextContent): Boolean =
    this === other ||
        (text == other.text &&
            font == other.font &&
            sizeFraction.toBits() == other.sizeFraction.toBits() &&
            colorArgb == other.colorArgb &&
            bold == other.bold &&
            italic == other.italic &&
            alignment == other.alignment &&
            strokeWidthFraction.toBits() == other.strokeWidthFraction.toBits() &&
            strokeColorArgb == other.strokeColorArgb &&
            shadow == other.shadow &&
            shadowColorArgb == other.shadowColorArgb &&
            backgroundColorArgb == other.backgroundColorArgb)

/** The fields that change the title box size, with everything else reset, for use as a measurement cache key. */
internal fun TextContent.layoutKey(): TextContent = TextContent(
    text = text,
    font = font,
    sizeFraction = sizeFraction,
    bold = bold,
    italic = italic,
    alignment = alignment,
    backgroundColorArgb = if ((backgroundColorArgb ushr 24) != 0) BACKGROUND_PRESENT else 0,
)

private const val BACKGROUND_PRESENT = 0xFF000000.toInt()

/**
 * One laid-out title in reference units. [boxWidth] x [boxHeight] is the text block plus background padding (what the
 * editor handles hug); the raster adds [margin] on every side for outline, shadow and glyph overhang.
 * Not thread-safe: it owns a mutable [paint], so each rasterisation builds its own.
 */
internal class TitleLayout(
    val content: TextContent,
    val staticLayout: StaticLayout,
    val paint: TextPaint,
    val fontPx: Float,
    val padX: Float,
    val padY: Float,
    val cornerRadius: Float,
    val strokeOutside: Float,
    val margin: Float,
    val boxWidth: Float,
    val boxHeight: Float,
) {
    val hasBackground: Boolean get() = (content.backgroundColorArgb ushr 24) != 0
    val rasterRefWidth: Float get() = boxWidth + 2f * margin
    val rasterRefHeight: Float get() = boxHeight + 2f * margin
}

/** A non-premultiplied title bitmap and how many of its pixels span one reference unit. Its centre is the box centre. */
internal class TitleRaster(val bitmap: Bitmap, val pixelsPerRefUnit: Float)

/**
 * The single title layout path: [TextLayoutMetrics.measure] and the overlay rasteriser both go through [layout], so the
 * editor's handles and the exported glyphs cannot disagree. Everything is computed in a reference space
 * [TITLE_REF_HEIGHT] tall and as wide as the canvas aspect ratio requires; [rasterise] scales that to pixels.
 * Platform fallback fonts are used for glyphs the chosen family lacks; missing glyphs are not reported.
 */
internal object TextLayoutEngine {
    const val WRAP_FRACTION = 0.9f
    const val MAX_TEXT_CHARS = 4_000
    const val MAX_RASTER_SIDE = 4096
    const val MAX_RASTER_PIXELS = 4_000_000

    private const val MIN_FONT_PX = 1f
    private const val MAX_FONT_PX = TITLE_REF_HEIGHT
    private const val DEFAULT_FONT_PX = 70f
    private const val BACKGROUND_PAD_X = 0.35f
    private const val BACKGROUND_PAD_Y = 0.18f
    private const val BACKGROUND_CORNER = 0.25f
    private const val OVERHANG_MARGIN = 0.1f
    private const val SHADOW_RADIUS = 0.06f
    private const val SHADOW_OFFSET = 0.05f
    private const val MIN_PIXELS_PER_REF_UNIT = 0.01f
    private const val MAX_PIXELS_PER_REF_UNIT = 64f

    fun layout(content: TextContent, canvasWidthPx: Int, canvasHeightPx: Int): TitleLayout {
        require(canvasWidthPx > 0 && canvasHeightPx > 0) { "canvas must be positive: $canvasWidthPx x $canvasHeightPx" }
        val referenceWidth = TITLE_REF_HEIGHT * canvasWidthPx / canvasHeightPx
        val wrapWidth = floor(WRAP_FRACTION * referenceWidth).toInt().coerceAtLeast(1)
        val fontPx = fontPx(content)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.isLinearText = true
        paint.textSize = fontPx
        paint.typeface = Typeface.create(content.font.family, typefaceStyle(content))
        paint.color = content.colorArgb

        val text = if (content.text.length > MAX_TEXT_CHARS) content.text.substring(0, MAX_TEXT_CHARS) else content.text
        var staticLayout = build(text, paint, wrapWidth, content.alignment)

        // Hug the widest line, then lay out again at that width so alignment is relative to the real text block.
        // Greedy SIMPLE breaking picks the same breaks at the tighter width, because every line already fits in it.
        var widest = 0f
        for (line in 0 until staticLayout.lineCount) widest = max(widest, staticLayout.getLineMax(line))
        val tightWidth = ceil(max(widest, 0.5f * fontPx)).toInt()
        if (tightWidth < wrapWidth) staticLayout = build(text, paint, tightWidth, content.alignment)
        val textWidth = max(staticLayout.width, tightWidth).toFloat()
        val textHeight = staticLayout.height.toFloat()

        val hasBackground = (content.backgroundColorArgb ushr 24) != 0
        val padX = if (hasBackground) BACKGROUND_PAD_X * fontPx else 0f
        val padY = if (hasBackground) BACKGROUND_PAD_Y * fontPx else 0f
        val strokeOutside = sanitise(content.strokeWidthFraction * TITLE_REF_HEIGHT).coerceIn(0f, fontPx)
        val shadowBleed = if (content.shadow) SHADOW_OFFSET * fontPx + 2f * SHADOW_RADIUS * fontPx + 2f else 0f
        val margin = ceil(max(OVERHANG_MARGIN * fontPx, max(strokeOutside, shadowBleed))) + 1f

        return TitleLayout(
            content = content,
            staticLayout = staticLayout,
            paint = paint,
            fontPx = fontPx,
            padX = padX,
            padY = padY,
            cornerRadius = BACKGROUND_CORNER * fontPx,
            strokeOutside = strokeOutside,
            margin = margin,
            boxWidth = textWidth + 2f * padX,
            boxHeight = textHeight + 2f * padY,
        )
    }

    /**
     * Draws [layout] into a new bitmap at about [pixelsPerRefUnit] pixels per reference unit, reduced when needed to stay
     * within [MAX_RASTER_SIDE] per side and [MAX_RASTER_PIXELS] in total. The returned scale is the one actually used.
     */
    fun rasterise(layout: TitleLayout, pixelsPerRefUnit: Float): TitleRaster {
        val refWidth = layout.rasterRefWidth
        val refHeight = layout.rasterRefHeight
        var k = sanitise(pixelsPerRefUnit).coerceIn(MIN_PIXELS_PER_REF_UNIT, MAX_PIXELS_PER_REF_UNIT)
        var width = ceil(refWidth * k)
        var height = ceil(refHeight * k)
        val shrink = min(
            min(MAX_RASTER_SIDE / width, MAX_RASTER_SIDE / height),
            sqrt(MAX_RASTER_PIXELS / (width * height)),
        )
        if (shrink < 1f) {
            k *= shrink * 0.999f
            width = ceil(refWidth * k)
            height = ceil(refHeight * k)
        }
        val widthPx = width.toInt().coerceIn(1, MAX_RASTER_SIDE)
        val heightPx = height.toInt().coerceIn(1, MAX_RASTER_SIDE)

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(k, k)
        // Centre the box in the whole-pixel bitmap so the bitmap centre is the box centre (rotation and anchors rely on it).
        canvas.translate((widthPx / k - refWidth) / 2f, (heightPx / k - refHeight) / 2f)
        draw(canvas, layout)
        return TitleRaster(StraightAlpha.fromPremultiplied(bitmap), k)
    }

    private fun draw(canvas: Canvas, layout: TitleLayout) {
        val content = layout.content
        if (layout.hasBackground) {
            val background = Paint(Paint.ANTI_ALIAS_FLAG)
            background.color = content.backgroundColorArgb
            canvas.drawRoundRect(
                layout.margin,
                layout.margin,
                layout.margin + layout.boxWidth,
                layout.margin + layout.boxHeight,
                layout.cornerRadius,
                layout.cornerRadius,
                background,
            )
        }

        val paint = layout.paint
        canvas.save()
        canvas.translate(layout.margin + layout.padX, layout.margin + layout.padY)
        var shadowPending = content.shadow
        if (layout.strokeOutside > 0f) {
            // The fill pass covers the inner half of the stroke, so the visible outline is strokeOutside thick.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * layout.strokeOutside
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = content.strokeColorArgb
            if (shadowPending) {
                applyShadow(paint, layout)
                shadowPending = false
            }
            layout.staticLayout.draw(canvas)
            paint.clearShadowLayer()
        }
        paint.style = Paint.Style.FILL
        paint.color = content.colorArgb
        if (shadowPending) applyShadow(paint, layout)
        layout.staticLayout.draw(canvas)
        paint.clearShadowLayer()
        canvas.restore()
    }

    private fun applyShadow(paint: TextPaint, layout: TitleLayout) {
        val offset = SHADOW_OFFSET * layout.fontPx
        paint.setShadowLayer(SHADOW_RADIUS * layout.fontPx, offset, offset, layout.content.shadowColorArgb)
    }

    private fun build(text: CharSequence, paint: TextPaint, width: Int, alignment: TextAlignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(
                when (alignment) {
                    TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
                    TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
                },
            )
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .build()

    private fun typefaceStyle(content: TextContent): Int = when {
        content.bold && content.italic -> Typeface.BOLD_ITALIC
        content.bold -> Typeface.BOLD
        content.italic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }

    private fun fontPx(content: TextContent): Float {
        val px = content.sizeFraction * TITLE_REF_HEIGHT
        return if (px.isNaN()) DEFAULT_FONT_PX else px.coerceIn(MIN_FONT_PX, MAX_FONT_PX)
    }

    private fun sanitise(value: Float): Float = if (value.isNaN() || abs(value) == Float.POSITIVE_INFINITY) 0f else value
}
