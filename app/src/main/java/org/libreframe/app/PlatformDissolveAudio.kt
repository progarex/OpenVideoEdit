package org.libreframe.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Muxer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/** Matches pinned Media3 MuxerWrapper's declared-encoder-delay boundary; native codec PTS stay untouched. */
internal fun platformDissolveAacMuxTimeUs(nativePtsUs: Long, encoderDelayFrames: Int, sampleRate: Int): Long {
    require(sampleRate == SequenceAudioClock.RATE && encoderDelayFrames in 1..3072) {
        "PLATFORM_DISSOLVE_AAC_PRIMING: A qualified explicit 48000 Hz encoder-delay receipt is required."
    }
    val primingUs = encoderDelayFrames * 1_000_000L / sampleRate
    return Math.subtractExact(nativePtsUs, primingUs)
}

internal class PlatformDissolveAudioProof(
    val baselineFingerprint: String,
    val mappingFingerprint: String,
    val pcmProof: SequenceAudioRenderProof,
    val profile: String = PROFILE,
) {
    val outputChannels: Int get() = pcmProof.analysis.outputChannels
    val frameCount: Long get() = pcmProof.analysis.frameCount
    val pcmSha256: String get() = requireNotNull(pcmProof.analysis.pcmSha256)
    val fingerprint: String

    init {
        requireRenderHash(baselineFingerprint)
        requireRenderHash(mappingFingerprint)
        require(pcmProof.profile in setOf(SEQUENCE_AUDIO_PROFILE, SEQUENCE_FOUR_LANE_PCM_PROFILE) && !pcmProof.analysis.hasClipping &&
            outputChannels in 1..2 && pcmProof.analysis.sampleRate == SequenceAudioClock.RATE)
        require(profile in setOf(PROFILE, EDITING_GRAPH_PROFILE, VIDEO_OVERLAY_PROFILE, FOUR_LANE_PROFILE))
        require((profile == FOUR_LANE_PROFILE) == (pcmProof.profile == SEQUENCE_FOUR_LANE_PCM_PROFILE))
        requireRenderHash(pcmSha256)
        fingerprint = titleFieldHash(listOf(profile, baselineFingerprint, mappingFingerprint, pcmProof.fingerprint))
    }

    fun requireMatches(baseline: SequenceRenderPlan, mapping: CrossDissolveMapping, checkRuntime: Boolean = true) {
        requireMatches(baseline, mapping.fingerprint, checkRuntime)
    }

    fun requireMatches(baseline: SequenceRenderPlan, expectedMappingFingerprint: String, checkRuntime: Boolean = true) {
        require(baselineFingerprint == baseline.fingerprint && mappingFingerprint == expectedMappingFingerprint &&
            pcmProof.projectFingerprint == audioProjectFingerprint(baseline.project) &&
            pcmProof.sourceFingerprints == baseline.allSources.map { it.sha256 + ":" + it.formatFingerprint } &&
            (!checkRuntime || pcmProof.sdkInt == Build.VERSION.SDK_INT && pcmProof.buildFingerprint == Build.FINGERPRINT) &&
            frameCount == SequenceAudioClock.frameAtOrAfter(baseline.schedule.durationUs) &&
            outputChannels == SequencePcmMix.outputChannels(baseline.project, baseline.sources)) {
            "PLATFORM_DISSOLVE_AUDIO_PROOF: Baseline graph, source format, PCM or clock proof changed."
        }
    }

    companion object {
        const val PROFILE = "platform-dissolve-audio-v1:baseline-hard-cut:normal-unity:pcm-s16le-48000:shared-aac-priming-edit-list"
        const val EDITING_GRAPH_PROFILE = "platform-dissolve-audio-v2:baseline-normal-source-hardcuts-project-music-gain-mute-fades:shared-pcm48-aac-priming-edit-list"
        const val VIDEO_OVERLAY_PROFILE = "native-pip-audio-v1:base-only-source-gain-mute-project-music-fades:overlay-fixed-muted:shared-pcm48-aac-priming-edit-list"
        const val FOUR_LANE_PROFILE = "native-pip-audio-v2:full-base-overlay-music0-music1:independent-clocks-gains-linear-fades:shared-pcm48-aac-priming-edit-list"
    }
}

/** Tracks actual shared-decoder leases; an uncertain helper release retains its native handles. */
internal class PlatformDissolveAudioOwnership(
    private val resources: PlatformDissolveResources,
    private val cleanupBoundary: (Boolean) -> Unit = {},
) {
    private val decoders = mutableListOf<MediaCodec>()
    private val extractors = mutableListOf<MediaExtractor>()
    private var closing = false
    fun observer(sourceId: String): SequencePcmDecoderObserver = object : SequencePcmDecoderObserver {
        override fun extractorAcquired(extractor: MediaExtractor) {
            extractors += extractor
            resources.audioExtractorCreated()
        }
        override fun extractorReleased(extractor: MediaExtractor) {
            check(extractors.remove(extractor))
            resources.audioExtractorReleased()
            if (decoders.isEmpty() && extractors.isEmpty() && closing) {
                closing = false
                cleanupBoundary(false)
            }
        }
        override fun decoderAcquired(decoder: MediaCodec) {
            decoders += decoder
            resources.audioDecoderCreated(sourceId)
        }
        override fun decoderReleased(decoder: MediaCodec) {
            check(decoders.remove(decoder))
            resources.audioDecoderReleased()
        }
        override fun decoderClosing(decoder: MediaCodec) { beginClose() }
        override fun extractorClosing(extractor: MediaExtractor) { beginClose() }
    }
    private fun beginClose() {
        if (!closing) { closing = true; cleanupBoundary(true) }
    }
    fun requireReleased() {
        if (decoders.isNotEmpty() || extractors.isNotEmpty()) {
            resources.audioCleanupUncertain()
            val error = IllegalStateException("PLATFORM_DISSOLVE_AUDIO_OWNER: Native audio release was not acknowledged.")
            SequenceRenderSession.poison(error)
            SequenceRenderSession.retainPoisonedResources(listOf(this))
            throw error
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal object PlatformDissolveAudio {
    fun review(
        context: Context, baseline: SequenceRenderPlan, mapping: CrossDissolveMapping, isCancelled: () -> Boolean,
        editingGraph: Boolean = false,
    ): PlatformDissolveAudioProof {
        val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        val cancelled = { isCancelled() || SystemClock.elapsedRealtime() >= deadline }
        checkExportCancellation(cancelled)
        val resources = PlatformDissolveResources()
        val ownership = PlatformDissolveAudioOwnership(resources)
        val lease = SequenceRenderSession.acquire()
        PlatformDissolveResources.track(resources)
        val store = ExportJobStore(context)
        val pin = "platform-dissolve-audio-review-${UUID.randomUUID()}"
        var pinned = false
        try {
            return lease.withOwner {
                store.pinSourceUris(pin, baseline.project.renderSourceUris)
                pinned = true
                val pcm = SequenceAudioPreparation.analyze(context, baseline.project, baseline.sources, baseline.musicSource,
                    cancelled, ownership::observer)
                PlatformDissolveAudioProof(baseline.fingerprint, mapping.fingerprint, pcm,
                    if (editingGraph) PlatformDissolveAudioProof.EDITING_GRAPH_PROFILE else PlatformDissolveAudioProof.PROFILE).also {
                    it.requireMatches(baseline, mapping)
                }
            }
        } finally {
            try { ownership.requireReleased() } finally {
                if (!SequenceRenderSession.isPoisoned()) {
                    if (pinned) store.unpinSources(pin)
                    lease.close()
                    resources.finish()
                } else SequenceRenderSession.retainPoisonedResources(listOf(ownership, lease))
            }
        }
    }

    fun prepareEditingGraph(
        plan: PlatformDissolvePlan, sources: PreparedRenderSources, files: RenderWorkspaceFiles,
        ownership: PlatformDissolveAudioOwnership, isCancelled: () -> Boolean,
    ): PreparedSequenceAudio? {
        require(plan.editingGraph)
        val expected = plan.audioProof?.pcmProof ?: plan.baseline.audioMixProof ?: return null
        val prepared = SequenceAudioPreparation.prepareWithProof(plan.baseline, sources, files,
            expected, ownership::observer, isCancelled)
        ownership.requireReleased()
        return prepared
    }

    fun prepare(
        plan: PlatformDissolvePlan, sources: PreparedRenderSources, files: RenderWorkspaceFiles,
        ownership: PlatformDissolveAudioOwnership, isCancelled: () -> Boolean,
    ): File {
        val expected = requireNotNull(plan.audioProof)
        expected.requireMatches(plan.baseline, plan.mapping)
        val decoded = linkedMapOf<String, DecodedSequencePcm>()
        try {
            plan.baseline.sources.forEach { source ->
                checkExportCancellation(isCancelled)
                ParcelFileDescriptor.open(sources.files.getValue(source.sourceId), ParcelFileDescriptor.MODE_READ_ONLY).use {
                    decoded[source.sourceId] = SequencePcmDecoder.decode(it.fileDescriptor, source.durationUs,
                        source.audioChannels, files.trace, isCancelled, ownership.observer(source.sourceId))
                }
            }
            ownership.requireReleased()
            val file = File(sources.directory, "dissolve-hard-cut.pcm")
            require(file.createNewFile())
            val bytes = expected.frameCount * expected.outputChannels * 2
            FileOutputStream(file).use { output ->
                files.checkGrowth(file, bytes, 1_920_000)
                val actual = SequencePcmMix.mix(plan.baseline.project, plan.baseline.sources, decoded, isCancelled) { pcm ->
                    checkExportCancellation(isCancelled)
                    val block = ByteArray(pcm.remaining()).also(pcm::get)
                    output.write(block)
                }
                output.fd.sync()
                require(!actual.analysis.hasClipping && actual.analysis == expected.pcmProof.analysis &&
                    actual.unclippedSha256 == expected.pcmProof.unclippedSha256 &&
                    decoded.values.map { it.decoderDescriptor } == expected.pcmProof.decoderDescriptors &&
                    file.length() == bytes) {
                    "PLATFORM_DISSOLVE_PCM_CHANGED: Exact baseline hard-cut PCM differs from the accepted proof."
                }
            }
            return file
        } finally {
            decoded.values.forEach { it.close() }
            ownership.requireReleased()
        }
    }

    /** Reuses the production AAC framing/priming and capped muxer/edit-list contract, without a Transformer. */
    class MuxStage(
        private val context: Context,
        private val baseline: SequenceRenderPlan,
        private val audioProof: PlatformDissolveAudioProof,
        private val frameCount: Int,
        private val files: RenderWorkspaceFiles,
        private val resources: PlatformDissolveResources,
        private val isCancelled: () -> Boolean,
        private val cleanupBoundary: (Boolean) -> Unit = {},
    ) {
        private var codec: SequenceAacCodec? = null
        private var extractor: MediaExtractor? = null
        private var muxer: Muxer? = null
        private var pcmInput: FileInputStream? = null

        fun encode(video: File, pcm: File, pcmDataOffset: Int = 0): File {
            val proof = audioProof
            resources.requireAudioEncodingStage()
            val requested = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setSampleRate(48_000)
                .setChannelCount(proof.outputChannels).setAverageBitrate(SequenceRenderLimits.AUDIO_BITRATE).build()
            try {
                codec = StrictSequenceEncoderFactory(context, proof.outputChannels)
                    .createForAudioEncoding(requested, null) as SequenceAacCodec
                resources.audioEncoderCreated()
            } catch (error: Throwable) {
                // A failed native constructor cannot be reported as a proven zero-owner release.
                resources.audioCleanupUncertain()
                SequenceRenderSession.poison(error)
                SequenceRenderSession.retainPoisonedResources(listOf(this))
                throw error
            }
            val factory = SequenceCappedMuxerFactory(files, baseline)
            muxer = factory.create(files.stage.path)
            val reader = MediaExtractor()
            extractor = reader
            resources.audioExtractorCreated()
            reader.setDataSource(video.path)
            require(reader.trackCount == 1)
            val videoFormat = MediaFormatUtil.createFormatFromMediaFormat(reader.getTrackFormat(0))
            val videoTrack = muxer!!.addTrack(videoFormat)
            selectRenderTrackFromStart(reader, 0)
            val sample = ByteBuffer.allocateDirect(4 * 1024 * 1024)
            var videoFrames = 0
            while (reader.sampleTrackIndex >= 0) {
                checkExportCancellation(isCancelled)
                sample.clear()
                val size = reader.sampleSize
                require(size in 1..sample.capacity().toLong())
                require(reader.readSampleData(sample, 0) == size.toInt())
                sample.position(0); sample.limit(size.toInt())
                val flags = sampleCopyCodecFlags(reader.sampleFlags)
                muxer!!.writeSampleData(videoTrack, sample, BufferInfo(reader.sampleTime, size.toInt(), flags))
                videoFrames++
                if (!reader.advance()) break
            }
            try {
                cleanupBoundary(true)
                reader.release()
                resources.audioExtractorReleased()
                extractor = null
                cleanupBoundary(false)
            } catch (error: Throwable) {
                uncertain(error)
                throw error
            }
            require(videoFrames == frameCount && factory.videoFrames == videoFrames)
            encodePcm(pcm, proof, pcmDataOffset)
            try {
                cleanupBoundary(true)
                muxer!!.close()
                muxer = null
                cleanupBoundary(false)
            } catch (error: Throwable) {
                uncertain(error)
                throw error
            }
            SequenceAacPresentationClock.inspect(files.stage).requireExpectedDuration(baseline.schedule.durationUs)
            return files.stage
        }

        private fun encodePcm(pcm: File, proof: PlatformDissolveAudioProof, pcmDataOffset: Int) {
            val encoder = requireNotNull(codec)
            val input = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DISABLED)
            val stream = FileInputStream(pcm)
            pcmInput = stream
            require(pcmDataOffset in setOf(0, 44) &&
                pcm.length() == pcmDataOffset + proof.frameCount * proof.outputChannels * 2)
            if (pcmDataOffset > 0) require(stream.skip(pcmDataOffset.toLong()) == pcmDataOffset.toLong()) {
                "PLATFORM_DISSOLVE_PCM_HEADER: The shared WAV PCM stage is incomplete."
            }
            val block = ByteArray(4096 * proof.outputChannels * 2)
            var frame = 0L
            var inputEnded = false
            var audioTrack = -1
            var acceptedFormat: Format? = null
            var packets = 0
            val pcmHash = MessageDigest.getInstance("SHA-256")
            var lastProgress = SystemClock.elapsedRealtime()
            while (true) {
                checkExportCancellation(isCancelled)
                check(SystemClock.elapsedRealtime() - lastProgress < 5_000) {
                    "PLATFORM_DISSOLVE_AAC_TIMEOUT: Shared AAC framing made no progress for five seconds."
                }
                if (!inputEnded && encoder.maybeDequeueInputBuffer(input)) {
                    val data = requireNotNull(input.data)
                    val count = minOf(proof.frameCount - frame, (data.remaining() / (proof.outputChannels * 2)).toLong()).toInt()
                    input.timeUs = SequenceAudioClock.timeUs(frame)
                    if (frame == proof.frameCount) {
                        data.limit(0)
                        input.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        require(count > 0)
                        val bytes = count * proof.outputChannels * 2
                        var read = 0
                        while (read < bytes) {
                            val amount = stream.read(block, read, bytes - read)
                            require(amount > 0) { "Accepted PCM stage ended early; no zero replacement." }
                            read += amount
                        }
                        pcmHash.update(block, 0, bytes)
                        data.put(block, 0, bytes); data.flip()
                        input.setFlags(0)
                        frame += count
                    }
                    encoder.queueInputBuffer(input)
                    lastProgress = SystemClock.elapsedRealtime()
                }
                // DefaultCodec can hold an unmapped unit after getOutputFormat: map output first.
                val data = encoder.getOutputBuffer()
                if (data != null) {
                    val format = requireNotNull(encoder.getOutputFormat())
                    if (audioTrack < 0) {
                        acceptedFormat = format
                        audioTrack = muxer!!.addTrack(format)
                    } else require(format == acceptedFormat) {
                        "PLATFORM_DISSOLVE_AAC_FORMAT: Dynamic encoder format changes are unsupported."
                    }
                    val info = requireNotNull(encoder.getOutputBufferInfo())
                    require(++packets <= 472)
                    require(format.encoderDelay == SequenceAacCodec.presentationPrimingFrames(
                        encoder.getName(), format.sampleRate, format.channelCount)) {
                        "PLATFORM_DISSOLVE_AAC_PRIMING: Output delay differs from the measured codec profile."
                    }
                    val muxTimeUs = platformDissolveAacMuxTimeUs(
                        info.presentationTimeUs, format.encoderDelay, format.sampleRate)
                    muxer!!.writeSampleData(audioTrack, data,
                        BufferInfo(muxTimeUs, data.remaining(), info.flags))
                    encoder.releaseOutputBuffer(false)
                    lastProgress = SystemClock.elapsedRealtime()
                }
                if (encoder.isEnded()) break
            }
            require(frame == proof.frameCount && inputEnded && audioTrack >= 0 && stream.read() == -1 &&
                encoder.realInputFrames == proof.frameCount &&
                encoder.requestedEosTimeUs == baseline.schedule.durationUs &&
                renderHex(pcmHash.digest()) == proof.pcmSha256) {
                "PLATFORM_DISSOLVE_AAC_CLOCK: Shared AAC real input/end differs from the accepted PCM clock."
            }
            try {
                stream.close()
                pcmInput = null
            } catch (error: Throwable) {
                uncertain(error)
                throw error
            }
            try {
                cleanupBoundary(true)
                encoder.release()
                codec = null
                resources.audioEncoderReleased()
                cleanupBoundary(false)
            } catch (error: Throwable) {
                resources.audioCleanupUncertain()
                SequenceRenderSession.poison(error)
                SequenceRenderSession.retainPoisonedResources(listOf(this))
                throw error
            }
        }

        fun close() {
            check(!resources.snapshot().nativeAudioCleanupUncertain) {
                "PLATFORM_DISSOLVE_AAC_OWNER: An unacknowledged native audio owner remains retained."
            }
            var failure: Throwable? = null
            fun attempt(block: () -> Unit) {
                try { block() } catch (error: Throwable) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
            }
            attempt { codec?.release(); if (codec != null) resources.audioEncoderReleased(); codec = null }
            attempt {
                extractor?.release()
                if (extractor != null) resources.audioExtractorReleased()
                extractor = null
            }
            attempt { muxer?.close(); muxer = null }
            attempt { pcmInput?.close(); pcmInput = null }
            failure?.let {
                uncertain(it)
                throw it
            }
        }

        private fun uncertain(error: Throwable) {
            resources.audioCleanupUncertain()
            SequenceRenderSession.poison(error)
            SequenceRenderSession.retainPoisonedResources(listOf(this))
        }
    }
}
