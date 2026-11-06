package org.libreframe.app

import java.security.MessageDigest

internal data class CompletedOutputBytes(val byteCount: Long, val sha256: String)

internal fun digestCompletedOutput(
    expectedBytes: Long,
    readAt: (ByteArray, Int, Long) -> Int,
    currentSize: () -> Long,
    checkReading: () -> Unit,
): CompletedOutputBytes {
    require(expectedBytes > 0 && currentSize() == expectedBytes) { "Completed output size changed." }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var offset = 0L
    while (offset < expectedBytes) {
        checkReading()
        val wanted = minOf(buffer.size.toLong(), expectedBytes - offset).toInt()
        val count = readAt(buffer, wanted, offset)
        require(count in 1..wanted) { "Completed output was truncated or could not be fully read." }
        digest.update(buffer, 0, count)
        offset += count
    }
    checkReading()
    require(readAt(buffer, 1, expectedBytes) == 0 && currentSize() == expectedBytes) {
        "Completed output grew or changed during readback. Export a fresh MP4."
    }
    checkReading()
    return CompletedOutputBytes(expectedBytes, renderHex(digest.digest()))
}
