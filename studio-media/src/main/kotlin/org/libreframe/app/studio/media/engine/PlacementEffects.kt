package org.libreframe.app.studio.media.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlMatrixTransformation
import androidx.media3.effect.RgbMatrix
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Transform
import org.libreframe.app.studio.media.effects.LiveParams

private fun currentTransform(clip: Clip, live: LiveParams): Transform = live.params?.transform ?: clip.transform

/**
 * Moves, scales and rotates an already canvas-sized layer. Reads the transform per frame, so a live override moves the
 * layer without re-preparing. Used where the layer is not placed by the compositor (preview, and single-layer export).
 */
@OptIn(markerClass = [UnstableApi::class])
internal class PlacementTransformation(
    private val clip: Clip,
    private val live: LiveParams,
    private val canvas: Canvas,
) : GlMatrixTransformation {
    // Media3 may keep the returned array, so every call returns a fresh one.
    override fun getGlMatrixArray(presentationTimeUs: Long): FloatArray =
        Placement.from(currentTransform(clip, live)).matrix(canvas.width, canvas.height)
}

/** Scales the colour towards black by the layer's opacity; with the black canvas behind it that is its opacity. */
@OptIn(markerClass = [UnstableApi::class])
internal class OpacityMatrix(
    private val clip: Clip,
    private val live: LiveParams,
) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray =
        opacityMatrix(Placement.from(currentTransform(clip, live)).alpha)
}
