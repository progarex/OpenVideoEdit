package org.libreframe.app

import java.util.Collections

internal enum class VideoOverlayRole { BASE, OVERLAY }

internal data class VideoOverlayInput(
    val role: VideoOverlayRole,
    val clipId: String,
    val sourceId: String,
    val sourceTimeUs: Long,
    val sourceFrameIndex: Int,
)

internal data class VideoOverlayFrame(
    val index: Int,
    val projectTimeUs: Long,
    val base: VideoOverlayInput,
    val overlay: VideoOverlayInput?,
) {
    val inputs: List<VideoOverlayInput> get() = listOfNotNull(base, overlay)
}

/** Source clocks are independent even when both roles read the same original. */
internal class VideoOverlayMapping(
    val project: EditProject,
    sources: List<SequenceSourceSnapshot>,
) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val node = requireNotNull(project.sequence.videoOverlay)
    val baselineProject = videoOverlayBaselineProject(project)
    val baselineSources = this.sources.filter { proof -> baselineProject.videoSources.any { it.id == proof.sourceId } }
    val baselineSchedule = SequenceFrameSchedule(baselineProject, baselineSources)
    val baseClip = project.sequence.clips.single()
    val baseSource = this.sources.single { it.sourceId == baseClip.sourceId }
    val overlaySource = this.sources.single { it.sourceId == node.sourceId }
    private val baseStartFrame = baseSource.videoPresentationTimesUs.indexOf(baseClip.sourceStartUs)
    val frameCount: Int get() = baselineSchedule.frameCount
    val durationUs: Long get() = baselineSchedule.durationUs
    val startFrame: Int
    val endFrameExclusive: Int
    private val sourceStartFrame: Int
    val fingerprint: String

    init {
        require(project.sequence.crossDissolve == null && baseClip.speed == ClipSpeed.NORMAL) {
            "VIDEO_OVERLAY_PROFILE: One NORMAL base and one independent NORMAL video overlay; no dissolve."
        }
        require(this.sources.map { it.sourceId } == project.videoSources.map { it.id })
        require(project.videoSources.zip(this.sources).all { (source, proof) ->
            source.uri == proof.uri && source.durationUs == proof.durationUs
        })
        startFrame = (0 until frameCount).singleOrNull { renderFrameTimeUs(it) == node.projectStartUs }
            ?: throw IllegalArgumentException("VIDEO_OVERLAY_PLACEMENT: Placement must be an actual CFR30 output boundary.")
        endFrameExclusive = (startFrame + 1..frameCount).singleOrNull {
            renderFrameTimeUs(it) == node.projectEndUs
        } ?: throw IllegalArgumentException("VIDEO_OVERLAY_END: End-exclusive placement must be an unchanged project frame boundary.")
        sourceStartFrame = overlaySource.videoPresentationTimesUs.indexOf(node.sourceStartUs)
        val sourceEndFrame = if (node.sourceEndUs == overlaySource.durationUs) overlaySource.videoPresentationTimesUs.size
            else overlaySource.videoPresentationTimesUs.indexOf(node.sourceEndUs)
        require(sourceStartFrame >= 0 && sourceEndFrame > sourceStartFrame &&
            sourceEndFrame - sourceStartFrame == endFrameExclusive - startFrame) {
            "VIDEO_OVERLAY_SOURCE_RANGE: Exact source PTS boundaries and at least one full frame are required; no rounding."
        }
        (startFrame until endFrameExclusive).forEach { index ->
            val sourceTime = overlaySource.videoPresentationTimesUs[sourceStartFrame + index - startFrame]
            // Validate rational-grid quantization; the decoder still receives the original indexed PTS.
            require(kotlin.math.abs(sourceTime - (node.sourceStartUs + renderFrameTimeUs(index) - node.projectStartUs)) <= 1) {
                "VIDEO_OVERLAY_PHASE: Source and project clocks differ; no source timestamp was synthesized."
            }
        }
        fingerprint = titleFieldHash(listOf(PROFILE, node.id, node.sourceId, node.sourceStartUs, node.sourceEndUs,
            node.projectStartUs, node.centerX, node.centerY, node.sizeFraction, node.opacity, node.visible,
            baseClip.id, baseClip.sourceId, baseClip.sourceStartUs, baseClip.sourceEndUs,
            *this.sources.flatMap { listOf(it.sourceId, it.uri, it.durationUs, it.byteCount, it.sha256,
                it.formatFingerprint, it.width, it.height, it.rotationDegrees, it.audioChannels, it.audioSampleRate,
                it.videoPresentationTimesUs.joinToString(",")) }.toTypedArray()))
    }

    fun frame(index: Int): VideoOverlayFrame {
        require(index in 0 until frameCount)
        val baseSourceIndex = baseStartFrame + index
        val overlay = if (index in startFrame until endFrameExclusive) {
            val sourceIndex = sourceStartFrame + index - startFrame
            VideoOverlayInput(VideoOverlayRole.OVERLAY, node.id, node.sourceId,
                overlaySource.videoPresentationTimesUs[sourceIndex], sourceIndex)
        } else null
        return VideoOverlayFrame(index, renderFrameTimeUs(index), VideoOverlayInput(VideoOverlayRole.BASE,
            baseClip.id, baseSource.sourceId, baseSource.videoPresentationTimesUs[baseSourceIndex], baseSourceIndex), overlay)
    }

    companion object {
        const val PROFILE = "video-overlay-mapping-v1:independent-normal-roles:source-pts:end-exclusive:fixed-muted"
    }
}

/** Internal base/music video sampling only; complete audio preparation uses the unmodified graph. */
internal fun videoOverlayBaselineProject(project: EditProject): EditProject {
    val sequence = project.sequence
    val node = requireNotNull(sequence.videoOverlay)
    val sources = sequence.sources.filterNot { source ->
        (source.id == node.sourceId || source.id == sequence.secondMusicTrack?.sourceId) &&
            sequence.clips.none { it.sourceId == source.id } && sequence.musicTrack?.sourceId != source.id
    }
    return project.copy(sequence = EditSequence(sequence.id, sources, sequence.clips, sequence.canvas,
        sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays,
        sequence.captionTrack, sequence.crossDissolve, videoOverlay = null))
}

internal fun validatePlatformVideoOverlayProfile(
    project: EditProject, sources: List<SequenceSourceSnapshot>, music: SequenceMusicSourceSnapshot? = null,
    secondMusic: SequenceMusicSourceSnapshot? = null,
) {
    val sequence = project.sequence
    val node = requireNotNull(sequence.videoOverlay)
    require(sequence.clips.size == 1 && sequence.clips.single().speed == ClipSpeed.NORMAL &&
        sequence.crossDissolve == null && (sequence.canvas == null || sequence.canvas.aspect == CanvasAspect.LANDSCAPE)) {
        "VIDEO_OVERLAY_PROFILE: One NORMAL base, one independent overlay, landscape 720p30, no simultaneous dissolve."
    }
    require(sources.size in 1..2 && sources.map { it.sourceId } == project.videoSources.map { it.id } &&
        sources.map { it.sourceId }.toSet() == setOf(sequence.clips.single().sourceId, node.sourceId) &&
        sources.all { it.width == 1280 && it.height == 720 && it.rotationDegrees == 0 }) {
        "VIDEO_OVERLAY_FORMAT: Only verified upright 720p30 SDR originals are accepted."
    }
    require(sequence.sources.size == sources.size +
        listOfNotNull(sequence.musicTrack, sequence.secondMusicTrack).map { it.sourceId }.distinct().size)
    require((sequence.musicTrack == null) == (music == null))
    music?.let { proof ->
        val source = project.sources.single { it.id == sequence.musicTrack!!.sourceId }
        require(proof.sourceId == source.id && proof.uri == source.uri && proof.durationUs == source.durationUs &&
            proof.sampleRate == SequenceAudioClock.RATE)
    }
    require((sequence.secondMusicTrack == null) == (secondMusic == null))
    secondMusic?.let { proof ->
        val source = project.sources.single { it.id == sequence.secondMusicTrack!!.sourceId }
        require(proof.sourceId == source.id && proof.uri == source.uri && proof.durationUs == source.durationUs &&
            proof.sampleRate == SequenceAudioClock.RATE)
        if (proof.sourceId == music?.sourceId) require(proof == music) {
            "Shared imported originals must retain one identical immutable source proof, not conflicting caches."
        }
    }
    require(node.audio.muted || sources.single { it.sourceId == node.sourceId }.audioChannels in 1..2) {
        "VIDEO_OVERLAY_AUDIO_UNSUPPORTED: Unmute requires a present qualified AAC-LC 48000 Hz mono/stereo source track; no sound was invented."
    }
    require(node.centerX.isFinite() && node.centerY.isFinite() && node.sizeFraction.isFinite() &&
        node.opacity.isFinite() && node.sizeFraction in .1.. .75 && node.opacity in 0.0..1.0 &&
        node.centerX - node.sizeFraction / 2 >= 0 && node.centerX + node.sizeFraction / 2 <= 1 &&
        node.centerY - node.sizeFraction / 2 >= 0 && node.centerY + node.sizeFraction / 2 <= 1) {
        "VIDEO_OVERLAY_BOX: The normalized same-fraction 16:9 box must be fully in bounds; no clamp."
    }
    val baseline = videoOverlayBaselineProject(project)
    val baseSources = sources.filter { proof -> baseline.videoSources.any { it.id == proof.sourceId } }
    val pcmNeeded = project.requiresPcmPreparation || baseSources.any { it.audioChannels > 0 }
    val budget = if (pcmNeeded) SequenceAudioClock.AGGREGATE_SOURCE_BYTES
        else SequenceRenderLimits.WORKSPACE_BYTES - SequenceRenderLimits.OUTPUT_BYTES - 1024
    require(sources.sumOf { it.byteCount } + (music?.byteCount ?: 0) + (secondMusic?.byteCount ?: 0) +
        sequence.graphicAssets.sumOf { it.encodedBytes } <= budget) {
        "VIDEO_OVERLAY_BYTES: Every source, including hidden/zero-alpha overlay assets, remains in the unchanged workspace budget."
    }
    if (pcmNeeded) require(project.outputDurationUs % 125L == 0L)
    VideoOverlayMapping(project, sources)
}

internal class VideoOverlayGeometry(private val node: VideoOverlay) {
    val left: Double get() = node.centerX - node.sizeFraction / 2
    val top: Double get() = node.centerY - node.sizeFraction / 2
    val right: Double get() = node.centerX + node.sizeFraction / 2
    val bottom: Double get() = node.centerY + node.sizeFraction / 2

    fun alphaAt(projectTimeUs: Long, normalizedX: Double, normalizedY: Double): Double =
        if (node.visible && projectTimeUs >= node.projectStartUs && projectTimeUs < node.projectEndUs &&
            normalizedX >= left && normalizedX < right && normalizedY >= top && normalizedY < bottom)
            node.opacity else 0.0

    fun inverseMatrix(): FloatArray {
        val scale = node.sizeFraction
        return floatArrayOf((1 / scale).toFloat(), 0f, 0f, 0f, (1 / scale).toFloat(), 0f,
            (1280 * (.5 - node.centerX / scale)).toFloat(),
            (720 * (.5 - node.centerY / scale)).toFloat(), 1f)
    }
}
