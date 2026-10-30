package org.libreframe.app

import android.media.MediaCodec
import android.media.MediaExtractor

internal fun sampleCopyCodecFlags(sampleFlags: Int): Int {
    require(sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) {
        "Encrypted samples cannot be exported by sample copy."
    }
    require(sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME == 0) {
        "Partial-frame samples require reassembly and cannot be exported by this sample-copy path."
    }
    require(sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC.inv() == 0) {
        "The source contains unsupported sample flags: $sampleFlags."
    }
    return if (sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
        MediaCodec.BUFFER_FLAG_KEY_FRAME
    } else {
        0
    }
}
