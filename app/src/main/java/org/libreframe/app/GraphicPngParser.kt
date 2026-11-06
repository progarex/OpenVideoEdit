package org.libreframe.app

import java.util.zip.CRC32

internal object GraphicLimits {
    const val ASSETS = 3
    const val ENCODED_BYTES = 4L * 1024 * 1024
    const val DIMENSION = 1024
    const val PIXELS = 1024L * 1024
    const val TOTAL_PIXELS = ASSETS * PIXELS
}

internal data class GraphicPngHeader(
    val width: Int,
    val height: Int,
    val colorType: Int,
    val colorProfile: String,
)

/** Validates the complete bounded envelope before any native raster allocation. */
internal object GraphicPngParser {
    private val signature = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
    private val srgbChromaticities = listOf(31270L, 32900L, 64000L, 33000L, 30000L, 60000L, 15000L, 6000L)

    fun inspect(bytes: ByteArray, isCancelled: () -> Boolean = { false }): GraphicPngHeader {
        require(bytes.size.toLong() in 1..GraphicLimits.ENCODED_BYTES) { "PNG_ENCODED_CAP: PNG must be at most 4 MiB." }
        require(bytes.size >= 45 && signature.indices.all { bytes[it] == signature[it] }) {
            "PNG_SIGNATURE: Only a static PNG is supported; JPEG/GIF/SVG are not accepted."
        }
        fun uint(at: Int): Long = (0..3).fold(0L) { value, i -> (value shl 8) or (bytes[at + i].toLong() and 255) }
        var at = 8
        var width = 0
        var height = 0
        var colorType = 0
        var chunks = 0
        var data = false
        var dataClosed = false
        var ended = false
        var srgb = false
        val singleton = mutableSetOf<String>()
        while (at < bytes.size) {
            checkExportCancellation(isCancelled)
            require(++chunks <= 4096) { "PNG_CHUNKS: Excessive PNG chunks." }
            require(bytes.size - at >= 12) { "PNG_TRUNCATED: Incomplete PNG chunk." }
            val lengthLong = uint(at)
            require(lengthLong <= bytes.size - at - 12L) { "PNG_TRUNCATED: PNG chunk exceeds the encoded envelope." }
            val length = lengthLong.toInt()
            val kind = String(bytes, at + 4, 4, Charsets.US_ASCII)
            require((at + 4 until at + 8).all { (bytes[it].toInt() and 255) in 65..90 || (bytes[it].toInt() and 255) in 97..122 } &&
                bytes[at + 6].toInt() and 32 == 0) { "PNG_CHUNK_TYPE: Invalid PNG chunk type." }
            val crc = CRC32().apply { update(bytes, at + 4, length + 4) }.value
            require(crc == uint(at + 8 + length)) { "PNG_CRC: PNG chunk checksum differs." }
            val p = at + 8
            require(chunks != 1 || kind == "IHDR") { "PNG_HEADER: IHDR must be the first chunk." }
            if (data && kind != "IDAT") dataClosed = true
            when (kind) {
                "IHDR" -> {
                    require(chunks == 1 && length == 13) { "PNG_HEADER: Invalid or duplicate IHDR." }
                    val w = uint(p); val h = uint(p + 4)
                    require(w in 1..GraphicLimits.DIMENSION.toLong() && h in 1..GraphicLimits.DIMENSION.toLong() &&
                        w * h <= GraphicLimits.PIXELS) {
                        "PNG_DIMENSION_CAP: PNG must be at most 1024×1024 (1 Mi pixel)."
                    }
                    width = w.toInt(); height = h.toInt()
                    colorType = bytes[p + 9].toInt() and 255
                    require(bytes[p + 8].toInt() == 8 && colorType in setOf(2, 6)) {
                        "PNG_VARIANT: Only 8-bit RGB/RGBA PNG is supported; palette, grayscale and 16-bit PNG are unsupported."
                    }
                    require(bytes[p + 10].toInt() == 0 && bytes[p + 11].toInt() == 0 && bytes[p + 12].toInt() == 0) {
                        "PNG_VARIANT: Only standard compression/filtering and non-interlaced PNG are supported."
                    }
                }
                "acTL", "fcTL", "fdAT" -> refuse("PNG_ANIMATION: APNG/animated PNG is unsupported; no first-frame fallback.")
                "iCCP" -> refuse("PNG_COLOR_PROFILE: ICC-tagged PNG is unsupported; no unknown-profile conversion is accepted.")
                "cICP", "mDCV", "cLLI" -> refuse("PNG_HDR: HDR/wide-color PNG metadata is unsupported; no tone mapping.")
                "sRGB" -> {
                    require(!data && singleton.add(kind) && length == 1 && bytes[p].toInt() in 0..3) { "PNG_SRGB: Invalid sRGB declaration." }
                    srgb = true
                }
                "gAMA" -> require(!data && singleton.add(kind) && length == 4 && uint(p) == 45455L) {
                    "PNG_COLOR_PROFILE: Only the standard sRGB gamma declaration is supported."
                }
                "cHRM" -> require(!data && singleton.add(kind) && length == 32 &&
                    srgbChromaticities.indices.all { uint(p + it * 4) == srgbChromaticities[it] }) {
                    "PNG_COLOR_PROFILE: Only standard sRGB chromaticities are supported."
                }
                "IDAT" -> {
                    require(!dataClosed && length > 0) { "PNG_DATA: Invalid non-contiguous or empty image data." }
                    data = true
                }
                "IEND" -> {
                    require(data && length == 0 && at + 12 == bytes.size) { "PNG_END: Missing image data or trailing PNG content." }
                    ended = true
                }
                "pHYs" -> require(!data && singleton.add(kind) && length == 9 && bytes[p + 8].toInt() in 0..1) {
                    "PNG_METADATA: Invalid physical-pixel metadata; display uses authored canvas geometry."
                }
                "tIME" -> require(singleton.add(kind) && length == 7) { "PNG_METADATA: Invalid time metadata." }
                "tEXt" -> require(length in 2..65536 && (p until p + minOf(length, 80)).any { bytes[it].toInt() == 0 }) {
                    "PNG_METADATA: Unsupported text metadata envelope."
                }
                else -> refuse("PNG_VARIANT: Unsupported PNG chunk $kind; no implicit image/profile interpretation.")
            }
            at += length + 12
        }
        require(ended && width > 0 && height > 0) { "PNG_END: PNG is incomplete." }
        return GraphicPngHeader(width, height, colorType, if (srgb) "sRGB-explicit-8-v1" else "sRGB-untagged-8-v1")
    }

    private fun refuse(message: String): Nothing = throw IllegalArgumentException(message)
}
