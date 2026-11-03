package org.libreframe.app

import android.graphics.Bitmap

/** Owned one-frame bitmap; the caller releases/replaces it. Never an encoded-export preview. */
internal data class VisualPreviewFrame(
    val bitmap: Bitmap,
    val actualPresentationTimeUs: Long,
    val frameIndex: Int,
    val projectRevision: Long,
)
