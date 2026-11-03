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
        require(project.videoSources.size in 1..2 && project.sequence.clips.size in 1..10)
        require(durationUs in 1..SequenceRenderLimits.DURATION_US)
        require(sources.map { it.sourceId } == project.videoSources.map { it.id }) { "Video source proof identities/order differ." }
        require(sources.map { it.audioChannels }.distinct().size == 1) {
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
            for (index in start until end) {
                val sourceTime = proof.videoPresentationTimesUs[index]
                val projectTime = clip.projectStartUs + sourceTime - clip.sourceStartUs
                require(kotlin.math.abs(projectTime - renderFrameTimeUs(result.size)) <= 1) {
                    "Source/project timestamp phases are incompatible; no quantization was applied."
                }
                result += SequenceScheduledFrame(result.size, projectTime, clip.id, clip.sourceId, sourceTime)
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
    val fingerprint: String = sequencePlanFingerprint(project, projectRevision, profile, sources, titleProof, musicSource, audioMixProof),
) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val videoSources: List<SequenceSourceSnapshot> get() = sources
    val allSources: List<SequenceMediaSourceProof> get() = project.sources.map { source ->
        sources.firstOrNull { it.sourceId == source.id } ?: requireNotNull(musicSource?.takeIf { it.sourceId == source.id })
    }
    val outputAudioChannels: Int get() = audioMixProof?.analysis?.outputChannels ?: sources.first().audioChannels

    init {
        require(projectRevision >= 0)
        require(profile == visualRenderProfile(project)) { "Render profile geometry differs from the accepted canvas; fallback is disabled." }
        val canvas = project.sequence.canvas
        if (canvas != null) project.sequence.clips.forEach { clip ->
            val source = this.sources.single { it.sourceId == clip.sourceId }
            val sideways = source.rotationDegrees in setOf(90, 270)
            VisualGeometry(if (sideways) source.height else source.width, if (sideways) source.width else source.height, canvas, clip.visual)
        }
        require(schedule == SequenceFrameSchedule(project, this.sources)) { "Render schedule differs from the accepted graph." }
        require((project.sequence.musicTrack == null) == (musicSource == null)) { "Music requires a complete immutable source proof." }
        musicSource?.let {
            val source = project.sources.single { source -> source.id == it.sourceId }
            require(source.id == project.sequence.musicTrack!!.sourceId && source.uri == it.uri && source.durationUs == it.durationUs)
        }
        require(project.hasAudioEdits == (audioMixProof != null)) { "Accepted audio edits need native PCM analysis; legacy plans cannot hide audio data." }
        audioMixProof?.let {
            require(it.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(project.outputDurationUs) &&
                it.analysis.outputChannels == SequencePcmMix.outputChannels(project, this.sources)) {
                "Audio proof output format/sample count differs from the accepted project clock."
            }
            require(it.projectFingerprint == audioProjectFingerprint(project) &&
                it.sourceFingerprints == allSources.map { proof -> proof.sha256 + ":" + proof.formatFingerprint }) {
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
        require(fingerprint == sequencePlanFingerprint(project, projectRevision, profile, this.sources, titleProof, musicSource, audioMixProof)) {
            "Render plan fingerprint mismatch."
        }
    }

    override fun equals(other: Any?): Boolean = other is SequenceRenderPlan &&
        project == other.project && projectRevision == other.projectRevision && profile == other.profile &&
        sources == other.sources && schedule == other.schedule && titleProof == other.titleProof &&
        musicSource == other.musicSource && audioMixProof == other.audioMixProof && fingerprint == other.fingerprint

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
            "No HDR conversion, cadence conversion, silent fallback or source modification." +
            (if (plan.project.hasVisualEdits) " Visual canvas ${plan.project.sequence.canvas}; " +
                "per-clip crop/rotation/mirrors/Fit–Fill/scale/position and linear BT.709 exposure/contrast/saturation are frozen in this approval." else "") +
            (plan.titleProof?.let { " Static manual title is frozen in this approval. ${it.receiptText}" } ?: "") +
            (plan.audioMixProof?.let { " ${it.receiptText}" } ?: "")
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
internal data class SequenceRenderReceipt(val byteCount: Long, val videoFrameCount: Int, val durationUs: Long)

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
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(value: Any) {
        val bytes = value.toString().toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    field(if (project.hasAudioEdits) "sequence-audio-render-v4" else if (project.sequence.staticTitle != null) "sequence-static-title-render-v3" else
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
    project.sequence.canvas?.let { canvas ->
        field(canvas.aspect.name); field(canvas.rgb)
        project.sequence.clips.forEach {
            val v = it.visual
            field(v.crop.left); field(v.crop.top); field(v.crop.right); field(v.crop.bottom)
            field(v.rotationDegrees); field(v.mirrorX); field(v.mirrorY); field(v.positionX); field(v.positionY)
            field(v.scale); field(v.fitMode.name); field(v.exposureEv); field(v.contrast); field(v.saturation)
        }
        if (project.hasAudioEdits) {
            field(AudioProjectJson.encode(project))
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
    return renderHex(digest.digest())
}
