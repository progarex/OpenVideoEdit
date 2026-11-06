package org.libreframe.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.OpenableColumns
import android.system.Os
import java.io.Closeable
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.security.MessageDigest

internal data class GraphicProbeResult(
    val uri: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val encodedBytes: Long,
    val sha256: String,
)

internal class GraphicAssetProbe(private val context: Context) {
    /** Caller owns the already-journaled durable SAF grant and the separate rights confirmation. */
    fun probe(uri: Uri, isCancelled: () -> Boolean = { false }): GraphicProbeResult {
        check(Looper.myLooper() != Looper.getMainLooper()) { "PNG probing requires a worker thread." }
        require(uri.scheme == "content") { "PNG import requires an authorized SAF content URI." }
        checkExportCancellation(isCancelled)
        if (!MediaAccess(context).hasReadGrant(uri)) throw SecurityException("PNG_GRANT: Durable read access is missing/revoked; relink explicitly.")
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }?.takeIf { it.isNotBlank() && it.length <= 1024 }
            ?: throw IllegalArgumentException("PNG_NAME: Provider did not return a bounded display name.")
        return context.contentResolver.openFileDescriptor(uri, "r")
            .useSequenceResource(SequenceRenderSession.currentTrace(), "originalDescriptor") { descriptor ->
                val fd = requireNotNull(descriptor) { "PNG_UNREADABLE: Graphic is unavailable; its graph/grant must be retained." }.fileDescriptor
                val bytes = readGraphicBytes(fd, isCancelled)
                val header = GraphicPngParser.inspect(bytes, isCancelled)
                decodeGraphicBitmap(bytes, header, isCancelled).use { }
                GraphicProbeResult(uri.toString(), name, header.width, header.height, bytes.size.toLong(), renderHash(bytes))
                    .also { require(it.sha256 == renderFileDigest(fd, bytes.size.toLong(), isCancelled)) { "PNG_CHANGED: Graphic changed during import review." } }
            }
    }
}

internal class GraphicBitmap(val bitmap: Bitmap) : Closeable {
    private var closed = false
    @Synchronized override fun close() {
        if (!closed) {
            val count = bitmap.width.toLong() * bitmap.height
            bitmap.recycle()
            GraphicRasterBudget.releaseBitmap(count)
            closed = true
        }
    }
}

internal fun readGraphicBytes(fd: FileDescriptor, isCancelled: () -> Boolean): ByteArray {
    val size = Os.fstat(fd).st_size
    require(size in 1..GraphicLimits.ENCODED_BYTES) { "PNG_ENCODED_CAP: PNG must be seekable and at most 4 MiB." }
    val bytes = ByteArray(size.toInt())
    var offset = 0
    while (offset < bytes.size) {
        checkExportCancellation(isCancelled)
        val count = Os.pread(fd, bytes, offset, minOf(65536, bytes.size - offset), offset.toLong())
        require(count > 0) { "PNG_UNREADABLE: Graphic ended before its declared byte count." }
        offset += count
    }
    require(Os.fstat(fd).st_size == size) { "PNG_CHANGED: PNG byte count changed." }
    return bytes
}

internal fun decodeGraphicBitmap(bytes: ByteArray, header: GraphicPngHeader, isCancelled: () -> Boolean): GraphicBitmap {
    checkExportCancellation(isCancelled)
    val options = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        inScaled = false
        inPremultiplied = true
    }
    GraphicRasterBudget.acquireBitmap(header.width.toLong() * header.height)
    var bitmap: Bitmap? = null
    try {
        bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) {
            "PNG_DECODE: Static RGB/RGBA PNG pixels could not be decoded; no transparent fallback."
        }
        require(bitmap.width == header.width && bitmap.height == header.height &&
            bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.colorSpace?.isSrgb == true &&
            bitmap.allocationByteCount.toLong() <= GraphicLimits.PIXELS * 4 &&
            (!bitmap.hasAlpha() || bitmap.isPremultiplied)) {
            "PNG_DECODE_PROFILE: Decoder pixels differ from the bounded premultiplied 8-bit sRGB profile."
        }
        checkExportCancellation(isCancelled)
        return GraphicBitmap(bitmap)
    } catch (error: Throwable) {
        bitmap?.recycle()
        GraphicRasterBudget.releaseBitmap(header.width.toLong() * header.height)
        throw error
    }
}

internal class GraphicRaster(private val owner: GraphicBitmap, val proof: GraphicRenderProof) : Closeable {
    val bitmap: Bitmap get() = owner.bitmap
    override fun close() { owner.close() }
}

internal fun verifiedGraphicRaster(
    fd: FileDescriptor, asset: GraphicAsset, expected: GraphicRenderProof? = null,
    isCancelled: () -> Boolean = { false },
): GraphicRaster {
    val bytes = readGraphicBytes(fd, isCancelled)
    val header = GraphicPngParser.inspect(bytes, isCancelled)
    require(header.width == asset.width && header.height == asset.height && bytes.size.toLong() == asset.encodedBytes &&
        renderHash(bytes) == asset.sha256 && asset.rightsConfirmed) {
        "PNG_CHANGED: Graphic bytes/dimensions differ from the accepted asset; review/relink explicitly."
    }
    val raster = decodeGraphicBitmap(bytes, header, isCancelled)
    try {
        // Hash uploaded premultiplied storage, not getPixels' unpremultiplied round-trip.
        val storage = ByteBuffer.allocate(bitmapStorageBytes(raster.bitmap))
        raster.bitmap.copyPixelsToBuffer(storage)
        val pixels = MessageDigest.getInstance("SHA-256").digest(storage.array())
        val proof = GraphicRenderProof(asset.id, asset.sha256, renderHex(pixels), header.width, header.height,
            header.colorProfile, Build.VERSION.SDK_INT, Build.FINGERPRINT, raster.bitmap.rowBytes)
        require(expected == null || proof == expected) {
            "PNG_PIXEL_PROOF_CHANGED: Native decoded pixels/profile/device changed after review; no fallback."
        }
        require(renderFileDigest(fd, bytes.size.toLong(), isCancelled) == asset.sha256) { "PNG_CHANGED: Graphic changed during native review." }
        return GraphicRaster(raster, proof)
    } catch (error: Throwable) { raster.close(); throw error }
}

private fun bitmapStorageBytes(bitmap: Bitmap): Int = (bitmap.rowBytes.toLong() * bitmap.height).also {
    require(it in 1..GraphicLimits.PIXELS * 4) { "PNG_RASTER_CAP: Native row allocation exceeds the decoded-pixel budget." }
}.toInt()
