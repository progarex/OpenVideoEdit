package org.libreframe.app

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

internal const val SEQUENCE_AUDIO_PROFILE = "pcm48-source-count-ceil-placement-unity-mono-linear-fades-v1"
internal const val SEQUENCE_FOUR_LANE_PCM_PROFILE = "pcm48-four-lane-v1:base-overlay-music0-music1:independent-ceil-clock:unity-mono-stereo:linear-fades:rint-s16:source-speed=$SEQUENCE_RETIME_PCM_PROFILE:no-auto-dsp"

internal fun audioProjectFingerprint(project: EditProject): String = renderHash(
    (if (project.requiresLayeredVideoRender) LayeredVideoProjectJson.encode(project)
    else if (project.hasFourLaneAudio) FourLaneAudioProjectJson.encode(project) else if (project.hasRetime) RetimeProjectJson.encode(graphicAvProject(project)) else
        AudioProjectJson.encode(graphicAvProject(project))).toByteArray(Charsets.UTF_8))

internal class SequenceAudioRenderProof(
    val projectFingerprint: String,
    sourceFingerprints: List<String>,
    analysis: AudioMixAnalysis,
    val unclippedSha256: String,
    decoderDescriptors: List<String>,
    val sdkInt: Int = Build.VERSION.SDK_INT,
    val buildFingerprint: String = Build.FINGERPRINT,
    val profile: String = SEQUENCE_AUDIO_PROFILE,
    val outputLayout: String = when (analysis.outputChannels) { 0 -> "NONE"; 1 -> "MONO"; else -> "STEREO_L_R" },
) {
    val sourceFingerprints = Collections.unmodifiableList(sourceFingerprints.toList())
    val decoderDescriptors = Collections.unmodifiableList(decoderDescriptors.toList())
    val analysis: AudioMixAnalysis = analysis.copy(channelPeaks = Collections.unmodifiableList(analysis.channelPeaks.toList()))
    init {
        requireRenderHash(projectFingerprint); requireRenderHash(unclippedSha256)
        require(profile in setOf(SEQUENCE_AUDIO_PROFILE, SEQUENCE_RETIME_PCM_PROFILE, SEQUENCE_FOUR_LANE_PCM_PROFILE) &&
            sdkInt >= 29 && buildFingerprint.isNotBlank() && buildFingerprint.length <= 4096)
        require(outputLayout == when (analysis.outputChannels) { 0 -> "NONE"; 1 -> "MONO"; else -> "STEREO_L_R" })
        require(this.sourceFingerprints.size in 1..(if (profile == SEQUENCE_FOUR_LANE_PCM_PROFILE) 4 else 3) && this.sourceFingerprints.all {
            it.length == 129 && it[64] == ':' && it.substring(0, 64).all { c -> c in "0123456789abcdef" } &&
                it.substring(65).all { c -> c in "0123456789abcdef" }
        })
        require(this.decoderDescriptors.size <= (if (profile == SEQUENCE_FOUR_LANE_PCM_PROFILE) 4 else 3) && this.decoderDescriptors.all { it.isNotBlank() && it.length <= 4096 })
        require(analysis.hasClipping || analysis.outputChannels == 0 || analysis.pcmSha256 != null)
    }
    val fingerprint: String get() = titleFieldHash(listOf(profile, projectFingerprint, sourceFingerprints,
        analysis.sampleRate, analysis.outputChannels, analysis.frameCount, analysis.channelPeaks,
        analysis.pcmSha256 ?: "none", unclippedSha256, decoderDescriptors, sdkInt, buildFingerprint) +
        if (profile == SEQUENCE_FOUR_LANE_PCM_PROFILE) listOf(outputLayout) else emptyList())
    val receiptText: String get() = (if (profile == SEQUENCE_RETIME_PCM_PROFILE)
        "Source sound follows constant speed with natural pitch shift: global rational 48000 Hz sampling, " +
            "0.5x linear interpolation, 2x normalized zero-phase 17-tap Hann-sinc low-pass (0.225 cycles/input sample), " +
            "trim-interior clamped edges, no pitch preservation. Project-clock music stays fixed. " else "") +
        (if (profile == SEQUENCE_FOUR_LANE_PCM_PROFILE)
            "Four independent lanes: base, optional PiP source sound, imported slot 0 and slot 1; fixed summation order, $outputLayout. " +
                "At most four whole media originals; native PiP decodes audio serially before video codecs and encodes AAC after video release. " +
                "Each source PCM ≤488192 frames/1952768 bytes; four retained arrays ≤7811072 bytes plus one bounded decode store. " else
            "Manual source mute/gain and one optional M4A music track; ") + "$profile, 48000 Hz, " +
            "${analysis.outputChannels} output channel(s), ${analysis.frameCount} sample frames. " +
            "Source samples [ceil(in×48000),ceil(out×48000)) placed at ceil(projectStart×48000); " +
            "endpoint quantization is at most one sample, never per-block rounding. " +
            "Video seams gate source sound on the global clock; an uncovered endpoint frame is silence, never padded decoder data. " +
            "Mono duplicates to L/R at unity; linear-amplitude fades, " +
            (if (profile == SEQUENCE_AUDIO_PROFILE) "no resampling/normalization/limiter. " else "no normalization/limiter. ") +
            "Audio-edited source aggregate ≤28 MiB; owned PCM stage ≤1,920,044 bytes within the 64 MiB workspace. " +
            "Sample peaks ${analysis.channelPeaks.joinToString { "channel ${it.channel + 1}: ${it.peakLinear} at ${it.peakProjectUs} us" }}. " +
            "Overrange channel-samples ${analysis.clippingSampleCount}; " +
            (if (analysis.hasClipping) "Listen/export BLOCKED until gains are reduced." else
                if (analysis.outputChannels == 0) "All source clips are explicitly muted and no music is present: no output audio track."
                else "Representable PCM SHA-256 ${analysis.pcmSha256}.") +
            " Audio-only audition over a still image, not moving A/V preview."
    override fun equals(other: Any?): Boolean = other is SequenceAudioRenderProof && fingerprint == other.fingerprint
    override fun hashCode(): Int = fingerprint.hashCode()
}

internal object AudioProofJson {
    fun encode(proof: SequenceAudioRenderProof): JSONObject = JSONObject()
        .put("profile", proof.profile).put("projectFingerprint", proof.projectFingerprint)
        .put("sourceFingerprints", JSONArray(proof.sourceFingerprints))
        .put("unclippedSha256", proof.unclippedSha256).put("decoderDescriptors", JSONArray(proof.decoderDescriptors))
        .put("sdkInt", proof.sdkInt).put("buildFingerprint", proof.buildFingerprint)
        .put("analysis", JSONObject().put("sampleRate", proof.analysis.sampleRate)
            .put("outputChannels", proof.analysis.outputChannels).put("frameCount", proof.analysis.frameCount)
            .put("pcmSha256", proof.analysis.pcmSha256 ?: JSONObject.NULL)
            .put("channelPeaks", JSONArray(proof.analysis.channelPeaks.map {
                JSONObject().put("channel", it.channel).put("peakLinear", it.peakLinear)
                    .put("peakProjectUs", it.peakProjectUs).put("overrangeSamples", it.overrangeSamples)
                    .put("firstOverrangeProjectUs", it.firstOverrangeProjectUs ?: JSONObject.NULL)
            }))).also { if (proof.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE) it.put("outputLayout", proof.outputLayout) }
    fun decode(json: JSONObject): SequenceAudioRenderProof {
        val fourLane = json.stringValue("profile") == SEQUENCE_FOUR_LANE_PCM_PROFILE
        val keys = arrayOf("profile", "projectFingerprint", "sourceFingerprints", "unclippedSha256",
            "decoderDescriptors", "sdkInt", "buildFingerprint", "analysis")
        json.requireOnlyKeys(*(if (fourLane) keys + "outputLayout" else keys))
        val a = json.getJSONObject("analysis")
        a.requireOnlyKeys("sampleRate", "outputChannels", "frameCount", "pcmSha256", "channelPeaks")
        val peaks = a.getJSONArray("channelPeaks")
        require(peaks.length() in 0..2)
        fun texts(key: String): List<String> {
            val array = json.getJSONArray(key)
            require(array.length() in 0..(if (fourLane) 4 else 3))
            return (0 until array.length()).map { require(array.get(it) is String); array.getString(it) }
        }
        val analysis = AudioMixAnalysis(a.renderInt("sampleRate"), a.renderInt("outputChannels"), a.longValue("frameCount"),
            Collections.unmodifiableList((0 until peaks.length()).map { index ->
                val p = peaks.getJSONObject(index)
                p.requireOnlyKeys("channel", "peakLinear", "peakProjectUs", "overrangeSamples", "firstOverrangeProjectUs")
                val peak = p.get("peakLinear")
                require(peak is Number)
                AudioChannelPeak(p.renderInt("channel"), peak.toDouble(), p.longValue("peakProjectUs"), p.longValue("overrangeSamples"),
                    if (p.get("firstOverrangeProjectUs") == JSONObject.NULL) null else p.longValue("firstOverrangeProjectUs"))
            }), if (a.get("pcmSha256") == JSONObject.NULL) null else a.stringValue("pcmSha256"))
        return SequenceAudioRenderProof(json.stringValue("projectFingerprint"), texts("sourceFingerprints"), analysis,
            json.stringValue("unclippedSha256"), texts("decoderDescriptors"), json.renderInt("sdkInt"),
            json.stringValue("buildFingerprint"), json.stringValue("profile"),
            if (fourLane) json.stringValue("outputLayout") else when (analysis.outputChannels) {
                0 -> "NONE"; 1 -> "MONO"; else -> "STEREO_L_R"
            })
    }
}
