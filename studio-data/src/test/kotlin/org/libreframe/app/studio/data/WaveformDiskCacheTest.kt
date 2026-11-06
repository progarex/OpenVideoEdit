package org.libreframe.app.studio.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.libreframe.app.studio.domain.port.Waveform
import java.io.File

class WaveformDiskCacheTest {
    @get:Rule
    val scratch = ScratchDir()

    private var now = 1_700_000_000_000L

    private fun dir() = scratch.dir("waveforms")

    private fun cache(maxBytes: Long = WaveformDiskCache.DEFAULT_MAX_BYTES) =
        WaveformDiskCache(dir(), maxBytes, clock = { now })

    private fun wave(count: Int = 4, pps: Int = 50) = Waveform(pps, FloatArray(count) { (it + 1) / (count + 1f) })

    private fun entries() = dir().listFiles { _, name -> name.endsWith(".wvf") }!!.sortedBy { it.name }

    @Test
    fun aWrittenWaveformReadsBackExactly() {
        val cache = cache()
        val source = Waveform(25, floatArrayOf(0f, 0.25f, 1f))

        cache.write("content://a", 2_000_000L, source)
        val read = cache.read("content://a", 2_000_000L)

        assertNotNull(read)
        assertEquals(25, read!!.peaksPerSecond)
        assertArrayEquals(source.peaks, read.peaks, 0f)
    }

    @Test
    fun aDifferentDurationOrSourceIsAMiss() {
        val cache = cache()
        cache.write("content://a", 2_000_000L, wave())

        assertNull(cache.read("content://a", 3_000_000L))
        assertNull(cache.read("content://b", 2_000_000L))
    }

    @Test
    fun readLatestPrefersTheMostRecentlyUsedEntryOfASource() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(2))
        now += 1_000
        cache.write("content://a", 2_000_000L, wave(3))
        now += 1_000
        cache.write("content://other", 1_000_000L, wave(9))

        assertEquals(2_000_000L, cache.readLatest("content://a")!!.durationUs)

        now += 1_000
        assertNotNull(cache.read("content://a", 1_000_000L))

        val latest = cache.readLatest("content://a")!!
        assertEquals(1_000_000L, latest.durationUs)
        assertEquals(2, latest.waveform.peaks.size)
        assertNull(cache.readLatest("content://missing"))
    }

    @Test
    fun tryReadLatestAnswersWithoutWaitingWhenIdle() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(5))

        val hit = cache.tryReadLatest("content://a")
        assertFalse(hit.busy)
        assertEquals(5, hit.value!!.waveform.peaks.size)

        val miss = cache.tryReadLatest("content://none")
        assertFalse(miss.busy)
        assertNull(miss.value)
    }

    @Test
    fun aFlippedByteFailsTheChecksumAndTheEntryIsDeleted() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(20))
        val file = entries().single()
        val bytes = file.readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x55).toByte()
        file.writeBytes(bytes)

        assertNull(cache.read("content://a", 1_000_000L))
        assertFalse(file.exists())
    }

    @Test
    fun aTruncatedEntryIsDeleted() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(20))
        val file = entries().single()
        file.writeBytes(file.readBytes().copyOf(30))

        assertNull(cache.read("content://a", 1_000_000L))
        assertFalse(file.exists())
    }

    @Test
    fun anEntryFromAnotherFormatVersionIsDeleted() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(20))
        val file = entries().single()
        val bytes = file.readBytes()
        bytes[5] = 9 // low byte of the version field
        file.writeBytes(bytes)

        assertNull(cache.readLatest("content://a"))
        assertFalse(file.exists())
    }

    @Test
    fun aForeignFileWithAnEntryNameIsDeleted() {
        val cache = cache()
        cache.write("content://a", 1_000_000L, wave(20))
        val file = entries().single()
        file.writeText("not a waveform at all, just some text that is long enough to pass the size check")

        assertNull(cache.read("content://a", 1_000_000L))
        assertFalse(file.exists())
    }

    @Test
    fun theLeastRecentlyUsedEntryIsEvictedWhenOverBudget() {
        // 100 peaks = 22 byte header + 400 bytes + 4 byte checksum = 426 bytes; two fit in 1000, three do not.
        val cache = cache(maxBytes = 1_000)
        cache.write("content://a", 1L, wave(100))
        now += 1_000
        cache.write("content://b", 1L, wave(100))
        now += 1_000
        assertNotNull(cache.read("content://a", 1L))
        now += 1_000

        cache.write("content://c", 1L, wave(100))

        assertNotNull(cache.read("content://a", 1L))
        assertNull(cache.read("content://b", 1L))
        assertNotNull(cache.read("content://c", 1L))
        assertEquals(2 * 426L, cache.totalBytes())
    }

    @Test
    fun anEntryLargerThanTheWholeBudgetIsNotStored() {
        val cache = cache(maxBytes = 100)
        cache.write("content://a", 1L, wave(100))

        assertNull(cache.read("content://a", 1L))
        assertEquals(0L, cache.totalBytes())
    }

    @Test
    fun onlyInterruptedWritesOlderThanTenMinutesAreSwept() {
        val cache = cache()
        val old = File(dir(), "old.wvf.tmp").apply { writeText("x"); setLastModified(now - 11 * 60_000L) }
        val fresh = File(dir(), "fresh.wvf.tmp").apply { writeText("x"); setLastModified(now - 60_000L) }
        val unrelated = File(dir(), "keep.txt").apply { writeText("x"); setLastModified(now - 60 * 60_000L) }

        cache.sweepStaleTemporaries()

        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertTrue(unrelated.exists())
    }

    @Test
    fun clearRemovesEntriesAndTemporariesButNothingElse() {
        val cache = cache()
        cache.write("content://a", 1L, wave())
        val tmp = File(dir(), "half.wvf.tmp").apply { writeText("x") }
        val unrelated = File(dir(), "keep.txt").apply { writeText("x") }

        cache.clear()

        assertTrue(entries().isEmpty())
        assertFalse(tmp.exists())
        assertTrue(unrelated.exists())
        assertEquals(0L, cache.totalBytes())
    }
}
