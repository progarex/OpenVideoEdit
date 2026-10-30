package org.libreframe.app

import android.media.AudioFormat
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin

internal object ReferenceSignal {
    const val TOTAL_SECONDS = 600
    val markerSeconds = intArrayOf(2, 300, 598)

    @JvmStatic
    fun videoLuma(frame: Int): Byte =
        (if (markerSeconds.any { frame in it * 30 until it * 30 + 3 }) 220 else 16).toByte()

    fun audioSample(sample: Long): Short {
        if (markerSeconds.none { sample in it * 48_000L until it * 48_000L + 4800 }) return 0
        return (sin(sample * 2.0 * Math.PI * 1000 / 48_000) * 24_000).toInt().toShort()
    }
}

@RunWith(AndroidJUnit4::class)
class LongAvSyncTest {
    @Test
    fun tenMinuteExportDecodedMarkersStayWithinFiftyMilliseconds() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = File(context.filesDir, "av-reference-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val video = File(root, "video.mp4")
        val source = File(root, "source.mp4")
        val output = File(root, "output.mp4")
        try {
            FixtureMediaProvider.encodeReferenceVideo(video)
            ExportAudioFixtures.writeReference(context, Uri.fromFile(video), source)
            val originalHash = hash(source)
            val project = EditProject.create("Ten-minute reference", Uri.fromFile(source).toString(), source.name, 600_000_000)
            val plan = ExportPlanner(context).plan(project)
            assertEquals(0L, plan.effectiveStartUs)
            assertEquals(600_000_000L, plan.effectiveEndUs)
            check(output.createNewFile())
            val started = SystemClock.elapsedRealtimeNanos()
            TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
            val exportNs = SystemClock.elapsedRealtimeNanos() - started
            assertEquals("Export modified the original reference.", originalHash, hash(source))
            val videoMarkers = LongArray(3) { -1 }
            val audioMarkers = LongArray(3) { -1 }
            var videoFrames = 0
            var audioFrames = 0
            val decoders = mutableListOf<String>()
            for (mime in listOf("video/avc", "audio/mp4a-latm")) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(output.path)
                    assertEquals(2, extractor.trackCount)
                    val track = (0 until extractor.trackCount).single { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime }
                    val format = extractor.getTrackFormat(track)
                    assertTrue("Unexpected $mime duration.", abs(format.getLong(MediaFormat.KEY_DURATION) - 600_000_000) <= 33_334)
                    if (mime.startsWith("video/")) format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    extractor.selectTrack(track)
                    assertEquals(0L, extractor.sampleTime)
                    val count = decodeSamples(extractor, format, 300_000) { codec, index, info ->
                        if (codec.name !in decoders) decoders += codec.name
                        if (mime.startsWith("video/")) {
                            codec.getOutputImage(index).let { image ->
                                checkNotNull(image) { "Decoder did not expose a decoded reference image." }
                                try {
                                    val y = image.planes[0]
                                    val crop = image.cropRect
                                    val offset = y.buffer.position() + (crop.top + crop.height() / 2) * y.rowStride +
                                        (crop.left + crop.width() / 2) * y.pixelStride
                                    val luma = y.buffer.get(offset).toInt() and 255
                                    if (luma > 120) recordMarker(videoMarkers, info.presentationTimeUs)
                                } finally {
                                    image.close()
                                }
                            }
                        } else {
                            val actual = codec.outputFormat
                            assertEquals(48_000, actual.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                            assertEquals(1, actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                            if (actual.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                assertEquals(AudioFormat.ENCODING_PCM_16BIT, actual.getInteger(MediaFormat.KEY_PCM_ENCODING))
                            }
                            if (ReferenceSignal.markerSeconds.any { abs(info.presentationTimeUs - it * 1_000_000L) < 250_000 }) {
                                val pcm = requireNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                                pcm.position(info.offset)
                                pcm.limit(info.offset + info.size)
                                var sample = 0
                                while (pcm.remaining() >= 2) {
                                    if (abs(pcm.short.toInt()) > 8000) {
                                        recordMarker(audioMarkers, info.presentationTimeUs + sample * 1_000_000L / 48_000)
                                    }
                                    sample++
                                }
                            }
                        }
                    }
                    if (mime.startsWith("video/")) videoFrames = count else audioFrames = count
                } finally {
                    extractor.release()
                }
            }
            assertEquals(18_000, videoFrames)
            assertTrue(audioFrames > 28_000)
            val markers = JSONArray()
            ReferenceSignal.markerSeconds.forEachIndexed { index, second ->
                val expected = second * 1_000_000L
                assertTrue("Missing decoded visual marker at $second seconds.", videoMarkers[index] >= 0)
                assertTrue("Missing decoded audio marker at $second seconds.", audioMarkers[index] >= 0)
                assertTrue("Visual marker displaced at $second seconds.", abs(videoMarkers[index] - expected) <= 33_334)
                val error = audioMarkers[index] - videoMarkers[index]
                assertTrue("A/V error at $second seconds: $error us.", abs(error) <= 50_000)
                markers.put(JSONObject().put("expectedUs", expected).put("videoUs", videoMarkers[index])
                    .put("audioUs", audioMarkers[index]).put("offsetUs", error))
            }
            val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
                .put("durationUs", 600_000_000).put("width", 64).put("height", 64).put("fps", 30)
                .put("audioSampleRate", 48_000).put("audioChannels", 1).put("markers", markers)
                .put("decodedVideoFrames", videoFrames).put("decodedAudioBuffers", audioFrames)
                .put("decoders", JSONArray(decoders)).put("exportDurationNs", exportNs)
                .put("appApkSha256", hash(File(context.applicationInfo.sourceDir)))
                .put("testApkSha256", hash(File(instrumentation.context.applicationInfo.sourceDir)))
                .put("processPssKbAfterDecode", Debug.getPss()).put("sourceSha256", originalHash).put("outputSha256", hash(output))
            Log.i("CortoQualification", "AV_SYNC_JSON $report")
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "AV_SYNC_JSON $report\n") })
        } finally {
            for (file in listOf(output, source, video)) check(!file.exists() || file.delete())
            check(root.delete())
        }
    }

    private fun recordMarker(markers: LongArray, timeUs: Long) {
        ReferenceSignal.markerSeconds.forEachIndexed { index, second ->
            if (markers[index] < 0 && abs(timeUs - second * 1_000_000L) < 250_000) markers[index] = timeUs
        }
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
