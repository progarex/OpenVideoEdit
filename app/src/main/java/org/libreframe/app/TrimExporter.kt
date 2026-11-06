package org.libreframe.app

import android.content.Context
import android.content.ContentUris
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs

class TrimExporter(private val context: Context) {
    // Kept for older callers during migration. The UI must use the approved-plan overload.
    fun export(project: EditProject, destination: Uri, isCancelled: () -> Boolean) {
        val plan = ExportPlanner(context).plan(project, isCancelled)
        require(!plan.requiresConfirmation) { "Effective sync-sample bounds differ; review and approve an export plan first." }
        export(project, destination, isCancelled, plan)
    }

    internal fun export(
        project: EditProject,
        destination: Uri,
        isCancelled: () -> Boolean,
        plan: ExportPlan,
    ) {
        project.requireSingleClipWorkflow()
        require(!project.requiresRenderedExport) { "Visual edits, titles or audio edits require rendered export; sample copy would omit accepted changes." }
        val source = Uri.parse(project.sourceUri)
        require(!sameDocument(source, destination)) { "Destination is the source; original media will not be overwritten." }
        require(plan.sourceUri == project.sourceUri &&
            plan.requestedStartUs == project.trimStartUs && plan.requestedEndUs == project.trimEndUs
        ) { "The export plan belongs to a different source or trim." }
        checkExportCancellation(isCancelled)
        var sourceDescriptor: ParcelFileDescriptor? = null
        var outputDescriptor: ParcelFileDescriptor? = null
        var muxer: MediaMuxer? = null
        var started = false
        var ownsDestination = false
        var failure: Throwable? = null
        fun record(error: Throwable) {
            if (failure == null) failure = error else failure!!.addSuppressed(error)
        }
        try {
            sourceDescriptor = requireNotNull(context.contentResolver.openFileDescriptor(source, "r")) {
                "The source could not be opened."
            }
            val planner = ExportPlanner(context)
            require(planner.inspect(sourceDescriptor, project, isCancelled) == plan) {
                "The source or media configuration changed after approval. Review a new export plan."
            }
            checkExportCancellation(isCancelled)
            // 'rw', unlike 'w' or 'rwt', must not truncate before descriptor identity is checked.
            outputDescriptor = requireNotNull(context.contentResolver.openFileDescriptor(destination, "rw")) {
                "The destination could not be opened for seekable read/write access."
            }
            val sourceStat = Os.fstat(sourceDescriptor.fileDescriptor)
            val outputStat = Os.fstat(outputDescriptor.fileDescriptor)
            require(sourceStat.st_dev != outputStat.st_dev || sourceStat.st_ino != outputStat.st_ino) {
                "Destination aliases the source; original media will not be overwritten."
            }
            require(outputStat.st_size == 0L) { "Choose a fresh, empty destination; existing output will not be overwritten." }
            ownsDestination = true
            checkExportCancellation(isCancelled)
            muxer = MediaMuxer(outputDescriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val writer = muxer
            val outputTracks = mutableMapOf<Int, Int>()
            val formats = mutableMapOf<Int, MediaFormat>()
            val lastTimes = mutableMapOf<Int, Long>()
            val info = MediaCodec.BufferInfo()
            planner.copySamples(
                sourceDescriptor, plan, isCancelled,
                onTrack = { index, format ->
                    formats[index] = format
                    if (format.getString(MediaFormat.KEY_MIME) == "video/avc" &&
                        format.containsKey(MediaFormat.KEY_ROTATION)
                    ) writer.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION))
                    outputTracks[index] = writer.addTrack(format)
                },
                onSample = { index, timeUs, flags, buffer, size ->
                    if (!started) {
                        writer.start()
                        started = true
                    }
                    if (timeUs >= plan.effectiveStartUs && timeUs < plan.effectiveEndUs) {
                        checkExportCancellation(isCancelled)
                        val outputTime = timeUs - plan.effectiveStartUs
                        info.set(0, size, outputTime, sampleCopyCodecFlags(flags))
                        writer.writeSampleData(outputTracks.getValue(index), buffer, info)
                        lastTimes[index] = outputTime
                    }
                },
            )
            checkExportCancellation(isCancelled)
            require(started && lastTimes.size == outputTracks.size) { "No complete samples were copied for a required track." }
            val empty = ByteBuffer.allocate(0)
            outputTracks.forEach { (index, outputIndex) ->
                val format = formats.getValue(index)
                val endUs = if (format.getString(MediaFormat.KEY_MIME) == "video/avc") {
                    plan.effectiveEndUs - plan.effectiveStartUs
                } else {
                    lastTimes.getValue(index) + 1_024_000_000L / format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                // MP4 muxer uses the empty EOS timestamp to set the final sample duration.
                info.set(0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                writer.writeSampleData(outputIndex, empty, info)
            }
            writer.stop()
            started = false
            writer.release()
            muxer = null
            outputDescriptor.fileDescriptor.sync()
            verifyOutput(sourceDescriptor, outputDescriptor, plan, outputTracks, isCancelled)
            checkExportCancellation(isCancelled)
        } catch (error: Throwable) {
            record(error)
        } finally {
            if (started) {
                try { muxer?.stop() } catch (error: Throwable) { record(error) }
            }
            try { muxer?.release() } catch (error: Throwable) { record(error) }
            try { outputDescriptor?.close() } catch (error: Throwable) { record(error) }
            try { sourceDescriptor?.close() } catch (error: Throwable) { record(error) }
        }
        if (failure == null) {
            try { checkExportCancellation(isCancelled) } catch (error: Throwable) { record(error) }
        }
        if (failure != null) {
            if (ownsDestination) {
                try {
                    deleteAndVerify(destination)
                } catch (cleanup: Throwable) {
                    val error = IOException(
                        "${failure!!.message} Cleanup could not be verified; partial output may remain at $destination: ${cleanup.message}",
                        failure,
                    )
                    error.addSuppressed(cleanup)
                    throw error
                }
            }
            throw failure!!
        }
    }

    private fun verifyOutput(
        source: ParcelFileDescriptor,
        output: ParcelFileDescriptor,
        plan: ExportPlan,
        tracks: Map<Int, Int>,
        isCancelled: () -> Boolean,
    ) {
        // Some platform muxers do not propagate failed writes or stop errors.
        check(Os.fstat(output.fileDescriptor).st_size > 0) { "Export verification failed: empty output." }
        val expected = MediaExtractor()
        val actual = MediaExtractor()
        try {
            expected.setDataSource(source.fileDescriptor)
            actual.setDataSource(output.fileDescriptor)
            check(actual.trackCount == tracks.size) { "Export verification failed: missing or extra tracks." }
            var buffer = ByteBuffer.allocateDirect(1024 * 1024)
            val digest = MessageDigest.getInstance("SHA-256")
            fun sampleHash(extractor: MediaExtractor): ByteArray {
                val size = extractor.sampleSize
                check(size in 1..ExportPlanner.MAX_SAMPLE_BYTES.toLong()) { "Export verification failed: invalid sample size." }
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size.toInt())
                buffer.clear()
                check(extractor.readSampleData(buffer, 0) == size.toInt()) { "Export verification failed: incomplete sample." }
                buffer.position(0)
                buffer.limit(size.toInt())
                digest.update(buffer)
                return digest.digest()
            }
            for ((sourceTrack, outputTrack) in tracks) {
                checkExportCancellation(isCancelled)
                val original = expected.getTrackFormat(sourceTrack)
                val exported = actual.getTrackFormat(outputTrack)
                val mime = original.getString(MediaFormat.KEY_MIME)
                check(exported.getString(MediaFormat.KEY_MIME) == mime) { "Export verification failed: codec changed." }
                val video = mime == "video/avc"
                val keys = if (video) listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT)
                    else listOf(MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT)
                for (key in keys) check(original.getInteger(key) == exported.getInteger(key)) {
                    "Export verification failed: $key changed."
                }
                for (key in listOf("csd-0", "csd-1")) {
                    check(original.getByteBuffer(key)?.duplicate() == exported.getByteBuffer(key)?.duplicate()) {
                        "Export verification failed: codec configuration changed."
                    }
                }
                if (video) {
                    fun rotation(format: MediaFormat): Int =
                        if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
                    check(rotation(original) == rotation(exported)) { "Export verification failed: orientation changed." }
                }
                val toleranceUs = 1_000L
                val packetUs = if (video) 0L else 1_024_000_000L / original.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                expected.selectTrack(sourceTrack)
                expected.seekTo(plan.effectiveStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                actual.selectTrack(outputTrack)
                actual.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (expected.sampleTrackIndex >= 0 && expected.sampleTime < plan.effectiveStartUs) expected.advance()
                var count = 0L
                var lastTimeUs = -1L
                while (expected.sampleTrackIndex >= 0 && expected.sampleTime < plan.effectiveEndUs) {
                    checkExportCancellation(isCancelled)
                    val timeUs = expected.sampleTime - plan.effectiveStartUs
                    // MP4 can place the first AAC packet at zero; later timestamps retain the common origin.
                    val allowedUs = if (!video && count == 0L) minOf(packetUs + 2, 50_000L) else toleranceUs
                    check(actual.sampleTrackIndex == outputTrack &&
                        abs(actual.sampleTime - timeUs) <= allowedUs) {
                        "Export verification failed: missing or displaced sample " +
                            "(track=$outputTrack, expected=$timeUs us, actual=${actual.sampleTime} us)."
                    }
                    check(sampleCopyCodecFlags(expected.sampleFlags) == sampleCopyCodecFlags(actual.sampleFlags) &&
                        expected.sampleSize == actual.sampleSize &&
                        MessageDigest.isEqual(sampleHash(expected), sampleHash(actual))) {
                        "Export verification failed: compressed sample changed."
                    }
                    lastTimeUs = timeUs
                    count++
                    expected.advance()
                    actual.advance()
                }
                check(count > 0 && actual.sampleTrackIndex < 0) { "Export verification failed: unexpected sample count." }
                val videoDurationUs = plan.effectiveEndUs - plan.effectiveStartUs
                val endUs = if (video) videoDurationUs else lastTimeUs + packetUs
                val durationToleranceUs = if (video) {
                    maxOf(toleranceUs, videoDurationUs / count, plan.outputDurationUs - videoDurationUs)
                } else maxOf(toleranceUs, packetUs)
                check(abs(exported.getLong(MediaFormat.KEY_DURATION) - endUs) <= durationToleranceUs) {
                    "Export verification failed: output duration changed " +
                        "(track=$outputTrack, expected=$endUs us, actual=${exported.getLong(MediaFormat.KEY_DURATION)} us)."
                }
                expected.unselectTrack(sourceTrack)
                actual.unselectTrack(outputTrack)
            }
        } finally {
            try { actual.release() } finally { expected.release() }
        }
    }

    private fun sameDocument(source: Uri, destination: Uri): Boolean {
        if (source.normalizeScheme() == destination.normalizeScheme()) return true
        if (source.scheme == "file" && destination.scheme == "file" &&
            File(requireNotNull(source.path)).canonicalFile == File(requireNotNull(destination.path)).canonicalFile
        ) return true
        if (DocumentsContract.isDocumentUri(context, source) && DocumentsContract.isDocumentUri(context, destination) &&
            source.authority == destination.authority &&
            DocumentsContract.getDocumentId(source) == DocumentsContract.getDocumentId(destination)
        ) return true
        val canonicalSource = context.contentResolver.canonicalize(source)
        val canonicalDestination = context.contentResolver.canonicalize(destination)
        return canonicalSource != null && canonicalSource == canonicalDestination
    }

    internal fun deleteAndVerify(destination: Uri) {
        if (destination.scheme == "file") {
            val file = File(requireNotNull(destination.path))
            check(file.delete() && !file.exists()) { "File deletion was refused." }
            return
        }
        val document = DocumentsContract.isDocumentUri(context, destination)
        if (document) {
            check(DocumentsContract.deleteDocument(context.contentResolver, destination)) { "Document provider refused deletion." }
        } else {
            check(context.contentResolver.delete(destination, null, null) > 0) { "Provider refused deletion." }
        }
        try {
            val idColumn = if (document) DocumentsContract.Document.COLUMN_DOCUMENT_ID else "_id"
            // MediaStore can revoke item access on deletion. Its scoped collection still
            // permits checking the exact owned row without requiring broad media access.
            val mediaStore = destination.authority == MediaStore.AUTHORITY
            val queryUri = if (mediaStore) {
                destination.buildUpon().encodedPath(requireNotNull(destination.encodedPath).substringBeforeLast('/')).build()
            } else destination
            val cursor = context.contentResolver.query(
                queryUri, arrayOf(idColumn),
                if (mediaStore) "_id=?" else null,
                if (mediaStore) arrayOf(ContentUris.parseId(destination).toString()) else null,
                null,
            )
                ?: error("Provider did not allow verification of deletion.")
            cursor.use { check(!it.moveToFirst()) { "Provider still lists the partial output." } }
        } catch (_: FileNotFoundException) {
            // A provider's explicit 'not found' is evidence of deletion; permission/IO errors are not.
        }
    }
}
