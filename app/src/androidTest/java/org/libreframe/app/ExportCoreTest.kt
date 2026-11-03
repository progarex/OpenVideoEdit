package org.libreframe.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.content.ContentValues
import android.content.ContentUris
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException

@RunWith(AndroidJUnit4::class)
class ExportCoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun realBaselineFixturePlansAndExportsDecodableFullGops() {
        val source = project("long.mp4")
        val project = source.withTrim(450_000, 1_450_000)
        val planner = ExportPlanner(context)
        val plan = planner.plan(project)
        assertTrue(plan.requiresConfirmation)
        assertTrue(plan.effectiveStartUs <= project.trimStartUs)
        assertTrue(plan.effectiveEndUs >= project.trimEndUs)
        assertEquals(plan, planner.plan(project))
        withOutput { output ->
            TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
            assertTrue(output.length() > 0)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(output.path)
                assertEquals(1, extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
                assertTrue(kotlin.math.abs(format.getLong(MediaFormat.KEY_DURATION) - plan.outputDurationUs) <= 33_334)
                extractor.selectTrack(0)
                assertEquals(0L, extractor.sampleTime)
                assertTrue(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                assertTrue(decodeAll(extractor, format) > 0)
            } finally {
                extractor.release()
            }
        }
    }

    @Test fun shortFixtureSupportsValidatedEos() {
        val project = project("short.mp4")
        val plan = ExportPlanner(context).plan(project)
        assertEquals(project.sourceDurationUs, plan.effectiveEndUs)
        withOutput { output ->
            TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
            assertTrue(output.length() > 0)
        }
    }

    @Test fun generatedAacMonoAndStereoRetainCommonOriginAndDecode() {
        val video = project("long.mp4")
        for (channels in 1..2) {
            withOutput { av ->
                ExportAudioFixtures.write(context, Uri.parse(video.sourceUri), av, channels)
                val project = video.withSource(Uri.fromFile(av).toString(), video.sourceDisplayName, video.sourceDurationUs)
                    .withTrim(450_000, 1_450_000)
                val plan = ExportPlanner(context).plan(project)
                withOutput { output ->
                    TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
                    for (track in 0..1) {
                        val extractor = MediaExtractor()
                        try {
                            extractor.setDataSource(output.path)
                            assertEquals(2, extractor.trackCount)
                            val format = extractor.getTrackFormat(track)
                            extractor.selectTrack(track)
                            assertTrue(extractor.sampleTime in 0..21_334)
                            if (format.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")) {
                                assertEquals(channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                            }
                            assertTrue(decodeAll(extractor, format) > 0)
                        } finally {
                            extractor.release()
                        }
                    }
                }
            }
        }
    }

    @Test fun trimmedAacKeepsCommonOriginWithinOnePacket() {
        val video = project("gops.mp4")
        val sync = MediaExtractor()
        val start = try {
            sync.setDataSource(context, Uri.parse(video.sourceUri), null)
            sync.selectTrack(0)
            while (sync.sampleTrackIndex >= 0 &&
                (sync.sampleTime == 0L || sync.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0)) sync.advance()
            check(sync.sampleTime in 1 until 1_900_000L) { "Fixture did not emit a second GOP." }
            sync.sampleTime
        } finally {
            sync.release()
        }
        withOutput { av ->
            ExportAudioFixtures.write(context, Uri.parse(video.sourceUri), av, 1)
            val project = video.withSource(Uri.fromFile(av).toString(), video.sourceDisplayName, video.sourceDurationUs)
                .withTrim(start + 1, 1_900_000)
            val plan = ExportPlanner(context).plan(project)
            assertEquals(start, plan.effectiveStartUs)
            val originalAudio = MediaExtractor()
            val expectedAudioStart = try {
                originalAudio.setDataSource(av.path)
                originalAudio.selectTrack(1)
                while (originalAudio.sampleTime < start) check(originalAudio.advance())
                originalAudio.sampleTime - start
            } finally {
                originalAudio.release()
            }
            assertTrue(expectedAudioStart > 0)
            withOutput { output ->
                TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(output.path)
                    val audio = (0 until extractor.trackCount).single {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                    }
                    extractor.selectTrack(audio)
                    assertTrue(extractor.sampleTime >= 0)
                    assertTrue(kotlin.math.abs(extractor.sampleTime - expectedAudioStart) <= 21_334)
                    assertTrue(decodeAll(extractor, extractor.getTrackFormat(audio)) > 0)
                } finally {
                    extractor.release()
                }
            }
        }
    }

    @Test fun changedCompressedContentInvalidatesApprovalWithoutTouchingDestination() {
        val source = project("short.mp4")
        withOutput { local ->
            context.contentResolver.openInputStream(Uri.parse(source.sourceUri))!!.use { input ->
                local.outputStream().use { input.copyTo(it) }
            }
            val project = source.withSource(Uri.fromFile(local).toString(), source.sourceDisplayName, source.sourceDurationUs)
            val plan = ExportPlanner(context).plan(project)
            changeLastMdatByte(local)
            val changedPlan = ExportPlanner(context).plan(project)
            assertEquals(plan.effectiveEndUs, changedPlan.effectiveEndUs)
            assertFalse(plan.sourceFingerprint == changedPlan.sourceFingerprint)
            withOutput { output ->
                expectFailure<IllegalArgumentException> {
                    TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
                }
                assertTrue(output.exists())
                assertEquals(0L, output.length())
            }
        }
    }

    @Test fun ownedMediaStoreCancellationDeletesAndVerifiesExactRow() {
        val project = project("long.mp4")
        val plan = ExportPlanner(context).plan(project)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "export-core-${UUID.randomUUID()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/LibreFrameCoreTests")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val output = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
        var copying = false
        val rowId = ContentUris.parseId(output).toString()
        fun exists(): Boolean = resolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), "_id=?", arrayOf(rowId), null,
        )!!.use { it.moveToFirst() }
        try {
            expectFailure<CancellationException> {
                TrimExporter(context).export(project, output, {
                    if (!copying) {
                        copying = try {
                            resolver.openFileDescriptor(output, "r")!!.use { it.statSize > 0 }
                        } catch (_: FileNotFoundException) {
                            false
                        }
                    }
                    copying
                }, plan)
            }
            assertFalse(exists())
        } finally {
            if (exists()) resolver.delete(output, null, null)
        }
    }

    @Test fun readOnlyDestinationFailureNeverDeletesProviderSource() {
        val project = project("short.mp4")
        val output = MediaFixtures.grant("long.mp4")
        val before = hash(output)
        val plan = ExportPlanner(context).plan(project)
        expectFailure<SecurityException> {
            TrimExporter(context).export(project, output, { false }, plan)
        }
        assertTrue(before.contentEquals(hash(output)))
    }

    @Test fun staleApprovalAndInputFailureNeverDeleteExistingDestination() {
        val project = project("short.mp4")
        val plan = ExportPlanner(context).plan(project)
        withOutput { output ->
            val sentinel = "Existing user output".toByteArray()
            output.writeBytes(sentinel)
            expectFailure<IllegalArgumentException> {
                TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan.copy(sourceFingerprint = "stale"))
            }
            assertTrue(output.readBytes().contentEquals(sentinel))
            expectFailure<IllegalArgumentException> {
                TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan)
            }
            assertTrue(output.readBytes().contentEquals(sentinel))
        }
    }

    @Test fun cancellationBeforeOpenLeavesDestinationUntouched() {
        val project = project("short.mp4")
        val plan = ExportPlanner(context).plan(project)
        withOutput { output ->
            expectFailure<CancellationException> {
                TrimExporter(context).export(project, Uri.fromFile(output), { true }, plan)
            }
            assertTrue(output.exists())
            assertEquals(0L, output.length())
        }
    }

    @Test fun cancellationAfterMuxerStartsDeletesOnlyOwnedOutput() {
        val project = project("long.mp4")
        val before = hash(Uri.parse(project.sourceUri))
        val plan = ExportPlanner(context).plan(project)
        withOutput { output ->
            expectFailure<CancellationException> {
                TrimExporter(context).export(project, Uri.fromFile(output), { output.length() > 0 }, plan)
            }
            assertFalse(output.exists())
        }
        assertTrue(before.contentEquals(hash(Uri.parse(project.sourceUri))))
    }

    @Test fun sourceDestinationCollisionNeverDeletesSource() {
        val project = project("short.mp4")
        val uri = Uri.parse(project.sourceUri)
        val before = hash(uri)
        val plan = ExportPlanner(context).plan(project)
        expectFailure<IllegalArgumentException> {
            TrimExporter(context).export(project, uri, { false }, plan)
        }
        assertTrue(before.contentEquals(hash(uri)))
    }

    @Test fun canonicalFileAliasNeverTruncatesSource() {
        val project = project("short.mp4")
        withOutput { localSource ->
            context.contentResolver.openInputStream(Uri.parse(project.sourceUri))!!.use { input ->
                localSource.outputStream().use { input.copyTo(it) }
            }
            val localProject = project.withSource(Uri.fromFile(localSource).toString(), project.sourceDisplayName, project.sourceDurationUs)
            val plan = ExportPlanner(context).plan(localProject)
            val before = localSource.readBytes()
            val alias = Uri.fromFile(File(localSource.parentFile, ".${File.separator}${localSource.name}"))
            expectFailure<IllegalArgumentException> {
                TrimExporter(context).export(localProject, alias, { false }, plan)
            }
            assertTrue(before.contentEquals(localSource.readBytes()))
        }
    }

    private fun project(name: String): EditProject {
        val uri = MediaFixtures.grant(name)
        val extractor = MediaExtractor()
        val duration = try {
            extractor.setDataSource(context, uri, null)
            extractor.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION)
        } finally {
            extractor.release()
        }
        return EditProject.create("Export test", uri.toString(), name, duration)
    }

    private fun hash(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)!!.use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(8192)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
        }
        digest.digest()
    }

    private fun changeLastMdatByte(file: File) {
        RandomAccessFile(file, "rw").use { bytes ->
            while (bytes.filePointer < bytes.length()) {
                val start = bytes.filePointer
                val shortSize = bytes.readInt().toLong() and 0xffffffffL
                val type = ByteArray(4).also(bytes::readFully).toString(Charsets.US_ASCII)
                val size = when (shortSize) {
                    0L -> bytes.length() - start
                    1L -> bytes.readLong()
                    else -> shortSize
                }
                check(size >= 8 && start + size <= bytes.length())
                if (type == "mdat") {
                    val position = start + size - 1
                    bytes.seek(position)
                    val value = bytes.readUnsignedByte()
                    bytes.seek(position)
                    bytes.writeByte(value xor 1)
                    return
                }
                bytes.seek(start + size)
            }
        }
        error("Synthetic MP4 has no mdat box.")
    }

    private fun withOutput(block: (File) -> Unit) {
        val output = File(context.filesDir, "export-core-${UUID.randomUUID()}.mp4")
        check(output.createNewFile())
        try {
            block(output)
        } finally {
            check(!output.exists() || output.delete())
        }
    }

    private inline fun <reified T : Throwable> expectFailure(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is T) return
            throw AssertionError("Expected ${T::class.java.name}, got $error", error)
        }
        throw AssertionError("Expected ${T::class.java.name}")
    }

    private fun decodeAll(extractor: MediaExtractor, format: MediaFormat) = decodeSamples(extractor, format)
}
