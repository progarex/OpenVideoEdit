package org.libreframe.app.studio.domain.model

import kotlinx.serialization.Serializable

/** Immutable facts about one media source, captured by [org.libreframe.app.studio.domain.port.MediaProbe]. */
@Serializable
data class MediaInfo(
    val uri: String,
    val displayName: String = "",
    val durationUs: Long,
    /** Coded size before [rotationDegrees] is applied. */
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val frameRate: Float = 0f,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    val mimeType: String? = null,
) {
    private val quarterTurned: Boolean get() = ((rotationDegrees % 180) + 180) % 180 == 90

    /** Size as the viewer sees it (rotation applied). */
    val displayWidth: Int get() = if (quarterTurned) height else width
    val displayHeight: Int get() = if (quarterTurned) width else height

    val displayAspect: Float
        get() = if (displayWidth > 0 && displayHeight > 0) displayWidth.toFloat() / displayHeight else 16f / 9f
}
