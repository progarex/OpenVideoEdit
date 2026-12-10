package org.libreframe.app.studio.media.engine

import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Muxer
import androidx.media3.transformer.InAppMp4Muxer
import java.nio.ByteBuffer

/**
 * Keeps AAC encoder flush packets outside the approved composition out of the presentation timeline.
 * Negative priming packets and every packet beginning before the end are retained. The supported muxer EOS sample
 * bounds the last retained packet; it does not rewrite a completed file or discard sound inside the composition.
 */
@OptIn(UnstableApi::class)
internal class CompositionEndMuxer private constructor(
    private val delegate: Muxer,
    private val endUs: Long,
) : Muxer by delegate {
    class Factory(private val endUs: Long) : Muxer.Factory {
        private val delegate = InAppMp4Muxer.Factory().setVideoDurationUs(endUs)
        override fun create(path: String): Muxer = CompositionEndMuxer(delegate.create(path), endUs)
        override fun create(pfd: ParcelFileDescriptor): Muxer = CompositionEndMuxer(delegate.create(pfd), endUs)
        override fun getSupportedSampleMimeTypes(trackType: Int) = delegate.getSupportedSampleMimeTypes(trackType)
        override fun supportsWritingNegativeTimestampsInEditList(): Boolean =
            delegate.supportsWritingNegativeTimestampsInEditList()
    }

    private class AudioEnd(var lastUs: Long = C.TIME_UNSET, var hasExcludedTail: Boolean = false)
    private val audio = HashMap<Int, AudioEnd>()
    private var closed = false

    override fun addTrack(format: Format): Int = delegate.addTrack(format).also {
        if (MimeTypes.isAudio(format.sampleMimeType)) audio[it] = AudioEnd()
    }

    override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) {
        val track = audio[trackId]
        if (track != null && bufferInfo.size > 0) {
            if (bufferInfo.presentationTimeUs >= endUs) {
                track.hasExcludedTail = true
                return
            }
            track.lastUs = bufferInfo.presentationTimeUs
        }
        delegate.writeSampleData(trackId, byteBuffer, bufferInfo)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            for ((trackId, track) in audio) {
                if (track.hasExcludedTail && track.lastUs != C.TIME_UNSET) {
                    delegate.writeSampleData(trackId, ByteBuffer.allocateDirect(0),
                        BufferInfo(endUs, 0, C.BUFFER_FLAG_END_OF_STREAM))
                }
            }
        } finally {
            delegate.close()
        }
    }
}
