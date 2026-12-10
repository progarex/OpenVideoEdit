package org.libreframe.app.studio.media.engine

import android.util.Pair as AndroidPair
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import org.libreframe.app.studio.media.effects.LiveParams

/**
 * Places each export layer on the canvas. The compositor's input id is the lane's sequence index (video lanes come
 * first, in plan order), and a lane is only drawn while one of its clips is active: over a gap the filler frame Media3
 * produces is hidden with a zero alpha.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class StudioCompositorSettings(
    private val canvas: Canvas,
    private val lanes: List<VideoLane>,
    private val live: (String) -> LiveParams,
) : VideoCompositorSettings {
    override fun getOutputSize(inputSizes: List<Size>): Size = Size(canvas.width, canvas.height)

    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
        val lane = lanes.getOrNull(inputId) ?: return HIDDEN
        val item = lane.clipAt(presentationTimeUs) ?: return HIDDEN
        if (lane.transitionBase) return PlacementOverlay(Placement.IDENTITY)
        val transform = live(item.clip.id).params?.transform ?: item.clip.transform
        return PlacementOverlay(Placement.from(transform))
    }

    private companion object {
        val HIDDEN: OverlaySettings = PlacementOverlay(Placement.IDENTITY.copy(alpha = 0f))
    }
}

/**
 * [Placement] as Media3 overlay settings. Not StaticOverlaySettings: its builder rejects anchors outside [-1, 1], which
 * is exactly where a layer dragged partly off the canvas lives.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class PlacementOverlay(private val placement: Placement) : OverlaySettings {
    override fun getAlphaScale(): Float = placement.alpha

    override fun getBackgroundFrameAnchor(): AndroidPair<Float, Float> = AndroidPair(placement.anchorX, placement.anchorY)

    override fun getScale(): AndroidPair<Float, Float> = AndroidPair(placement.scale, placement.scale)

    override fun getRotationDegrees(): Float = placement.rotationDegreesCcw
}
