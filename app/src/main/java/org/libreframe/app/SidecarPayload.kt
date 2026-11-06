package org.libreframe.app

import java.io.IOException
import java.security.MessageDigest

internal interface SidecarByteChannel {
    fun size(): Long
    fun seekStart()
    fun write(bytes: ByteArray, offset: Int, count: Int): Int
    fun sync()
    fun read(bytes: ByteArray): Int
}

internal object SidecarPayload {
    fun writeAndVerify(bytes: ByteArray, expectedSha256: String, channel: SidecarByteChannel, isCancelled: () -> Boolean) {
        require(bytes.isNotEmpty() && bytes.size <= SubtitleApproval.MAX_BYTES) { "Invalid subtitle byte count." }
        require(subtitleSha256(bytes) == expectedSha256) { "Approved subtitle bytes changed." }
        checkExportCancellation(isCancelled)
        require(channel.size() == 0L) { "Choose a fresh, empty destination; existing output will not be overwritten." }
        channel.seekStart()
        var offset = 0
        while (offset < bytes.size) {
            checkExportCancellation(isCancelled)
            val count = channel.write(bytes, offset, minOf(8192, bytes.size - offset))
            if (count !in 1..minOf(8192, bytes.size - offset)) throw IOException("Subtitle output write did not advance.")
            offset += count
        }
        checkExportCancellation(isCancelled)
        channel.sync()
        check(channel.size() == bytes.size.toLong()) { "Subtitle verification failed: output byte count changed." }
        channel.seekStart()
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        var readCount = 0
        while (true) {
            checkExportCancellation(isCancelled)
            val count = channel.read(buffer)
            if (count <= 0) break
            check(count <= buffer.size && readCount <= bytes.size - count) {
                "Subtitle verification failed: unexpected output bytes."
            }
            hash.update(buffer, 0, count)
            readCount += count
        }
        val actualHash = hash.digest().joinToString("") { "%02x".format(it) }
        check(readCount == bytes.size && actualHash == expectedSha256 && channel.size() == bytes.size.toLong()) {
            "Subtitle verification failed: readback byte count or SHA-256 differs from the immutable approval."
        }
        checkExportCancellation(isCancelled)
    }
}
