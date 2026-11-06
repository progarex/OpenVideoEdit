package org.libreframe.app

import android.os.Build

internal data class NativeDecoderRole(val id: String, val source: SequenceSourceSnapshot)
internal data class NativeFrameInput(val roleId: String, val sourceTimeUs: Long)
internal class NativeTwoInputFrame(
    val index: Int, val projectTimeUs: Long, val inputs: List<NativeFrameInput>,
    val dissolve: CrossDissolveFrame? = null, val videoOverlay: VideoOverlayFrame? = null,
    val layeredVideo: LayeredVideoFrame? = null,
)

/** Bounded driver contract, not another editable graph or an approval format. */
internal interface NativeTwoInputPlan {
    val baseline: SequenceRenderPlan
    val sourcePlan: SequenceRenderPlan
    val audioProof: PlatformDissolveAudioProof?
    val editingGraph: Boolean
    val decoderRoles: List<NativeDecoderRole>
    val frameCount: Int
    val durationUs: Long
    val legacyDissolve: PlatformDissolvePlan? get() = null
    val overlay: VideoOverlay? get() = null
    val layeredVideo: Boolean get() = false
    fun frame(index: Int): NativeTwoInputFrame
    fun requireAudioMatches()
}

internal class PlatformLayeredVideoPlan(private val proof: LayeredVideoRenderProof) : NativeTwoInputPlan {
    override val baseline get() = proof.baseline
    val mapping get() = proof.mapping
    val profile get() = PROFILE
    override val editingGraph get() = true
    override val layeredVideo get() = true
    override val overlay get() = proof.node
    override val decoderRoles get() = mapping.decoderRoles
    override val frameCount get() = mapping.frameCount
    override val durationUs get() = mapping.durationUs
    override val sourcePlan by lazy {
        SequenceRenderPlan(proof.project, baseline.projectRevision, baseline.profile, proof.sources,
            titleProof = baseline.titleProof, musicSource = baseline.musicSource, audioMixProof = proof.pcmProof,
            graphicProofs = baseline.graphicProofs, captionProof = baseline.captionProof,
            secondMusicSource = proof.secondMusicSource, layeredVideoProof = proof)
    }
    override val audioProof = proof.pcmProof.takeIf { it.analysis.outputChannels > 0 && !it.analysis.hasClipping }?.let {
        PlatformDissolveAudioProof(baseline.fingerprint, mapping.fingerprint, it, PlatformDissolveAudioProof.FOUR_LANE_PROFILE)
    }
    val fingerprint = titleFieldHash(listOf(PROFILE, proof.fullContentSha256, baseline.fingerprint,
        mapping.fingerprint, proof.pcmProof.fingerprint, baseline.musicSource ?: "no-music-0",
        proof.secondMusicSource ?: "no-music-1"))

    override fun frame(index: Int): NativeTwoInputFrame = mapping.frame(index).let {
        NativeTwoInputFrame(index, it.projectTimeUs,
            it.inputs.map { input -> NativeFrameInput(input.roleId, input.sourceTimeUs) }, layeredVideo = it)
    }
    override fun requireAudioMatches() {
        proof.requireFullPcmMatches(proof.pcmProof, true)
        require(audioProof == null || audioProof!!.baselineFingerprint == baseline.fingerprint &&
            audioProof!!.mappingFingerprint == mapping.fingerprint) {
            "LAYERED_VIDEO_NATIVE_AUDIO_BINDING: Native audio must bind the identical baseline and role-clock mapping."
        }
    }
    companion object {
        const val PROFILE = "native-layered-video-v1:normal-base-sequence-optional-fixed-six-frame-dissolve:independent-pip:720p30-upright-sdr:linear709:inverse-matrix-four-nearest-linear-tap:full-four-lane-pcm48:three-decoder-role-cap:serial-pcm-aac"
    }
}

internal class DissolveTwoInputPlan(private val plan: PlatformDissolvePlan) : NativeTwoInputPlan {
    override val baseline get() = plan.baseline
    override val sourcePlan get() = baseline
    override val audioProof get() = plan.audioProof
    override val editingGraph get() = plan.editingGraph
    override val decoderRoles get() = baseline.sources.map { NativeDecoderRole(it.sourceId, it) }
    override val frameCount get() = plan.mapping.frameCount
    override val durationUs get() = plan.mapping.durationUs
    override val legacyDissolve get() = plan
    override fun frame(index: Int): NativeTwoInputFrame {
        val frame = plan.mapping.frame(index)
        return NativeTwoInputFrame(index, frame.projectTimeUs,
            frame.inputs.map { NativeFrameInput(it.sourceId, it.sourceTimeUs) }, dissolve = frame)
    }
    override fun requireAudioMatches() { audioProof?.requireMatches(baseline, plan.mapping) }
}

internal class PlatformVideoOverlayPlan(private val proof: VideoOverlayRenderProof) : NativeTwoInputPlan {
    override val baseline get() = proof.baseline
    val mapping get() = proof.mapping
    val profile: String get() = proof.nativeProfile
    override val sourcePlan: SequenceRenderPlan by lazy {
        SequenceRenderPlan(proof.project, baseline.projectRevision, baseline.profile, proof.sources, baseline.schedule,
            baseline.titleProof, baseline.musicSource,
            if (proof.project.hasFourLaneAudio) proof.pcmProof else baseline.audioMixProof, baseline.graphicProofs,
            baseline.captionProof, videoOverlayProof = proof, secondMusicSource = proof.secondMusicSource)
    }
    override val audioProof = proof.pcmProof?.takeIf { it.analysis.outputChannels > 0 && !it.analysis.hasClipping }?.let {
        PlatformDissolveAudioProof(baseline.fingerprint, mapping.fingerprint, it,
            if (proof.project.hasFourLaneAudio) PlatformDissolveAudioProof.FOUR_LANE_PROFILE
            else PlatformDissolveAudioProof.VIDEO_OVERLAY_PROFILE)
    }
    override val editingGraph get() = true
    override val overlay get() = proof.node
    override val decoderRoles get() = listOf(
        NativeDecoderRole(VideoOverlayRole.BASE.name, mapping.baseSource),
        NativeDecoderRole(VideoOverlayRole.OVERLAY.name, mapping.overlaySource))
    override val frameCount get() = mapping.frameCount
    override val durationUs get() = mapping.durationUs
    val fingerprint = titleFieldHash(listOf(profile, proof.fullContentSha256, baseline.fingerprint,
        mapping.fingerprint, audioProof?.fingerprint ?: "no-pcm") +
        if (proof.project.hasFourLaneAudio) listOf(baseline.musicSource ?: "no-music-0",
            proof.secondMusicSource ?: "no-music-1") else emptyList())

    override fun frame(index: Int): NativeTwoInputFrame {
        val frame = mapping.frame(index)
        return NativeTwoInputFrame(index, frame.projectTimeUs,
            frame.inputs.map { NativeFrameInput(it.role.name, it.sourceTimeUs) }, videoOverlay = frame)
    }

    override fun requireAudioMatches() {
        if (proof.project.hasFourLaneAudio) {
            proof.requireFullPcmMatches(requireNotNull(proof.pcmProof), checkRuntime = true)
            require(audioProof == null || audioProof!!.baselineFingerprint == baseline.fingerprint &&
                audioProof!!.mappingFingerprint == mapping.fingerprint)
        } else {
            proof.pcmProof?.let { requireVideoOverlayPcmMatches(baseline, it, checkRuntime = true) }
            audioProof?.requireMatches(baseline, mapping.fingerprint)
        }
    }

    companion object {
        const val PROFILE = "native-pip-v1:one-normal-base-one-normal-overlay:720p30-upright-sdr:linear709-normal-alpha:inverse-matrix-four-nearest-linear-tap:overlay-fixed-muted:two-decoder-roles:serial-pcm-aac"
        const val FOUR_LANE_PROFILE = "native-pip-v2:one-normal-base-one-normal-overlay:720p30-upright-sdr:linear709-normal-alpha:inverse-matrix-four-nearest-linear-tap:full-four-lane-pcm48:two-decoder-roles:serial-pcm-aac"
    }
}

internal fun requireVideoOverlayPcmMatches(
    baseline: SequenceRenderPlan, proof: SequenceAudioRenderProof, checkRuntime: Boolean,
) {
    require(proof.profile == SEQUENCE_AUDIO_PROFILE && !proof.analysis.hasClipping &&
        proof.projectFingerprint == audioProjectFingerprint(baseline.project) &&
        proof.sourceFingerprints == baseline.allSources.map { it.sha256 + ":" + it.formatFingerprint } &&
        proof.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(baseline.schedule.durationUs) &&
        proof.analysis.outputChannels == SequencePcmMix.outputChannels(baseline.project, baseline.sources) &&
        (!checkRuntime || proof.sdkInt == Build.VERSION.SDK_INT && proof.buildFingerprint == Build.FINGERPRINT)) {
        "VIDEO_OVERLAY_PCM: Overlay audio is fixed MUTED; the complete base/music PCM proof must remain unchanged."
    }
}
