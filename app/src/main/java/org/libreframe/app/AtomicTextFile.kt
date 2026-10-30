package org.libreframe.app

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

internal class AtomicTextFile(val file: File) {
    private val atomic = AtomicFile(file)

    fun read(): String? = readBytes()?.let { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(it)).toString() }

    fun readBytes(): ByteArray? = synchronized(fileAccess) {
        if (file.exists() || File(file.parentFile, "${file.name}.bak").exists()) {
            atomic.openRead().use { it.readBytes() }
        } else {
            null
        }
    }

    fun write(text: String) = writeBytes(text.toByteArray(Charsets.UTF_8))

    fun writeBytes(bytes: ByteArray): Unit = synchronized(fileAccess) {
        val parent = file.parentFile ?: throw IOException("Missing storage directory.")
        if (!parent.isDirectory && !parent.mkdirs()) {
            throw IOException("Cannot create storage directory: ${parent.name}.")
        }
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
        if (!atomic.openRead().use { it.readBytes() }.contentEquals(bytes)) {
            throw IOException("Storage did not commit ${file.name}. The edit was not acknowledged.")
        }
    }

    private companion object {
        // AtomicFile.openRead can delete .new, so even readers in other instances must wait for a writer.
        val fileAccess = Any()
    }
}
