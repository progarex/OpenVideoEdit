package org.libreframe.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.icu.text.BreakIterator
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.Closeable
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class TitleLayoutException(val diagnostics: List<String>) :
    IllegalArgumentException(diagnostics.joinToString("\n"))

internal class TitleRaster(
    val bitmap: Bitmap,
    val proof: TitleRenderProof,
    val warnings: List<String>,
) : Closeable {
    override fun close() { bitmap.recycle() }
}

internal object StaticTitleLayout {
    const val MAX_BITMAP_BYTES = 4 * 1024 * 1024
    const val MAX_SCRATCH_BYTES = 8 * 1024 * 1024
    const val MAX_LAYOUT_PASSES = 4

    fun rasterize(title: StaticTitle, canvas: CanvasVisual, isCancelled: () -> Boolean = { false }): TitleRaster {
        checkExportCancellation(isCancelled)
        fun refuse(message: String): Nothing = throw TitleLayoutException(listOf(message))
        if (title.text.isBlank()) refuse("TITLE_EMPTY: Enter visible manual title text; the original text was not changed.")
        val w = canvas.aspect.width
        val h = canvas.aspect.height
        val left = (title.box.left * w).roundToInt()
        val top = (title.box.top * h).roundToInt()
        val boxWidth = (title.box.width * w).roundToInt()
        val boxHeight = (title.box.height * h).roundToInt()
        if (boxWidth <= 0 || boxHeight <= 0 || left + boxWidth > w || top + boxHeight > h)
            refuse("TITLE_BOX: Rounded title box must have positive dimensions inside the canvas.")
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create("sans-serif", if (title.bold) Typeface.BOLD else Typeface.NORMAL)
            textSize = (title.fontSize * h).toFloat()
            color = Color.rgb(title.rgb shr 16 and 255, title.rgb shr 8 and 255, title.rgb and 255)
            textLocale = Locale.ROOT
        }
        val glyphErrors = glyphDiagnostics(title.text, paint)
        if (glyphErrors.isNotEmpty()) throw TitleLayoutException(glyphErrors)
        fun buildLayout(width: Int): StaticLayout {
            if (width <= 0) refuse("TITLE_OVERFLOW: Glyph bearings leave no positive layout width inside the unchanged title box.")
            val result = StaticLayout.Builder.obtain(title.text, 0, title.text.length, paint, width)
                .setAlignment(when (title.alignment) {
                    TitleAlignment.START -> Layout.Alignment.ALIGN_NORMAL
                    TitleAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TitleAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
                })
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setIncludePad(true).setUseLineSpacingFromFallbacks(true)
                .setLineSpacing(0f, 1f).setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()
            if (result.height > boxHeight || (0 until result.lineCount).any {
                    result.getLineWidth(it) > width + .01f
                }) refuse("TITLE_OVERFLOW: Text does not fit the declared title box. No text was shortened or ellipsized.")
            return result
        }
        var layout = buildLayout(boxWidth)
        val padding = ceil(paint.textSize.toDouble()).toInt().coerceAtLeast(8)
        val scratchWidth = w + padding * 2
        val scratchHeight = h + padding * 2
        if (w.toLong() * h * 4 > MAX_BITMAP_BYTES ||
            scratchWidth.toLong() * scratchHeight * 4 > MAX_SCRATCH_BYTES)
            refuse("TITLE_RESOURCE_LIMIT: Title bitmap or padded overflow inspection exceeds its explicit byte cap.")
        checkExportCancellation(isCancelled)
        val scratch = Bitmap.createBitmap(scratchWidth, scratchHeight, Bitmap.Config.ARGB_8888)
        var bitmap: Bitmap? = null
        try {
            val row = IntArray(scratchWidth)
            var bearingLeft = 0
            var bearingRight = 0
            var acceptedInk: IntArray? = null
            for (pass in 0 until MAX_LAYOUT_PASSES) {
                checkExportCancellation(isCancelled)
                if (pass > 0) layout = buildLayout(boxWidth - bearingLeft - bearingRight)
                scratch.eraseColor(Color.TRANSPARENT)
                Canvas(scratch).apply {
                    translate((padding + left + bearingLeft).toFloat(), (padding + top).toFloat())
                    layout.draw(this)
                }
                var x0 = scratchWidth; var y0 = scratchHeight; var x1 = -1; var y1 = -1
                for (y in 0 until scratchHeight) {
                    checkExportCancellation(isCancelled)
                    scratch.getPixels(row, 0, scratchWidth, 0, y, scratchWidth, 1)
                    for (x in row.indices) if (row[x] ushr 24 != 0) {
                        x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
                    }
                }
                if (x1 < x0) refuse("TITLE_EMPTY_INK: The shaped title has no visible glyph pixels.")
                if (x0 == 0 || y0 == 0 || x1 == scratchWidth - 1 || y1 == scratchHeight - 1)
                    refuse("TITLE_RESOURCE_LIMIT: Glyph ink reaches the bounded padded inspection boundary; complete ink bounds cannot be verified.")
                x0 -= padding; x1 = x1 + 1 - padding; y0 -= padding; y1 = y1 + 1 - padding
                fun inkOverflow(reason: String): Nothing =
                    refuse("TITLE_INK_OVERFLOW: $reason Ink [$x0,$y0,$x1,$y1), " +
                        "box [$left,$top,${left + boxWidth},${top + boxHeight}), canvas [0,0,$w,$h). " +
                        "Alignment=${title.alignment}, textSizePx=${paint.textSize}, " +
                        "layout=${layout.width}×${layout.height}, lines=${layout.lineCount}, " +
                        "bearing padding=$bearingLeft/$bearingRight. Nothing was clipped, resized or replaced.")
                if (y0 < top || y1 > top + boxHeight || y0 < 0 || y1 > h)
                    inkOverflow("Shaped glyph ink exceeds vertical title/canvas bounds.")
                if (x0 >= left && x1 <= left + boxWidth && x0 >= 0 && x1 <= w) {
                    acceptedInk = intArrayOf(x0, y0, x1, y1)
                    break
                }
                if (pass == MAX_LAYOUT_PASSES - 1) inkOverflow("Measured bearing padding did not converge within $MAX_LAYOUT_PASSES bounded layouts.")
                // StaticLayout aligns advances, not glyph bearings. Reserve measured overhang;
                // reflow at the same text size, then inspect every ink pixel again.
                bearingLeft = Math.addExact(bearingLeft, maxOf(0, left - x0))
                bearingRight = Math.addExact(bearingRight, maxOf(0, x1 - left - boxWidth))
            }
            val (x0, y0, x1, y1) = requireNotNull(acceptedInk)
            checkExportCancellation(isCancelled)
            bitmap = Bitmap.createBitmap(scratch, padding, padding, w, h)
            val layoutFields = mutableListOf<Any>(
                TITLE_RENDER_PROFILE, left, top, boxWidth, boxHeight, bearingLeft, bearingRight,
                paint.textSize, layout.width, layout.height, layout.lineCount,
            )
            repeat(layout.lineCount) {
                layoutFields.addAll(listOf(layout.getLineStart(it), layout.getLineEnd(it), layout.getLineLeft(it),
                    layout.getLineRight(it), layout.getLineBaseline(it), layout.getLineAscent(it), layout.getLineDescent(it)))
            }
            val proof = TitleRenderProof(TITLE_RENDER_PROFILE, titleFingerprint(title), w, h, Build.VERSION.SDK_INT,
                Build.FINGERPRINT, "sans-serif:${if (title.bold) "BOLD" else "NORMAL"}:root:FIRSTSTRONG_LTR",
                "UNKNOWN", titleFieldHash(layoutFields), rasterHash(bitmap, isCancelled), layout.lineCount, x0, y0, x1, y1,
                bearingLeft, bearingRight)
            val warnings = if (x0 < .05 * w || y0 < .05 * h || x1 > .95 * w || y1 > .95 * h)
                listOf("TITLE_SAFE_AREA_WARNING: Title ink lies outside the 5% guide; the guide does not crop output.")
            else emptyList()
            return TitleRaster(bitmap, proof, warnings)
        } catch (error: Throwable) {
            bitmap?.recycle()
            throw error
        } finally { scratch.recycle() }
    }

    private fun glyphDiagnostics(text: String, paint: TextPaint): List<String> {
        val errors = mutableListOf<String>()
        val unverifiedMarks = mutableSetOf<Int>()
        var offset = 0
        while (offset < text.length) {
            val cp = Character.codePointAt(text, offset)
            val count = Character.charCount(cp)
            val kind = Character.getType(cp)
            if (cp in 0xd800..0xdfff) errors += "TITLE_INVALID_UNICODE: Unpaired surrogate at UTF-16 offset $offset; text preserved."
            else if (!Character.isWhitespace(cp) && kind != Character.FORMAT.toInt() &&
                kind != Character.CONTROL.toInt() && !variation(cp) &&
                !paint.hasGlyph(text.substring(offset, offset + count))) {
                if (kind in setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
                        Character.ENCLOSING_MARK.toInt())) unverifiedMarks += offset
                else errors += "TITLE_MISSING_GLYPH: U+${cp.toString(16).uppercase(Locale.ROOT)} at UTF-16 offset $offset; text preserved."
            }
            offset += count
            if (errors.size == 16) return errors
        }
        if (errors.isNotEmpty()) return errors
        // A failed ligature query is not evidence that an ordinary combining sequence is missing.
        val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(text)
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            val cluster = text.substring(start, end)
            val cps = cluster.codePoints().toArray()
            if ((cps.any { variation(it) } || cps.contains(0x200d) ||
                    cps.count { it in 0x1f1e6..0x1f1ff } == 2 ||
                    unverifiedMarks.any { it in start until end }) && !paint.hasGlyph(cluster)) {
                errors += "TITLE_UNVERIFIED_CLUSTER: Combining/emoji/variation shaping at UTF-16 [$start,$end) cannot be verified; text preserved."
            }
            if (errors.size == 16) break
            start = end; end = iterator.next()
        }
        return errors
    }

    private fun variation(cp: Int): Boolean = cp in 0xfe00..0xfe0f || cp in 0xe0100..0xe01ef

    private fun rasterHash(bitmap: Bitmap, isCancelled: () -> Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val row = IntArray(bitmap.width)
        val bytes = ByteArray(bitmap.width * 4)
        repeat(bitmap.height) { y ->
            checkExportCancellation(isCancelled)
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            row.forEachIndexed { x, argb ->
                bytes[x * 4] = (argb ushr 24).toByte()
                bytes[x * 4 + 1] = (argb ushr 16).toByte()
                bytes[x * 4 + 2] = (argb ushr 8).toByte()
                bytes[x * 4 + 3] = argb.toByte()
            }
            digest.update(bytes)
        }
        return renderHex(digest.digest())
    }
}
