package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.system.Os
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.security.MessageDigest

internal class SequenceRenderPlanner(private val context: Context) {
    fun plan(
        project: EditProject,
        revision: Long,
        profile: SequenceRenderProfile = visualRenderProfile(project),
        isCancelled: () -> Boolean = { false },
    ): SequenceRenderPlan {
        return plan(project, revision, profile, null, isCancelled)
    }

    fun plan(
        project: EditProject,
        revision: Long,
        profile: SequenceRenderProfile = visualRenderProfile(project),
        trace: SequenceRenderTrace?,
        isCancelled: () -> Boolean = { false },
    ): SequenceRenderPlan = SequenceRenderSession.acquire(trace).use { lease ->
        lease.withOwner {
            val resourceTrace = SequenceRenderSession.currentTrace()
            val cancelled = resourceTrace?.cancellation(isCancelled) ?: isCancelled
            resourceTrace?.checkpoint(SequenceRenderPhase.ADMISSION)
            checkExportCancellation(cancelled)
            require(revision >= 0)
            planWithPins(project, revision, profile, cancelled)
        }
    }

    private fun admitSources(project: EditProject, isCancelled: () -> Boolean, trace: SequenceRenderTrace?) {
        require(project.videoSources.size in 1..(if (project.requiresLayeredVideoRender) 3 else 2) &&
            project.sources.size <= (if (project.requiresLayeredVideoRender || project.hasFourLaneAudio) 4 else 3) &&
            project.sequence.clips.size in 1..10) {
            "RENDER_GRAPH_CAP: At most two video sources and ten clips are accepted."
        }
        require(project.outputDurationUs in 1..SequenceRenderLimits.DURATION_US) {
            "RENDER_DURATION_CAP: The complete project must be at most ten seconds."
        }
        var total = 0L
        project.sources.forEach { source ->
            require(source.durationUs in 1..SequenceRenderLimits.DURATION_US) {
                "RENDER_SOURCE_DURATION_CAP: Each whole source must be at most ten seconds."
            }
            val uri = Uri.parse(source.uri)
            require(uri.scheme in setOf("content", "file")) { "Only local content/file sources are render-eligible." }
            checkExportCancellation(isCancelled)
            context.contentResolver.openFileDescriptor(uri, "r").useSequenceResource(trace, "originalDescriptor") {
                val descriptor = requireNotNull(it) { "Cannot read source ${source.id}." }
                val size = Os.fstat(descriptor.fileDescriptor).st_size
                require(size in 1..SequenceRenderLimits.SOURCE_BYTES) {
                    "RENDER_SOURCE_BYTES_CAP: Each render source must be seekable and at most 16 MiB."
                }
                total += size
                require(!project.requiresPcmPreparation || total <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES) {
                    "RENDER_SNAPSHOT_BYTES_CAP: Audio-edited sources exceed the 28 MiB aggregate budget."
                }
            }
        }
        require(project.sequence.graphicAssets.size <= GraphicLimits.ASSETS &&
            project.sequence.graphicAssets.sumOf { it.width.toLong() * it.height } <= GraphicLimits.TOTAL_PIXELS)
        project.sequence.graphicAssets.forEach { asset ->
            checkExportCancellation(isCancelled)
            val uri = Uri.parse(asset.uri)
            require(uri.scheme == "content") { "PNG sources require durable SAF content URIs; no private-copy import." }
            if (!MediaAccess(context).hasReadGrant(uri)) throw SecurityException("PNG_GRANT: Saved graphic read access is missing/revoked.")
            context.contentResolver.openFileDescriptor(uri, "r").useSequenceResource(trace, "originalDescriptor") { descriptor ->
                val size = Os.fstat(requireNotNull(descriptor) { "PNG_UNREADABLE: Graphic was not omitted." }.fileDescriptor).st_size
                require(size == asset.encodedBytes && size in 1..GraphicLimits.ENCODED_BYTES) { "PNG_CHANGED: Graphic byte count differs." }
                total += size
            }
        }
        if (project.hasGraphics) {
            val budget = if (project.requiresPcmPreparation) SequenceAudioClock.AGGREGATE_SOURCE_BYTES else
                SequenceRenderLimits.WORKSPACE_BYTES - SequenceRenderLimits.OUTPUT_BYTES - 1024
            require(total <= budget) { "PNG_WORKSPACE_CAP: All originals exceed the unchanged workspace/source-snapshot budget." }
        }
    }

    private fun planWithPins(
        project: EditProject, revision: Long, profile: SequenceRenderProfile, isCancelled: () -> Boolean,
    ): SequenceRenderPlan {
        val store = ExportJobStore(context)
        val owner = "render-review-${java.util.UUID.randomUUID()}"
        store.pinSourceUris(owner, project.renderSourceUris)
        try {
            admitSources(project, isCancelled, SequenceRenderSession.currentTrace())
            return planPinned(project, revision, profile, isCancelled)
        } finally {
            if (!SequenceRenderSession.isPoisoned()) store.unpinSources(owner)
        }
    }

    private fun planPinned(
        project: EditProject, revision: Long, profile: SequenceRenderProfile, isCancelled: () -> Boolean,
    ): SequenceRenderPlan {
        if (project.requiresLayeredVideoRender) {
            val baseline = planPinned(layeredVideoBaselineProject(project), revision, profile, isCancelled)
            val sources = project.videoSources.map { source ->
                baseline.sources.singleOrNull { it.sourceId == source.id } ?: probeVideoSource(source, isCancelled)
            }
            // Validate role clocks/capacity before starting the serial PCM analysis.
            LayeredVideoMapping(project, sources)
            require(project.sources.size <= 4) { "LAYERED_VIDEO_SOURCE_CAP: No original may be omitted." }
            val secondMusic = project.sequence.secondMusicTrack?.let { probeMusicSource(project, it, isCancelled) }
            val pcm = SequenceAudioPreparation.analyze(context, project, sources, baseline.musicSource, isCancelled,
                secondMusic = secondMusic)
            val proof = LayeredVideoRenderProof(project, baseline, sources, pcm, secondMusic)
            return SequenceRenderPlan(project, revision, profile, sources, titleProof = baseline.titleProof,
                musicSource = baseline.musicSource, audioMixProof = pcm, graphicProofs = baseline.graphicProofs,
                captionProof = baseline.captionProof, secondMusicSource = secondMusic, layeredVideoProof = proof)
        }
        project.sequence.videoOverlay?.let {
            require(project.sequence.crossDissolve == null) { "VIDEO_OVERLAY_DISSOLVE_UNSUPPORTED" }
            val baselineProject = videoOverlayBaselineProject(project)
            val baseline = planPinned(baselineProject, revision, profile, isCancelled)
            val sources = project.videoSources.map { source ->
                baseline.sources.singleOrNull { it.sourceId == source.id } ?: probeVideoSource(source, isCancelled)
            }
            val secondMusic = project.sequence.secondMusicTrack?.let { probeMusicSource(project, it, isCancelled) }
            validatePlatformVideoOverlayProfile(project, sources, baseline.musicSource, secondMusic)
            val pcm = if (project.hasFourLaneAudio)
                SequenceAudioPreparation.analyze(context, project, sources, baseline.musicSource, isCancelled,
                    secondMusic = secondMusic)
            else baseline.audioMixProof ?: if (baseline.outputAudioChannels > 0)
                SequenceAudioPreparation.analyze(context, baselineProject, baseline.sources, baseline.musicSource, isCancelled)
            else null
            val proof = VideoOverlayRenderProof(project, baseline, sources, pcm, secondMusic)
            return SequenceRenderPlan(project, revision, profile, sources, baseline.schedule,
                baseline.titleProof, baseline.musicSource, if (project.hasFourLaneAudio) pcm else baseline.audioMixProof,
                baseline.graphicProofs, baseline.captionProof, videoOverlayProof = proof, secondMusicSource = secondMusic)
        }
        project.sequence.crossDissolve?.let {
            require(!project.hasFourLaneAudio) { "FOUR_LANE_DISSOLVE_UNSUPPORTED" }
            val baselineProject = transitionProject(project, TransitionChange(null))
            val baseline = planPinned(baselineProject, revision, profile, isCancelled)
            validatePlatformDissolveEditingProfile(baselineProject, baseline.sources, baseline.musicSource)
            val pcm = baseline.audioMixProof ?: if (baseline.outputAudioChannels > 0)
                SequenceAudioPreparation.analyze(context, baselineProject, baseline.sources, baseline.musicSource, isCancelled)
            else null
            val proof = TransitionRenderProof(project, baseline, pcm)
            return SequenceRenderPlan(project, revision, profile, baseline.sources, baseline.schedule,
                baseline.titleProof, baseline.musicSource, baseline.audioMixProof, baseline.graphicProofs,
                baseline.captionProof, transitionProof = proof)
        }
        require(revision >= 0)
        require(project.videoSources.size in 1..2 && project.sequence.clips.size in 1..10)
        require(project.outputDurationUs in 1..SequenceRenderLimits.DURATION_US)
        val sources = project.videoSources.map { source -> probeVideoSource(source, isCancelled) }
        val music = project.sequence.musicTrack?.let { probeMusicSource(project, it, isCancelled) }
        val secondMusic = project.sequence.secondMusicTrack?.let { probeMusicSource(project, it, isCancelled) }
        val schedule = SequenceFrameSchedule(project, sources)
        val title = project.sequence.staticTitle
        if (title != null) require((0 until schedule.frameCount).any { title.visibleAt(schedule.frame(it).projectTimeUs) }) {
            "TITLE_NO_SAMPLED_FRAME: Title interval contains no output-frame start. Its microseconds were not quantized."
        }
        val proof = title?.let {
            StaticTitleLayout.rasterize(it, requireNotNull(project.sequence.canvas), isCancelled).use { raster -> raster.proof }
        }
        val captions = project.sequence.captionTrack?.let { track ->
            track.cues.forEach { cue ->
                require(cue.endUs <= schedule.durationUs && (0 until schedule.frameCount).any {
                    track.activeAt(schedule.frame(it).projectTimeUs)?.id == cue.id
                }) { "CAPTION_NO_SAMPLED_FRAME: Cue ${cue.id} contains no output-frame start or exceeds the project." }
            }
            preflightCaptionProof(track, requireNotNull(project.sequence.canvas), isCancelled)
        }
        val audio = if (project.requiresPcmPreparation)
            SequenceAudioPreparation.analyze(context, project, sources, music, isCancelled, secondMusic = secondMusic) else null
        val graphics = project.sequence.graphicAssets.map { asset ->
            context.contentResolver.openFileDescriptor(Uri.parse(asset.uri), "r")
                .useSequenceResource(SequenceRenderSession.currentTrace(), "originalDescriptor") { descriptor ->
                    verifiedGraphicRaster(requireNotNull(descriptor) { "PNG_UNREADABLE: Graphic remains in the graph." }.fileDescriptor,
                        asset, isCancelled = isCancelled).use { it.proof }
                }
        }
        project.sequence.graphicOverlays.forEach { overlay ->
            require((0 until schedule.frameCount).any {
                val time = schedule.frame(it).projectTimeUs
                time >= overlay.startUs && time < overlay.endUs
            }) { "PNG_NO_SAMPLED_FRAME: Graphic interval contains no output-frame start; authored microseconds were not rounded." }
        }
        return SequenceRenderPlan(project, revision, profile, sources, schedule, proof, music, audio, graphics, captions,
            secondMusicSource = secondMusic)
    }

    private fun probeMusicSource(project: EditProject, track: MusicTrack, isCancelled: () -> Boolean): SequenceMusicSourceSnapshot {
        val source = project.sources.single { it.id == track.sourceId }
        require(source.durationUs in 1..SequenceRenderLimits.DURATION_US)
        val uri = Uri.parse(source.uri)
        require(uri.scheme in setOf("content", "file"))
        return context.contentResolver.openFileDescriptor(uri, "r")
            .useSequenceResource(SequenceRenderSession.currentTrace(), "originalDescriptor") { descriptor ->
                requireNotNull(descriptor) { "Music source is unavailable; it was not omitted." }
                val size = Os.fstat(descriptor.fileDescriptor).st_size
                require(size in 1..SequenceRenderLimits.SOURCE_BYTES) { "Music must be seekable and at most 16 MiB." }
                val hash = renderFileDigest(descriptor.fileDescriptor, size, isCancelled)
                SequenceMusicSourceProbe.inspect(descriptor.fileDescriptor, source, size, hash, isCancelled).also {
                    require(hash == renderFileDigest(descriptor.fileDescriptor, size, isCancelled)) { "Music changed during review." }
                }
            }
    }

    private fun probeVideoSource(source: ProjectSource, isCancelled: () -> Boolean): SequenceSourceSnapshot {
        require(source.durationUs in 1..SequenceRenderLimits.DURATION_US)
        val uri = Uri.parse(source.uri)
        require(uri.scheme in setOf("content", "file")) { "Only local content/file sources are render-eligible." }
        checkExportCancellation(isCancelled)
        return context.contentResolver.openFileDescriptor(uri, "r")
            .useSequenceResource(SequenceRenderSession.currentTrace(), "originalDescriptor") { descriptor ->
                requireNotNull(descriptor) { "Cannot read source ${source.id}." }
                val size = Os.fstat(descriptor.fileDescriptor).st_size
                require(size in 1..SequenceRenderLimits.SOURCE_BYTES) { "Each render source must be seekable and at most 16 MiB." }
                val first = renderFileDigest(descriptor.fileDescriptor, size, isCancelled)
                val proof = SequenceSourceProbe.inspect(descriptor.fileDescriptor, source, size, first, isCancelled)
                require(first == renderFileDigest(descriptor.fileDescriptor, size, isCancelled)) {
                    "Source changed while planning; review a new plan."
                }
                proof
            }
    }
}

internal fun renderFileDigest(fd: FileDescriptor, expectedBytes: Long, isCancelled: () -> Boolean): String {
    require(expectedBytes in 1..SequenceRenderLimits.OUTPUT_BYTES)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var offset = 0L
    while (true) {
        checkExportCancellation(isCancelled)
        val count = Os.pread(fd, buffer, 0, buffer.size, offset)
        if (count == 0) break
        require(count > 0 && offset + count <= expectedBytes) { "Media byte count changed." }
        digest.update(buffer, 0, count)
        offset += count
    }
    require(offset == expectedBytes && Os.fstat(fd).st_size == expectedBytes) { "Media byte count changed." }
    return renderHex(digest.digest())
}

internal fun selectRenderTrackFromStart(extractor: MediaExtractor, track: Int) {
    extractor.selectTrack(track)
    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
}

internal object SequenceSourceProbe {
    fun inspect(
        fd: FileDescriptor,
        source: ProjectSource,
        bytes: Long,
        sha256: String,
        isCancelled: () -> Boolean,
    ): SequenceSourceSnapshot {
        val header = ByteArray(12)
        require(Os.pread(fd, header, 0, header.size, 0) == header.size &&
            String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
        ) { "Only progressive ISO MP4 sources are render-eligible." }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(fd)
            require(extractor.trackCount in 1..2) { "Exactly one video and optional one AAC track are required." }
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val videoIndex = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME) == "video/avc" }
            require(videoIndex >= 0 && formats.count { it.getString(MediaFormat.KEY_MIME) == "video/avc" } == 1)
            val video = formats[videoIndex]
            formats.forEach { format ->
                require(format.keys.none { it.startsWith("crypto") || it.contains("hdr", true) }) { "Encrypted/HDR source rejected." }
            }
            require(video.containsKey(MediaFormat.KEY_COLOR_STANDARD) && video.getInteger(MediaFormat.KEY_COLOR_STANDARD) == 1 &&
                video.containsKey(MediaFormat.KEY_COLOR_TRANSFER) && video.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == 3 &&
                video.containsKey(MediaFormat.KEY_COLOR_RANGE) && video.getInteger(MediaFormat.KEY_COLOR_RANGE) == 2
            ) { "Explicit BT.709 SDR limited-range source tags are required; missing color is not assumed SDR." }
            val width = video.getInteger(MediaFormat.KEY_WIDTH)
            val height = video.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (video.containsKey(MediaFormat.KEY_ROTATION)) video.getInteger(MediaFormat.KEY_ROTATION) else 0
            require(width > 0 && height > 0 && maxOf(width, height) <= 1920 && minOf(width, height) <= 1080)
            require(rotation in setOf(0, 90, 180, 270))
            if (video.containsKey("sar-width") || video.containsKey("sar-height")) {
                require(video.containsKey("sar-width") && video.containsKey("sar-height") &&
                    video.getInteger("sar-width") > 0 && video.getInteger("sar-width") == video.getInteger("sar-height")) {
                    "Non-square or ambiguous container pixel aspect is unsupported."
                }
            }
            renderValidateSps(requireNotNull(video.getByteBuffer("csd-0")))
            require(video.getLong(MediaFormat.KEY_DURATION) == source.durationUs) { "Source duration changed." }
            var channels = 0
            var sampleRate = 0
            formats.forEachIndexed { index, format ->
                if (index != videoIndex) {
                    require(format.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm")
                    channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    require(channels in 1..2 && sampleRate == 48_000) { "Only consistent mono/stereo AAC-LC 48000 Hz is accepted." }
                    require(requireNotNull(format.getByteBuffer("csd-0")).remaining() in 2..16)
                    validateQualifiedAacFormat(format, setOf(48_000))
                }
            }
            val fingerprint = MessageDigest.getInstance("SHA-256")
            formats.forEachIndexed { index, format ->
                fingerprint.update("$index:".toByteArray())
                val keys = if (index == videoIndex)
                    listOf("mime", "width", "height", "rotation-degrees", "durationUs", "color-standard", "color-transfer", "color-range", "csd-0", "csd-1")
                else listOf("mime", "sample-rate", "channel-count", "durationUs", "csd-0")
                keys.forEach { key ->
                    fingerprint.update("$key:".toByteArray())
                    if (format.containsKey(key)) {
                        if (key.startsWith("csd-")) {
                            val buffer = requireNotNull(format.getByteBuffer(key)).duplicate()
                            require(buffer.remaining() in 1..65_536)
                            fingerprint.update(buffer)
                        } else fingerprint.update(format.getValueTypeForKey(key).toString().toByteArray()).also {
                            val value = when (format.getValueTypeForKey(key)) {
                                MediaFormat.TYPE_INTEGER -> format.getInteger(key).toString()
                                MediaFormat.TYPE_LONG -> format.getLong(key).toString()
                                MediaFormat.TYPE_STRING -> format.getString(key).orEmpty()
                                else -> error("Unsupported source metadata $key")
                            }
                            fingerprint.update(value.toByteArray())
                        }
                    }
                    fingerprint.update(0.toByte())
                }
            }
            val times = mutableListOf<Long>()
            var buffer = ByteBuffer.allocateDirect(256 * 1024)
            formats.indices.forEach { track ->
                selectRenderTrackFromStart(extractor, track)
                val firstAfterSeekUs = extractor.sampleTime
                var previous = -1L
                var count = 0
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    require(extractor.sampleTrackIndex == track)
                    val time = extractor.sampleTime
                    require(time >= 0 && time > previous)
                    val flags = extractor.sampleFlags
                    require(flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0 &&
                        flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME == 0)
                    val size = extractor.sampleSize
                    require(size in 1..(4L * 1024 * 1024)) { "An encoded sample exceeds the bounded 4 MiB buffer." }
                    if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size.toInt())
                    buffer.clear()
                    require(extractor.readSampleData(buffer, 0) == size.toInt())
                    if (track == videoIndex) {
                        buffer.position(0)
                        buffer.limit(size.toInt())
                        val idr = renderValidateAccessUnit(buffer)
                        require(idr == (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)) { "Unverified AVC sync sample." }
                        require(count < 300)
                        times += time
                        if (count == 0) require(time == 0L && flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    } else {
                        val expectedUs = count * 1_024_000_000L / 48_000
                        require(count < 470 && kotlin.math.abs(time - expectedUs) <= 2) {
                            "AAC packet timeline is discontinuous or does not start at zero: track=$track, packet=$count, " +
                                "firstAfterSeekUs=$firstAfterSeekUs, actualUs=$time, expectedUs=$expectedUs, " +
                                "deltaUs=${time - expectedUs}, previousUs=$previous."
                        }
                    }
                    previous = time
                    count++
                    if (!extractor.advance()) break
                }
                require(count > 0)
                if (track != videoIndex) require(previous + 21_334 >= source.durationUs &&
                    previous < source.durationUs + 21_334) { "AAC does not cover the source timeline." }
                extractor.unselectTrack(track)
            }
            return SequenceSourceSnapshot(
                source.id, source.uri, source.durationUs, bytes, sha256, renderHex(fingerprint.digest()),
                width, height, rotation, times, channels, sampleRate,
            )
        } finally {
            extractor.release()
        }
    }
}

private class RenderBits(private val bytes: ByteArray) {
    private var position = 0
    val remaining: Int get() = bytes.size * 8 - position
    fun read(count: Int): Int {
        require(count in 0..31 && remaining >= count) { "Truncated codec configuration." }
        var value = 0
        repeat(count) {
            value = (value shl 1) or ((bytes[position / 8].toInt() ushr (7 - position % 8)) and 1)
            position++
        }
        return value
    }
    fun ue(): Int {
        var count = 0
        while (read(1) == 0) require(++count < 24)
        return (1 shl count) - 1 + read(count)
    }
}

internal fun renderValidateSps(buffer: ByteBuffer, output: Boolean = false) {
    val input = buffer.duplicate()
    require(input.remaining() in 5..65_536)
    val bytes = ByteArray(input.remaining()).also(input::get)
    val start = when {
        bytes.size > 4 && bytes.take(4) == listOf<Byte>(0, 0, 0, 1) -> 4
        bytes.take(3) == listOf<Byte>(0, 0, 1) -> 3
        else -> error("AVC SPS framing is unsupported.")
    }
    require(bytes[start].toInt() and 31 == 7)
    require((start + 1 until bytes.size - 2).none {
        bytes[it] == 0.toByte() && bytes[it + 1] == 0.toByte() && bytes[it + 2] == 1.toByte()
    }) { "Multiple AVC configuration units are not accepted." }
    val rbsp = mutableListOf<Byte>()
    var zeros = 0
    for (index in start + 1 until bytes.size) {
        val value = bytes[index]
        if (zeros >= 2 && value == 3.toByte()) { zeros = 0; continue }
        rbsp += value
        zeros = if (value == 0.toByte()) zeros + 1 else 0
    }
    val bits = RenderBits(rbsp.toByteArray())
    require(bits.read(8) == 66) { "Only progressive 8-bit AVC Baseline is accepted." }
    bits.read(8)
    val level = bits.read(8)
    if (output) require(level == 31) { "Encoder did not honor AVC Baseline Level 3.1." }
    bits.ue(); bits.ue()
    when (bits.ue()) {
        0 -> bits.ue()
        2 -> Unit
        else -> error("Unsupported AVC picture ordering.")
    }
    bits.ue(); bits.read(1); bits.ue(); bits.ue()
    require(bits.read(1) == 1) { "Interlaced AVC is not accepted." }
    bits.read(1)
    if (bits.read(1) == 1) repeat(4) { bits.ue() }
    if (bits.read(1) == 1) {
        if (bits.read(1) == 1) {
            val aspect = bits.read(8)
            if (aspect == 255) {
                val width = bits.read(16)
                val height = bits.read(16)
                require(width > 0 && width == height) { "Non-square or ambiguous AVC pixel aspect is unsupported." }
            } else require(aspect == 1) { "Non-square or ambiguous AVC pixel aspect is unsupported." }
        }
        if (bits.read(1) == 1) bits.read(1)
        if (bits.read(1) == 1) {
            bits.read(3)
            require(bits.read(1) == 0) { "Full-range AVC contradicts the limited-range profile." }
            if (bits.read(1) == 1) {
                require(bits.read(8) == 1 && bits.read(8) == 1 && bits.read(8) == 1) {
                    "AVC VUI color contradicts the explicit BT.709 SDR source tags."
                }
            }
        }
    }
}

private fun renderValidateAccessUnit(buffer: ByteBuffer): Boolean {
    var offset = 0
    var idr = false
    while (offset < buffer.limit()) {
        require(buffer.limit() - offset >= 4) { "Truncated AVC access unit." }
        val prefix = buffer.getInt(offset)
        val start: Int
        val end: Int
        if (prefix == 1 || prefix ushr 8 == 1) {
            start = offset + if (prefix == 1) 4 else 3
            var next = start + 1
            while (next + 3 < buffer.limit() && buffer.getInt(next) != 1 && buffer.getInt(next) ushr 8 != 1) next++
            end = if (next + 3 < buffer.limit()) next else buffer.limit()
        } else {
            require(prefix > 0 && prefix <= buffer.limit() - offset - 4)
            start = offset + 4
            end = start + prefix
        }
        require(start < end)
        val type = buffer.get(start).toInt() and 31
        require(type !in setOf(2, 3, 4, 7, 8, 13, 14, 15, 19, 20, 21)) {
            "In-band AVC configuration changes/extensions are not accepted."
        }
        if (type == 5) idr = true
        offset = end
    }
    return idr
}
