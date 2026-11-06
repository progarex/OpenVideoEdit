package org.libreframe.app

import android.content.Context
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Internal native experiment, not a production render approval or a moving A/V preview. */
internal class PlatformDissolvePlan private constructor(
    val baseline: SequenceRenderPlan,
    val mapping: CrossDissolveMapping,
    val audioProof: PlatformDissolveAudioProof?,
    val editingGraph: Boolean = false,
    validateRuntimeAudio: Boolean = true,
) {
    constructor(baseline: SequenceRenderPlan, mapping: CrossDissolveMapping) : this(baseline, mapping, null)

    val fingerprint: String
    val profile: String get() = if (editingGraph) EDITING_GRAPH_PROFILE
        else if (audioProof == null) PROFILE else HARD_CUT_AUDIO_PROFILE

    init {
        require(baseline.transitionProof == null && baseline.project.sequence.crossDissolve == null &&
            baseline.videoOverlayProof == null && baseline.project.sequence.videoOverlay == null) {
            "TRANSITION_NATIVE_BASELINE: Full approvals must use production dispatch; sampling removes only the transition."
        }
        require(baseline.project == mapping.project && baseline.sources == mapping.sources) {
            "PLATFORM_DISSOLVE_IDENTITY: Mapping must use the identical baseline graph and source proofs."
        }
        require(baseline.profile == SequenceRenderProfile.P720P30_V1)
        if (editingGraph) validatePlatformDissolveEditingProfile(baseline.project, baseline.sources, baseline.musicSource)
        else validatePlatformDissolveProfile(baseline.project, baseline.sources, allowHardCutAudio = audioProof != null)
        require(mapping.outgoingSource.sourceId != mapping.incomingSource.sourceId) {
            "PLATFORM_DISSOLVE_SOURCES: The seam must use two distinct source identities."
        }
        require(editingGraph || baseline.titleProof == null && baseline.musicSource == null &&
            baseline.audioMixProof == null && baseline.graphicProofs.isEmpty() && baseline.captionProof == null) {
            "PLATFORM_DISSOLVE_PROOFS: Unrendered effect/audio proofs are unsupported."
        }
        require(baseline.schedule == mapping.baselineSchedule)
        validatePlatformDissolveSourceOrder(mapping)
        audioProof?.requireMatches(baseline, mapping, checkRuntime = validateRuntimeAudio)
        if (editingGraph) {
            require(baseline.audioMixProof?.analysis?.hasClipping != true)
            require((audioProof != null) == (baseline.outputAudioChannels > 0)) {
                "PLATFORM_DISSOLVE_AUDIO_MISSING: Every audible editing graph requires its complete PCM proof."
            }
            if (baseline.audioMixProof != null && audioProof != null) require(audioProof.pcmProof == baseline.audioMixProof)
        }
        fingerprint = platformDissolveFingerprint(baseline.fingerprint, mapping.fingerprint, audioProof?.fingerprint, editingGraph)
    }

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val PROFILE = "platform-dissolve-spike-v1:silent:720p30:avc-baseline31:bt709-limited:linear-bt709:two-owned-decoders"
        const val HARD_CUT_AUDIO_PROFILE = "platform-dissolve-spike-v2:baseline-hard-cut-pcm48-aac:720p30:avc-baseline31:bt709-limited:linear-bt709:staged-codecs"
        const val EDITING_GRAPH_PROFILE = "platform-dissolve-spike-v3:qualified-landscape-editing-graph:normal-visual-source-hardcuts-music:linear709-shared-pcm48-aac:staged-codecs"

        /** Metadata-only recovery. Execution revalidates the current device and every staged proof. */
        internal fun fromEditingProofMetadata(
            baseline: SequenceRenderPlan, mapping: CrossDissolveMapping, pcmProof: SequenceAudioRenderProof?,
        ): PlatformDissolvePlan {
            val audio = if (baseline.outputAudioChannels == 0) null else PlatformDissolveAudioProof(
                baseline.fingerprint, mapping.fingerprint, requireNotNull(pcmProof),
                PlatformDissolveAudioProof.EDITING_GRAPH_PROFILE)
            require(baseline.audioMixProof == null || baseline.audioMixProof == pcmProof)
            return PlatformDissolvePlan(baseline, mapping, audio, editingGraph = true, validateRuntimeAudio = false)
        }

        fun withEditingGraph(
            context: Context, baseline: SequenceRenderPlan, mapping: CrossDissolveMapping,
            isCancelled: () -> Boolean = { false },
        ): PlatformDissolvePlan {
            checkExportCancellation(isCancelled)
            require(baseline.project == mapping.project && baseline.sources == mapping.sources)
            validatePlatformDissolveEditingProfile(baseline.project, baseline.sources, baseline.musicSource)
            validatePlatformDissolveSourceOrder(mapping)
            require(mapping.outgoingSource.sourceId != mapping.incomingSource.sourceId)
            require(baseline.audioMixProof?.analysis?.hasClipping != true) {
                "PLATFORM_DISSOLVE_CLIPPING: Reduce authored gains; no limiter or normalization is used."
            }
            val audio = if (baseline.outputAudioChannels == 0) null else {
                baseline.audioMixProof?.let {
                    PlatformDissolveAudioProof(baseline.fingerprint, mapping.fingerprint, it,
                        PlatformDissolveAudioProof.EDITING_GRAPH_PROFILE)
                } ?: PlatformDissolveAudio.review(context, baseline, mapping, isCancelled, editingGraph = true)
            }
            return PlatformDissolvePlan(baseline, mapping, audio, editingGraph = true)
        }

        fun withHardCutAudio(
            context: Context, baseline: SequenceRenderPlan, mapping: CrossDissolveMapping,
            isCancelled: () -> Boolean = { false },
        ): PlatformDissolvePlan {
            require(baseline.project == mapping.project && baseline.sources == mapping.sources)
            validatePlatformDissolveProfile(baseline.project, baseline.sources, allowHardCutAudio = true)
            validatePlatformDissolveSourceOrder(mapping)
            require(mapping.outgoingSource.sourceId != mapping.incomingSource.sourceId &&
                baseline.titleProof == null && baseline.musicSource == null && baseline.audioMixProof == null &&
                baseline.graphicProofs.isEmpty() && baseline.captionProof == null)
            val proof = PlatformDissolveAudio.review(context, baseline, mapping, isCancelled)
            return PlatformDissolvePlan(baseline, mapping, proof)
        }
    }
}

internal fun validatePlatformDissolveEditingProfile(
    project: EditProject, sources: List<SequenceSourceSnapshot>, music: SequenceMusicSourceSnapshot? = null,
) {
    val sequence = project.sequence
    require(sequence.videoOverlay == null) { "VIDEO_OVERLAY_DISPATCH_REQUIRED: Dissolve cannot flatten PiP." }
    require(sequence.canvas == null || sequence.canvas.aspect == CanvasAspect.LANDSCAPE) {
        "PLATFORM_DISSOLVE_EDITING_CANVAS: Editing-graph output remains upright landscape 1280x720."
    }
    require(project.videoSources.size == 2 && sources.size == 2 &&
        project.videoSources.map { it.id } == sources.map { it.sourceId } &&
        sources.map { it.sourceId }.distinct().size == 2 &&
        sequence.clips.map { it.sourceId }.toSet() == sources.map { it.sourceId }.toSet() &&
        project.videoSources.zip(sources).all { (source, proof) ->
            source.uri == proof.uri && source.durationUs == proof.durationUs
        }) {
        "PLATFORM_DISSOLVE_EDITING_SOURCES: Exactly two used video sources and identical ordered proofs are required."
    }
    require(sequence.clips.all { it.speed == ClipSpeed.NORMAL } && sources.all {
        it.width == PlatformDissolvePlan.WIDTH && it.height == PlatformDissolvePlan.HEIGHT &&
            it.rotationDegrees == 0 && (it.audioChannels == 0 || it.audioSampleRate == SequenceAudioClock.RATE)
    }) { "PLATFORM_DISSOLVE_EDITING_FORMAT: Only NORMAL upright 720p CFR30 SDR sources and qualified 48k audio are supported." }
    require(project.sources.size == 2 + (if (sequence.musicTrack == null) 0 else 1))
    require((sequence.musicTrack == null) == (music == null)) { "PLATFORM_DISSOLVE_MUSIC_PROOF: Music cannot be omitted." }
    music?.let { proof ->
        val source = project.sources.single { it.id == sequence.musicTrack!!.sourceId }
        require(proof.sourceId == source.id && proof.uri == source.uri && proof.durationUs == source.durationUs &&
            proof.sampleRate == SequenceAudioClock.RATE)
    }
    require(sequence.graphicAssets.size <= 3 && sequence.graphicOverlays.size <= 3 &&
        sequence.graphicAssets.sumOf { it.width.toLong() * it.height } <= GraphicLimits.TOTAL_PIXELS)
    val mediaBytes = sources.sumOf { it.byteCount } + (music?.byteCount ?: 0L)
    val pcmNeeded = project.requiresPcmPreparation || sources.any { it.audioChannels > 0 }
    val budget = if (pcmNeeded) SequenceAudioClock.AGGREGATE_SOURCE_BYTES
        else SequenceRenderLimits.WORKSPACE_BYTES - SequenceRenderLimits.OUTPUT_BYTES - 1024
    require(mediaBytes + sequence.graphicAssets.sumOf { it.encodedBytes } <= budget) {
        "PLATFORM_DISSOLVE_EDITING_BYTES: Complete sources/assets exceed the unchanged shared workspace/PCM profile."
    }
    if (pcmNeeded) require(project.outputDurationUs % 125L == 0L) {
        "PLATFORM_DISSOLVE_EDITING_AUDIO_CLOCK: The authored project endpoint must be exact at 48000 Hz."
    }
    SequenceFrameSchedule(project, sources)
}

/** Pure admission also used by host tests; native staging separately revalidates the original format. */
internal fun validatePlatformDissolveProfile(
    project: EditProject, sources: List<SequenceSourceSnapshot>, allowHardCutAudio: Boolean = false,
) {
    val sequence = project.sequence
    require(sequence.videoOverlay == null) { "VIDEO_OVERLAY_DISPATCH_REQUIRED: Dissolve cannot flatten PiP." }
    require(sequence.canvas == null || sequence.canvas == CanvasVisual()) {
        "PLATFORM_DISSOLVE_CANVAS: Only default black landscape 1280x720 is supported."
    }
    require(project.sources.size == 2 && sources.size == 2 &&
        sources.map { it.sourceId }.distinct().size == 2 &&
        project.sources.map { it.id } == sources.map { it.sourceId } &&
        project.sources.zip(sources).all { (source, proof) ->
            source.uri == proof.uri && source.durationUs == proof.durationUs
        } && sequence.clips.map { it.sourceId }.toSet() == sources.map { it.sourceId }.toSet()) {
        "PLATFORM_DISSOLVE_SOURCES: Exactly two distinct used video sources with identical ordered proofs are required."
    }
    require(sequence.clips.all {
        it.speed == ClipSpeed.NORMAL && it.visual == ClipVisual() && it.audio == ClipAudio()
    }) {
        "PLATFORM_DISSOLVE_NEUTRAL: Speed, geometry, color and source-sound edits are unsupported."
    }
    require(sequence.staticTitle == null && sequence.musicTrack == null &&
        sequence.graphicAssets.isEmpty() && sequence.graphicOverlays.isEmpty() && sequence.captionTrack == null) {
        "PLATFORM_DISSOLVE_NODES: Titles, music, graphics and captions must not be silently omitted."
    }
    require(sources.all {
        it.width == PlatformDissolvePlan.WIDTH && it.height == PlatformDissolvePlan.HEIGHT &&
            it.rotationDegrees == 0 && (if (allowHardCutAudio)
                it.audioChannels in 1..2 && it.audioSampleRate == SequenceAudioClock.RATE
            else it.audioChannels == 0 && it.audioSampleRate == 0)
    }) {
        "PLATFORM_DISSOLVE_FORMAT: Unrotated 1280x720 CFR30 SDR BT.709 and the explicitly selected audio policy are required."
    }
    if (allowHardCutAudio) require(sources.map { it.audioChannels }.distinct().size == 1 &&
        sources.sumOf { it.byteCount } <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES &&
        project.outputDurationUs % 125L == 0L) {
        "PLATFORM_DISSOLVE_AUDIO_LAYOUT: Identical mono/stereo AAC-LC 48000 Hz, <=28 MiB and an exact PCM endpoint are required."
    }
    SequenceFrameSchedule(project, sources)
}

internal fun validatePlatformDissolveSourceOrder(mapping: CrossDissolveMapping) {
    val previous = mutableMapOf<String, Long>()
    repeat(mapping.frameCount) { index ->
        mapping.frame(index).inputs.forEach { input ->
            require(input.sourceTimeUs >= (previous[input.sourceId] ?: -1L)) {
                "PLATFORM_DISSOLVE_SOURCE_ORDER: Source requests must be monotonic; decoder restart/seek is unsupported."
            }
            previous[input.sourceId] = input.sourceTimeUs
        }
    }
}

internal fun platformDissolveFingerprint(
    baselineFingerprint: String, mappingFingerprint: String, audioProofFingerprint: String? = null,
    editingGraph: Boolean = false,
): String {
    requireRenderHash(baselineFingerprint)
    requireRenderHash(mappingFingerprint)
    val digest = MessageDigest.getInstance("SHA-256")
    audioProofFingerprint?.let(::requireRenderHash)
    val fields = if (editingGraph)
        listOf(PlatformDissolvePlan.EDITING_GRAPH_PROFILE, baselineFingerprint, mappingFingerprint, audioProofFingerprint ?: "no-output-audio")
    else if (audioProofFingerprint == null)
        listOf(PlatformDissolvePlan.PROFILE, baselineFingerprint, mappingFingerprint)
    else listOf(PlatformDissolvePlan.HARD_CUT_AUDIO_PROFILE, baselineFingerprint, mappingFingerprint, audioProofFingerprint)
    fields.forEach {
        val bytes = it.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
