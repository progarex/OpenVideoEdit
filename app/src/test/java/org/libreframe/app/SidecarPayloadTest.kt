package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class SidecarPayloadTest {
    private val payload = "WEBVTT\n\n00:00:00.034 --> 00:00:00.101\nעברית 中文 😃\n".toByteArray(Charsets.UTF_8)

    @Test fun partialWritesSyncThenReadbackVerifyExactUtf8Bytes() {
        val channel = MemoryChannel(writeLimit = 3)
        SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), channel) { false }
        assertArrayEquals(payload, channel.bytes)
        assertTrue(channel.synced)
        assertTrue(channel.reads > 1)
    }

    @Test fun changedTruncatedOrExtendedReadbackNeverPasses() {
        for (replacement in listOf(
            payload.copyOf().also { it[0] = 'X'.code.toByte() },
            payload.copyOf(payload.size - 1),
            payload + byteArrayOf(1),
        )) {
            val channel = MemoryChannel(onSync = { it.bytes = replacement })
            assertThrows(IllegalStateException::class.java) {
                SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), channel) { false }
            }
        }
    }

    @Test fun fsyncFailureIsNotSuccessfulReadback() {
        val channel = MemoryChannel(onSync = { throw IOException("Injected fsync failure") })
        assertThrows(IOException::class.java) {
            SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), channel) { false }
        }
        assertEquals(0, channel.reads)
    }

    @Test fun cancellationDuringWritesAndAfterSyncIsExplicit() {
        val writing = MemoryChannel(writeLimit = 3)
        assertThrows(CancellationException::class.java) {
            SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), writing) { writing.bytes.isNotEmpty() }
        }
        assertFalse(writing.synced)
        val synced = MemoryChannel()
        assertThrows(CancellationException::class.java) {
            SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), synced) { synced.synced }
        }
        assertEquals(0, synced.reads)
    }

    @Test fun existingOutputChangedHashAndOversizedPayloadAreNotWritten() {
        val existing = MemoryChannel().also { it.bytes = byteArrayOf(42) }
        assertThrows(IllegalArgumentException::class.java) {
            SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), existing) { false }
        }
        assertArrayEquals(byteArrayOf(42), existing.bytes)
        val empty = MemoryChannel()
        assertThrows(IllegalArgumentException::class.java) {
            SidecarPayload.writeAndVerify(payload, "0".repeat(64), empty) { false }
        }
        val huge = ByteArray(SubtitleApproval.MAX_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            SidecarPayload.writeAndVerify(huge, subtitleSha256(huge), empty) { false }
        }
        assertEquals(0, empty.bytes.size)
    }

    @Test fun stalledWriteCannotLoopOrReachSync() {
        val channel = MemoryChannel(writeLimit = 0)
        assertThrows(IOException::class.java) {
            SidecarPayload.writeAndVerify(payload, subtitleSha256(payload), channel) { false }
        }
        assertFalse(channel.synced)
    }

    private class MemoryChannel(
        private val writeLimit: Int = Int.MAX_VALUE,
        private val onSync: (MemoryChannel) -> Unit = {},
    ) : SidecarByteChannel {
        var bytes = byteArrayOf()
        var synced = false
        var reads = 0
        private var position = 0
        override fun size(): Long = bytes.size.toLong()
        override fun seekStart() { position = 0 }
        override fun write(bytes: ByteArray, offset: Int, count: Int): Int {
            val written = minOf(count, writeLimit)
            this.bytes += bytes.copyOfRange(offset, offset + written)
            position += written
            return written
        }
        override fun sync() { synced = true; onSync(this) }
        override fun read(bytes: ByteArray): Int {
            check(synced) { "Readback preceded fsync." }
            reads++
            val count = minOf(bytes.size, this.bytes.size - position)
            this.bytes.copyInto(bytes, 0, position, position + count)
            position += count
            return count
        }
    }
}
