package org.libreframe.app.studio.media.effects

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.media.CortoStickerAssets

/** A picked image Corto refuses to use; [message] is plain language for the user. */
internal class GraphicRejected(message: String) : IOException(message)

/** Header facts of an imported image, read without decoding its pixels. */
internal data class ImageHeader(
    val rawWidth: Int,
    val rawHeight: Int,
    /** EXIF orientation (1..8); 1 when absent or unreadable. */
    val orientation: Int,
    val sizeBytes: Long,
    val displayName: String,
) {
    private val swapsSides: Boolean get() = orientation in EXIF_TRANSPOSE..EXIF_ROTATE_270

    /** Displayed size, after the EXIF orientation is applied. */
    val width: Int get() = if (swapsSides) rawHeight else rawWidth
    val height: Int get() = if (swapsSides) rawWidth else rawHeight

    companion object {
        const val EXIF_NORMAL = 1
        const val EXIF_TRANSPOSE = 5
        const val EXIF_ROTATE_270 = 8
    }
}

/** The import limits and the decode-size arithmetic, kept pure so they can be checked on the JVM. */
internal object GraphicLimits {
    /** Longest side a sticker/picture is decoded at; bounds GPU and heap use per graphic to 16 MB. */
    const val MAX_DECODE_SIDE_PX = 2048

    private const val MIN_DECODE_SIDE_PX = 64

    /** Null when the image may be decoded, otherwise the plain-language reason it is refused. */
    fun refusal(rawWidth: Int, rawHeight: Int, sizeBytes: Long): String? = when {
        rawWidth <= 0 || rawHeight <= 0 -> "Couldn't read this image."
        sizeBytes > StudioLimits.MAX_GRAPHIC_FILE_BYTES ->
            "This image is larger than ${StudioLimits.MAX_GRAPHIC_FILE_BYTES / (1024 * 1024)} MB."
        max(rawWidth, rawHeight) > StudioLimits.MAX_GRAPHIC_SIDE_PX ->
            "This image is wider or taller than ${StudioLimits.MAX_GRAPHIC_SIDE_PX} pixels."
        rawWidth.toLong() * rawHeight.toLong() > StudioLimits.MAX_GRAPHIC_PIXELS ->
            "This image has too many pixels (over ${StudioLimits.MAX_GRAPHIC_PIXELS / 1_000_000} megapixels)."
        else -> null
    }

    /** Longest decoded side for a canvas: the canvas' own longest side, capped at [MAX_DECODE_SIDE_PX]. */
    fun decodeSide(canvasWidthPx: Int, canvasHeightPx: Int): Int =
        min(MAX_DECODE_SIDE_PX, max(canvasWidthPx, canvasHeightPx)).coerceAtLeast(MIN_DECODE_SIDE_PX)

    /** Smallest power-of-two subsampling that brings the longest side down to [maxSidePx] or below. */
    fun sampleSize(rawWidth: Int, rawHeight: Int, maxSidePx: Int): Int {
        val longest = max(rawWidth, rawHeight)
        val target = maxSidePx.coerceAtLeast(1)
        var sample = 1
        while (longest / sample > target && sample < MAX_SAMPLE) sample *= 2
        return sample
    }

    private const val MAX_SAMPLE = 1 shl 14
}

/** Decodes one graphic to an ARGB_8888 bitmap with STRAIGHT alpha (see [StraightAlpha]); throws when it can't. */
internal fun interface GraphicBitmapLoader {
    fun load(graphic: GraphicContent, maxSidePx: Int): Bitmap
}

/**
 * Reads bundled Corto stickers (assets) and imported images (content/file URIs). Imported files are checked against the
 * limits in [StudioLimits] from their header before any pixel memory is allocated, decoded with power-of-two
 * subsampling, converted to sRGB, EXIF-oriented and converted to straight alpha. Blocking; call off the main thread.
 */
internal class GraphicImages(context: Context) : GraphicBitmapLoader {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver get() = appContext.contentResolver

    fun header(uriString: String): ImageHeader {
        val uri = Uri.parse(uriString)
        val sizeBytes = sizeOf(uri)
        if (sizeBytes > StudioLimits.MAX_GRAPHIC_FILE_BYTES) {
            throw GraphicRejected(checkNotNull(GraphicLimits.refusal(1, 1, sizeBytes)))
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        GraphicLimits.refusal(bounds.outWidth, bounds.outHeight, sizeBytes)?.let { throw GraphicRejected(it) }
        return ImageHeader(bounds.outWidth, bounds.outHeight, orientationOf(uri), sizeBytes, displayNameOf(uri))
    }

    override fun load(graphic: GraphicContent, maxSidePx: Int): Bitmap {
        val stickerId = graphic.stickerId
        if (stickerId != null) {
            val bitmap = appContext.assets.open(CortoStickerAssets.path(stickerId)).use { stream ->
                BitmapFactory.decodeStream(stream, null, straightOptions(1))
            } ?: throw IOException("Sticker $stickerId could not be decoded")
            return finishStraight(bitmap)
        }
        val uriString = graphic.uri ?: throw GraphicRejected("This sticker has no image.")
        // Re-checked on every decode: the file behind the URI may have changed since it was picked.
        val header = header(uriString)
        val sample = GraphicLimits.sampleSize(header.rawWidth, header.rawHeight, maxSidePx)
        val oriented = header.orientation != ImageHeader.EXIF_NORMAL
        val options = if (oriented) premultipliedOptions(sample) else straightOptions(sample)
        val decoded = open(Uri.parse(uriString)).use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw GraphicRejected("Couldn't read this image.")
        if (!oriented) return finishStraight(decoded)
        val turned = orient(decoded, header.orientation)
        // Canvas can only rotate premultiplied bitmaps, so this rarer path converts after turning.
        return if (turned.hasAlpha()) StraightAlpha.fromPremultiplied(turned) else turned
    }

    private fun finishStraight(bitmap: Bitmap): Bitmap {
        if (bitmap.hasAlpha()) StraightAlpha.dilateInPlace(bitmap)
        return bitmap
    }

    private fun straightOptions(sample: Int) = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        inScaled = false
        inPremultiplied = false
        inMutable = true
    }

    private fun premultipliedOptions(sample: Int) = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        inScaled = false
    }

    private fun open(uri: Uri): InputStream {
        val stream = resolver.openInputStream(uri) ?: throw IOException("No stream for $uri")
        return BoundedInputStream(stream, StudioLimits.MAX_GRAPHIC_FILE_BYTES)
    }

    private fun sizeOf(uri: Uri): Long {
        val fromDescriptor = try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: UNKNOWN
        } catch (e: SecurityException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            UNKNOWN
        }
        if (fromDescriptor >= 0L) return fromDescriptor
        val fromQuery = queryLong(uri, OpenableColumns.SIZE)
        if (fromQuery >= 0L) return fromQuery
        // Unknown length: count it, but never read past the limit.
        resolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(COUNT_BUFFER)
            var total = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) return total
                total += n
                if (total > StudioLimits.MAX_GRAPHIC_FILE_BYTES) return total
            }
        }
        throw IOException("No stream for $uri")
    }

    private fun orientationOf(uri: Uri): Int = try {
        open(uri).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .takeIf { it in ImageHeader.EXIF_NORMAL..ImageHeader.EXIF_ROTATE_270 } ?: ImageHeader.EXIF_NORMAL
    } catch (e: Exception) {
        ImageHeader.EXIF_NORMAL
    }

    private fun displayNameOf(uri: Uri): String {
        val fromQuery = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        } catch (e: RuntimeException) {
            null
        }
        return fromQuery?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
    }

    private fun queryLong(uri: Uri, column: String): Long = try {
        resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else UNKNOWN
        } ?: UNKNOWN
    } catch (e: RuntimeException) {
        UNKNOWN
    }

    private fun orient(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return source
        }
        val turned = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (turned !== source) source.recycle()
        return turned
    }

    private companion object {
        const val UNKNOWN = -1L
        const val COUNT_BUFFER = 64 * 1024
    }
}

/** Fails instead of reading more than [limit] bytes, so a file that grew after its check can't exhaust memory. */
private class BoundedInputStream(source: InputStream, private val limit: Long) : FilterInputStream(source) {
    private var count = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) count(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) count(n.toLong())
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) count(skipped)
        return skipped
    }

    override fun markSupported(): Boolean = false

    private fun count(n: Long) {
        count += n
        if (count > limit) throw GraphicRejected(checkNotNull(GraphicLimits.refusal(1, 1, count)))
    }
}
