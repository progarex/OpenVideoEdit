package org.libreframe.app.studio.media.engine

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The preview player as the UI binds it: [wrapped] plus a signal whenever the SurfaceView it draws into is created or
 * its size changes. CompositionPlayer re-targets its output on such a change but draws no new frame, so a paused picture
 * would stay black (a new surface after a rotation or a return from the background) until the next seek.
 *
 * [onSurfaceChanged] runs on the main thread and may fire several times in a row.
 */
@OptIn(UnstableApi::class)
internal class SurfaceAwarePlayer(wrapped: Player, private val onSurfaceChanged: () -> Unit) : ForwardingPlayer(wrapped) {
    private var watched: SurfaceHolder? = null

    private val callback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = onSurfaceChanged()

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = onSurfaceChanged()

        override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
    }

    override fun setVideoSurfaceView(surfaceView: SurfaceView?) {
        stopWatching()
        super.setVideoSurfaceView(surfaceView)
        if (surfaceView != null) {
            val holder = surfaceView.holder
            holder.addCallback(callback)
            watched = holder
        }
    }

    override fun clearVideoSurfaceView(surfaceView: SurfaceView?) {
        // Before the call: the composition player throws for a view that is no longer its output.
        if (surfaceView != null && surfaceView.holder === watched) stopWatching()
        super.clearVideoSurfaceView(surfaceView)
    }

    /** Stops observing the current view; the owner calls it before releasing the wrapped player. */
    fun stopWatching() {
        watched?.removeCallback(callback)
        watched = null
    }
}
