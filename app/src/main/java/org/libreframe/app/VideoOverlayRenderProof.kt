package org.libreframe.app

import java.util.Locale
import java.util.Collections
import org.json.JSONObject

internal class VideoOverlayRenderProof(
    val project: EditProject,
    val baseline: SequenceRenderPlan,
    sources: List<SequenceSourceSnapshot>,
    val pcmProof: SequenceAudioRenderProof?,
    val secondMusicSource: SequenceMusicSourceSnapshot? = null,
) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val node = requireNotNull(project.sequence.videoOverlay)
    val mapping = VideoOverlayMapping(project, sources)
    val nativeProfile: String get() = if (project.hasFourLaneAudio) PlatformVideoOverlayPlan.FOUR_LANE_PROFILE else PlatformVideoOverlayPlan.PROFILE
    val profile: String get() = if (project.hasFourLaneAudio) FOUR_LANE_PROFILE else PROFILE
    val fullContentSha256: String
    val nativePlan: PlatformVideoOverlayPlan
    val fingerprint: String

    init {
        require(baseline.videoOverlayProof == null && baseline.transitionProof == null &&
            baseline.project == videoOverlayBaselineProject(project) &&
            baseline.sources == mapping.baselineSources &&
            baseline.profile == SequenceRenderProfile.P720P30_V1)
        validatePlatformVideoOverlayProfile(project, sources, baseline.musicSource, secondMusicSource)
        val channels = if (project.hasFourLaneAudio) SequencePcmMix.outputChannels(project, sources) else baseline.outputAudioChannels
        require(channels == 0 || pcmProof != null)
        require(pcmProof == null || pcmProof.analysis.outputChannels == channels)
        require(project.hasFourLaneAudio || pcmProof?.analysis?.hasClipping != true)
        if (!project.hasFourLaneAudio && baseline.audioMixProof != null) require(pcmProof == baseline.audioMixProof)
        pcmProof?.let {
            if (project.hasFourLaneAudio) requireFullPcmMatches(it, checkRuntime = false)
            else requireVideoOverlayPcmMatches(baseline, it, checkRuntime = false)
        }
        fullContentSha256 = renderHash((if (project.hasFourLaneAudio) FourLaneAudioProjectJson.encode(project)
            else VideoOverlayProjectJson.encode(project)).toByteArray(Charsets.UTF_8))
        nativePlan = PlatformVideoOverlayPlan(this)
        fingerprint = videoOverlayRenderProofFingerprint(fullContentSha256, baseline.fingerprint,
            mapping.fingerprint, nativePlan.fingerprint, pcmProof?.fingerprint, project.hasFourLaneAudio)
    }

    fun requireFullPcmMatches(pcm: SequenceAudioRenderProof, checkRuntime: Boolean) {
        val allSources = project.sources.map { source -> sources.firstOrNull { it.sourceId == source.id }
            ?: requireNotNull(listOfNotNull(baseline.musicSource, secondMusicSource).firstOrNull { it.sourceId == source.id }) }
        require(pcm.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE &&
            pcm.projectFingerprint == audioProjectFingerprint(project) &&
            pcm.sourceFingerprints == allSources.map { it.sha256 + ":" + it.formatFingerprint } &&
            pcm.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(project.outputDurationUs) &&
            pcm.analysis.outputChannels == SequencePcmMix.outputChannels(project, sources) &&
            (!checkRuntime || pcm.sdkInt == android.os.Build.VERSION.SDK_INT &&
                pcm.buildFingerprint == android.os.Build.FINGERPRINT)) {
            "VIDEO_OVERLAY_PCM: Complete four-lane graph, original sources, independent clocks/gains/fades/layout or PCM proof changed."
        }
    }

    fun requireMatches(plan: SequenceRenderPlan) {
        require(project == plan.project && sources == plan.sources && secondMusicSource == plan.secondMusicSource &&
            baseline == videoOverlayBaselinePlan(plan) && (!project.hasFourLaneAudio || pcmProof == plan.audioMixProof)) {
            "VIDEO_OVERLAY_APPROVAL_CHANGED: Complete content, original/source, geometry, audio or ink proof changed."
        }
    }

    fun frameDescription(index: Int): String {
        val frame = mapping.frame(index)
        return "PiP frame $index, project ${frame.projectTimeUs} µs: " + frame.inputs.joinToString(" + ") {
            val name = project.sources.single { source -> source.id == it.sourceId }.displayName
            "${it.role} $name @${it.sourceTimeUs} µs"
        } + "; overlay ${if (node.visible) String.format(Locale.ROOT, "%.3f", node.opacity) else "hidden"} alpha; sound " +
            if (node.audio.muted) "MUTED" else "${node.audio.gainMilliDb / 1000.0} dB"
    }

    val receiptText: String get() =
        "One independent NORMAL ${if (project.hasFourLaneAudio) "" else "silent "}video overlay; unchanged ${mapping.frameCount}-frame/${mapping.durationUs} µs project. " +
            "Base picture transforms/color first, then neutral overlay Normal alpha in linear BT.709, then PNG → captions → title. " +
            (if (project.hasFourLaneAudio) "Full four-lane PCM: base → PiP → music slot 0 → slot 1, independent source/placement/gain/fades. " +
                "PiP sound ${if (node.audio.muted) "MUTED" else "${node.audio.gainMilliDb / 1000.0} dB"}; no automatic DSP. "
            else "Source sound/music use the unchanged base-only mixer; overlay AAC is never mixed. ") +
            "Upright 720p30, two independently owned decoder roles (including a shared original), one staged encoder. " +
            "Hidden/zero-alpha sources remain owned and verified; no dissolve, fallback or moving A/V-preview claim. $profile."

    override fun equals(other: Any?): Boolean = other is VideoOverlayRenderProof && fingerprint == other.fingerprint
    override fun hashCode(): Int = fingerprint.hashCode()

    companion object {
        const val PROFILE = "one-base-one-silent-video-overlay-render-v1:linear709-normal-alpha:content11"
        const val FOUR_LANE_PROFILE = "one-base-one-video-overlay-render-v2:linear709-normal-alpha:full-four-lane-pcm:content12"
    }
}

internal fun videoOverlayRenderProofFingerprint(
    fullContentSha256: String, baselineFingerprint: String, mappingFingerprint: String,
    nativeFingerprint: String, pcmFingerprint: String?,
    fourLane: Boolean = false,
): String {
    listOf(fullContentSha256, baselineFingerprint, mappingFingerprint, nativeFingerprint).forEach(::requireRenderHash)
    pcmFingerprint?.let(::requireRenderHash)
    return titleFieldHash(listOf(if (fourLane) VideoOverlayRenderProof.FOUR_LANE_PROFILE else VideoOverlayRenderProof.PROFILE,
        if (fourLane) PlatformVideoOverlayPlan.FOUR_LANE_PROFILE else PlatformVideoOverlayPlan.PROFILE,
        fullContentSha256, baselineFingerprint, mappingFingerprint, nativeFingerprint, pcmFingerprint ?: "no-pcm"))
}

internal fun videoOverlayBaselinePlan(plan: SequenceRenderPlan): SequenceRenderPlan {
    val project = videoOverlayBaselineProject(plan.project)
    return SequenceRenderPlan(project, plan.projectRevision, plan.profile,
        plan.sources.filter { proof -> project.videoSources.any { it.id == proof.sourceId } },
        titleProof = plan.titleProof, musicSource = plan.musicSource,
        audioMixProof = if (plan.project.hasFourLaneAudio) plan.videoOverlayProof!!.baseline.audioMixProof else plan.audioMixProof,
        graphicProofs = plan.graphicProofs, captionProof = plan.captionProof)
}

internal object VideoOverlayRenderProofJson {
    const val VERSION = 1
    fun encode(proof: VideoOverlayRenderProof): JSONObject = JSONObject()
        .put("schemaVersion", if (proof.project.hasFourLaneAudio) 2 else VERSION).put("profile", proof.profile)
        .put("nativeProfile", proof.nativeProfile).put("audioPolicy", if (proof.project.hasFourLaneAudio) "FULL_FOUR_LANE" else "OVERLAY_FIXED_MUTED")
        .put("fullContentSha256", proof.fullContentSha256).put("baselineFingerprint", proof.baseline.fingerprint)
        .put("mappingFingerprint", proof.mapping.fingerprint).put("nativeFingerprint", proof.nativePlan.fingerprint)
        .put("fingerprint", proof.fingerprint)
        .put("pcmProof", proof.pcmProof?.let(AudioProofJson::encode) ?: JSONObject.NULL).also {
            if (proof.project.hasFourLaneAudio) it.put("baselineAudioMixProof",
                proof.baseline.audioMixProof?.let(AudioProofJson::encode) ?: JSONObject.NULL)
        }

    /** Recovery is pure metadata validation; no provider, native, font or current-build access. */
    fun decode(
        json: JSONObject, project: EditProject, baseline: SequenceRenderPlan, sources: List<SequenceSourceSnapshot>,
        secondMusic: SequenceMusicSourceSnapshot? = null,
    ): VideoOverlayRenderProof {
        val fourLane = project.hasFourLaneAudio
        val keys = arrayOf("schemaVersion", "profile", "nativeProfile", "audioPolicy", "fullContentSha256",
            "baselineFingerprint", "mappingFingerprint", "nativeFingerprint", "fingerprint", "pcmProof")
        json.requireOnlyKeys(*(if (fourLane) keys + "baselineAudioMixProof" else keys))
        require(json.longValue("schemaVersion") == (if (fourLane) 2L else VERSION.toLong()) &&
            json.stringValue("profile") == (if (fourLane) VideoOverlayRenderProof.FOUR_LANE_PROFILE else VideoOverlayRenderProof.PROFILE) &&
            json.stringValue("nativeProfile") == (if (fourLane) PlatformVideoOverlayPlan.FOUR_LANE_PROFILE else PlatformVideoOverlayPlan.PROFILE) &&
            json.stringValue("audioPolicy") == (if (fourLane) "FULL_FOUR_LANE" else "OVERLAY_FIXED_MUTED"))
        val pcm = if (json.get("pcmProof") == JSONObject.NULL) null else AudioProofJson.decode(json.getJSONObject("pcmProof"))
        val proof = VideoOverlayRenderProof(project, baseline, sources, pcm, secondMusic)
        require(proof.fullContentSha256 == json.stringValue("fullContentSha256") &&
            baseline.fingerprint == json.stringValue("baselineFingerprint") &&
            proof.mapping.fingerprint == json.stringValue("mappingFingerprint") &&
            proof.nativePlan.fingerprint == json.stringValue("nativeFingerprint") &&
            proof.fingerprint == json.stringValue("fingerprint")) {
            "VIDEO_OVERLAY_PROOF_TAMPERED: Full graph, clocks, original, native profile or alpha proof differs."
        }
        return proof
    }
}
