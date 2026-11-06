package org.libreframe.app

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Collections

internal enum class SequenceRenderProfile(val aspect: CanvasAspect) {
    P720P30_V1(CanvasAspect.LANDSCAPE), SQUARE720P30_V1(CanvasAspect.SQUARE), PORTRAIT720P30_V1(CanvasAspect.PORTRAIT);
    val width: Int get() = aspect.width
    val height: Int get() = aspect.height
}

internal fun visualRenderProfile(project: EditProject): SequenceRenderProfile =
    SequenceRenderProfile.entries.single { it.aspect == (project.sequence.canvas?.aspect ?: CanvasAspect.LANDSCAPE) }

internal object SequenceRenderLimits {
    const val SOURCE_BYTES = 16L * 1024 * 1024
    const val OUTPUT_BYTES = 32L * 1024 * 1024
    const val WORKSPACE_BYTES = 64L * 1024 * 1024
    const val DURATION_US = 10_000_000L
    const val WIDTH = 1280
    const val HEIGHT = 720
    const val VIDEO_BITRATE = 4_000_000
    const val AUDIO_BITRATE = 128_000
    const val MAX_RECORD_BYTES = 256 * 1024
    const val SESSION_TIMEOUT_MS = 120_000L
}

internal class SequenceSourceSnapshot(
    override val sourceId: String,
    override val uri: String,
    override val durationUs: Long,
    override val byteCount: Long,
    override val sha256: String,
    override val formatFingerprint: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    videoPresentationTimesUs: List<Long>,
    val audioChannels: Int,
    val audioSampleRate: Int,
) : SequenceMediaSourceProof {
    val videoPresentationTimesUs: List<Long> = Collections.unmodifiableList(videoPresentationTimesUs.toList())

    init {
        requireStableId(sourceId)
        require(uri.isNotBlank())
        require(durationUs in 1..SequenceRenderLimits.DURATION_US)
        require(byteCount in 1..SequenceRenderLimits.SOURCE_BYTES)
        requireRenderHash(sha256)
        requireRenderHash(formatFingerprint)
        require(width > 0 && height > 0 && maxOf(width, height) <= 1920 && minOf(width, height) <= 1080)
        require(rotationDegrees in setOf(0, 90, 180, 270))
        require(audioChannels in 0..2 && audioSampleRate == if (audioChannels == 0) 0 else 48_000)
        require(this.videoPresentationTimesUs.size in 1..300)
        this.videoPresentationTimesUs.forEachIndexed { index, time ->
            require(time >= 0 && kotlin.math.abs(time - renderFrameTimeUs(index)) <= 1) {
                "Only verified zero-origin 30/1 CFR source timestamps are render-eligible."
            }
            if (index > 0) require(time > this.videoPresentationTimesUs[index - 1])
        }
        require(kotlin.math.abs(durationUs - renderFrameTimeUs(this.videoPresentationTimesUs.size)) <= 1) {
            "Source EOS is not a verified 30/1 frame boundary."
        }
    }

    override fun equals(other: Any?): Boolean = other is SequenceSourceSnapshot &&
        sourceId == other.sourceId && uri == other.uri && durationUs == other.durationUs &&
        byteCount == other.byteCount && sha256 == other.sha256 && formatFingerprint == other.formatFingerprint &&
        width == other.width && height == other.height && rotationDegrees == other.rotationDegrees &&
        videoPresentationTimesUs == other.videoPresentationTimesUs && audioChannels == other.audioChannels &&
        audioSampleRate == other.audioSampleRate

    override fun hashCode(): Int = 31 * sourceId.hashCode() + sha256.hashCode()
}

internal data class SequenceScheduledFrame(
    val index: Int,
    val projectTimeUs: Long,
    val clipId: String,
    val sourceId: String,
    val sourceTimeUs: Long,
)

internal class SequenceFrameSchedule(project: EditProject, sources: List<SequenceSourceSnapshot>) {
    private val frames: List<SequenceScheduledFrame>
    val durationUs: Long = project.outputDurationUs
    val frameCount: Int get() = frames.size

    init {
        require(project.videoSources.size in 1..(if (project.requiresLayeredVideoRender) 3 else 2) &&
            project.sequence.clips.size in 1..10)
        require(durationUs in 1..SequenceRenderLimits.DURATION_US)
        require(sources.map { it.sourceId } == project.videoSources.map { it.id }) { "Video source proof identities/order differ." }
        require(sources.filter { proof -> project.sequence.clips.any { it.sourceId == proof.sourceId } }
            .map { it.audioChannels }.distinct().size == 1) {
            "Mixed audio presence or mono/stereo layouts are not render-eligible."
        }
        val byId = sources.associateBy { it.sourceId }
        val result = mutableListOf<SequenceScheduledFrame>()
        project.videoSources.forEach { source ->
            val proof = byId.getValue(source.id)
            require(source.uri == proof.uri && source.durationUs == proof.durationUs) { "Source metadata changed." }
        }
        project.sequence.clips.forEach { clip ->
            val proof = byId.getValue(clip.sourceId)
            val start = proof.videoPresentationTimesUs.indexOf(clip.sourceStartUs)
            val end = if (clip.sourceEndUs == proof.durationUs) proof.videoPresentationTimesUs.size
                else proof.videoPresentationTimesUs.indexOf(clip.sourceEndUs)
            require(start >= 0 && end > start) {
                "Off-grid source ranges are not render-eligible. Persisted microseconds are unchanged."
            }
            require(kotlin.math.abs(clip.projectStartUs - renderFrameTimeUs(result.size)) <= 1) {
                "Project seam is incompatible with the global CFR30 clock."
            }
            val scaledCount = (end - start).toLong() * clip.speed.denominator
            require(scaledCount % clip.speed.numerator == 0L) {
                "RETIME_FRAME_ALIGNMENT: The selected source frame count cannot produce whole CFR30 output frames at this speed."
            }
            val outputCount = (scaledCount / clip.speed.numerator).toInt()
            require(outputCount in 1..300 && result.size + outputCount <= 300) {
                "RENDER_DURATION_CAP: Retimed output exceeds the bounded CFR30 frame count."
            }
            for (local in 0 until outputCount) {
                val index = start + local * clip.speed.numerator / clip.speed.denominator
                val sourceTime = proof.videoPresentationTimesUs[index]
                val projectTime = if (clip.speed == ClipSpeed.NORMAL)
                    clip.projectStartUs + sourceTime - clip.sourceStartUs else renderFrameTimeUs(result.size)
                require(kotlin.math.abs(projectTime - renderFrameTimeUs(result.size)) <= 1) {
                    "Source/project timestamp phases are incompatible; no quantization was applied."
                }
                result += SequenceScheduledFrame(result.size, projectTime, clip.id, clip.sourceId, sourceTime)
            }
            require(kotlin.math.abs(clip.projectEndUs - renderFrameTimeUs(result.size)) <= 1) {
                "RETIME_FRAME_ALIGNMENT: The exact retimed end is incompatible with the global CFR30 clock."
            }
        }
        require(result.size in 1..300 && kotlin.math.abs(durationUs - renderFrameTimeUs(result.size)) <= 1)
        require(result.zipWithNext().all { (a, b) -> b.projectTimeUs > a.projectTimeUs })
        frames = Collections.unmodifiableList(result)
    }

    fun frame(index: Int): SequenceScheduledFrame = frames[index]

    fun selectedFrameIndex(nativeTimeUs: Long): Int? {
        if (nativeTimeUs < 0 || nativeTimeUs >= durationUs) return null
        return frames.indexOfFirst { kotlin.math.abs(it.projectTimeUs - nativeTimeUs) <= 1 }
            .also { require(it >= 0) { "Unexpected in-range native graph timestamp: $nativeTimeUs us." } }
    }

    fun pausedSeekPositionMs(index: Int): Long {
        val requestMs = frame(index).projectTimeUs / 1000L
        require(index == 0 || requestMs * 1000L > frame(index - 1).projectTimeUs) {
            "Public millisecond seek cannot isolate this required frame; source/project microseconds remain unchanged."
        }
        return requestMs
    }

    fun pausedDecodeAnchorIndex(index: Int): Int {
        val frame = frames[index]
        if (index == 0) return index
        val previous = frames[index - 1]
        return if (frame.clipId == previous.clipId && frame.sourceId == previous.sourceId &&
            frame.sourceTimeUs == previous.sourceTimeUs) index - 1 else index
    }

    override fun equals(other: Any?): Boolean = other is SequenceFrameSchedule &&
        durationUs == other.durationUs && frames == other.frames
    override fun hashCode(): Int = 31 * durationUs.hashCode() + frames.hashCode()
}

internal class SequenceRenderPlan(
    val project: EditProject,
    val projectRevision: Long,
    val profile: SequenceRenderProfile,
    sources: List<SequenceSourceSnapshot>,
    val schedule: SequenceFrameSchedule = SequenceFrameSchedule(project, sources),
    val titleProof: TitleRenderProof? = null,
    val musicSource: SequenceMusicSourceSnapshot? = null,
    val audioMixProof: SequenceAudioRenderProof? = null,
    graphicProofs: List<GraphicRenderProof> = emptyList(),
    val captionProof: CaptionRenderProof? = null,
    val transitionProof: TransitionRenderProof? = null,
    val videoOverlayProof: VideoOverlayRenderProof? = null,
    val secondMusicSource: SequenceMusicSourceSnapshot? = null,
    val layeredVideoProof: LayeredVideoRenderProof? = null,
    val fingerprint: String = sequencePlanFingerprint(project, projectRevision, profile, sources, titleProof, musicSource, audioMixProof, graphicProofs, captionProof, transitionProof, videoOverlayProof, secondMusicSource, layeredVideoProof),
) {
    val captionTrack: CaptionTrack? get() = project.sequence.captionTrack
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val graphicProofs: List<GraphicRenderProof> = Collections.unmodifiableList(graphicProofs.toList())
    val videoSources: List<SequenceSourceSnapshot> get() = sources
    val allSources: List<SequenceMediaSourceProof> get() = project.sources.map { source ->
        sources.firstOrNull { it.sourceId == source.id } ?:
            requireNotNull(listOfNotNull(musicSource, secondMusicSource).firstOrNull { it.sourceId == source.id })
    }
    val allRenderSources: List<RenderOriginalSnapshot> get() =
        allSources.map { RenderOriginalSnapshot(it.sourceId, it.uri, it.byteCount, it.sha256, false) } +
            project.sequence.graphicAssets.map { RenderOriginalSnapshot(it.id, it.uri, it.encodedBytes, it.sha256, true) }
    val outputAudioChannels: Int get() = audioMixProof?.analysis?.outputChannels ?:
        sources.single { it.sourceId == project.sequence.clips.first().sourceId }.audioChannels
    val requiresVisualPipeline: Boolean get() = project.hasVisualEdits || project.hasGraphics || captionTrack != null || project.hasVideoOverlay

    init {
        require(projectRevision >= 0)
        require(this.graphicProofs.map { it.assetId } == project.sequence.graphicAssets.map { it.id }) {
            "PNG_PROOF_SET: Every accepted graphic, including hidden/zero-alpha nodes, needs its own native pixel proof."
        }
        project.sequence.graphicAssets.forEach { asset ->
            val proof = this.graphicProofs.single { it.assetId == asset.id }
            require(asset.sha256 == proof.encodedSha256 && asset.width == proof.width && asset.height == proof.height && asset.rightsConfirmed) {
                "PNG_PROOF_CHANGED: Graphic asset differs from the accepted native proof."
            }
        }
        require(project.sequence.graphicAssets.sumOf { it.width.toLong() * it.height } <= GraphicLimits.TOTAL_PIXELS) {
            "PNG_RASTER_CAP: Graphics exceed the aggregate decoded-pixel budget."
        }
        if (project.hasGraphics) {
            val sourceBudget = if (project.requiresPcmPreparation) SequenceAudioClock.AGGREGATE_SOURCE_BYTES else
                SequenceRenderLimits.WORKSPACE_BYTES - SequenceRenderLimits.OUTPUT_BYTES - 1024
            require(allRenderSources.sumOf { it.byteCount } <= sourceBudget) {
                "PNG_WORKSPACE_CAP: Video/music plus PNG snapshots exceed the unchanged 64 MiB render workspace."
            }
        }
        require(profile == visualRenderProfile(project)) { "Render profile geometry differs from the accepted canvas; fallback is disabled." }
        val canvas = project.sequence.canvas
        if (canvas != null) project.sequence.clips.forEach { clip ->
            val source = this.sources.single { it.sourceId == clip.sourceId }
            val sideways = source.rotationDegrees in setOf(90, 270)
            VisualGeometry(if (sideways) source.height else source.width, if (sideways) source.width else source.height, canvas, clip.visual)
        }
        require(schedule == SequenceFrameSchedule(project, this.sources)) { "Render schedule differs from the accepted graph." }
        project.sequence.graphicOverlays.forEach { overlay ->
            require((0 until schedule.frameCount).any {
                val time = schedule.frame(it).projectTimeUs
                time >= overlay.startUs && time < overlay.endUs
            }) { "PNG_NO_SAMPLED_FRAME: Graphic interval contains no output-frame start; authored microseconds were not rounded." }
        }
        require((project.sequence.musicTrack == null) == (musicSource == null)) { "Music requires a complete immutable source proof." }
        musicSource?.let {
            val source = project.sources.single { source -> source.id == it.sourceId }
            require(source.id == project.sequence.musicTrack!!.sourceId && source.uri == it.uri && source.durationUs == it.durationUs)
        }
        require((project.sequence.secondMusicTrack == null) == (secondMusicSource == null)) {
            "Music slot 1 requires its independent immutable source proof; slots are never promoted."
        }
        secondMusicSource?.let {
            val source = project.sources.single { source -> source.id == it.sourceId }
            require(source.id == project.sequence.secondMusicTrack!!.sourceId && source.uri == it.uri &&
                source.durationUs == it.durationUs)
            if (it.sourceId == musicSource?.sourceId) require(it == musicSource) {
                "Shared imported originals require one identical source proof; audio-role mappings remain independent."
            }
        }
        require(allSources.size <= if (project.hasFourLaneAudio || project.requiresLayeredVideoRender) 4 else 3) { "Declared media-source profile exceeded." }
        require(project.requiresPcmPreparation == (audioMixProof != null)) { "Accepted audio/retime edits need native PCM analysis; legacy plans cannot hide audio data." }
        audioMixProof?.let {
            val audioProject = if (project.sequence.videoOverlay == null || project.hasFourLaneAudio ||
                project.requiresLayeredVideoRender) project else videoOverlayBaselineProject(project)
            val audioVideo = this.sources.filter { proof -> audioProject.videoSources.any { it.id == proof.sourceId } }
            val audioSources = allSources.filter { proof -> audioProject.sources.any { it.id == proof.sourceId } }
            require(it.profile == sequencePcmProfile(project)) {
                "PCM processing profile differs from the accepted retiming policy."
            }
            require(it.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(project.outputDurationUs) &&
                it.analysis.outputChannels == SequencePcmMix.outputChannels(audioProject, audioVideo)) {
                "Audio proof output format/sample count differs from the accepted project clock."
            }
            require(it.projectFingerprint == audioProjectFingerprint(audioProject) &&
                it.sourceFingerprints == audioSources.map { proof -> proof.sha256 + ":" + proof.formatFingerprint }) {
                "Audio proof differs from the complete graph/source identities."
            }
            require(allSources.sumOf { proof -> proof.byteCount } <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES) {
                "Audio-edited snapshots exceed the 28 MiB aggregate cap."
            }
            require(it.analysis.outputChannels == 0 || project.outputDurationUs % 125L == 0L) {
                "AUDIO_CLOCK_PROFILE: This end is not exactly representable by the qualified 48000 Hz AAC presentation clock. " +
                    "Review frame-aligned bounds with an exact audio endpoint; authored microseconds were not rounded."
            }
        }
        project.sequence.staticTitle.let { title ->
            require((title == null) == (titleProof == null)) { "Title rendering requires a complete native layout/raster proof." }
            if (title != null) {
                require(titleProof!!.titleFingerprint == titleFingerprint(title, titleProof.profile) &&
                    titleProof.width == profile.width && titleProof.height == profile.height &&
                    titleProof.fontDescriptor == "sans-serif:${if (title.bold) "BOLD" else "NORMAL"}:root:FIRSTSTRONG_LTR") {
                    "Title proof differs from the accepted title/canvas/style."
                }
                require((0 until schedule.frameCount).any { title.visibleAt(schedule.frame(it).projectTimeUs) }) {
                    "TITLE_NO_SAMPLED_FRAME: Title interval contains no output-frame start. Its microseconds were not quantized."
                }
            }
        }
        require((captionTrack == null) == (captionProof == null)) { "Captions require complete native proofs for every cue." }
        captionTrack?.let { track ->
            requireNotNull(project.sequence.canvas) { "Captions require the explicitly accepted canvas." }
            requireNotNull(captionProof).requireMatches(track, profile.width, profile.height)
            track.cues.forEach { cue ->
                require(cue.endUs <= schedule.durationUs && (0 until schedule.frameCount).any {
                    track.activeAt(renderFrameTimeUs(it))?.id == cue.id
                }) { "CAPTION_NO_SAMPLED_FRAME: Cue ${cue.id} has no output-frame start or exceeds the project; no quantization was applied." }
            }
        }
        require((project.sequence.crossDissolve == null || project.requiresLayeredVideoRender) == (transitionProof == null)) {
            "TRANSITION_PROOF_REQUIRED: The complete graph and its qualified native transition proof must agree."
        }
        transitionProof?.requireMatches(this)
        require((project.sequence.videoOverlay == null || project.requiresLayeredVideoRender) == (videoOverlayProof == null) &&
            (videoOverlayProof == null || transitionProof == null)) {
            "VIDEO_OVERLAY_PROOF_REQUIRED: The complete PiP graph requires its independent native proof, without dissolve."
        }
        videoOverlayProof?.requireMatches(this)
        require(project.requiresLayeredVideoRender == (layeredVideoProof != null) &&
            (layeredVideoProof == null || transitionProof == null && videoOverlayProof == null)) {
            "LAYERED_VIDEO_PROOF_REQUIRED: Layered graphs require their exclusive complete native proof."
        }
        layeredVideoProof?.requireMatches(this)
        require(fingerprint == sequencePlanFingerprint(project, projectRevision, profile, this.sources, titleProof, musicSource, audioMixProof, this.graphicProofs, captionProof, transitionProof, videoOverlayProof, secondMusicSource, layeredVideoProof)) {
            "Render plan fingerprint mismatch."
        }
    }

    override fun equals(other: Any?): Boolean = other is SequenceRenderPlan &&
        project == other.project && projectRevision == other.projectRevision && profile == other.profile &&
        sources == other.sources && schedule == other.schedule && titleProof == other.titleProof &&
        musicSource == other.musicSource && secondMusicSource == other.secondMusicSource && audioMixProof == other.audioMixProof &&
        graphicProofs == other.graphicProofs && captionProof == other.captionProof &&
        transitionProof == other.transitionProof && videoOverlayProof == other.videoOverlayProof &&
        layeredVideoProof == other.layeredVideoProof && fingerprint == other.fingerprint

    override fun hashCode(): Int {
        var result = project.hashCode()
        result = 31 * result + projectRevision.hashCode()
        result = 31 * result + profile.hashCode()
        result = 31 * result + sources.hashCode()
        result = 31 * result + schedule.hashCode()
        result = 31 * result + (titleProof?.hashCode() ?: 0)
        return 31 * result + fingerprint.hashCode()
    }
}

internal data class RenderApproval(val plan: SequenceRenderPlan, override val confirmed: Boolean = false) : JobApproval {
    init {
        require(plan.audioMixProof?.analysis?.hasClipping != true) {
            "AUDIO_CLIPPING: Reduce gains before export; clipping is never limited, clamped or normalized."
        }
    }
    override val mode: ExportMode get() = ExportMode.RENDER
    override val project: EditProject get() = plan.project
    override val projectRevision: Long get() = plan.projectRevision
    override val boundsText: String get() =
        "Rendered exact end-exclusive frame-aligned ranges: ${plan.schedule.frameCount} frames, " +
            "${plan.schedule.durationUs} microseconds; ${plan.profile.width}×${plan.profile.height} 30/1 SDR AVC Baseline L3.1, " +
            "4 Mbit/s target; ${if (plan.outputAudioChannels == 0) "no audio" else
                "AAC-LC 48000 Hz ${plan.outputAudioChannels} channel(s), 128 kbit/s target"}. " +
            "Temporary byte-exact private source copies (16 MiB/source), 32 MiB stage, 64 MiB total workspace. " +
            (if (plan.project.hasRetime)
                " Constant 0.5x/1x/2x source-frame hold/drop on the exact CFR30 output clock; $SEQUENCE_RETIME_CADENCE_PROFILE. " +
                    "Natural-pitch source sound; fixed project-clock title/music. No interpolation, HDR conversion, silent fallback or source modification."
            else "No HDR conversion, cadence conversion, silent fallback or source modification.") +
            (if (plan.project.hasVisualEdits) " Visual canvas ${plan.project.sequence.canvas}; " +
                "per-clip crop/rotation/mirrors/Fit–Fill/scale/position and linear BT.709 exposure/contrast/saturation are frozen in this approval." else "") +
            (plan.titleProof?.let { " Static manual title is frozen in this approval. ${it.receiptText}" } ?: "") +
            (plan.captionProof?.let { " Manual captions are burned into output pixels, not a sidecar. ${it.receiptText}" } ?: "") +
            (if (plan.project.hasGraphics) " ${plan.graphicProofs.size} authorized static PNG asset(s), each ≤4 MiB encoded/" +
                "1024×1024/1 Mi pixel; aggregate ≤12 MiB encoded/3 Mi bitmap pixels (12 MiB), " +
                "plus ≤3 Mi GPU texture pixels and ≤8 MiB sequential decode/hash scratch. " +
                "All PNG originals, including hidden/zero-opacity nodes, are pinned and byte-exact snapshots within the SAME 64 MiB workspace. " +
                (if (plan.captionTrack == null) "Video → PNG layers bottom-to-top → title always on top. " else
                    "Video → PNG layers bottom-to-top → captions → existing title always on top. ") +
                "Fractional size fits the rotated aspect inside both canvas dimensions; " +
                "off-canvas pixels clip, authored centers remain unchanged. " +
                plan.graphicProofs.joinToString(" ") { it.receiptText } else "") +
            (plan.audioMixProof?.let { " ${it.receiptText}" } ?: "") +
            (plan.transitionProof?.let { " ${it.receiptText}" } ?: "") +
            (plan.videoOverlayProof?.let { " ${it.receiptText}" } ?: "") +
            (plan.layeredVideoProof?.let { " ${it.receiptText}" } ?: "")
}

internal class SequencePresentedFrame(
    val actualPresentationTimeNs: Long,
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val pixelStride: Int,
    rgba: ByteBuffer,
) {
    val rgba: ByteBuffer = rgba.asReadOnlyBuffer()
}

internal data class SequencePreviewReceipt(val presentedFrameCount: Int, val actualPresentationTimesNs: List<Long>) {
    val captureMode: String get() = "paused-frame-seek"
}
internal data class SequenceRenderReceipt(
    val byteCount: Long, val videoFrameCount: Int, val durationUs: Long,
    val verifiedOutputSha256: String? = null,
)

internal fun renderFrameTimeUs(index: Int): Long {
    require(index in 0..300)
    return (index * 1_000_000L + 15) / 30
}

internal fun requireRenderHash(value: String) {
    require(value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }) { "Invalid SHA-256 proof." }
}

internal fun renderHash(bytes: ByteArray): String = renderHex(MessageDigest.getInstance("SHA-256").digest(bytes))
internal fun renderHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

private fun sequencePlanFingerprint(
    project: EditProject, revision: Long, profile: SequenceRenderProfile, sources: List<SequenceSourceSnapshot>,
    titleProof: TitleRenderProof?,
    musicSource: SequenceMusicSourceSnapshot?,
    audioMixProof: SequenceAudioRenderProof?,
    graphicProofs: List<GraphicRenderProof>,
    captionProof: CaptionRenderProof?,
    transitionProof: TransitionRenderProof? = null,
    videoOverlayProof: VideoOverlayRenderProof? = null,
    secondMusicSource: SequenceMusicSourceSnapshot? = null,
    layeredVideoProof: LayeredVideoRenderProof? = null,
): String {
    if (project.requiresLayeredVideoRender) {
        val proof = requireNotNull(layeredVideoProof) { "LAYERED_VIDEO_PROOF_REQUIRED" }
        return titleFieldHash(listOf("sequence-layered-video-render-v11", proof.fullContentSha256,
            revision, profile.name, proof.fingerprint))
    }
    if (project.sequence.videoOverlay != null) {
        val proof = requireNotNull(videoOverlayProof) { "VIDEO_OVERLAY_PROOF_REQUIRED: Native PiP approval proof is missing." }
        return titleFieldHash(listOf(if (project.hasFourLaneAudio) "sequence-video-overlay-render-v10" else "sequence-video-overlay-render-v9",
            proof.fullContentSha256, revision, profile.name, proof.fingerprint))
    }
    if (project.hasFourLaneAudio) {
        require(project.sequence.crossDissolve == null) { "FOUR_LANE_DISSOLVE_UNSUPPORTED" }
        return titleFieldHash(listOf("sequence-four-lane-render-v10", FourLaneAudioProjectJson.encode(project),
            revision, profile.name, sources.map { listOf(it.sourceId, it.uri, it.durationUs, it.byteCount, it.sha256,
                it.formatFingerprint, it.width, it.height, it.rotationDegrees, it.videoPresentationTimesUs,
                it.audioChannels, it.audioSampleRate) }, musicSource ?: "no-music-0", secondMusicSource ?: "no-music-1",
            requireNotNull(audioMixProof).fingerprint, titleProof?.fields() ?: "no-title",
            graphicProofs.map { it.fields() }, captionProof?.fingerprint ?: "no-captions"))
    }
    if (project.sequence.crossDissolve != null) {
        val proof = requireNotNull(transitionProof) { "TRANSITION_PROOF_REQUIRED: Native approval proof is missing." }
        return titleFieldHash(listOf("sequence-cross-dissolve-render-v8",
            proof.fullContentSha256, revision, profile.name, proof.fingerprint))
    }
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(value: Any) {
        val bytes = value.toString().toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    field(if (project.sequence.captionTrack != null) "sequence-manual-captions-render-v7:$CAPTION_RENDER_PROFILE" else if (project.hasGraphics) "sequence-static-png-render-v6:$GRAPHIC_RENDER_PROFILE" else if (project.hasRetime) "sequence-retime-render-v5:$SEQUENCE_RETIME_CADENCE_PROFILE:$SEQUENCE_RETIME_PCM_PROFILE" else if (project.hasAudioEdits) "sequence-audio-render-v4" else if (project.sequence.staticTitle != null) "sequence-static-title-render-v3" else
        if (project.hasVisualEdits) "sequence-visual-render-v2" else "sequence-render-v1")
    field(project.id); field(project.name); field(project.sequence.id)
    field(project.createdAtEpochMillis); field(project.updatedAtEpochMillis); field(revision); field(profile.name)
    field(sources.size)
    sources.forEach {
        field(it.sourceId); field(it.uri); field(it.durationUs); field(it.byteCount); field(it.sha256)
        field(it.formatFingerprint); field(it.width); field(it.height); field(it.rotationDegrees)
        field(it.audioChannels); field(it.audioSampleRate); field(it.videoPresentationTimesUs.size)
        it.videoPresentationTimesUs.forEach(::field)
    }
    project.sources.forEach { field(it.id); field(it.displayName); field(it.uri); field(it.durationUs) }
    field(project.sequence.clips.size)
    project.sequence.clips.forEach {
        field(it.id); field(it.sourceId); field(it.sourceStartUs); field(it.sourceEndUs); field(it.projectStartUs)
    }
    if (project.hasRetime) {
        field(RetimeProjectJson.encode(graphicAvProject(project)))
        field(requireNotNull(audioMixProof).fingerprint)
        musicSource?.let {
            field(it.sourceId); field(it.uri); field(it.durationUs); field(it.byteCount); field(it.sha256)
            field(it.formatFingerprint); field(it.channels); field(it.sampleRate)
        }
    }
    project.sequence.canvas?.let { canvas ->
        field(canvas.aspect.name); field(canvas.rgb)
        project.sequence.clips.forEach {
            val v = it.visual
            field(v.crop.left); field(v.crop.top); field(v.crop.right); field(v.crop.bottom)
            field(v.rotationDegrees); field(v.mirrorX); field(v.mirrorY); field(v.positionX); field(v.positionY)
            field(v.scale); field(v.fitMode.name); field(v.exposureEv); field(v.contrast); field(v.saturation)
        }
        if (project.hasAudioEdits && !project.hasRetime) {
            field(AudioProjectJson.encode(graphicAvProject(project)))
            musicSource?.let {
                field(it.sourceId); field(it.uri); field(it.durationUs); field(it.byteCount); field(it.sha256)
                field(it.formatFingerprint); field(it.channels); field(it.sampleRate)
            }
            field(requireNotNull(audioMixProof).fingerprint)
        }
        project.sequence.staticTitle?.let {
            field(titleFingerprint(it, requireNotNull(titleProof).profile))
            requireNotNull(titleProof).fields().forEach(::field)
        }
    }
    if (project.hasGraphics) {
        if (project.sequence.captionTrack == null) field(GraphicProjectJson.encodeObject(project).toString())
        field(graphicProofs.size)
        graphicProofs.forEach { it.fields().forEach(::field) }
    }
    if (project.sequence.captionTrack != null) {
        field(CaptionProjectJson.encodeObject(project).toString())
        field(requireNotNull(captionProof).fingerprint)
    }
    return renderHex(digest.digest())
}

/** Audio proofs bind only AV inputs; the outer graphics approval binds the complete accepted graph. */
internal fun graphicAvProject(project: EditProject): EditProject {
    val av = if (project.hasVideoOverlay) videoOverlayBaselineProject(project) else project
    return if (!av.hasGraphics && av.sequence.captionTrack == null && av.sequence.crossDissolve == null) av else av.copy(
        sequence = EditSequence(av.sequence.id, av.sources, av.sequence.clips, av.sequence.canvas,
            av.sequence.staticTitle, av.sequence.musicTrack),
    )
}
