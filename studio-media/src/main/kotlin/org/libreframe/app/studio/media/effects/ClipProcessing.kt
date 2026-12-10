package org.libreframe.app.studio.media.effects

import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.TextureOverlay
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.LiveClipParams

/*
 * FROZEN seam between the composition builder (engine/, owner E-Media-Engine) and per-clip processing
 * (effects/, owner E-Media-Effects). Signatures must not change without coordinator approval.
 * The bodies below are owned by E-Media-Effects.
 */

/**
 * Transient override of one clip, written on the main thread by PreviewEngine.setLive and read on the GL / audio
 * threads while frames are produced. Everything built by [ClipProcessing] must read it per frame, so dragging a slider or
 * a handle updates the preview without re-preparing the composition.
 */
class LiveParams {
    @Volatile
    var params: LiveClipParams? = null
}

object ClipProcessing {
    /**
     * One GL pass applying brightness, contrast, saturation, temperature, tint, highlights, shadows, sharpness and
     * vignette of `clip.effects.resolved()` (preset filter blended by its intensity), or `live.params?.effects` when set.
     * Must be cheap enough to attach to every video layer.
     */
    fun colorGrade(clip: Clip, live: LiveParams): Effect = ColorGradeEffect(clip, live)

    /**
     * One bounded SDR style pass, AFTER [colorGrade] and BEFORE fit/placement geometry. Preview attaches it to every
     * clip for live updates; export attaches active selections only, after validating all saved effect versions.
     * Media3 1.12 setSpeed/trim normalization runs upstream: GL presentation timestamps are already project time.
     */
    fun videoStyle(clip: Clip, live: LiveParams): Effect = VideoStyleEffect(clip, live)

    /**
     * A title as a texture overlay for composition-level effects. Rasterised with the same layout code as
     * TextLayoutMetrics. Position/scale/rotation/opacity come from `clip.transform` (or the live override), the
     * in/out animation is evaluated per frame from the clip window [startInTimelineUs, endInTimelineUs) in COMPOSITION
     * time, and the overlay is fully transparent outside that window. canvas* is the composition output size.
     */
    fun textOverlay(clip: Clip, canvasWidthPx: Int, canvasHeightPx: Int, live: LiveParams): TextureOverlay =
        TitleOverlay(clip, canvasWidthPx, canvasHeightPx, live)

    /**
     * A sticker or picture as a texture overlay, placed and animated exactly like [textOverlay] (contain-fitted in the
     * canvas at scale 1). The image comes from [loader] off the GL thread; [strict] (export) fails the frame when it can't
     * be decoded instead of drawing nothing.
     */
    internal fun graphicOverlay(
        clip: Clip,
        canvasWidthPx: Int,
        canvasHeightPx: Int,
        live: LiveParams,
        loader: GraphicBitmapLoader,
        strict: Boolean,
    ): TextureOverlay = GraphicOverlay(clip, canvasWidthPx, canvasHeightPx, live, loader, strict)

    /**
     * Audio processors for one clip's audio, to be applied AFTER any speed change so times are in timeline time:
     * gain = clip volume (or live override) x 0 when the clip is muted, with linear fade-in / fade-out ramps over
     * `clip.fadeInUs` / `clip.fadeOutUs` measured from the clip's start and end on the timeline.
     */
    fun audioProcessors(clip: Clip, live: LiveParams): List<AudioProcessor> = audioProcessors(clip, live, 1f)

    /**
     * As [audioProcessors], with the owning track's volume folded into the same gain stage
     * (clip volume x [trackGain]; a negative or NaN [trackGain] is silence).
     */
    fun audioProcessors(clip: Clip, live: LiveParams, trackGain: Float): List<AudioProcessor> =
        listOf(ClipGainAudioProcessor(clip, live, trackGain))
}
