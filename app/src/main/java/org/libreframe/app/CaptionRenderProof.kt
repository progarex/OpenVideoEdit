package org.libreframe.app

import java.util.Collections
import org.json.JSONArray
import org.json.JSONObject

internal const val CAPTION_RENDER_PROFILE = "manual-captions-v1-f25-project-cfr30-frame-start-end-exclusive"

internal data class CaptionCueRenderProof(val cueId: String, val titleProof: TitleRenderProof) {
    init {
        requireStableId(cueId)
        require(titleProof.profile == TITLE_RENDER_PROFILE) { "Captions require the current native ink-aware layout profile." }
    }
}

internal class CaptionRenderProof(
    val profile: String,
    val trackFingerprint: String,
    cues: List<CaptionCueRenderProof>,
) {
    val cues: List<CaptionCueRenderProof> = Collections.unmodifiableList(cues.toList())

    init {
        require(profile == CAPTION_RENDER_PROFILE)
        requireRenderHash(trackFingerprint)
        require(this.cues.size in 1..32 && this.cues.map { it.cueId }.distinct().size == this.cues.size)
        require(this.cues.map { listOf(it.titleProof.width, it.titleProof.height, it.titleProof.sdkInt,
            it.titleProof.buildFingerprint, it.titleProof.fontDescriptor) }.distinct().size == 1) {
            "CAPTION_PROOF_STYLE: Every cue must use the same reviewed canvas/platform/font style."
        }
    }

    val fingerprint: String get() = titleFieldHash(listOf(profile, trackFingerprint, cues.size) +
        cues.flatMap { listOf(it.cueId) + it.titleProof.fields() })
    val receiptText: String get() =
        "${cues.size} manual caption cues, shared native F25 style; exact project-clock frame-start sampling, end exclusive. " +
            "Every cue's layout/font/raster is bound by $fingerprint; fallback face identities UNKNOWN. " +
            "At most one caption and one existing title bitmap/texture at the current canvas size, plus bounded sequential F25 layout scratch. " +
            "Video → PNG → captions → existing title. Device/font changes require fresh review."

    fun requireMatches(track: CaptionTrack, width: Int, height: Int) {
        require(trackFingerprint == captionTrackFingerprint(track) && cues.map { it.cueId } == track.cues.map { it.id }) {
            "CAPTION_PROOF_SET: The complete ordered caption track differs from its approval."
        }
        track.cues.zip(cues).forEach { (cue, proof) ->
            require(proof.titleProof.titleFingerprint == titleFingerprint(cue.asTitle(track.style)) &&
                proof.titleProof.width == width && proof.titleProof.height == height &&
                proof.titleProof.fontDescriptor == "sans-serif:${if (track.style.bold) "BOLD" else "NORMAL"}:root:FIRSTSTRONG_LTR") {
                "CAPTION_PROOF_CHANGED: Cue ${cue.id} differs from its reviewed text/interval/style/canvas."
            }
        }
    }

    override fun equals(other: Any?): Boolean = other is CaptionRenderProof &&
        profile == other.profile && trackFingerprint == other.trackFingerprint && cues == other.cues
    override fun hashCode(): Int = fingerprint.hashCode()
}

internal fun captionTrackFingerprint(track: CaptionTrack): String = titleFieldHash(
    listOf(CAPTION_RENDER_PROFILE, track.id, track.cues.size) +
        track.cues.map { titleFingerprint(it.asTitle(track.style)) },
)

internal fun preflightCaptionProof(
    track: CaptionTrack, canvas: CanvasVisual, isCancelled: () -> Boolean = { false },
): CaptionRenderProof = CaptionRenderProof(CAPTION_RENDER_PROFILE, captionTrackFingerprint(track),
    track.cues.map { cue ->
        checkExportCancellation(isCancelled)
        StaticTitleLayout.rasterize(cue.asTitle(track.style), canvas, isCancelled).use {
            CaptionCueRenderProof(cue.id, it.proof)
        }
    })

internal fun verifyCaptionRasters(plan: SequenceRenderPlan, isCancelled: () -> Boolean = { false }) {
    val track = plan.captionTrack ?: return
    require(preflightCaptionProof(track, requireNotNull(plan.project.sequence.canvas), isCancelled) == plan.captionProof) {
        "CAPTION_FONT_CHANGED: Caption font/layout/raster changed after review. Review again; no cue was omitted or replaced."
    }
}

internal object CaptionProofJson {
    fun encode(value: CaptionRenderProof): JSONObject = JSONObject()
        .put("profile", value.profile).put("trackFingerprint", value.trackFingerprint)
        .put("cues", JSONArray(value.cues.map {
            JSONObject().put("cueId", it.cueId).put("titleProof", TitleProofJson.encode(it.titleProof))
        }))

    fun decode(json: JSONObject): CaptionRenderProof {
        json.requireOnlyKeys("profile", "trackFingerprint", "cues")
        val cues = json.getJSONArray("cues")
        require(cues.length() in 1..32)
        return CaptionRenderProof(json.stringValue("profile"), json.stringValue("trackFingerprint"),
            (0 until cues.length()).map {
                val cue = cues.getJSONObject(it)
                cue.requireOnlyKeys("cueId", "titleProof")
                CaptionCueRenderProof(cue.stringValue("cueId"), TitleProofJson.decode(cue.getJSONObject("titleProof")))
            })
    }
}
