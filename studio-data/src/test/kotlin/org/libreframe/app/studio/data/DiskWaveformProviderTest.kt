package org.libreframe.app.studio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.libreframe.app.studio.domain.port.Waveform
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiskWaveformProviderTest {
    @get:Rule
    val scratch = ScratchDir()

    private var elapsed = 0L
    private val providers = mutableListOf<DiskWaveformProvider>()

    @After
    fun closeProviders() {
        providers.forEach { it.close() }
    }

    private class FakeDecoder(var result: PeakDecodeResult) : PeakDecoder {
        val calls = AtomicInteger()
        var whileDecoding: (checkCancelled: () -> Unit) -> Unit = {}

        override fun decode(uri: String, durationUs: Long, checkCancelled: () -> Unit): PeakDecodeResult {
            calls.incrementAndGet()
            whileDecoding(checkCancelled)
            return result
        }
    }

    private fun wave(vararg peaks: Float) = Waveform(50, floatArrayOf(*peaks))

    private fun peaks(vararg peaks: Float): PeakDecodeResult = PeakDecodeResult.Peaks(wave(*peaks))

    private fun provider(decoder: PeakDecoder, dir: File = scratch.dir("waveforms")) =
        DiskWaveformProvider(
            cacheDir = dir,
            decoder = decoder,
            ioDispatcher = Dispatchers.IO,
            elapsedRealtimeMs = { elapsed },
        ).also { providers += it }

    @Test
    fun aGeneratedWaveformIsServedFromMemoryAfterwards() = runBlocking<Unit> {
        val decoder = FakeDecoder(peaks(0.2f, 0.4f))
        val provider = provider(decoder)
        assertNull(provider.cached("u"))

        val loaded = provider.load("u", 2_000_000L)

        assertNotNull(loaded)
        assertEquals(1, decoder.calls.get())
        assertSame(loaded, provider.cached("u"))
        assertSame(loaded, provider.load("u", 2_000_000L))
        assertEquals(1, decoder.calls.get())
    }

    @Test
    fun aFreshProviderReadsTheDiskCacheWithoutDecoding() = runBlocking<Unit> {
        val dir = scratch.dir("waveforms")
        val first = provider(FakeDecoder(peaks(0.1f, 0.9f, 0.5f)), dir)
        first.load("u", 2_000_000L)

        val decoder = FakeDecoder(PeakDecodeResult.Failed("must not decode"))
        val second = provider(decoder, dir)

        val quick = second.cached("u")
        assertNotNull(quick)
        assertArrayEquals(floatArrayOf(0.1f, 0.9f, 0.5f), quick!!.peaks, 0f)

        val third = provider(decoder, dir)
        val loaded = third.load("u", 2_000_000L)
        assertArrayEquals(floatArrayOf(0.1f, 0.9f, 0.5f), loaded!!.peaks, 0f)
        assertEquals(0, decoder.calls.get())
    }

    @Test
    fun aDiskHitFoundByCachedIsPromotedToMemory() = runBlocking<Unit> {
        val dir = scratch.dir("waveforms")
        WaveformDiskCache(dir).write("u", 1_000_000L, wave(0.3f))
        val provider = provider(FakeDecoder(PeakDecodeResult.Failed("unused")), dir)

        assertNotNull(provider.cached("u"))
        dir.listFiles()!!.forEach { it.delete() }

        assertNotNull(provider.cached("u"))
    }

    @Test
    fun aMissInCachedIsRememberedUntilALoadFillsTheCache() = runBlocking<Unit> {
        val dir = scratch.dir("waveforms")
        val provider = provider(FakeDecoder(peaks(0.6f)), dir)
        assertNull(provider.cached("u"))
        WaveformDiskCache(dir).write("u", 1_000_000L, wave(0.3f))

        assertNull(provider.cached("u"))

        assertNotNull(provider.load("u", 1_000_000L))
        assertNotNull(provider.cached("u"))
    }

    @Test
    fun aSourceWithoutAudioIsRememberedAndNeverDecodedAgain() = runBlocking<Unit> {
        val decoder = FakeDecoder(PeakDecodeResult.NoAudio)
        val provider = provider(decoder)

        assertNull(provider.load("u", 1_000_000L))
        assertNull(provider.load("u", 1_000_000L))
        assertNull(provider.load("u", 2_000_000L))

        assertEquals(1, decoder.calls.get())
    }

    @Test
    fun anEmptyWaveformCountsAsNoAudio() = runBlocking<Unit> {
        val decoder = FakeDecoder(PeakDecodeResult.Peaks(Waveform(50, FloatArray(0))))
        val provider = provider(decoder)

        assertNull(provider.load("u", 1_000_000L))
        assertNull(provider.load("u", 1_000_000L))

        assertEquals(1, decoder.calls.get())
    }

    @Test
    fun aFailureIsRetriedOnlyAfterTheMemoExpires() = runBlocking<Unit> {
        val decoder = FakeDecoder(PeakDecodeResult.Failed("codec busy"))
        val provider = provider(decoder)

        assertNull(provider.load("u", 1_000_000L))
        assertNull(provider.load("u", 1_000_000L))
        assertEquals(1, decoder.calls.get())

        elapsed = 15_001L
        decoder.result = peaks(0.7f)
        val recovered = provider.load("u", 1_000_000L)

        assertNotNull(recovered)
        assertEquals(2, decoder.calls.get())
    }

    @Test
    fun aDifferentDurationForTheSameSourceIsRegenerated() = runBlocking<Unit> {
        val decoder = FakeDecoder(peaks(0.5f))
        val provider = provider(decoder)

        provider.load("u", 1_000_000L)
        provider.load("u", 2_000_000L)

        assertEquals(2, decoder.calls.get())
    }

    @Test
    fun identicalConcurrentRequestsShareOneDecode() = runBlocking<Unit> {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val decoder = FakeDecoder(peaks(0.5f)).apply {
            whileDecoding = {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
        }
        val provider = provider(decoder)

        val a = async { provider.load("u", 1_000_000L) }
        val b = async { provider.load("u", 1_000_000L) }
        withContext(Dispatchers.IO) { assertTrue(started.await(5, TimeUnit.SECONDS)) }
        release.countDown()

        assertSame(a.await(), b.await())
        assertEquals(1, decoder.calls.get())
    }

    @Test
    fun cancellingTheOnlyCallerStopsTheDecode() = runBlocking<Unit> {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val decoder = FakeDecoder(peaks(0.5f)).apply {
            whileDecoding = { checkCancelled ->
                started.countDown()
                try {
                    while (true) {
                        checkCancelled()
                        Thread.sleep(2)
                    }
                } finally {
                    stopped.countDown()
                }
            }
        }
        val provider = provider(decoder)

        val caller = launch { provider.load("u", 1_000_000L) }
        withContext(Dispatchers.IO) { assertTrue(started.await(5, TimeUnit.SECONDS)) }
        caller.cancelAndJoin()

        assertTrue(withContext(Dispatchers.IO) { stopped.await(5, TimeUnit.SECONDS) })
        assertNull(provider.cached("u"))
    }
}
