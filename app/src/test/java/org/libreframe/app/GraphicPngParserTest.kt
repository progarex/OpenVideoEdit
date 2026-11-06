package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

class GraphicPngParserTest {
    @Test fun rgbAndRgbaAcceptExplicitOrDocumentedUntaggedSrgb() {
        assertEquals(GraphicPngHeader(8, 4, 6, "sRGB-untagged-8-v1"), GraphicPngParser.inspect(png()))
        assertEquals("sRGB-explicit-8-v1", GraphicPngParser.inspect(png(color = 2,
            extra = listOf("sRGB" to byteArrayOf(0)))).colorProfile)
        assertEquals(1024, GraphicPngParser.inspect(png(width = 1024, height = 1024)).width)
        assertEquals(12L * 1024 * 1024, GraphicLimits.TOTAL_PIXELS * 4)
    }

    @Test fun capsAreCheckedBeforeAnyRasterDecode() {
        refuses("PNG_DIMENSION_CAP", png(width = 1025))
        refuses("PNG_DIMENSION_CAP", png(height = Int.MAX_VALUE))
        refuses("PNG_DIMENSION_CAP", png(width = 0))
        refuses("PNG_ENCODED_CAP", ByteArray(GraphicLimits.ENCODED_BYTES.toInt() + 1))
        val overflow = png().copyOf().apply { for (i in 8..11) this[i] = 0xff.toByte() }
        refuses("PNG_TRUNCATED", overflow)
    }

    @Test fun animationAndHighPrecisionUnknownColorAreNeverSilentlyFlattenedOrConverted() {
        listOf("acTL", "fcTL", "fdAT").forEach { refuses("PNG_ANIMATION", png(extra = listOf(it to byteArrayOf(0)))) }
        listOf("cICP", "mDCV", "cLLI").forEach { refuses("PNG_HDR", png(extra = listOf(it to byteArrayOf(0)))) }
        refuses("PNG_COLOR_PROFILE", png(extra = listOf("iCCP" to byteArrayOf(0))))
        refuses("PNG_COLOR_PROFILE", png(extra = listOf("gAMA" to integer(100000))))
        refuses("PNG_COLOR_PROFILE", png(extra = listOf("cHRM" to ByteArray(32))))
        refuses("PNG_VARIANT", png(depth = 16))
        listOf(0, 3, 4).forEach { refuses("PNG_VARIANT", png(color = it)) }
        refuses("PNG_VARIANT", png(interlace = 1))
        refuses("PNG_VARIANT", png(extra = listOf("tRNS" to ByteArray(6))))
        refuses("PNG_VARIANT", png(extra = listOf("eXIf" to ByteArray(8))))
    }

    @Test fun gammaMustUseTheRecognizedSrgbValueAndHeaderDeclarationsMustBeUnique() {
        val supported = listOf("sRGB" to byteArrayOf(0), "gAMA" to integer(45455))
        assertEquals(8, GraphicPngParser.inspect(png(extra = supported)).width)
        refuses("PNG_SRGB", png(extra = listOf("sRGB" to byteArrayOf(4))))
        refuses("PNG_SRGB", png(extra = listOf("sRGB" to byteArrayOf(0), "sRGB" to byteArrayOf(0))))
    }

    @Test fun crcTruncationTrailingDataAndNonContiguousImageDataAreRejected() {
        refuses("PNG_SIGNATURE", byteArrayOf(71, 73, 70, 56, 57, 97))
        refuses("PNG_CRC", png().copyOf().apply { this[20] = (this[20].toInt() xor 1).toByte() })
        refuses("PNG_TRUNCATED", png().dropLast(1).toByteArray())
        refuses("PNG_END", png() + byteArrayOf(0))
        val header = png().copyOfRange(0, 33)
        val nonContiguous = header + chunk("IDAT", byteArrayOf(1)) + chunk("tIME", ByteArray(7)) +
            chunk("IDAT", byteArrayOf(2)) + chunk("IEND", byteArrayOf())
        refuses("PNG_DATA", nonContiguous)
        refuses("PNG_END", header + chunk("IEND", byteArrayOf()))
    }

    @Test fun parserCancellationDoesNotAllocateOrAcceptAnAsset() {
        assertThrows(CancellationException::class.java) { GraphicPngParser.inspect(png()) { true } }
    }

    private fun refuses(code: String, value: ByteArray) {
        val error = assertThrows(IllegalArgumentException::class.java) { GraphicPngParser.inspect(value) }
        assertTrue("Expected $code but got ${error.message}", error.message.orEmpty().contains(code))
    }

    private fun png(width: Int = 8, height: Int = 4, color: Int = 6, depth: Int = 8, interlace: Int = 0,
        extra: List<Pair<String, ByteArray>> = emptyList()): ByteArray {
        val header = ByteArrayOutputStream().also { out -> DataOutputStream(out).use {
            it.writeInt(width); it.writeInt(height); it.writeByte(depth); it.writeByte(color)
            it.writeByte(0); it.writeByte(0); it.writeByte(interlace)
        } }.toByteArray()
        return byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10) + chunk("IHDR", header) +
            extra.fold(byteArrayOf()) { bytes, (name, data) -> bytes + chunk(name, data) } +
            chunk("IDAT", byteArrayOf(120, 156.toByte(), 1)) + chunk("IEND", byteArrayOf())
    }
    private fun integer(value: Int): ByteArray = ByteArrayOutputStream().also { out -> DataOutputStream(out).use { it.writeInt(value) } }.toByteArray()
    private fun chunk(name: String, data: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        DataOutputStream(out).use {
            val type = name.toByteArray(Charsets.US_ASCII)
            it.writeInt(data.size); it.write(type); it.write(data)
            it.writeInt(CRC32().apply { update(type); update(data) }.value.toInt())
        }
    }.toByteArray()
}
