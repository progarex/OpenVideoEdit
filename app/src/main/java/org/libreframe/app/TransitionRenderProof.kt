package org.libreframe.app

import java.util.Locale
import org.json.JSONObject

/** Complete content-10 approval binding; baseline is internal sampling data, never the saved graph. */
internal class TransitionRenderProof(
    val project: EditProject,
    val baseline: SequenceRenderPlan,
    val pcmProof: SequenceAudioRenderProof?,
) {
    val node: CrossDissolveTransition = requireNotNull(project.sequence.crossDissolve)
    val mapping = CrossDissolveMapping(baseline.project, baseline.sources, node.outgoingClipId, node.incomingClipId)
    val nativeProfile: String get() = PlatformDissolvePlan.EDITING_GRAPH_PROFILE
    val fullContentSha256: String
    val nativePlan: PlatformDissolvePlan
    val fingerprint: String

    init {
        require(node.durationFrames == CrossDissolveMapping.FRAME_COUNT && baseline.transitionProof == null &&
            baseline.project == transitionProject(project, TransitionChange(null))) {
            "TRANSITION_BASELINE: Internal sampling may remove only the approved transition."
        }
        require(baseline.profile == SequenceRenderProfile.P720P30_V1)
        validatePlatformDissolveEditingProfile(baseline.project, baseline.sources, baseline.musicSource)
        validatePlatformDissolveSourceOrder(mapping)
        require(mapping.outgoingSource.sourceId != mapping.incomingSource.sourceId)
        require(pcmProof == null || !pcmProof.analysis.hasClipping)
        if (baseline.audioMixProof != null) require(pcmProof == baseline.audioMixProof)
        nativePlan = PlatformDissolvePlan.fromEditingProofMetadata(baseline, mapping, pcmProof)
        fullContentSha256 = renderHash(TransitionProjectJson.encode(project).toByteArray(Charsets.UTF_8))
        fingerprint = transitionRenderProofFingerprint(fullContentSha256, baseline.fingerprint, mapping.fingerprint,
            nativePlan.fingerprint, node, pcmProof?.fingerprint)
    }

    fun requireMatches(plan: SequenceRenderPlan) {
        require(project == plan.project && baseline == transitionBaselinePlan(plan)) {
            "TRANSITION_APPROVAL_CHANGED: Complete content, source/native proofs or revision differ."
        }
    }

    fun frameDescription(index: Int): String {
        val frame = mapping.frame(index)
        val sources = frame.inputs.joinToString(" + ") {
            val name = project.sources.single { source -> source.id == it.sourceId }.displayName
            "$name @${it.sourceTimeUs} µs ×${String.format(Locale.ROOT, "%.3f", it.weight)}"
        }
        return "${if (frame.inputs.size == 2) "Mixed" else "Source"} frame $index, project ${frame.projectTimeUs} µs: $sources"
    }

    val receiptText: String get() =
        "One fixed six-frame (0.2 s) centered linear-BT.709 dissolve; unchanged ${mapping.frameCount}-frame/" +
            "${mapping.durationUs} µs project. Three reviewed extra source frames per side. " +
            "All existing visual/PNG/caption/title nodes render after source transforms; source sound keeps baseline hard cuts, " +
            "music keeps its project clock. Qualified upright 720p30, two source decoders and staged AVC/AAC encoders. " +
            "No duration correction, transition fallback or moving A/V-preview claim. $PROFILE."

    override fun equals(other: Any?): Boolean = other is TransitionRenderProof && fingerprint == other.fingerprint
    override fun hashCode(): Int = fingerprint.hashCode()

    companion object {
        const val PROFILE = "fixed-six-frame-native-editing-transition-v1"
    }
}

internal fun transitionRenderProofFingerprint(
    fullContentSha256: String, baselineFingerprint: String, mappingFingerprint: String,
    nativeFingerprint: String, node: CrossDissolveTransition, pcmFingerprint: String?,
): String {
    listOf(fullContentSha256, baselineFingerprint, mappingFingerprint, nativeFingerprint).forEach(::requireRenderHash)
    pcmFingerprint?.let(::requireRenderHash)
    require(node.durationFrames == CrossDissolveMapping.FRAME_COUNT)
    return titleFieldHash(listOf(TransitionRenderProof.PROFILE, PlatformDissolvePlan.EDITING_GRAPH_PROFILE,
        fullContentSha256, node.id, node.outgoingClipId, node.incomingClipId, node.durationFrames,
        baselineFingerprint, mappingFingerprint, nativeFingerprint, pcmFingerprint ?: "no-pcm"))
}

internal fun transitionBaselinePlan(plan: SequenceRenderPlan): SequenceRenderPlan = SequenceRenderPlan(
    transitionProject(plan.project, TransitionChange(null)), plan.projectRevision, plan.profile, plan.sources,
    titleProof = plan.titleProof, musicSource = plan.musicSource, audioMixProof = plan.audioMixProof,
    graphicProofs = plan.graphicProofs, captionProof = plan.captionProof,
)

internal object TransitionRenderProofJson {
    const val VERSION = 1
    fun encode(proof: TransitionRenderProof): JSONObject = JSONObject()
        .put("schemaVersion", VERSION).put("profile", TransitionRenderProof.PROFILE)
        .put("nativeProfile", proof.nativeProfile).put("fullContentSha256", proof.fullContentSha256)
        .put("baselineFingerprint", proof.baseline.fingerprint).put("mappingFingerprint", proof.mapping.fingerprint)
        .put("nativeFingerprint", proof.nativePlan.fingerprint).put("fingerprint", proof.fingerprint)
        .put("pcmProof", proof.pcmProof?.let(AudioProofJson::encode) ?: JSONObject.NULL)

    /** No provider, font, image, codec, source or Android runtime access during job recovery. */
    fun decode(json: JSONObject, project: EditProject, baseline: SequenceRenderPlan): TransitionRenderProof {
        json.requireOnlyKeys("schemaVersion", "profile", "nativeProfile", "fullContentSha256",
            "baselineFingerprint", "mappingFingerprint", "nativeFingerprint", "fingerprint", "pcmProof")
        require(json.longValue("schemaVersion") == VERSION.toLong() &&
            json.stringValue("profile") == TransitionRenderProof.PROFILE &&
            json.stringValue("nativeProfile") == PlatformDissolvePlan.EDITING_GRAPH_PROFILE)
        val pcm = if (json.get("pcmProof") == JSONObject.NULL) null else AudioProofJson.decode(json.getJSONObject("pcmProof"))
        val proof = TransitionRenderProof(project, baseline, pcm)
        require(proof.fullContentSha256 == json.stringValue("fullContentSha256") &&
            proof.baseline.fingerprint == json.stringValue("baselineFingerprint") &&
            proof.mapping.fingerprint == json.stringValue("mappingFingerprint") &&
            proof.nativePlan.fingerprint == json.stringValue("nativeFingerprint") &&
            proof.fingerprint == json.stringValue("fingerprint")) {
            "TRANSITION_PROOF_TAMPERED: Content, handles, native profile or complete render proofs differ."
        }
        return proof
    }
}
