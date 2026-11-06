package org.libreframe.app.studio.media

import androidx.media3.common.Player
import kotlinx.coroutines.flow.StateFlow
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project

data class PreviewStatus(
    val isPlaying: Boolean = false,
    /** True once the current composition is prepared and a frame can be shown. */
    val isReady: Boolean = false,
    val ended: Boolean = false,
    /** User-facing description of the last playback/composition error, if any. */
    val error: String? = null,
    /** Non-error note about what this preview cannot show (for example overlay video layers appear only in the export). */
    val notice: String? = null,
    /**
     * True when [error] ended this engine for good (Media3 never clears a player error): the owner has to [PreviewEngine.release]
     * it and create a new one. Other errors leave the engine usable.
     */
    val fatal: Boolean = false,
)

/**
 * Real-time preview of a whole [Project] (all layers, text, audio mix) using Media3 CompositionPlayer.
 *
 * Threading: every method must be called on the MAIN thread (the player's application looper).
 * The ViewModel owns exactly one engine and calls [release] in onCleared.
 */
interface PreviewEngine {
    /** Attach to a SurfaceView/PlayerSurface. Stable for the life of the engine. */
    val player: Player

    val status: StateFlow<PreviewStatus>

    /**
     * Rebuilds the composition for [project]. Must be cheap to call repeatedly: implementations coalesce rapid calls,
     * keep the playback position and play/pause state, and reuse decoders where Media3 allows.
     */
    fun setProject(project: Project)

    /** Transient override (no re-prepare) for a slider/gesture drag; null clears it. Re-renders the paused frame. */
    fun setLive(clipId: String, params: LiveClipParams?)

    fun play()
    fun pause()

    /** Seeks to the project timeline position; latest-wins and throttled so continuous scrubbing stays smooth. */
    fun seekTo(positionUs: Long)

    /** Current project-timeline position. Cheap; the UI polls it every frame while playing. */
    fun currentPositionUs(): Long

    fun release()
}
