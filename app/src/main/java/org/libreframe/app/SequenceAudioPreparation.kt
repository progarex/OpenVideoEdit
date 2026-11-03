package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class PreparedSequenceAudio(val file: File?, val analysis: AudioMixAnalysis)

internal object SequenceAudioPreparation {
    fun analyze(
        context: Context, project: EditProject, video: List<SequenceSourceSnapshot>,
        music: SequenceMusicSourceSnapshot?, isCancelled: () -> Boolean,
    ): SequenceAudioRenderProof {
        val proofs = orderedSources(project, video, music)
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
                        decoded[proof.sourceId] = SequencePcmDecoder.decode(descriptor.fileDescriptor, proof.durationUs, channels, isCancelled)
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
    ): PreparedSequenceAudio {
        val expected = requireNotNull(plan.audioMixProof)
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
                            it.fileDescriptor, source.durationUs, channels(source), trace, isCancelled)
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
            return PreparedSequenceAudio(file, mixed.analysis)
        } finally {
            decoded.values.forEach { it.close() }
            decoded.clear()
        }
    }

    private fun needsDecode(project: EditProject, id: String): Boolean =
        id == project.sequence.musicTrack?.sourceId || project.sequence.clips.any { it.sourceId == id && !it.audio.muted }
    private fun channels(source: SequenceMediaSourceProof): Int = when (source) {
        is SequenceSourceSnapshot -> source.audioChannels
        is SequenceMusicSourceSnapshot -> source.channels
        else -> error("Unqualified source proof.")
    }
    private fun orderedSources(project: EditProject, video: List<SequenceSourceSnapshot>, music: SequenceMusicSourceSnapshot?): List<SequenceMediaSourceProof> =
        project.sources.map { source -> video.firstOrNull { it.sourceId == source.id }
            ?: requireNotNull(music?.takeIf { it.sourceId == source.id }) { "Missing source proof ${source.id}." } }
    private fun proof(
        project: EditProject, sources: List<SequenceMediaSourceProof>,
        decoded: Map<String, DecodedSequencePcm>, mixed: SequenceMixedPcm,
    ) = SequenceAudioRenderProof(audioProjectFingerprint(project), sources.map { it.sha256 + ":" + it.formatFingerprint },
        mixed.analysis, mixed.unclippedSha256, decoded.values.map { it.decoderDescriptor })

    private fun wavHeader(bytes: Int, channels: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(bytes + 36)
        put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); putInt(16); putShort(1); putShort(channels.toShort())
        putInt(48_000); putInt(48_000 * channels * 2); putShort((channels * 2).toShort()); putShort(16)
        put("data".toByteArray(Charsets.US_ASCII)); putInt(bytes)
    }.array()
}
