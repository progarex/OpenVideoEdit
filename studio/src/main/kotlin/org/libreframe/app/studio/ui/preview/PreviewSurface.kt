package org.libreframe.app.studio.ui.preview

import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import org.libreframe.app.studio.domain.model.AspectRatio

/**
 * Keeps one [SurfaceView] attached as the video output of one [Player].
 *
 * Attaching waits for COMMAND_SET_VIDEO_SURFACE, which a player that is still being built does not offer yet, and
 * every change of player or view detaches the previous pair first. Detaching tolerates a player that already
 * released or already switched surface (the composition player throws when the view is no longer its output).
 */
internal class SurfaceBinding {
    private var player: Player? = null
    private var view: SurfaceView? = null
    private var attached = false

    private val listener = object : Player.Listener {
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
            attachIfPossible()
        }
    }

    val isAttached: Boolean get() = attached

    fun bind(view: SurfaceView, player: Player?) {
        if (this.view === view && this.player === player) {
            attachIfPossible()
            return
        }
        release()
        this.view = view
        this.player = player
        player?.addListener(listener)
        attachIfPossible()
    }

    fun release() {
        val player = player
        val view = view
        this.player = null
        this.view = null
        val wasAttached = attached
        attached = false
        if (player == null) return
        player.removeListener(listener)
        if (wasAttached && view != null) {
            try {
                player.clearVideoSurfaceView(view)
            } catch (_: IllegalArgumentException) {
                // The player already moved to another output.
            } catch (_: IllegalStateException) {
                // The player is already released.
            }
        }
    }

    private fun attachIfPossible() {
        val player = player ?: return
        val view = view ?: return
        if (attached || !player.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) return
        try {
            player.setVideoSurfaceView(view)
            attached = true
        } catch (_: IllegalStateException) {
            // The player was released between the state update and this call; a new player rebinds.
        }
    }
}

/**
 * The preview is drawn into a buffer of one fixed size per aspect ratio and the compositor scales it to the stage.
 * A SurfaceView that follows the layout gives the composition player a new size whenever a bottom panel opens or the
 * stage animates, and Media3 1.11.1 keeps presenting buffers of the old size afterwards, so a paused preview showed a
 * cropped, squeezed or black picture until playback had drawn enough new frames.
 */
internal fun previewBufferSize(aspect: AspectRatio): IntSize =
    aspect.sizeForShortSide(PREVIEW_BUFFER_SHORT_SIDE_PX).let { (width, height) -> IntSize(width, height) }

/** Short side of the fixed preview buffer; the preview engine plans its canvas with the same value (720). */
internal const val PREVIEW_BUFFER_SHORT_SIDE_PX = 720

/**
 * The video output: a SurfaceView driven by [player] whose buffer is fixed at [previewBufferSize]. The caller lays it
 * out as the exact canvas rectangle; the compositor scales the buffer to that rectangle.
 */
@Composable
internal fun PlayerSurface(player: Player?, aspect: AspectRatio, modifier: Modifier = Modifier) {
    val binding = remember { SurfaceBinding() }
    DisposableEffect(binding) { onDispose { binding.release() } }
    val buffer = previewBufferSize(aspect)
    AndroidView(
        factory = { context -> SurfaceView(context) },
        modifier = modifier,
        onRelease = { binding.release() },
        update = { view ->
            // Idempotent, and in place before the surface exists so the player never sees a layout-sized surface.
            view.holder.setFixedSize(buffer.width, buffer.height)
            binding.bind(view, player)
        },
    )
}

/**
 * True while there is nothing to show: no player, or a player that is not prepared. Only IDLE counts, never
 * BUFFERING, so scrub seeks do not flash the cover over the last frame.
 */
@Composable
internal fun rememberPlayerIdle(player: Player?): State<Boolean> {
    val idle = remember(player) { mutableStateOf(player == null || player.playbackState == Player.STATE_IDLE) }
    DisposableEffect(player) {
        if (player == null) {
            idle.value = true
            return@DisposableEffect onDispose { }
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                idle.value = playbackState == Player.STATE_IDLE
            }
        }
        idle.value = player.playbackState == Player.STATE_IDLE
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return idle
}
