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
) : Muxer.Factory {
    var videoFrames: Int = 0
        private set
    private var created = false

    override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> =
        if (trackType == C.TRACK_TYPE_VIDEO) ImmutableList.of(MimeTypes.VIDEO_H264)
        else if (trackType == C.TRACK_TYPE_AUDIO) ImmutableList.of(MimeTypes.AUDIO_AAC) else ImmutableList.of()

    override fun supportsWritingNegativeTimestampsInEditList(): Boolean = true

    override fun create(path: String): Muxer = sequenceMuxerOperation {
        require(!created && java.io.File(path).canonicalFile == files.stage.canonicalFile) { "Unexpected muxer output path." }
        created = true
        val output = CappedSequenceOutput(files)
        val delegate = try {
            // Media3 writes non-batched samples synchronously; released encoder buffers are never retained.
            Mp4Muxer.Builder(output).setAttemptStreamableOutputEnabled(false)
                .setSampleBatchingEnabled(false).setSampleCopyingEnabled(false).build()
        } catch (error: Throwable) {
            try { output.close() } catch (close: Throwable) { error.addSuppressed(close) }
            throw error
        }
        object : Muxer {
            private var videoTrack = -1
            private var audioTrack = -1
            private var closed = false
            private var previousAudio = Long.MIN_VALUE

            override fun addTrack(format: Format): Int = sequenceMuxerOperation {
                if (format.sampleMimeType == MimeTypes.VIDEO_H264) {
                    require(videoTrack == -1 && format.width == plan.profile.width && format.height == plan.profile.height &&
                        format.rotationDegrees == 0 && sequenceIsSdrColor(format.colorInfo)) {
                        "Encoded video track differs from the upright ${plan.profile.width}×${plan.profile.height} SDR approval: $format"
                    }
                    require(format.initializationData.isNotEmpty())
                    renderValidateSps(ByteBuffer.wrap(format.initializationData[0]), output = true)
                    videoTrack = delegate.addTrack(format)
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
                audioTrack
            }

            override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) = sequenceMuxerOperation {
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
                        if (bufferInfo.presentationTimeUs >= plan.schedule.durationUs) return@sequenceMuxerOperation
                    }
                }
                delegate.writeSampleData(trackId, byteBuffer, bufferInfo)
            }

            override fun addMetadataEntry(metadataEntry: Metadata.Entry) {
                // Source location/date/vendor metadata is deliberately not copied to the fresh output.
            }

            override fun close(): Unit = sequenceMuxerOperation {
                if (closed) return@sequenceMuxerOperation
                closed = true
                var failure: Throwable? = null
                try {
                    if (videoTrack >= 0) delegate.writeSampleData(
                        videoTrack, ByteBuffer.allocate(0),
                        BufferInfo(plan.schedule.durationUs, 0, C.BUFFER_FLAG_END_OF_STREAM),
                    )
                    if (audioTrack >= 0) delegate.writeSampleData(
                        audioTrack, ByteBuffer.allocate(0),
                        BufferInfo(plan.schedule.durationUs, 0, C.BUFFER_FLAG_END_OF_STREAM),
                    )
                } catch (error: Throwable) { failure = error }
                try { delegate.close() } catch (error: Throwable) {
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
internal class CappedSequenceOutput(private val files: RenderWorkspaceFiles) : SeekableMuxerOutput {
    private val file: RandomAccessFile
    private var open = true
    init {
        require(files.stage.createNewFile()) { "Encoded stage must be fresh and owned: ${files.stage}" }
        file = RandomAccessFile(files.stage, "rw")
        files.trace?.acquired("workspaceFile")
    }
    override fun isOpen(): Boolean = open
    override fun getPosition(): Long = file.filePointer
    override fun setPosition(position: Long) {
        if (position !in 0..SequenceRenderLimits.OUTPUT_BYTES) throw IOException("Stage seek exceeds cap: ${files.stage}")
        file.seek(position)
    }
    override fun getSize(): Long = file.length()
    override fun truncate(size: Long) {
        if (size !in 0..SequenceRenderLimits.OUTPUT_BYTES) throw IOException("Stage truncate exceeds cap: ${files.stage}")
        file.channel.truncate(size)
        files.trace?.measure(files.directory)
    }
    override fun write(src: ByteBuffer): Int {
        val size = maxOf(file.length(), file.filePointer + src.remaining().toLong())
        files.checkGrowth(files.stage, size, SequenceRenderLimits.OUTPUT_BYTES)
        val written = file.channel.write(src)
        files.trace?.measure(files.directory)
        return written
    }
    override fun close() {
        if (!open) return
        open = false
        try { file.fd.sync() } finally {
            try {
                file.close()
                files.trace?.released("workspaceFile")
            } catch (error: Throwable) {
                SequenceRenderSession.poison()
                throw error
            }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
private fun <T> sequenceMuxerOperation(block: () -> T): T = try {
    block()
} catch (error: Exception) {
    if (error is MuxerException) throw error
    throw MuxerException("Approved capped sequence muxer failed: ${error.message}", error)
}
