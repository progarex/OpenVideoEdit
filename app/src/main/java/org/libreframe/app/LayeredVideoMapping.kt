package org.libreframe.app

import java.util.Collections
import kotlin.math.abs

internal data class LayeredVideoInput(
    val roleId: String,
    val clipId: String,
    val sourceId: String,
    val sourceTimeUs: Long,
    val sourceFrameIndex: Int,
    val weight: Double,
)

internal data class LayeredVideoFrame(
    val index: Int,
    val projectTimeUs: Long,
    val base: CrossDissolveFrame,
    val overlay: VideoOverlayInput?,
    val overlayRoleId: String,
) {
    val inputs: List<LayeredVideoInput> get() = base.inputs.map {
        LayeredVideoInput(layeredBaseRole(it.sourceId), it.clipId, it.sourceId,
            it.sourceTimeUs, it.sourceFrameIndex, it.weight)
    } + listOfNotNull(overlay?.let {
        LayeredVideoInput(overlayRoleId, it.clipId, it.sourceId, it.sourceTimeUs, it.sourceFrameIndex, 1.0)
    })
}

internal fun layeredBaseRole(sourceId: String): String = "BASE:$sourceId"
internal fun layeredOverlayRole(node: VideoOverlay): String = "OVERLAY:${node.id}/${node.sourceId}"

/** Source indices select original PTS; only output time is quantized to the canonical CFR clock. */
internal class LayeredVideoMapping(val project: EditProject, sources: List<SequenceSourceSnapshot>) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val node = requireNotNull(project.sequence.videoOverlay)
    val baselineProject = layeredVideoBaselineProject(project)
    val baselineSources = this.sources.filter { proof -> baselineProject.videoSources.any { it.id == proof.sourceId } }
    val baselineSchedule = SequenceFrameSchedule(baselineProject, baselineSources)
    val transitionMapping: CrossDissolveMapping? = project.sequence.crossDissolve?.let {
        require(it.durationFrames == CrossDissolveMapping.FRAME_COUNT) {
            "LAYERED_VIDEO_DISSOLVE_DURATION: The native mapping requires the unchanged fixed six-frame transition."
        }
        CrossDissolveMapping(baselineProject, baselineSources, it.outgoingClipId, it.incomingClipId)
    }
    val decoderRoles: List<NativeDecoderRole> = Collections.unmodifiableList(
        baselineSources.map { NativeDecoderRole(layeredBaseRole(it.sourceId), it) } +
            NativeDecoderRole(layeredOverlayRole(node), this.sources.single { it.sourceId == node.sourceId }))
    val frameCount: Int get() = baselineSchedule.frameCount
    val seamFrame: Int? get() = transitionMapping?.seamFrame
    val durationUs: Long get() = baselineSchedule.durationUs
    val startFrame: Int
    val endFrameExclusive: Int
    private val sourceStartFrame: Int
    private val overlaySource = this.sources.single { it.sourceId == node.sourceId }
    val fingerprint: String

    init {
        require(project.requiresLayeredVideoRender && project.sequence.clips.size in 1..10 &&
            project.sequence.clips.all { it.speed == ClipSpeed.NORMAL }) {
            "LAYERED_VIDEO_GRAPH: PiP plus a transition or multiple NORMAL base clips requires the layered profile."
        }
        require(baselineSources.size in 1..2 && decoderRoles.size in 2..3 &&
            decoderRoles.map { it.id }.distinct().size == decoderRoles.size) {
            "LAYERED_VIDEO_ROLE_BUDGET: One or two distinct BASE roles plus exactly one independent PiP role are required."
        }
        require(this.sources.map { it.sourceId } == project.videoSources.map { it.id } &&
            project.videoSources.zip(this.sources).all { (source, proof) ->
                source.uri == proof.uri && source.durationUs == proof.durationUs
            }) {
            "LAYERED_VIDEO_SOURCE_IDENTITY: Ordered original identities, URIs or durations differ from their video proofs."
        }
        require(this.sources.all { it.width == 1280 && it.height == 720 && it.rotationDegrees == 0 } &&
            visualRenderProfile(project) == SequenceRenderProfile.P720P30_V1) {
            "LAYERED_VIDEO_FORMAT: Only NORMAL upright 1280x720 CFR30 SDR originals are accepted."
        }
        startFrame = (0 until frameCount).singleOrNull { renderFrameTimeUs(it) == node.projectStartUs }
            ?: throw IllegalArgumentException("LAYERED_VIDEO_PLACEMENT: Exact CFR30 placement is required.")
        endFrameExclusive = (startFrame + 1..frameCount).singleOrNull { renderFrameTimeUs(it) == node.projectEndUs }
            ?: throw IllegalArgumentException("LAYERED_VIDEO_END: Exact end-exclusive CFR30 placement is required.")
        sourceStartFrame = overlaySource.videoPresentationTimesUs.indexOf(node.sourceStartUs)
        val sourceEnd = if (node.sourceEndUs == overlaySource.durationUs) overlaySource.videoPresentationTimesUs.size
            else overlaySource.videoPresentationTimesUs.indexOf(node.sourceEndUs)
        require(sourceStartFrame >= 0 && sourceEnd - sourceStartFrame == endFrameExclusive - startFrame) {
            "LAYERED_VIDEO_SOURCE_RANGE: PiP source endpoints must be original indexed PTS; no rounding."
        }
        (startFrame until endFrameExclusive).forEach { index ->
            require(abs(overlaySource.videoPresentationTimesUs[sourceStartFrame + index - startFrame] -
                (node.sourceStartUs + renderFrameTimeUs(index) - node.projectStartUs)) <= 1) {
                "LAYERED_VIDEO_PIP_PHASE: Original PiP PTS and canonical output frame $index differ beyond one microsecond."
            }
        }
        val lastByRole = mutableMapOf<String, Long>()
        repeat(frameCount) { index ->
            val inputs = frame(index).inputs
            require(inputs.size in 1..3 && inputs.map { it.roleId }.distinct().size == inputs.size) {
                "LAYERED_VIDEO_ROLE_COLLISION: A base decoder cannot supply two simultaneous source times."
            }
            inputs.forEach { input ->
                require(input.sourceTimeUs >= (lastByRole[input.roleId] ?: -1L)) {
                    "LAYERED_VIDEO_SOURCE_ORDER: Every independently owned decoder role must remain monotone."
                }
                lastByRole[input.roleId] = input.sourceTimeUs
            }
        }
        fingerprint = titleFieldHash(listOf(PROFILE, project.id, project.name, project.createdAtEpochMillis,
            project.updatedAtEpochMillis, project.sequence.id, project.sources, project.sequence.clips,
            project.sequence.canvas ?: "default-canvas", project.sequence.crossDissolve ?: "no-dissolve", node,
            transitionMapping?.fingerprint ?: "no-dissolve", decoderRoles.map { listOf(it.id, it.source.sourceId) },
            this.sources.map { listOf(it.sourceId, it.uri, it.durationUs, it.byteCount, it.sha256,
                it.formatFingerprint, it.width, it.height, it.rotationDegrees, it.audioChannels, it.audioSampleRate,
                it.videoPresentationTimesUs) },
            (0 until frameCount).map { index ->
                frame(index).let { listOf(it.index, it.projectTimeUs, it.inputs) }
            }))
    }

    fun frame(index: Int): LayeredVideoFrame {
        require(index in 0 until frameCount) {
            "LAYERED_VIDEO_FRAME_INDEX: Frame $index is outside the complete $frameCount-frame project."
        }
        val base = transitionMapping?.frame(index) ?: baselineSchedule.frame(index).let { frame ->
            val source = baselineSources.single { it.sourceId == frame.sourceId }
            CrossDissolveFrame(index, renderFrameTimeUs(index), listOf(CrossDissolveInput(frame.clipId,
                frame.sourceId, frame.sourceTimeUs, source.videoPresentationTimesUs.indexOf(frame.sourceTimeUs), 1.0)))
        }
        val overlay = if (index in startFrame until endFrameExclusive) {
            val sourceIndex = sourceStartFrame + index - startFrame
            VideoOverlayInput(VideoOverlayRole.OVERLAY, node.id, node.sourceId,
                overlaySource.videoPresentationTimesUs[sourceIndex], sourceIndex)
        } else null
        return LayeredVideoFrame(index, renderFrameTimeUs(index), base, overlay, layeredOverlayRole(node))
    }

    companion object {
        const val PROFILE = "layered-video-mapping-v1:normal-monotone-base:independent-pip-role:original-indexed-pts:canonical-cfr30:fixed-six-frame-optional"
    }
}

internal fun layeredVideoBaselineProject(project: EditProject): EditProject =
    transitionProject(videoOverlayBaselineProject(project), TransitionChange(null))
