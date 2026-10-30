package org.libreframe.app

import android.media.MediaCodec
import android.media.MediaExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SampleCopyFlagsTest {
    @Test
    fun syncSampleBecomesCodecKeyFrame() {
        assertEquals(
            MediaCodec.BUFFER_FLAG_KEY_FRAME,
            sampleCopyCodecFlags(MediaExtractor.SAMPLE_FLAG_SYNC),
        )
    }

    @Test
    fun ordinarySampleHasNoCodecFlags() {
        assertEquals(0, sampleCopyCodecFlags(0))
    }

    @Test
    fun encryptedSampleIsNotMisinterpretedAsCodecConfiguration() {
        assertThrows(IllegalArgumentException::class.java) {
            sampleCopyCodecFlags(MediaExtractor.SAMPLE_FLAG_ENCRYPTED)
        }
        assertThrows(IllegalArgumentException::class.java) {
            sampleCopyCodecFlags(MediaExtractor.SAMPLE_FLAG_SYNC or MediaExtractor.SAMPLE_FLAG_ENCRYPTED)
        }
    }

    @Test
    fun partialFrameIsNotMisinterpretedAsEndOfStream() {
        assertThrows(IllegalArgumentException::class.java) {
            sampleCopyCodecFlags(MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)
        }
    }

    @Test
    fun unknownSampleFlagsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            sampleCopyCodecFlags(8)
        }
    }
}
