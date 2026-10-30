package org.libreframe.app

import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class SupportedMediaQualificationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private data class Case(val name: String, val width: Int, val height: Int, val rotation: Int, val channels: Int)

    @Test
    fun localDocumentsRetainResolutionRotationAndSamplesAcrossSavedTrimExport() {
        val offlineRequired = InstrumentationRegistry.getArguments().getString("requireOffline") == "true"
        val permissions = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertFalse("Production app requests Internet access.", "android.permission.INTERNET" in permissions)
        val cases = listOf(
            Case("corpus-landscape.mp4", 1920, 1080, 0, 0),
            Case("corpus-portrait.mp4", 1080, 1920, 0, 0),
            Case("corpus-rotate90-mono.mp4", 1280, 720, 90, 1),
            Case("corpus-rotate270-stereo.mp4", 1280, 720, 270, 2),
            Case("corpus-rotate180.mp4", 640, 480, 180, 0),
            Case("corpus-short-two-frame.mp4", 64, 64, 0, 0),
            Case("corpus-short.mp4", 64, 64, 0, 0),
        )
        val results = JSONArray()
        for (case in cases) {
            Log.i("CortoQualification", "CORPUS_CASE ${case.name}")
            if (offlineRequired) requireOffline()
            val uri = MediaFixtures.grant(case.name)
            val access = MediaAccess(context)
            val previouslyGranted = access.hasReadGrant(uri)
            val output = File.createTempFile("corpus-output-", ".mp4", context.filesDir)
            var project: EditProject? = null
            try {
                if (case.channels != 0) publishAudioCorpus(uri, case)
                access.acquireRead(uri, MediaFixtures.flags)
                val sourceHash = hash(uri)
                if (case.name == "corpus-short.mp4" && Build.VERSION.SDK_INT == 29) {
                    val draftsBefore = ProjectStore(context).list()
                    val failure = assertThrows(IOException::class.java) { access.probe(uri) }
                    assertEquals("The video duration could not be read.", failure.cause?.message)
                    assertEquals("Rejected source changed saved drafts.", draftsBefore, ProjectStore(context).list())
                    assertEquals("Rejected source changed original bytes.", sourceHash, hash(uri))
                    assertEquals("Rejected source produced output.", 0L, output.length())
                    if (offlineRequired) requireOffline()
                    results.put(JSONObject().put("name", case.name).put("status", "rejected-missing-duration")
                        .put("sourceSha256", sourceHash))
                    Log.i("CortoQualification", "CORPUS_REJECTED ${case.name} missing-duration")
                    continue
                }
                val source = access.probe(uri)
                Log.i("CortoQualification", "CORPUS_SOURCE ${case.name} durationUs=${source.durationUs}")
                if (case.name == "corpus-short-two-frame.mp4") assertEquals(80_000L, source.durationUs)
                if (case.name == "corpus-short.mp4") assertEquals(40_000L, source.durationUs)
                val initial = EditProject.create("Corpus ${case.name}", source.uri, source.displayName, source.durationUs)
                val trimmed = if (case.name in setOf("corpus-short.mp4", "corpus-short-two-frame.mp4")) {
                    initial
                } else initial.withTrim(450_000, 1_450_000)
                project = trimmed
                ProjectStore(context).save(trimmed)
                val reopened = requireNotNull(ProjectStore(context).get(trimmed.id))
                assertEquals(trimmed, reopened)
                assertEquals(source, MediaAccess(context).preflight(reopened))
                val plan = ExportPlanner(context).plan(reopened)
                TrimExporter(context).export(reopened, Uri.fromFile(output), { false }, plan)
                assertEquals("Source changed during export.", sourceHash, hash(uri))
                val extractor = MediaExtractor()
                var videoFrames = 0
                var audioBuffers = 0
                try {
                    extractor.setDataSource(output.path)
                    assertEquals(if (case.channels == 0) 1 else 2, extractor.trackCount)
                    for (track in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(track)
                        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
                        val expected = samples(uri, mime, plan.effectiveStartUs, plan.effectiveEndUs)
                        val actual = samples(Uri.fromFile(output), mime, 0, Long.MAX_VALUE)
                        assertTrue("No selected source samples for $mime.", expected.isNotEmpty())
                        assertEquals("Sample payloads changed or an end card was added.", expected, actual)
                        extractor.selectTrack(track)
                        assertEquals(0L, extractor.sampleTime)
                        if (mime == "video/avc") {
                            assertEquals(case.width, format.getInteger(MediaFormat.KEY_WIDTH))
                            assertEquals(case.height, format.getInteger(MediaFormat.KEY_HEIGHT))
                            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                                format.getInteger(MediaFormat.KEY_ROTATION)
                            } else 0
                            assertEquals(case.rotation, rotation)
                            assertTrue("Video duration differs from reported effective bounds.",
                                abs(format.getLong(MediaFormat.KEY_DURATION) -
                                    (plan.effectiveEndUs - plan.effectiveStartUs)) <= 33_334)
                            videoFrames = decodeSamples(extractor, format)
                            assertEquals(expected.size, videoFrames)
                        } else {
                            assertEquals("audio/mp4a-latm", mime)
                            assertEquals(case.channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                            audioBuffers = decodeSamples(extractor, format)
                            assertTrue("AAC track did not decode through EOS.", audioBuffers > 0)
                        }
                        extractor.unselectTrack(track)
                    }
                } finally {
                    extractor.release()
                }
                if (case.name == "corpus-short-two-frame.mp4") assertEquals(2, videoFrames)
                if (case.name == "corpus-short.mp4") assertEquals(1, videoFrames)
                if (offlineRequired) requireOffline()
                results.put(JSONObject().put("name", case.name).put("status", "exported")
                    .put("width", case.width).put("height", case.height)
                    .put("rotation", case.rotation).put("audioChannels", case.channels)
                    .put("decodedVideoFrames", videoFrames).put("decodedAudioBuffers", audioBuffers)
                    .put("effectiveStartUs", plan.effectiveStartUs).put("effectiveEndUs", plan.effectiveEndUs)
                    .put("sourceSha256", sourceHash).put("outputSha256", hash(Uri.fromFile(output))))
            } finally {
                project?.let { if (ProjectStore(context).get(it.id) != null) ProjectStore(context).delete(it.id) }
                check(!output.exists() || output.delete()) { "Corpus output cleanup failed." }
                if (!previouslyGranted) access.releaseRead(uri)
            }
        }
        val result = JSONObject().put("fingerprint", Build.FINGERPRINT).put("offlineVerified", offlineRequired)
            .put("appApkSha256", hash(Uri.fromFile(File(context.applicationInfo.sourceDir))))
            .put("testApkSha256", hash(Uri.fromFile(File(instrumentation.context.applicationInfo.sourceDir))))
            .put("cases", results).toString()
        check(result.toByteArray(Charsets.UTF_8).size < 3800) { "Corpus report exceeds one log entry." }
        Log.i("CortoQualification", "CORPUS_JSON $result")
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nCORPUS_JSON $result\n") })
    }

    private fun requireOffline() {
        assertEquals("Airplane mode was not enabled.", 1,
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0))
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.ACCESS_NETWORK_STATE")
        try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            assertNull("A default network is still available.", connectivity.activeNetwork)
            assertTrue("A network remains connected.", connectivity.allNetworks.isEmpty())
        } finally {
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun publishAudioCorpus(uri: Uri, case: Case) {
        val video = MediaFixtures.grant("corpus-rotate${case.rotation}.mp4")
        val composed = File.createTempFile("corpus-composed-", ".mp4", context.filesDir)
        try {
            ExportAudioFixtures.write(context, video, composed, case.channels)
            ParcelFileDescriptor.open(composed, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val extras = Bundle().apply { putParcelable("source", descriptor) }
                val result = context.contentResolver.call(uri, "publishCorpus", case.name, extras)
                assertTrue("Composed corpus publication failed.", result?.getBoolean("published") == true)
            }
            assertEquals(hash(Uri.fromFile(composed)), hash(uri))
        } finally {
            check(!composed.exists() || composed.delete()) { "Composed corpus cleanup failed." }
        }
    }

    private fun samples(uri: Uri, mime: String, startUs: Long, endUs: Long): List<String> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime
            }
            extractor.selectTrack(track)
            val bytes = ByteBuffer.allocate(1024 * 1024)
            val selected = mutableListOf<String>()
            while (extractor.sampleTrackIndex >= 0) {
                if (extractor.sampleTime >= endUs) break
                if (extractor.sampleTime >= startUs) {
                    check(extractor.sampleSize in 1..bytes.capacity().toLong()) { "Unexpected corpus sample size." }
                    bytes.clear()
                    val size = extractor.readSampleData(bytes, 0)
                    check(size > 0)
                    val digest = MessageDigest.getInstance("SHA-256")
                    digest.update(bytes.array(), 0, size)
                    selected += hex(digest.digest())
                    check(selected.size <= 128) { "Unexpected corpus sample count." }
                }
                if (!extractor.advance()) break
            }
            return selected
        } finally {
            extractor.release()
        }
    }

    private fun hash(uri: Uri): String = context.contentResolver.openInputStream(uri)!!.use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(8192)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
        }
        hex(digest.digest())
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
