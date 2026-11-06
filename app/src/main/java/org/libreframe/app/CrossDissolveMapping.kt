package org.libreframe.app

import java.security.MessageDigest
import java.util.Collections

internal data class CrossDissolveInput(
    val clipId: String,
    val sourceId: String,
    val sourceTimeUs: Long,
    val sourceFrameIndex: Int,
    val weight: Double,
)

internal class CrossDissolveFrame(
    val index: Int,
    val projectTimeUs: Long,
    inputs: List<CrossDissolveInput>,
) {
    val inputs: List<CrossDissolveInput> = Collections.unmodifiableList(inputs.toList())
}

internal class CrossDissolveHandleException(
    val outgoingTailFrames: Int,
    val incomingHeadFrames: Int,
    val outgoingOwnFrames: Int,
    val incomingOwnFrames: Int,
) : IllegalArgumentException(
    "DISSOLVE_HANDLES: Fixed 6-frame centered dissolve requires 3 outgoing tail and 3 incoming head " +
        "frames beyond the approved trims, and 3 frames inside each clip. " +
        "Available outgoingTail=$outgoingTailFrames, incomingHead=$incomingHeadFrames, " +
        "outgoingOwn=$outgoingOwnFrames, incomingOwn=$incomingOwnFrames; " +
        "maximumCenteredFrames=${2 * minOf(outgoingTailFrames, incomingHeadFrames, outgoingOwnFrames, incomingOwnFrames)} " +
        "(that frame count / 30 seconds). Trims/duration were not changed; automatic shortening is disabled.",
) {
    val maximumCenteredFrames: Int =
        2 * minOf(outgoingTailFrames, incomingHeadFrames, outgoingOwnFrames, incomingOwnFrames)
}

/**
 * Feasibility-only, one centered visual seam. No persistent transition or export permission is added.
 * Source PTS come from the original proofs; only the output clock uses the canonical rational grid.
 * Audio continues to use [baselineSchedule], including its unchanged hard cut.
 */
internal class CrossDissolveMapping(
    val project: EditProject,
    sources: List<SequenceSourceSnapshot>,
    outgoingClipId: String,
    incomingClipId: String,
) {
    val sources: List<SequenceSourceSnapshot> = Collections.unmodifiableList(sources.toList())
    val baselineSchedule: SequenceFrameSchedule
    val outgoingClip: SequenceClip
    val incomingClip: SequenceClip
    val outgoingSource: SequenceSourceSnapshot
    val incomingSource: SequenceSourceSnapshot
    val outgoingEndIndex: Int
    val incomingStartIndex: Int
    val seamFrame: Int
    val windowStartFrame: Int
    val windowEndFrameExclusive: Int
    val frameCount: Int get() = baselineSchedule.frameCount
    val durationUs: Long get() = baselineSchedule.durationUs
    /** Binds this sampling proposal, not a service-owned render approval. */
    val fingerprint: String

    init {
        require(project.sequence.clips.all { it.speed == ClipSpeed.NORMAL }) {
            "DISSOLVE_RETIME_UNSUPPORTED: This fixed seam requires NORMAL source/project clocks."
        }
        require(visualRenderProfile(project) == SequenceRenderProfile.P720P30_V1) {
            "DISSOLVE_PROFILE: Only the unchanged landscape 720p30 feasibility canvas is supported."
        }
        val outgoingIndex = project.sequence.clips.indexOfFirst { it.id == outgoingClipId }
        val incomingIndex = project.sequence.clips.indexOfFirst { it.id == incomingClipId }
        require(outgoingIndex >= 0 && incomingIndex == outgoingIndex + 1) {
            "DISSOLVE_ADJACENCY: Choose existing adjacent outgoing/incoming clips in sequence order."
        }
        outgoingClip = project.sequence.clips[outgoingIndex]
        incomingClip = project.sequence.clips[incomingIndex]
        require(outgoingClip.projectEndUs == incomingClip.projectStartUs) {
            "DISSOLVE_ADJACENCY: Gaps/overlaps are unsupported; project placement is unchanged."
        }
        baselineSchedule = SequenceFrameSchedule(project, this.sources)
        outgoingSource = this.sources.single { it.sourceId == outgoingClip.sourceId }
        incomingSource = this.sources.single { it.sourceId == incomingClip.sourceId }
        require(outgoingSource.width == incomingSource.width && outgoingSource.height == incomingSource.height &&
            outgoingSource.rotationDegrees == incomingSource.rotationDegrees) {
            "DISSOLVE_SOURCE_PROFILE: Neighbor geometry/orientation must match; no implicit conversion is approved."
        }
        val outgoingStartIndex = outgoingSource.videoPresentationTimesUs.indexOf(outgoingClip.sourceStartUs)
        outgoingEndIndex = endIndex(outgoingSource, outgoingClip.sourceEndUs)
        incomingStartIndex = incomingSource.videoPresentationTimesUs.indexOf(incomingClip.sourceStartUs)
        val incomingEndIndex = endIndex(incomingSource, incomingClip.sourceEndUs)
        val outgoingTail = outgoingSource.videoPresentationTimesUs.size - outgoingEndIndex
        val incomingHead = incomingStartIndex
        val outgoingOwn = outgoingEndIndex - outgoingStartIndex
        val incomingOwn = incomingEndIndex - incomingStartIndex
        if (minOf(outgoingTail, incomingHead, outgoingOwn, incomingOwn) < HANDLE_FRAMES) {
            throw CrossDissolveHandleException(outgoingTail, incomingHead, outgoingOwn, incomingOwn)
        }
        seamFrame = (0 until baselineSchedule.frameCount).first {
            baselineSchedule.frame(it).clipId == incomingClip.id
        }
        windowStartFrame = seamFrame - HANDLE_FRAMES
        windowEndFrameExclusive = seamFrame + HANDLE_FRAMES
        require(windowStartFrame >= 0 && windowEndFrameExclusive <= frameCount) {
            "DISSOLVE_WINDOW: The entire fixed seam must fit the unchanged project."
        }
        fingerprint = mappingFingerprint()
    }

    fun frame(index: Int): CrossDissolveFrame {
        require(index in 0 until frameCount) { "Dissolve frame is outside the unchanged project." }
        val inputs = if (index in windowStartFrame until windowEndFrameExclusive) {
            val delta = index - seamFrame
            val incomingWeight = (index - windowStartFrame).toDouble() / FRAME_COUNT
            listOf(
                input(outgoingClip, outgoingSource, outgoingEndIndex + delta, 1.0 - incomingWeight),
                input(incomingClip, incomingSource, incomingStartIndex + delta, incomingWeight),
            )
        } else {
            val baseline = baselineSchedule.frame(index)
            val source = sources.single { it.sourceId == baseline.sourceId }
            listOf(CrossDissolveInput(baseline.clipId, baseline.sourceId, baseline.sourceTimeUs,
                source.videoPresentationTimesUs.indexOf(baseline.sourceTimeUs), 1.0))
        }
        return CrossDissolveFrame(index, renderFrameTimeUs(index), inputs)
    }

    private fun input(clip: SequenceClip, source: SequenceSourceSnapshot, index: Int, weight: Double) =
        CrossDissolveInput(clip.id, source.sourceId, source.videoPresentationTimesUs[index], index, weight)

    private fun mappingFingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun bind(value: Any?) {
            val bytes = value.toString().toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        bind(PROFILE)
        bind(project.id); bind(project.name); bind(project.sequence.id)
        bind(project.createdAtEpochMillis); bind(project.updatedAtEpochMillis)
        bind(project.sequence.canvas)
        project.sources.forEach { bind(it) }
        project.sequence.clips.forEach { bind(it) }
        sources.forEach {
            bind(it.sourceId); bind(it.uri); bind(it.durationUs); bind(it.byteCount)
            bind(it.sha256); bind(it.formatFingerprint)
            bind(it.width); bind(it.height); bind(it.rotationDegrees)
            bind(it.audioChannels); bind(it.audioSampleRate)
            it.videoPresentationTimesUs.forEach(::bind)
        }
        bind(outgoingClip.id); bind(incomingClip.id); bind(seamFrame)
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    companion object {
        const val FRAME_COUNT = 6
        const val HANDLE_FRAMES = 3
        const val DURATION_US = 200_000L
        const val PROFILE = "DISSOLVE_CENTERED_6_CFR30_LINEAR_BT709_V1"

        private fun endIndex(source: SequenceSourceSnapshot, endUs: Long): Int =
            if (endUs == source.durationUs) source.videoPresentationTimesUs.size
            else source.videoPresentationTimesUs.indexOf(endUs)
    }
}
