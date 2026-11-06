package org.libreframe.app

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import androidx.media3.muxer.SeekableMuxerOutput
import com.google.common.collect.ImmutableList
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.abs

@OptIn(markerClass = [UnstableApi::class])
internal class SequenceCappedMuxerFactory(
    private val files: RenderWorkspaceFiles,
    private val plan: SequenceRenderPlan,
    private val diagnostics: SequenceExportDiagnostics = SequenceExportDiagnostics(),
    private val outputFactory: (RenderWorkspaceFiles, SequenceExportDiagnostics) -> SeekableMuxerOutput =
        { owned, diagnostic -> CappedSequenceOutput(owned, diagnostic) },
    private val delegateFactory: (SeekableMuxerOutput) -> Muxer = { output ->
        // Media3 writes non-batched samples synchronously; released encoder buffers are never retained.
        Mp4Muxer.Builder(output).setAttemptStreamableOutputEnabled(false)
            .setSampleBatchingEnabled(false).setSampleCopyingEnabled(false).build()
    },
) : Muxer.Factory {
    var videoFrames: Int = 0
        private set
    private var created = false

    override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> =
        if (trackType == C.TRACK_TYPE_VIDEO) ImmutableList.of(MimeTypes.VIDEO_H264)
        else if (trackType == C.TRACK_TYPE_AUDIO) ImmutableList.of(MimeTypes.AUDIO_AAC) else ImmutableList.of()

    override fun supportsWritingNegativeTimestampsInEditList(): Boolean = true

    override fun create(path: String): Muxer = sequenceMuxerOperation(diagnostics, "create") {
        require(!created && java.io.File(path).canonicalFile == files.stage.canonicalFile) { "Unexpected muxer output path." }
        created = true
        val output = outputFactory(files, diagnostics)
        val delegate = try {
            delegateFactory(output)
        } catch (error: Throwable) {
            try { output.close() } catch (close: Throwable) { error.addSuppressed(close) }
            throw error
        }
        object : Muxer {
            private var videoTrack = -1
            private var audioTrack = -1
            private var closed = false
            private var previousAudio = Long.MIN_VALUE

            override fun addTrack(format: Format): Int = sequenceMuxerOperation(diagnostics, "addTrack") {
                diagnostics.formatAttempt(sequenceDiagnosticFormat(format))
                if (format.sampleMimeType == MimeTypes.VIDEO_H264) {
                    require(videoTrack == -1 && format.width == plan.profile.width && format.height == plan.profile.height &&
                        format.rotationDegrees == 0 && sequenceIsSdrColor(format.colorInfo)) {
                        "Encoded video track differs from the upright ${plan.profile.width}×${plan.profile.height} SDR approval: ${sequenceDiagnosticFormat(format)}"
                    }
                    require(format.initializationData.isNotEmpty())
                    renderValidateSps(ByteBuffer.wrap(format.initializationData[0]), output = true)
                    videoTrack = delegate.addTrack(format)
                    diagnostics.format("video", videoTrack, sequenceDiagnosticFormat(format))
                    delegate.addMetadataEntry(Mp4OrientationData(0))
                    return@sequenceMuxerOperation videoTrack
                }
                require(format.sampleMimeType == MimeTypes.AUDIO_AAC && audioTrack == -1 &&
                    format.channelCount == plan.outputAudioChannels && format.channelCount in 1..2 &&
                    format.sampleRate == 48_000 && format.initializationData.isNotEmpty())
                val asc = format.initializationData[0]
                require(asc.size >= 2 && (asc[0].toInt() and 255) ushr 3 == 2 &&
                    (((asc[0].toInt() and 7) shl 1) or ((asc[1].toInt() and 255) ushr 7)) == 3 &&
                    ((asc[1].toInt() and 127) ushr 3) == format.channelCount)
                audioTrack = delegate.addTrack(format)
                diagnostics.format("audio", audioTrack, sequenceDiagnosticFormat(format))
                audioTrack
            }

            override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) = sequenceMuxerOperation(diagnostics, "writeSampleData") {
                diagnostics.sample(trackId, bufferInfo.presentationTimeUs, bufferInfo.size, bufferInfo.flags)
                require(bufferInfo.size >= 0 && bufferInfo.size <= byteBuffer.remaining())
                if (bufferInfo.size > 0) {
                    if (trackId == videoTrack) {
                        require(videoFrames < plan.schedule.frameCount &&
                            abs(bufferInfo.presentationTimeUs - plan.schedule.frame(videoFrames).projectTimeUs) <= 1
                        ) { "Encoder PTS/count departed from the approved frame schedule; no timestamp substitution is permitted." }
                        videoFrames++
                    } else {
                        // Preserve AAC priming, but not encoder padding beyond the end-exclusive project clock.
                        require(trackId == audioTrack && bufferInfo.presentationTimeUs > previousAudio &&
                            bufferInfo.presentationTimeUs >= -64_000 &&
                            bufferInfo.presentationTimeUs < plan.schedule.durationUs + 64_000
                        ) {
                            "AAC encoder timestamps exceed the approved preroll/tail bounds: " +
                                "pts=${bufferInfo.presentationTimeUs}, previous=$previousAudio, " +
                                "duration=${plan.schedule.durationUs}."
                        }
                        previousAudio = bufferInfo.presentationTimeUs
                        if (bufferInfo.presentationTimeUs >= plan.schedule.durationUs) {
                            diagnostics.skipped(trackId)
                            return@sequenceMuxerOperation
                        }
                    }
                }
                delegate.writeSampleData(trackId, byteBuffer, bufferInfo)
                diagnostics.accepted(trackId, bufferInfo.presentationTimeUs, bufferInfo.size)
            }

            override fun addMetadataEntry(metadataEntry: Metadata.Entry) {
                // Source location/date/vendor metadata is deliberately not copied to the fresh output.
            }

            override fun close(): Unit = sequenceMuxerOperation(diagnostics, "close") {
                if (closed) return@sequenceMuxerOperation
                closed = true
                var failure: Throwable? = null
                try {
                    for (track in listOf(videoTrack, audioTrack).filter { it >= 0 }) {
                        diagnostics.sample(track, plan.schedule.durationUs, 0, C.BUFFER_FLAG_END_OF_STREAM)
                        delegate.writeSampleData(track, ByteBuffer.allocate(0),
                            BufferInfo(plan.schedule.durationUs, 0, C.BUFFER_FLAG_END_OF_STREAM))
                    }
                } catch (error: Throwable) { diagnostics.retain(error); failure = error }
                try { delegate.close() } catch (error: Throwable) {
                    diagnostics.retain(error)
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
                try { output.close() } catch (error: Throwable) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
                failure?.let { throw it }
                Unit
            }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class CappedSequenceOutput(
    private val files: RenderWorkspaceFiles,
    private val diagnostics: SequenceExportDiagnostics = SequenceExportDiagnostics(),
) : SeekableMuxerOutput {
    private val file: RandomAccessFile
    private var open = true
    private var observedPosition = 0L
    private var observedSize = 0L
    init {
        diagnostics.writer("open", null, null)
        require(files.stage.createNewFile()) { "Encoded stage must be fresh and owned: ${files.stage}" }
        file = RandomAccessFile(files.stage, "rw")
        files.trace?.acquired("workspaceFile")
    }
    override fun isOpen(): Boolean = open
    override fun getPosition(): Long = writerOperation("position") { file.filePointer.also { observedPosition = it } }
    override fun setPosition(position: Long) = writerOperation("seek") {
        if (position !in 0..SequenceRenderLimits.OUTPUT_BYTES) throw IOException("Stage seek exceeds cap: ${files.stage}")
        file.seek(position)
        observedPosition = position
    }
    override fun getSize(): Long = writerOperation("size") { file.length().also { observedSize = it } }
    override fun truncate(size: Long): Unit = writerOperation("truncate") {
        if (size !in 0..SequenceRenderLimits.OUTPUT_BYTES) throw IOException("Stage truncate exceeds cap: ${files.stage}")
        file.channel.truncate(size)
        observedSize = minOf(observedSize, size)
        observedPosition = minOf(observedPosition, size)
        files.trace?.measure(files.directory)
    }
    override fun write(src: ByteBuffer): Int = writerOperation("write", src.remaining()) {
        observedSize = file.length()
        observedPosition = file.filePointer
        diagnostics.writer("write", observedPosition, observedSize, src.remaining())
        val size = maxOf(observedSize, observedPosition + src.remaining().toLong())
        files.checkGrowth(files.stage, size, SequenceRenderLimits.OUTPUT_BYTES)
        val written = file.channel.write(src)
        observedPosition += written
        observedSize = maxOf(observedSize, observedPosition)
        files.trace?.measure(files.directory)
        written
    }
    override fun close() {
        if (!open) return
        open = false
        writerOperation("close") {
            var failure: Throwable? = null
            try { file.fd.sync() } catch (error: Throwable) { diagnostics.retain(error); failure = error }
            try {
                file.close()
                files.trace?.released("workspaceFile")
            } catch (error: Throwable) {
                SequenceRenderSession.poison()
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
            failure?.let { throw it }
        }
    }

    private fun <T> writerOperation(operation: String, bytes: Int? = null, block: () -> T): T = diagnostics.guarded {
        // Never add diagnostic IO before close: an observation must not prevent resource release.
        diagnostics.writer(operation, observedPosition, observedSize, bytes)
        block()
    }
}

@OptIn(markerClass = [UnstableApi::class])
private fun <T> sequenceMuxerOperation(
    diagnostics: SequenceExportDiagnostics, operation: String, block: () -> T,
): T = try {
    diagnostics.muxer(operation)
    block()
} catch (error: Exception) {
    diagnostics.retain(error)
    if (error is MuxerException) throw error
    throw MuxerException("Approved capped sequence muxer failed: ${error.message}", error)
}

@OptIn(markerClass = [UnstableApi::class])
private fun sequenceDiagnosticFormat(format: Format): String = when (format.sampleMimeType) {
    MimeTypes.VIDEO_H264 -> "mime=video/avc width=${format.width} height=${format.height} rotation=${format.rotationDegrees}"
    MimeTypes.AUDIO_AAC -> "mime=audio/mp4a-latm rate=${format.sampleRate} channels=${format.channelCount} pcm=${format.pcmEncoding}"
    else -> "mime=unsupported"
}
