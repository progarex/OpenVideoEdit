package org.libreframe.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

internal data class RenderEnvelopeCorpus(val a: ProjectSource, val b: ProjectSource, val music: ProjectSource) {
    val sources get() = listOf(a, b, music)
}

internal object RenderEnvelopeFixtures {
    const val DURATION_US = 10_000_000L
    const val MUSIC_US = 9_984_000L
    const val MUSIC_FRAMES = 468 * 1024
    const val MUSIC_START_US = 16_000L
    const val SOURCE_CAP = 16L * 1024 * 1024
    const val AGGREGATE_CAP = 28L * 1024 * 1024
    val names = listOf("render-envelope-a.mp4", "render-envelope-b.mp4", "render-envelope-music.m4a")

    fun create(context: Context, root: File, ledger: JSONObject): RenderEnvelopeCorpus {
        val store = ProjectStore(context)
        names.forEach {
            check(store.sourceUsage(uri(it).toString()) == SourceUsage.UNUSED) {
                "Do not replace a fixture referenced by pre-existing metadata: $it"
            }
        }
        val videos = (1..2).map { source ->
            val video = File(root, "native-$source-video.mp4")
            val audio = File(root, "native-$source-audio.m4a")
            val combined = File(root, "native-$source.mp4")
            try {
                SequenceRenderFixtures.encodeVideo(video, source, 0, true, DURATION_US)
                SequenceRenderFixtures.encodeAudio(audio, source, 2, DURATION_US)
                SequenceRenderFixtures.combine(video, audio, combined, 0)
                publish(context, combined, names[source - 1])
                val metadata = MediaAccess(context).probe(uri(names[source - 1]))
                assertEquals("The actual video clock must reach the whole-source cap.", DURATION_US, metadata.durationUs)
                ProjectSource(id(), metadata.uri, metadata.displayName, metadata.durationUs)
            } finally {
                listOf(video, audio, combined).forEach { check(!it.exists() || it.delete()) }
            }
        }
        val musicFile = File(root, "native-music.m4a")
        val music = try {
            encodeMusic(musicFile)
            publish(context, musicFile, names[2])
            val metadata = MediaAccess(context).probeMusic(uri(names[2]))
            assertEquals("Use actual codec-aligned duration, never a nominal fallback.", MUSIC_US, metadata.durationUs)
            ProjectSource(id(), metadata.uri, metadata.displayName, metadata.durationUs)
        } finally { check(!musicFile.exists() || musicFile.delete()) }
        val corpus = RenderEnvelopeCorpus(videos[0], videos[1], music)
        val rows = JSONArray()
        corpus.sources.forEach { source ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, Uri.parse(source.uri), null)
                val tracks = JSONArray()
                repeat(extractor.trackCount) { index ->
                    val format = extractor.getTrackFormat(index)
                    tracks.put(JSONObject().put("mime", format.getString(MediaFormat.KEY_MIME))
                        .put("actualTrackDurationUs", format.getLong(MediaFormat.KEY_DURATION)))
                }
                rows.put(JSONObject().put("sourceId", source.id).put("uri", source.uri)
                    .put("declaredDurationUs", source.durationUs).put("tracks", tracks))
            } finally { extractor.release() }
        }
        ledger.put("fixtureClocks", rows).put("musicInputFrames", MUSIC_FRAMES)
            .put("musicPlacementUs", MUSIC_START_US)
        return corpus
    }

    fun project(corpus: RenderEnvelopeCorpus): EditProject {
        val clips = (0 until 10).map { index ->
            val source = if (index % 2 == 0) corpus.a else corpus.b
            val first = if (index % 2 == 0) 100_000L else 200_000L
            SequenceClip(id(), source.id, first, first + 1_000_000, index * 1_000_000L)
        }
        val project = EditProject(id(), "M3 current-cap source/output envelope",
            EditSequence(id(), listOf(corpus.a, corpus.b), clips))
        return project.withAudio(AudioChange(clips.mapIndexed { index, clip ->
            clip.id to ClipAudio(false, if (index % 2 == 0) -6000 else -9000)
        }.toMap(), MusicEdit.Put(corpus.music,
            MusicTrack(id(), corpus.music.id, 0, MUSIC_US, MUSIC_START_US, -12000, 600_000, 600_000))))
    }

    fun musicPulses(channel: Int): List<Pair<Long, Long>> = buildList {
        if (channel == 0) add(80_000L to 300_000L) else add(400_000L to 550_000L)
        for (seam in 1..9) {
            val time = seam * 1_000_000L
            add(if (channel == 0) time - 60_000 to time + 20_000 else time + 40_000 to time + 120_000)
        }
        if (channel == 0) add(9_700_000L to 9_850_000L) else add(9_850_000L to 9_980_000L)
    }

    fun padded(context: Context, source: ProjectSource, file: File, targetBytes: Long): ProjectSource {
        require(targetBytes in 1..SOURCE_CAP + 1)
        requireNotNull(context.contentResolver.openInputStream(Uri.parse(source.uri))).use { input ->
            file.outputStream().use { input.copyTo(it, 8192) }
        }
        val padding = targetBytes - file.length()
        require(padding >= 8)
        DataOutputStream(FileOutputStream(file, true)).use { output ->
            output.writeInt(padding.toInt()); output.writeBytes("free")
            val zeros = ByteArray(8192)
            var remaining = padding - 8
            while (remaining > 0) {
                val count = minOf(remaining, zeros.size.toLong()).toInt()
                output.write(zeros, 0, count); remaining -= count
            }
        }
        assertEquals(targetBytes, file.length())
        return source.copy(id = id(), uri = Uri.fromFile(file).toString(), displayName = file.name)
    }

    private fun publish(context: Context, file: File, name: String) {
        val destination = MediaFixtures.grant(name)
        MediaAccess(context).acquireRead(destination, MediaFixtures.flags)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
            val response = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                "publishCorpus", name, Bundle().apply { putParcelable("source", it) })
            check(response?.getBoolean("published") == true)
        }
    }

    private fun encodeMusic(file: File) {
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        var muxing = false
        try {
            codec.configure(MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start(); started = true
            val pulses = (0..1).map(::musicPulses)
            var sample = 0
            var ended = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + 30_000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) { "Envelope music native encoder timed out." }
                if (!ended) {
                    val input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) {
                        if (sample == MUSIC_FRAMES) {
                            codec.queueInputBuffer(input, 0, 0, MUSIC_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            ended = true
                        } else {
                            val bytes = requireNotNull(codec.getInputBuffer(input)).apply { clear(); order(ByteOrder.LITTLE_ENDIAN) }
                            repeat(1024) { offset ->
                                val frame = sample + offset
                                val projectUs = frame * 1_000_000L / 48_000 + MUSIC_START_US
                                repeat(2) { channel ->
                                    val active = pulses[channel].any { projectUs >= it.first && projectUs < it.second }
                                    val hz = if (channel == 0) 2350 else 3125
                                    bytes.putShort((if (active) (12_000 * sin(2 * PI * hz * frame / 48_000)).toInt() else 0).toShort())
                                }
                            }
                            codec.queueInputBuffer(input, 0, 4096, sample * 1_000_000L / 48_000, 0)
                            sample += 1024
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                } else if (output >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                            info.presentationTimeUs >= 0 && info.presentationTimeUs < MUSIC_US)
                            muxer.writeSampleData(track, requireNotNull(codec.getOutputBuffer(output)), info)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } finally { codec.releaseOutputBuffer(output, false) }
                }
            }
            muxer.writeSampleData(track, ByteBuffer.allocate(0), MediaCodec.BufferInfo().apply {
                set(0, 0, MUSIC_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            })
            muxer.stop(); muxing = false
        } finally {
            try { if (muxing) muxer.stop() } finally {
                try { muxer.release() } finally { try { if (started) codec.stop() } finally { codec.release() } }
            }
        }
    }

    private fun uri(name: String) = Uri.parse("content://org.libreframe.app.test.media/$name")
    private fun id() = UUID.randomUUID().toString()
}
