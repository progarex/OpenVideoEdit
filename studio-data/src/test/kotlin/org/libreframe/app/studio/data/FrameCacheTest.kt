package org.libreframe.app.studio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteBoundedLruTest {
    private val removed = mutableListOf<String>()

    private fun lru(maxBytes: Long) =
        ByteBoundedLru<String, Int>(maxBytes, sizeOf = { it.toLong() }, onRemoved = { key, _ -> removed += key })

    @Test
    fun evictsTheLeastRecentlyUsedEntryFirst() {
        val cache = lru(10)
        cache.put("a", 4)
        cache.put("b", 4)
        cache.get("a")

        cache.put("c", 4)

        assertEquals(listOf("b"), removed)
        assertNull(cache.get("b"))
        assertNotNull(cache.get("a"))
        assertNotNull(cache.get("c"))
        assertEquals(8L, cache.sizeBytes)
        assertEquals(2, cache.count)
    }

    @Test
    fun anEntryLargerThanTheBudgetIsRejectedWithoutEvictingOthers() {
        val cache = lru(10)
        cache.put("a", 6)

        assertFalse(cache.put("big", 11))

        assertTrue(removed.isEmpty())
        assertNotNull(cache.get("a"))
        assertEquals(6L, cache.sizeBytes)
    }

    @Test
    fun replacingAKeyAccountsForTheOldSizeAndNotifies() {
        val cache = lru(10)
        cache.put("a", 6)

        assertTrue(cache.put("a", 3))

        assertEquals(3L, cache.sizeBytes)
        assertEquals(1, cache.count)
        assertEquals(listOf("a"), removed)
    }

    @Test
    fun anOversizeReplacementDropsTheOldValue() {
        val cache = lru(10)
        cache.put("a", 6)

        assertFalse(cache.put("a", 20))

        assertNull(cache.get("a"))
        assertEquals(0L, cache.sizeBytes)
    }

    @Test
    fun trimToShrinksFromTheOldestEnd() {
        val cache = lru(100)
        cache.put("a", 30)
        cache.put("b", 30)
        cache.put("c", 30)

        cache.trimTo(40)

        assertEquals(listOf("a", "b"), removed)
        assertEquals(30L, cache.sizeBytes)
    }

    @Test
    fun clearNotifiesEveryEntryAndResetsTheSize() {
        val cache = lru(100)
        cache.put("a", 10)
        cache.put("b", 10)

        cache.clear()

        assertEquals(listOf("a", "b"), removed.sorted())
        assertEquals(0L, cache.sizeBytes)
        assertEquals(0, cache.count)
    }
}

class FrameCacheTest {
    private fun cache(maxBytes: Long = 1_000) = FrameCache<ByteArray>(maxBytes) { it.size.toLong() }

    private fun frame(size: Int = 10) = ByteArray(size)

    @Test
    fun bucketsRoundToTheNearestFiveMilliseconds() {
        assertEquals(0L, FrameCache.bucketOf(0))
        assertEquals(0L, FrameCache.bucketOf(2_499))
        assertEquals(1L, FrameCache.bucketOf(2_500))
        assertEquals(200L, FrameCache.bucketOf(1_000_000))
        assertEquals(0L, FrameCache.bucketOf(-1_000_000))
    }

    @Test
    fun anExactLookupRejectsNearestSyncFrames() {
        val cache = cache()
        val nearest = frame()
        cache.put("u", 64, 10, nearest, exact = false)

        assertSame(nearest, cache.get("u", 64, 10, needExact = false))
        assertNull(cache.get("u", 64, 10, needExact = true))

        val exact = frame()
        assertTrue(cache.put("u", 64, 10, exact, exact = true))
        assertSame(exact, cache.get("u", 64, 10, needExact = true))
    }

    @Test
    fun anExactFrameIsNeverReplacedByANearestSyncFrame() {
        val cache = cache()
        val exact = frame()
        cache.put("u", 64, 10, exact, exact = true)

        assertFalse(cache.put("u", 64, 10, frame(), exact = false))

        assertSame(exact, cache.get("u", 64, 10, needExact = true))
    }

    @Test
    fun sourcesAndHeightsAreSeparateEntries() {
        val cache = cache()
        val a = frame()
        cache.put("u", 64, 10, a, exact = true)

        assertNull(cache.get("other", 64, 10, needExact = false))
        assertNull(cache.get("u", 128, 10, needExact = false))
        assertNull(cache.nearest("u", 128, 10, toleranceBuckets = 100))
    }

    @Test
    fun nearestPicksTheClosestFrameWithinTheTolerance() {
        val cache = cache()
        val early = frame()
        val late = frame()
        cache.put("u", 64, 100, early, exact = true)
        cache.put("u", 64, 110, late, exact = true)

        assertSame(early, cache.nearest("u", 64, 103, toleranceBuckets = 5))
        assertSame(late, cache.nearest("u", 64, 108, toleranceBuckets = 5))
        assertSame(early, cache.nearest("u", 64, 105, toleranceBuckets = 5))
        assertNull(cache.nearest("u", 64, 125, toleranceBuckets = 5))
        assertNull(cache.nearest("u", 64, 90, toleranceBuckets = 5))
    }

    @Test
    fun evictionKeepsTheNearestIndexConsistent() {
        val cache = cache(25)
        val second = frame()
        cache.put("u", 64, 1, frame(), exact = true)
        cache.put("u", 64, 2, second, exact = true)
        cache.put("u", 64, 3, frame(), exact = true)

        assertNull(cache.get("u", 64, 1, needExact = false))
        assertNull(cache.nearest("u", 64, 1, toleranceBuckets = 0))
        assertSame(second, cache.nearest("u", 64, 1, toleranceBuckets = 1))
        assertEquals(20L, cache.sizeBytes)
        assertEquals(2, cache.count)
    }

    @Test
    fun trimAndClearReleaseEverything() {
        val cache = cache()
        cache.put("u", 64, 1, frame(40), exact = true)
        cache.put("u", 64, 2, frame(40), exact = true)

        cache.trimTo(50)
        assertEquals(40L, cache.sizeBytes)
        assertEquals(1, cache.count)

        cache.clear()
        assertEquals(0L, cache.sizeBytes)
        assertNull(cache.nearest("u", 64, 2, toleranceBuckets = 100))
    }

    @Test
    fun aFrameLargerThanTheBudgetIsNotStored() {
        val cache = cache(30)
        assertFalse(cache.put("u", 64, 1, frame(31), exact = true))
        assertNull(cache.get("u", 64, 1, needExact = false))
        assertNull(cache.nearest("u", 64, 1, toleranceBuckets = 100))
    }
}
