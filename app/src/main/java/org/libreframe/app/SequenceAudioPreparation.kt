package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal data class PreparedSequenceAudio(val file: File?, val analysis: AudioMixAnalysis)

internal object SequenceAudioPreparation {
    fun analyze(
        context: Context, project: EditProject, video: List<SequenceSourceSnapshot>,
        music: SequenceMusicSourceSnapshot?, isCancelled: () -> Boolean,
        decoderObserver: ((String) -> SequencePcmDecoderObserver)? = null,
        secondMusic: SequenceMusicSourceSnapshot? = null,
    ): SequenceAudioRenderProof {
        val proofs = orderedSources(project, video, music, secondMusic)
        require(proofs.sumOf { it.byteCount } <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES) {
            "Audio-edited source snapshots exceed the 28 MiB aggregate budget."
        }
        val decoded = linkedMapOf<String, DecodedSequencePcm>()
        val trace = SequenceRenderSession.currentTrace()
        try {
            proofs.forEach { proof ->
                checkExportCancellation(isCancelled)
                context.contentResolver.openFileDescriptor(Uri.parse(proof.uri), "r")
                    .useSequenceResource(trace, "originalDescriptor") { descriptor ->
                    requireNotNull(descriptor) { "Source is missing or unreadable: ${proof.sourceId}; no track was omitted." }
                    require(renderFileDigest(descriptor.fileDescriptor, proof.byteCount, isCancelled) == proof.sha256) { "Source changed before PCM review." }
                    val channels = channels(proof)
                    if (channels > 0 && needsDecode(project, proof.sourceId)) {
                        decoded[proof.sourceId] = SequencePcmDecoder.decode(descriptor.fileDescriptor, proof.durationUs,
                            channels, trace, isCancelled, decoderObserver?.invoke(proof.sourceId))
                    }
                    require(renderFileDigest(descriptor.fileDescriptor, proof.byteCount, isCancelled) == proof.sha256) { "Source changed during PCM review." }
                }
            }
            return proof(project, proofs, decoded, SequencePcmMix.mix(project, video, decoded, isCancelled))
        } finally {
            decoded.values.forEach { it.close() }
            decoded.clear()
        }
    }

    fun prepare(
        plan: SequenceRenderPlan, sources: PreparedRenderSources, workspace: RenderWorkspaceFiles, isCancelled: () -> Boolean,
    ): PreparedSequenceAudio = prepareWithProof(
        if (plan.project.hasVideoOverlay && !plan.project.hasFourLaneAudio &&
            !plan.project.requiresLayeredVideoRender) videoOverlayBaselinePlan(plan) else plan,
        sources, workspace,
        requireNotNull(plan.audioMixProof), null, isCancelled)

    internal fun prepareWithProof(
        plan: SequenceRenderPlan, sources: PreparedRenderSources, workspace: RenderWorkspaceFiles,
        expected: SequenceAudioRenderProof, decoderObserver: ((String) -> SequencePcmDecoderObserver)?,
        isCancelled: () -> Boolean,
    ): PreparedSequenceAudio {
        require(expected.projectFingerprint == audioProjectFingerprint(plan.project) &&
            expected.sourceFingerprints == plan.allSources.map { it.sha256 + ":" + it.formatFingerprint } &&
            expected.analysis.outputChannels == SequencePcmMix.outputChannels(plan.project, plan.sources) &&
            expected.analysis.frameCount == SequenceAudioClock.frameAtOrAfter(plan.schedule.durationUs)) {
            "PCM_PROOF_CHANGED: Explicit preparation proof differs from the unmodified graph/sources/clock."
        }
        require(!expected.analysis.hasClipping) { "AUDIO_CLIPPING: Reduce gains before Listen/export. No limiter or normalization is used." }
        val decoded = linkedMapOf<String, DecodedSequencePcm>()
        val trace = workspace.trace
        try {
            plan.allSources.forEach { source ->
                checkExportCancellation(isCancelled)
                if (channels(source) > 0 && needsDecode(plan.project, source.sourceId)) {
                    ParcelFileDescriptor.open(sources.files.getValue(source.sourceId), ParcelFileDescriptor.MODE_READ_ONLY)
                        .useSequenceResource(trace, "workspaceFile") {
                        decoded[source.sourceId] = SequencePcmDecoder.decode(
                            it.fileDescriptor, source.durationUs, channels(source), trace, isCancelled,
                            decoderObserver?.invoke(source.sourceId))
                    }
                }
            }
            val file = if (plan.outputAudioChannels > 0) File(sources.directory, "mixed-audio.wav") else null
            val bytes = expected.analysis.frameCount * expected.analysis.outputChannels * 2
            var written = 0L
            val mixed = if (file != null) {
                require(file.createNewFile()) { "Audio PCM stage must be fresh and owned." }
                FileOutputStream(file).useSequenceResource(trace, "workspaceFile") { output ->
                    workspace.checkGrowth(file, bytes + 44, 1_920_044)
                    output.write(wavHeader(bytes.toInt(), expected.analysis.outputChannels))
                    trace?.measure(sources.directory)
                    val result = SequencePcmMix.mixTraced(plan.project, plan.sources, decoded, isCancelled, trace) { buffer ->
                        checkExportCancellation(isCancelled)
                        val block = ByteArray(buffer.remaining()).also(buffer::get)
                        trace?.pcmAcquired(block.size.toLong())
                        try {
                            output.write(block)
                            written += block.size
                            trace?.measure(sources.directory)
                        } finally { trace?.pcmReleased(block.size.toLong()) }
                    }
                    output.fd.sync()
                    require(written == bytes && file.length() == bytes + 44) { "Mixed PCM stage is incomplete." }
                    result
                }
            } else SequencePcmMix.mixTraced(plan.project, plan.sources, decoded, isCancelled, trace)
            val actual = proof(plan.project, plan.allSources, decoded, mixed)
            require(actual == expected) { "Audio source/decoder/PCM/peak proof changed after review; no destination was accessed." }
            if (file != null) verifyPcmStage(file, mixed.analysis, trace, isCancelled)
            return PreparedSequenceAudio(file, mixed.analysis)
        } finally {
            decoded.values.forEach { it.close() }
            decoded.clear()
        }
    }

    private fun needsDecode(project: EditProject, id: String): Boolean =
        id == project.sequence.musicTrack?.sourceId || id == project.sequence.secondMusicTrack?.sourceId ||
            project.sequence.videoOverlay?.let { it.sourceId == id && !it.audio.muted } == true ||
            project.sequence.clips.any { it.sourceId == id && !it.audio.muted }
    private fun channels(source: SequenceMediaSourceProof): Int = when (source) {
        is SequenceSourceSnapshot -> source.audioChannels
        is SequenceMusicSourceSnapshot -> source.channels
        else -> error("Unqualified source proof.")
    }
    private fun orderedSources(project: EditProject, video: List<SequenceSourceSnapshot>, music: SequenceMusicSourceSnapshot?,
        secondMusic: SequenceMusicSourceSnapshot?): List<SequenceMediaSourceProof> =
        project.sources.map { source -> video.firstOrNull { it.sourceId == source.id }
            ?: requireNotNull(listOfNotNull(music, secondMusic).firstOrNull { it.sourceId == source.id }) { "Missing source proof ${source.id}." } }
    private fun proof(
        project: EditProject, sources: List<SequenceMediaSourceProof>,
        decoded: Map<String, DecodedSequencePcm>, mixed: SequenceMixedPcm,
    ) = SequenceAudioRenderProof(audioProjectFingerprint(project), sources.map { it.sha256 + ":" + it.formatFingerprint },
        mixed.analysis, mixed.unclippedSha256, decoded.values.map { it.decoderDescriptor },
        profile = sequencePcmProfile(project))

    private fun verifyPcmStage(file: File, analysis: AudioMixAnalysis, trace: SequenceRenderTrace?, isCancelled: () -> Boolean) {
        val bytes = analysis.frameCount * analysis.outputChannels * 2
        val hash = MessageDigest.getInstance("SHA-256")
        val block = ByteArray(SequenceAudioClock.BLOCK_FRAMES * analysis.outputChannels * 2)
        trace?.pcmAcquired(block.size.toLong())
        try {
            FileInputStream(file).useSequenceResource(trace, "workspaceFile") { input ->
                val header = ByteArray(44)
                var headerRead = 0
                while (headerRead < header.size) {
                    val n = input.read(header, headerRead, header.size - headerRead)
                    require(n > 0) { "Owned PCM header is incomplete." }
                    headerRead += n
                }
                require(header.contentEquals(wavHeader(bytes.toInt(), analysis.outputChannels)))
                var read = 0L
                while (read < bytes) {
                    checkExportCancellation(isCancelled)
                    val n = input.read(block, 0, minOf(block.size.toLong(), bytes - read).toInt())
                    require(n > 0) { "Owned PCM stage ended before its approved sample count." }
                    hash.update(block, 0, n)
                    read += n
                }
                require(input.read() == -1 && renderHex(hash.digest()) == analysis.pcmSha256) {
                    "Owned PCM stage readback differs from the shared Listen/export proof."
                }
            }
        } finally { trace?.pcmReleased(block.size.toLong()) }
    }

    private fun wavHeader(bytes: Int, channels: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(bytes + 36)
        put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); putInt(16); putShort(1); putShort(channels.toShort())
        putInt(48_000); putInt(48_000 * channels * 2); putShort((channels * 2).toShort()); putShort(16)
        put("data".toByteArray(Charsets.US_ASCII)); putInt(bytes)
    }.array()
}
