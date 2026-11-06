package org.libreframe.app

import java.util.Collections
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal class LayeredVideoRenderProof(
    val project: EditProject,
    val baseline: SequenceRenderPlan,
    sources: List<SequenceSourceSnapshot>,
    val pcmProof: SequenceAudioRenderProof,
    val secondMusicSource: SequenceMusicSourceSnapshot? = null,
) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val node = requireNotNull(project.sequence.videoOverlay)
    val mapping = LayeredVideoMapping(project, sources)
    val nativeProfile: String get() = PlatformLayeredVideoPlan.PROFILE
    val fullContentSha256 = renderHash(LayeredVideoProjectJson.encode(project).toByteArray(Charsets.UTF_8))
    val nativePlan: PlatformLayeredVideoPlan
    val fingerprint: String

    init {
        require(baseline.layeredVideoProof == null && baseline.videoOverlayProof == null && baseline.transitionProof == null) {
            "LAYERED_VIDEO_BASELINE_PROOFS: Internal sampling must not carry a native PiP, transition or layered proof."
        }
        require(baseline.project == mapping.baselineProject) {
            "LAYERED_VIDEO_BASELINE_GRAPH: Internal sampling may remove only PiP, transition and the separate second music slot."
        }
        require(baseline.sources == mapping.baselineSources && baseline.profile == SequenceRenderProfile.P720P30_V1) {
            "LAYERED_VIDEO_BASELINE_SOURCES: Internal BASE proofs or the upright landscape 720p30 profile differ."
        }
        require(project.sources.size <= 4 && sources.size <= 3 &&
            project.sources.map { it.id }.toSet() ==
            (sources.map { it.sourceId } + listOfNotNull(baseline.musicSource, secondMusicSource).map { it.sourceId }).toSet()) {
            "LAYERED_VIDEO_SOURCE_CAP: All originals, including both music slots, must fit the unchanged four-media cap."
        }
        require((project.sequence.secondMusicTrack == null) == (secondMusicSource == null)) {
            "LAYERED_VIDEO_SECOND_MUSIC_PROOF: The independently retained second music slot requires its original source proof."
        }
        require(node.audio.muted || sources.single { it.sourceId == node.sourceId }.audioChannels in 1..2) {
            "LAYERED_VIDEO_AUDIO: Enabled PiP sound requires a qualified source audio track; no sound was invented."
        }
        requireFullPcmMatches(pcmProof, false)
        nativePlan = PlatformLayeredVideoPlan(this)
        fingerprint = titleFieldHash(listOf(PROFILE, nativeProfile, fullContentSha256, baseline.fingerprint,
            mapping.fingerprint, nativePlan.fingerprint, pcmProof.fingerprint))
    }

    fun requireFullPcmMatches(pcm: SequenceAudioRenderProof, checkRuntime: Boolean) {
        val all = project.sources.map { source -> sources.firstOrNull { it.sourceId == source.id }
            ?: requireNotNull(listOfNotNull(baseline.musicSource, secondMusicSource).firstOrNull { it.sourceId == source.id }) }
        require(pcm.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE &&
            pcm.projectFingerprint == audioProjectFingerprint(project) &&
            pcm.sourceFingerprints == all.map { it.sha256 + ":" + it.formatFingerprint } &&
            pcm.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(project.outputDurationUs) &&
            pcm.analysis.outputChannels == SequencePcmMix.outputChannels(project, sources) &&
            all.sumOf { it.byteCount } <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES &&
            (!checkRuntime || pcm.sdkInt == android.os.Build.VERSION.SDK_INT &&
                pcm.buildFingerprint == android.os.Build.FINGERPRINT)) {
            "LAYERED_VIDEO_PCM_CHANGED: Full four-lane clocks, gains, fades, source/layout or PCM proof changed."
        }
    }

    fun requireMatches(plan: SequenceRenderPlan) {
        require(plan.project == project && plan.sources == sources && plan.secondMusicSource == secondMusicSource &&
            plan.audioMixProof == pcmProof && baseline == layeredVideoBaselinePlan(plan)) {
            "LAYERED_VIDEO_APPROVAL_CHANGED: Complete content, original PTS, roles, PCM or native ink proofs changed."
        }
    }

    fun frameDescription(index: Int): String = mapping.frame(index).let { frame ->
        "Layered frame $index, project ${frame.projectTimeUs} µs: " + frame.inputs.joinToString(" + ") {
            val name = project.sources.single { source -> source.id == it.sourceId }.displayName
            "${it.roleId} $name @${it.sourceTimeUs} µs ×${String.format(Locale.ROOT, "%.3f", it.weight)}"
        } + "; PiP ${if (frame.overlay != null && node.visible) node.opacity else 0.0} Normal alpha"
    }

    val receiptText: String get() =
        "NORMAL base sequence with optional fixed six-frame linear-BT.709 dissolve, then independent neutral PiP Normal alpha, " +
            "then PNG → captions → title once. Original indexed source PTS, ${mapping.frameCount} canonical CFR30 frames, " +
            "${mapping.durationUs} µs; full four-lane hard-cut PCM. At most three independently owned video decoder roles, " +
            "each initialized once, one serial audio decoder before video and one AAC encoder after video release. " +
            "Upright 1280×720 only; runtime GL/codec admission may fail, never silently flatten or omit. $PROFILE."

    override fun equals(other: Any?): Boolean = other is LayeredVideoRenderProof && fingerprint == other.fingerprint
    override fun hashCode(): Int = fingerprint.hashCode()

    companion object {
        const val PROFILE = "layered-video-render-v1:content13:normal-base-optional-six-frame-dissolve-independent-pip:full-four-lane-pcm"
    }
}

internal fun layeredVideoBaselinePlan(plan: SequenceRenderPlan): SequenceRenderPlan {
    val project = layeredVideoBaselineProject(plan.project)
    return SequenceRenderPlan(project, plan.projectRevision, plan.profile,
        plan.sources.filter { proof -> project.videoSources.any { it.id == proof.sourceId } },
        titleProof = plan.titleProof, musicSource = plan.musicSource,
        audioMixProof = requireNotNull(plan.layeredVideoProof).baseline.audioMixProof,
        graphicProofs = plan.graphicProofs, captionProof = plan.captionProof)
}

internal object LayeredVideoRenderProofJson {
    fun encode(proof: LayeredVideoRenderProof): JSONObject = JSONObject()
        .put("schemaVersion", 1).put("profile", LayeredVideoRenderProof.PROFILE)
        .put("nativeProfile", proof.nativeProfile).put("fullContentSha256", proof.fullContentSha256)
        .put("baselineFingerprint", proof.baseline.fingerprint).put("mappingFingerprint", proof.mapping.fingerprint)
        .put("nativeFingerprint", proof.nativePlan.fingerprint).put("fingerprint", proof.fingerprint)
        .put("roles", JSONArray(proof.mapping.decoderRoles.map { role ->
            JSONObject().put("roleId", role.id).put("sourceId", role.source.sourceId)
                .put("videoPresentationTimesUs", JSONArray(role.source.videoPresentationTimesUs))
        }))
        .put("pcmProof", AudioProofJson.encode(proof.pcmProof))
        .put("baselineAudioMixProof", proof.baseline.audioMixProof?.let(AudioProofJson::encode) ?: JSONObject.NULL)

    /** Recovery verifies metadata only; execution rechecks device, sources and every native ink/PCM proof. */
    fun decode(json: JSONObject, project: EditProject, baseline: SequenceRenderPlan,
        sources: List<SequenceSourceSnapshot>, secondMusic: SequenceMusicSourceSnapshot?): LayeredVideoRenderProof {
        json.requireOnlyKeys("schemaVersion", "profile", "nativeProfile", "fullContentSha256", "baselineFingerprint",
            "mappingFingerprint", "nativeFingerprint", "fingerprint", "roles", "pcmProof", "baselineAudioMixProof")
        require(json.longValue("schemaVersion") == 1L &&
            json.stringValue("profile") == LayeredVideoRenderProof.PROFILE &&
            json.stringValue("nativeProfile") == PlatformLayeredVideoPlan.PROFILE)
        val proof = LayeredVideoRenderProof(project, baseline, sources,
            AudioProofJson.decode(json.getJSONObject("pcmProof")), secondMusic)
        val roles = json.getJSONArray("roles")
        require(roles.length() == proof.mapping.decoderRoles.size)
        proof.mapping.decoderRoles.forEachIndexed { index, role ->
            val item = roles.getJSONObject(index)
            item.requireOnlyKeys("roleId", "sourceId", "videoPresentationTimesUs")
            val times = item.getJSONArray("videoPresentationTimesUs")
            require(item.stringValue("roleId") == role.id && item.stringValue("sourceId") == role.source.sourceId &&
                times.length() == role.source.videoPresentationTimesUs.size &&
                role.source.videoPresentationTimesUs.indices.all {
                    val time = times.get(it)
                    (time is Long || time is Int) && (time as Number).toLong() == role.source.videoPresentationTimesUs[it]
                })
        }
        val baselineAudio = if (json.get("baselineAudioMixProof") == JSONObject.NULL) null
            else AudioProofJson.decode(json.getJSONObject("baselineAudioMixProof"))
        require(baselineAudio == baseline.audioMixProof &&
            proof.fullContentSha256 == json.stringValue("fullContentSha256") &&
            proof.baseline.fingerprint == json.stringValue("baselineFingerprint") &&
            proof.mapping.fingerprint == json.stringValue("mappingFingerprint") &&
            proof.nativePlan.fingerprint == json.stringValue("nativeFingerprint") &&
            proof.fingerprint == json.stringValue("fingerprint")) {
            "LAYERED_VIDEO_PROOF_TAMPERED: Full content, role clocks, native graph, PCM or baseline changed."
        }
        return proof
    }
}
