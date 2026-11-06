package org.libreframe.app.studio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.domain.port.ProbeResult
import java.io.File
import java.util.Random
import java.util.UUID
import kotlin.math.abs

/**
 * One focused on-device check of the Android-bound data services against a synthetic MP4 (see [SyntheticMp4]): probe,
 * thumbnails, waveform and gallery publishing. The voice recorder needs a live microphone and is not covered here.
 */
@RunWith(AndroidJUnit4::class)
class StudioDataInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun probeReadsDurationSizeRotationAndTracks() = blocking {
        val result = AndroidMediaProbe(context).probe(fixtureUri)

        assertTrue("$result", result is ProbeResult.Ok)
        val info = (result as ProbeResult.Ok).info
        assertEquals(fixtureUri, info.uri)
        assertEquals("synthetic.mp4", info.displayName)
        assertTrue("duration ${info.durationUs}", abs(info.durationUs - SyntheticMp4.DURATION_US) <= 150_000L)
        assertEquals(SyntheticMp4.WIDTH, info.width)
        assertEquals(SyntheticMp4.HEIGHT, info.height)
        assertEquals(SyntheticMp4.ROTATION, info.rotationDegrees)
        assertEquals(SyntheticMp4.HEIGHT, info.displayWidth)
        assertEquals(SyntheticMp4.WIDTH, info.displayHeight)
        assertTrue(info.hasVideo)
        assertTrue(info.hasAudio)
        assertEquals("frame rate ${info.frameRate}", SyntheticMp4.FRAME_RATE.toFloat(), info.frameRate, 2f)
        assertEquals("video/mp4", info.mimeType)
    }

    @Test
    fun unreadableSourcesFailWithoutThrowing() = blocking {
        val garbage = File(directory, "garbage.mp4").apply { writeBytes(ByteArray(4_096).also { Random(7).nextBytes(it) }) }
        val empty = File(directory, "empty.mp4").apply { check(createNewFile()) }
        val garbageUri = Uri.fromFile(garbage).toString()
        val probe = AndroidMediaProbe(context)

        assertTrue(probe.probe(garbageUri) is ProbeResult.Failed)
        assertTrue(probe.probe(Uri.fromFile(File(directory, "missing.mp4")).toString()) is ProbeResult.Failed)
        assertTrue(probe.probe("https://example.com/video.mp4") is ProbeResult.Failed)
        assertTrue(probe.isReadable(fixtureUri))
        assertFalse(probe.isReadable(Uri.fromFile(File(directory, "missing.mp4")).toString()))
        assertFalse(probe.isReadable(Uri.fromFile(empty).toString()))

        val thumbnails = CachingThumbnailProvider(context)
        try {
            assertNull(thumbnails.load(garbageUri, 0L, 64))
        } finally {
            thumbnails.close()
        }
        val waveforms = DiskWaveformProvider(File(directory, "garbage-waveforms"), AudioPeakDecoder(context))
        try {
            assertNull(waveforms.load(garbageUri, 1_000_000L))
        } finally {
            waveforms.close()
        }
    }

    @Test
    fun thumbnailsAreUprightScaledTimedAndCached() = blocking {
        val provider = CachingThumbnailProvider(context)
        try {
            assertNull(provider.peek(fixtureUri, 0L, 64))

            val early = requireNotNull(provider.load(fixtureUri, 0L, 64, exact = true))
            assertEquals(Bitmap.Config.RGB_565, early.config)
            assertEquals(64, early.height)
            assertTrue("width ${early.width}", abs(early.width - 48) <= 1)
            val top = meanLuma(early, 0, early.height / 4)
            val bottom = meanLuma(early, early.height * 3 / 4, early.height)
            assertTrue("coded-left is dark and turns to the top: top=$top bottom=$bottom", bottom - top > 40.0)

            val late = requireNotNull(provider.load(fixtureUri, 1_500_000L, 64, exact = true))
            val earlyLuma = meanLuma(early)
            val lateLuma = meanLuma(late)
            assertTrue("early=$earlyLuma late=$lateLuma", lateLuma - earlyLuma > 50.0)

            val sync = requireNotNull(provider.load(fixtureUri, 1_400_000L, 64, exact = false))
            val syncLuma = meanLuma(sync)
            assertTrue("sync=$syncLuma early=$earlyLuma late=$lateLuma", syncLuma > earlyLuma + 30.0 && syncLuma < lateLuma - 10.0)

            assertSame(early, provider.peek(fixtureUri, 0L, 64))
            assertSame(late, provider.peek(fixtureUri, 1_480_000L, 64))
            assertSame(late, provider.load(fixtureUri, 1_500_000L, 64, exact = true))
        } finally {
            provider.close()
        }
    }

    @Test
    fun waveformShowsSilenceThenToneAndReloadsFromDisk() = blocking {
        val info = (AndroidMediaProbe(context).probe(fixtureUri) as ProbeResult.Ok).info
        val cacheDir = File(directory, "waveforms")
        val first = DiskWaveformProvider(cacheDir, AudioPeakDecoder(context))
        val generated = try {
            assertNull(first.cached(fixtureUri))
            val waveform = requireNotNull(first.load(fixtureUri, info.durationUs))
            assertNotNull(first.cached(fixtureUri))
            waveform
        } finally {
            first.close()
        }

        assertEquals(50, generated.peaksPerSecond)
        assertTrue("peak count ${generated.peaks.size}", generated.peaks.size in 98..102)
        val silence = generated.peaks.slice(5..40)
        val tone = generated.peaks.slice(60..94)
        assertTrue("silent half peaks up to ${silence.max()}", silence.all { it < 0.05f })
        assertTrue("tone half peaks ${tone.min()}..${tone.max()}", tone.all { it in 0.40f..0.60f })

        val restarted = DiskWaveformProvider(cacheDir, PeakDecoder { _, _, _ -> PeakDecodeResult.Failed("must come from disk") })
        try {
            val fromDisk = requireNotNull(restarted.load(fixtureUri, info.durationUs))
            assertEquals(generated.peaksPerSecond, fromDisk.peaksPerSecond)
            assertTrue(generated.peaks.contentEquals(fromDisk.peaks))
        } finally {
            restarted.close()
        }
    }

    @Test
    fun publisherSavesIntoTheGalleryAndNeverOverwrites() {
        assumeTrue("Gallery publishing needs Android 10 or newer.", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val resolver = context.contentResolver
        val saved = mutableListOf<String>()
        try {
            blocking {
                val publisher = MediaStoreOutputPublisher(context)
                val name = "CortoDataTest_" + UUID.randomUUID().toString().take(8)

                val firstSource = stageExport("export-1.mp4")
                val first = publisher.publish(firstSource.path, name)
                assertTrue("$first", first is PublishResult.Saved)
                first as PublishResult.Saved
                saved += first.uri
                assertEquals("$name.mp4", first.displayName)
                assertTrue(first.uri, first.uri.startsWith("content://media/"))
                assertFalse("a verified save removes the cache copy", firstSource.exists())
                assertEquals(fixtureLength, lengthOf(first.uri))
                resolver.query(
                    Uri.parse(first.uri),
                    arrayOf(MediaStore.Video.Media.IS_PENDING, MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.MIME_TYPE),
                    null,
                    null,
                    null,
                ).use { cursor ->
                    assertTrue(cursor != null && cursor.moveToFirst())
                    assertEquals(0, cursor!!.getInt(0))
                    val relativePath = requireNotNull(cursor.getString(1))
                    assertTrue(relativePath, relativePath.startsWith("Movies/Corto"))
                    assertEquals("video/mp4", cursor.getString(2))
                }
                val probed = AndroidMediaProbe(context).probe(first.uri)
                assertTrue("the saved copy plays: $probed", probed is ProbeResult.Ok)

                val secondSource = stageExport("export-2.mp4")
                val second = publisher.publish(secondSource.path, name)
                assertTrue("$second", second is PublishResult.Saved)
                second as PublishResult.Saved
                saved += second.uri
                assertEquals("$name (1).mp4", second.displayName)
                assertTrue(second.uri != first.uri)
                assertEquals(fixtureLength, lengthOf(second.uri))
                assertEquals(fixtureLength, lengthOf(first.uri))

                assertTrue(publisher.publish(File(directory, "missing-export.mp4").path, name) is PublishResult.Failed)
                val empty = File(directory, "empty-export.mp4").apply { check(createNewFile()) }
                assertTrue(publisher.publish(empty.path, name) is PublishResult.Failed)
                assertTrue("an unusable export is left alone", empty.exists())
            }
        } finally {
            saved.forEach { resolver.delete(Uri.parse(it), null, null) }
        }
    }

    private fun stageExport(name: String): File = fixtureFile.copyTo(File(directory, name), overwrite = true)

    private fun lengthOf(uri: String): Long =
        requireNotNull(context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")).use { it.length }

    private fun meanLuma(bitmap: Bitmap, fromRow: Int = 0, toRow: Int = bitmap.height): Double {
        var sum = 0L
        for (y in fromRow until toRow) {
            for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                sum += Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)
            }
        }
        return sum / (3.0 * bitmap.width * (toRow - fromRow))
    }

    private fun blocking(block: suspend CoroutineScope.() -> Unit) {
        runBlocking { withTimeout(TIMEOUT_MS, block) }
    }

    companion object {
        private const val TIMEOUT_MS = 90_000L

        private lateinit var directory: File
        private lateinit var fixtureFile: File
        private lateinit var fixtureUri: String
        private var fixtureLength = 0L

        @BeforeClass
        @JvmStatic
        fun createFixture() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            directory = File(context.cacheDir, "studio-data-test-" + UUID.randomUUID().toString().take(8))
            check(directory.mkdirs())
            fixtureFile = File(directory, "synthetic.mp4")
            SyntheticMp4.write(fixtureFile)
            fixtureUri = Uri.fromFile(fixtureFile).toString()
            fixtureLength = fixtureFile.length()
        }

        @AfterClass
        @JvmStatic
        fun deleteFixture() {
            directory.deleteRecursively()
        }
    }
}
