package org.libreframe.app.studio.media.engine

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import kotlin.math.max
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.media.effects.ClipProcessing
import org.libreframe.app.studio.media.effects.GraphicBitmapLoader
import org.libreframe.app.studio.media.effects.LiveParams

/**
 * Turns a [LayerPlan] into the Media3 [Composition] that BOTH the preview player and the exporter consume (P9), so the
 * two cannot drift apart. Layout:
 *
 * - One video sequence per [VideoLane], top-most first (Media3 draws sequence 0 on top), then one audio-only sequence
 *   per [AudioLane] (the compositor's input id is the sequence index, so picture lanes must come first).
 * - Per clip: clip (trim) -> crop -> flip -> pre-scale -> colour grade -> fit to canvas -> placement. Placement is a GL
 *   matrix on the clip itself, except in a multi-layer export where the compositor places and blends the layers.
 * - Composition level: stretch to the canvas (gap filler frames are tiny black bitmaps), the export frame dropping
 *   (thinning to every n-th frame, see [ExportGuards.frameRatePlan]), and the stickers, pictures and titles as texture
 *   overlays evaluated in composition time (titles on top).
 *
 * [live] hands out the per-clip [LiveParams] the effects read every frame; an export passes throw-away holders.
 */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class CompositionBuilder(
    private val plan: LayerPlan,
    private val live: (String) -> LiveParams,
    private val dropToFrameRate: Float? = null,
    /** Decodes sticker/picture images; without one (JVM tests) graphic entries are left out of the composition. */
    private val graphics: GraphicBitmapLoader? = null,
) {
    constructor(
        project: Project,
        canvas: Canvas,
        purpose: RenderPurpose,
        live: (String) -> LiveParams,
        dropToFrameRate: Float? = null,
        graphics: GraphicBitmapLoader? = null,
    ) : this(LayerPlanner.plan(project, canvas, purpose), live, dropToFrameRate, graphics)

    private val canvas: Canvas get() = plan.canvas
    private val isExport: Boolean get() = plan.purpose == RenderPurpose.EXPORT

    /** The composition, or null when the plan has nothing to play. */
    fun build(): Composition? {
        val blocker = plan.issues.firstOrNull {
            it.kind == IssueKind.INVALID_TRANSITION || plan.transitionWindows.isNotEmpty()
        }
        require(blocker == null) {
            PlanMessages.exportBlocker(checkNotNull(blocker))
        }
        if (plan.isEmpty) return null
        val sequences = ArrayList<EditedMediaItemSequence>()
        plan.videoLanes.mapTo(sequences) { videoSequence(it) }
        plan.audioLanes.mapTo(sequences) { audioSequence(it) }
        val builder = Composition.Builder(sequences).setEffects(compositionEffects())
        if (plan.placementViaCompositor) {
            builder.setVideoCompositorSettings(StudioCompositorSettings(canvas, plan.videoLanes, live))
        }
        return builder.build()
    }

    private fun videoSequence(lane: VideoLane): EditedMediaItemSequence {
        val trackTypes = if (lane.hasAudio) setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO) else setOf(C.TRACK_TYPE_VIDEO)
        val sequence = EditedMediaItemSequence.Builder(trackTypes)
        for (item in lane.items) {
            when (item) {
                is GapItem -> sequence.addGap(item.durationUs)
                is ClipItem -> sequence.addItem(videoItem(item, lane))
            }
        }
        return sequence.build()
    }

    private fun audioSequence(lane: AudioLane): EditedMediaItemSequence {
        val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        for (item in lane.items) {
            when (item) {
                is GapItem -> sequence.addGap(item.durationUs)
                is ClipItem -> sequence.addItem(audioItem(item))
            }
        }
        return sequence.build()
    }

    private fun videoItem(item: ClipItem, lane: VideoLane): EditedMediaItem {
        val clip = item.clip
        val holder = live(clip.id)
        return baseItem(item)
            .setRemoveAudio(!item.keepAudio)
            .setEffects(
                Effects(
                    if (item.keepAudio) ClipProcessing.audioProcessors(clip, holder, item.trackGain) else emptyList(),
                    videoEffects(item, holder, lane),
                ),
            )
            .build()
    }

    private fun audioItem(item: ClipItem): EditedMediaItem {
        val clip = item.clip
        val media = checkNotNull(clip.media)
        return baseItem(item)
            .setRemoveVideo(media.hasVideo)
            .setEffects(Effects(ClipProcessing.audioProcessors(clip, live(clip.id), item.trackGain), emptyList()))
            .build()
    }

    /** Trim, duration and speed shared by every item. Media3 puts its own speed stage before the clip's audio gain. */
    private fun baseItem(item: ClipItem): EditedMediaItem.Builder {
        val clip = item.clip
        val media = checkNotNull(clip.media)
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionUs(clip.sourceInUs)
            .setEndPositionUs(clip.sourceOutUs)
            .build()
        val mediaItem = MediaItem.Builder().setUri(media.uri).setClippingConfiguration(clipping).build()
        val builder = EditedMediaItem.Builder(mediaItem)
            // The UNCLIPPED duration; CompositionPlayer needs it to lay out the timeline.
            .setDurationUs(max(media.durationUs, clip.sourceOutUs))
        if (clip.speed != 1f) {
            builder.setSpeed(SpeedParameters(ConstantSpeed(clip.speed), /* shouldMaintainPitch= */ PRESERVE_PITCH))
        }
        return builder
    }

    private fun videoEffects(item: ClipItem, holder: LiveParams, lane: VideoLane): List<Effect> {
        val clip = item.clip
        val media = checkNotNull(clip.media)
        val effects = ArrayList<Effect>()

        cropToNdc(clip.transform.crop)?.let { effects += Crop(it.left, it.right, it.bottom, it.top) }
        if (clip.transform.flipHorizontal || clip.transform.flipVertical) {
            effects += ScaleAndRotateTransformation.Builder()
                .setScale(if (clip.transform.flipHorizontal) -1f else 1f, if (clip.transform.flipVertical) -1f else 1f)
                .build()
        }
        preScaleSize(media.displayWidth, media.displayHeight, clip.transform.crop, canvas)?.let { (w, h) ->
            effects += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_STRETCH_TO_FIT)
        }

        // The preview always attaches the grade so a live effects override on an identity clip is visible at once.
        if (!isExport || !clip.effects.isIdentity) effects += ClipProcessing.colorGrade(clip, holder)
        if (!isExport || (clip.effects.videoEffect.type != org.libreframe.app.studio.domain.model.VideoEffectType.NONE &&
                clip.effects.videoEffect.intensity > 0f)) {
            effects += ClipProcessing.videoStyle(clip, holder)
        }

        effects += Presentation.createForWidthAndHeight(canvas.width, canvas.height, Presentation.LAYOUT_SCALE_TO_FIT)

        if (lane.transitionBase || (!plan.placementViaCompositor && (!isExport || !Placement.from(clip.transform).isIdentity))) {
            effects += PlacementTransformation(clip, holder, canvas)
            effects += OpacityMatrix(clip, holder)
        }
        if (lane.transitionBase) {
            effects += TransitionEffect(clip.id, plan.transitionWindows, plan.videoLanes.indexOf(lane) ==
                plan.videoLanes.indexOfFirst { it.transitionBase })
        }
        return effects
    }

    private fun compositionEffects(): Effects {
        val effects = ArrayList<Effect>()
        effects += Presentation.createForWidthAndHeight(canvas.width, canvas.height, Presentation.LAYOUT_STRETCH_TO_FIT)
        if (isExport && dropToFrameRate != null) {
            effects += FrameDropEffect.createDefaultFrameDropEffect(dropToFrameRate)
        }
        // One OverlayEffect holds at most MAX_OVERLAYS_PER_EFFECT SDR overlays, so extra ones get further passes. Later
        // overlays draw on top: stickers and pictures first, then the titles above them.
        val overlays = ArrayList<TextureOverlay>()
        val loader = graphics
        if (loader != null) {
            plan.graphicEntries.mapTo(overlays) {
                ClipProcessing.graphicOverlay(it.clip, canvas.width, canvas.height, live(it.clip.id), loader, strict = isExport)
            }
        }
        plan.textEntries.mapTo(overlays) { ClipProcessing.textOverlay(it.clip, canvas.width, canvas.height, live(it.clip.id)) }
        for (chunk in overlays.chunked(MAX_OVERLAYS_PER_EFFECT)) effects += OverlayEffect(chunk)
        return Effects(emptyList(), effects)
    }

    private class ConstantSpeed(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = speed

        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }

    private companion object {
        const val MAX_OVERLAYS_PER_EFFECT = 15

        /** Speed changes keep the pitch (conventional time stretch) instead of the varispeed tape effect. */
        const val PRESERVE_PITCH = true
    }
}
