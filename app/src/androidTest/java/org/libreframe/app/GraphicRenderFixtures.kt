package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

internal object GraphicRenderFixtures {
    /** Publishes pixels only; the actual picker result must separately supply the read grant. */
    fun publish(context: Context, index: Int, argb: Int = 0xff804020.toInt()): Uri {
        require(index in 1..3)
        val name = "render-graphic-$index.png"
        val uri = Uri.parse("content://org.libreframe.app.test.media/$name")
        val file = File(context.cacheDir, "graphic-fixture-${UUID.randomUUID()}.png").apply { writeBytes(png(argb)) }
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                    "publishCorpus", name, Bundle().apply { putParcelable("source", descriptor) })
                check(result?.getBoolean("published") == true) { "PNG fixture publication failed." }
            }
        } finally { check(file.delete()) }
        return uri
    }

    private fun png(argb: Int): ByteArray {
        val rows = ByteArrayOutputStream()
        DeflaterOutputStream(rows).use { stream ->
            repeat(16) {
                stream.write(0)
                repeat(16) {
                    stream.write(argb shr 16 and 255); stream.write(argb shr 8 and 255)
                    stream.write(argb and 255); stream.write(argb ushr 24)
                }
            }
        }
        val header = ByteArrayOutputStream().also { out -> DataOutputStream(out).use {
            it.writeInt(16); it.writeInt(16); it.write(byteArrayOf(8, 6, 0, 0, 0))
        } }.toByteArray()
        fun chunk(name: String, data: ByteArray) = ByteArrayOutputStream().also { out -> DataOutputStream(out).use {
            val type = name.toByteArray(Charsets.US_ASCII)
            it.writeInt(data.size); it.write(type); it.write(data)
            it.writeInt(CRC32().apply { update(type); update(data) }.value.toInt())
        } }.toByteArray()
        return byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10) +
            chunk("IHDR", header) + chunk("sRGB", byteArrayOf(0)) + chunk("IDAT", rows.toByteArray()) + chunk("IEND", byteArrayOf())
    }
}
