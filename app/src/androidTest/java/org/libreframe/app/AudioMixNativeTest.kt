package org.libreframe.app

import android.content.ContextWrapper
import android.net.Uri
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.test.core.app.ActivityScenario
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class AudioMixNativeTest {
    private lateinit var context: ContextWrapper
    private lateinit var root: File
    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "audio-native-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
    }
    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun monoAndStereoMusicNativeDecodeMatchesIndependentDecoderAndNoRateConversion() {
        for (channels in 1..2) {
            val music = MusicAudioFixtures.source(context, channels)
            val original = SequenceRenderFixtures.hash(context, Uri.parse(music.uri))
            val independent = MusicAudioFixtures.decode(context, music)
            context.contentResolver.openFileDescriptor(Uri.parse(music.uri), "r").use {
                val pcm = SequencePcmDecoder.decode(requireNotNull(it).fileDescriptor, music.durationUs, channels) { false }
                assertArrayEquals(independent, pcm.samples)
                assertEquals(channels, pcm.channels)
                val proof = SequenceMusicSourceProbe.inspect(it.fileDescriptor, music,
                    android.system.Os.fstat(it.fileDescriptor).st_size, original) { false }
                assertEquals(48_000, proof.sampleRate)
            }
            assertEquals(original, SequenceRenderFixtures.hash(context, Uri.parse(music.uri)))
        }
    }

    @Test fun sourcePlusMusicPreparationMatchesIndependentPerSampleGainPlacementAndFadeOracle() {
        val video = SequenceRenderFixtures.source(context, 1, channels = 1)
        val music = MusicAudioFixtures.source(context, 2)
        val project = baseProject(video)
        val sourcePcm = MusicAudioFixtures.decode(context, video)
        val musicPcm = MusicAudioFixtures.decode(context, music)
        val track = MusicTrack(id(), music.id, 200_001, 700_001, 250_001, -12_000, 125_000, 125_000)
        val change = AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(false, -6000)), MusicEdit.Put(music, track))
        val store = ProjectStore(context); store.create(project)
        val hashes = (project.sources + music).associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        val review = store.reviewAudio(project.id, 0, id(), change)
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertTrue(review.canAudition); assertTrue(review.canExport)
        val saved = store.commitAudio(review)
        val plan = requireNotNull(review.plan)
        assertEquals(saved.project, plan.project)
        val workspace = RenderWorkspace(id(), saved.project.sources.map { it.id })
        val files = RenderWorkspaceFiles(context, workspace)
        try {
            files.prepare(RenderApproval(plan, true)) { false }.use { sources ->
                val prepared = SequenceAudioPreparation.prepare(plan, sources, files) { false }
                val bytes = requireNotNull(prepared.file).readBytes()
                assertEquals(44 + 48_000 * 4, bytes.size)
                val pcm = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN)
                val sourceGain = StrictMath.pow(10.0, -6000 / 20_000.0)
                val musicGain = StrictMath.pow(10.0, -12000 / 20_000.0)
                val start = (250_001L * 48_000 + 999_999) / 1_000_000
                val sourceStart = (200_001L * 48_000 + 999_999) / 1_000_000
                for (frame in 0 until 48_000) for (channel in 0..1) {
                    var expected = sourcePcm[4800 + frame] / 32768.0 * sourceGain
                    val local = frame - start
                    if (local in 0 until 24_000L) {
                        val envelope = when {
                            local < 6000 -> local / 5999.0
                            local >= 18_000 -> (23_999 - local) / 5999.0
                            else -> 1.0
                        }
                        expected += musicPcm[((sourceStart + local) * 2 + channel).toInt()] / 32768.0 * musicGain * envelope
                    }
                    assertEquals("frame=$frame channel=$channel", StrictMath.rint(expected * 32768).toInt(), pcm.short.toInt())
                }
                assertEquals(plan.audioMixProof!!.analysis, prepared.analysis)
            }
        } finally { files.cleanup() }
        hashes.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        val noOp = store.reviewAudio(project.id, saved.revision, id(), change)
        assertFalse(noOp.canApply); assertTrue(noOp.canAudition); assertTrue(noOp.canExport)
        assertEquals(1, store.readEditState(project.id)!!.history.size)
        assertEquals(RenderApproval(plan, true), RenderApprovalJson.decode(RenderApprovalJson.encode(RenderApproval(plan, true))))
    }

    @Test fun clippedMetadataSavesAndStillRendersButCannotProduceAudibleOrExportApproval() {
        val video = SequenceRenderFixtures.source(context, 1, channels = 1)
        val project = baseProject(video)
        val store = ProjectStore(context); store.create(project)
        val review = store.reviewAudio(project.id, 0, id(),
            AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(false, 12_000))))
        assertTrue(review.receiptText + review.diagnostics, review.canApply)
        assertTrue(requireNotNull(review.analysis).hasClipping)
        assertFalse(review.canAudition); assertFalse(review.canExport)
        assertNotNull(store.commitAudio(review))
        assertThrows(IllegalArgumentException::class.java) { RenderApproval(requireNotNull(review.plan), true) }
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAudioAudition(context).prepare(review, { false }, { true })
        }
        Media3HeadlessSequencePreview(context).captureFrame(requireNotNull(review.plan), 0, { false }).bitmap.recycle()
    }

    @Test fun preparedAuditionPinsSourcesUntilRealCloseAndForegroundLossStopsAudio() {
        ActivityScenario.launch(MainActivity::class.java).use {
        val video = SequenceRenderFixtures.source(context, 1)
        val music = MusicAudioFixtures.source(context)
        val project = baseProject(video)
        val store = ProjectStore(context); store.create(project)
        val change = AudioChange(music = MusicEdit.Put(music, MusicTrack(id(), music.id, 0, 900_000, 0, -6000)))
        val review = store.reviewAudio(project.id, 0, id(), change)
        assertTrue(review.receiptText, review.canAudition)
        val foreground = AtomicBoolean(true)
        val handle = SequenceAudioAudition(context).prepare(review, { false }, foreground::get)
        try {
            assertEquals(AudioAuditionPhase.READY, handle.state.value.phase)
            assertEquals(SourceUsage.USED, store.sourceUsage(music.uri))
            handle.play()
            waitFor { handle.state.value.phase in setOf(AudioAuditionPhase.PLAYING, AudioAuditionPhase.FAILED) }
            assertEquals(handle.state.value.message, AudioAuditionPhase.PLAYING, handle.state.value.phase)
            val manager = context.getSystemService(AudioManager::class.java)
            val interruption = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener { }.build()
            try {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(interruption))
                waitFor { handle.state.value.phase == AudioAuditionPhase.PAUSED }
            } finally { manager.abandonAudioFocusRequest(interruption) }
            Thread.sleep(100)
            assertEquals("Focus gain must not auto-resume.", AudioAuditionPhase.PAUSED, handle.state.value.phase)
            handle.play()
            waitFor { handle.state.value.phase == AudioAuditionPhase.PLAYING }
            foreground.set(false)
            waitFor { handle.state.value.phase == AudioAuditionPhase.PAUSED }
            assertEquals(SourceUsage.USED, store.sourceUsage(music.uri))
        } finally { handle.close() }
        assertEquals(AudioAuditionPhase.CLOSED, handle.state.value.phase)
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(music.uri))
        val directory = File(context.cacheDir, SequenceAudioAudition.ROOT)
        assertTrue(!directory.exists() || directory.listFiles()!!.isEmpty())
        }
    }

    @Test fun renderedMusicUsesQualifiedAacClockAndIndependentMarkersStayWithinFiftyMilliseconds() {
        for (channels in 1..2) {
            val video = SequenceRenderFixtures.source(context, 1)
            val music = MusicAudioFixtures.source(context, channels)
            val project = EditProject.singleSource(id(), "AAC mix output", video.uri, video.displayName,
                video.durationUs, 100_000, 2_100_000, 1, 1)
            val store = ProjectStore(context); store.create(project)
            val review = store.reviewAudio(project.id, 0, id(), AudioChange(music = MusicEdit.Put(music,
                MusicTrack(id(), music.id, 100_000, 1_500_000, 200_000, -6000, 100_000, 100_000))))
            assertTrue(review.receiptText + review.diagnostics, review.canExport)
            store.commitAudio(review)
            val plan = requireNotNull(review.plan)
            val input = MusicAudioFixtures.decode(context, music)
            val expected = Array(2) { channel ->
                val inputChannel = if (channels == 1) 0 else channel
                val nominal = if (inputChannel == 0) longArrayOf(200_000, 900_000) else longArrayOf(450_000, 1_200_000)
                LongArray(2) { marker ->
                    val low = ((nominal[marker] - 70_000) * 48_000 / 1_000_000).toInt()
                    val high = ((nominal[marker] + 100_000) * 48_000 / 1_000_000).toInt()
                    val frame = (low until high).first { kotlin.math.abs(input[it * channels + inputChannel].toInt()) >= 2000 }
                    (9600 + frame - 4800) * 1_000_000L / 48_000
                }
            }
            val hashes = plan.allSources.associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
            val destination = File(root, "music-output-$channels.mp4")
            val workspace = RenderWorkspace(id(), project.sources.map { it.id } + music.id)
            val renderer = Media3SequenceRenderer(context)
            try {
                renderer.execute(RenderApproval(plan, true), Uri.fromFile(destination), workspace) { false }
                val clock = SequenceAacPresentationClock.inspect(destination)
                clock.requireExpectedDuration(2_000_000)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(destination.path)
                    assertEquals(2, extractor.trackCount)
                    val videoIndex = (0 until extractor.trackCount).single {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
                    }
                    extractor.selectTrack(videoIndex)
                    var frames = 0
                    while (extractor.sampleTrackIndex >= 0) {
                        assertTrue(kotlin.math.abs(extractor.sampleTime - renderFrameTimeUs(frames)) <= 1)
                        frames++
                        if (!extractor.advance()) break
                    }
                    assertEquals(60, frames)
                    extractor.unselectTrack(videoIndex)
                    val audioIndex = (0 until extractor.trackCount).single {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                    }
                    val format = extractor.getTrackFormat(audioIndex)
                    assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
                    extractor.selectTrack(audioIndex)
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val actual = Array(2) { LongArray(2) { Long.MIN_VALUE } }
                    decodeSamples(extractor, format) { codec, slot, info ->
                        val pcm = requireNotNull(codec.getOutputBuffer(slot)).duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        pcm.position(info.offset); pcm.limit(info.offset + info.size)
                        var frame = 0
                        while (pcm.remaining() >= 4) {
                            val time = clock.projectTimeUs(info.presentationTimeUs + frame * 1_000_000L / 48_000, domain)
                            for (channel in 0..1) {
                                val sample = pcm.short.toInt()
                                for (marker in 0..1) if (actual[channel][marker] == Long.MIN_VALUE &&
                                    time in (expected[channel][marker] - 100_000)..(expected[channel][marker] + 100_000) &&
                                    kotlin.math.abs(sample) >= 1000) actual[channel][marker] = time
                            }
                            frame++
                        }
                    }
                    for (channel in 0..1) for (marker in 0..1) {
                        assertNotEquals("Missing AAC marker channel=$channel marker=$marker", Long.MIN_VALUE, actual[channel][marker])
                        assertTrue("A/V/music offset channel=$channel marker=$marker: ${actual[channel][marker] - expected[channel][marker]} us",
                            kotlin.math.abs(actual[channel][marker] - expected[channel][marker]) <= 50_000)
                    }
                } finally { extractor.release() }
            } finally { renderer.cleanup(workspace) }
            hashes.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        }
    }

    @Test fun cancelledPreparationAndColdOwnedOrphanCleanupNeverTouchExportRoot() {
        val exportRoot = File(context.cacheDir, "sequence-render-v1").apply { check(mkdirs()) }
        val sentinel = File(exportRoot, "do-not-delete").apply { writeText("export owned") }
        val workspace = RenderWorkspace(id(), listOf(id()))
        val directory = File(File(context.cacheDir, SequenceAudioAudition.ROOT), workspace.jobId).apply { check(mkdirs()) }
        File(directory, "owner.json").writeText(RenderWorkspaceJson.encode(workspace))
        File(directory, "mixed-audio.wav").writeBytes(ByteArray(64))
        SequenceAudioAudition.reconcileOrphans(context)
        assertFalse(directory.exists())
        assertEquals("export owned", sentinel.readText())
        val project = baseProject(SequenceRenderFixtures.source(context, 1))
        ProjectStore(context).create(project)
        val music = MusicAudioFixtures.source(context)
        val review = ProjectStore(context).reviewAudio(project.id, 0, id(),
            AudioChange(music = MusicEdit.Put(music, MusicTrack(id(), music.id, 0, 500_000, 0))))
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            SequenceAudioAudition(context).prepare(review, { true }, { true })
        }
        assertEquals(SourceUsage.UNUSED, ProjectStore(context).sourceUsage(music.uri))
        assertEquals("export owned", sentinel.readText())
        val saved = ProjectStore(context).readEditState(project.id)!!
        ProjectStore(context).commit(project.id, saved.revision, id(), EditAction.ResetHistory)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceAudioAudition(context).prepare(review, { false }, { true })
        }
        assertEquals(SourceUsage.UNUSED, ProjectStore(context).sourceUsage(music.uri))
        assertTrue(File(context.cacheDir, SequenceAudioAudition.ROOT).listFiles()!!.isEmpty())
    }

    private fun baseProject(video: ProjectSource): EditProject = EditProject.singleSource(id(), "Mix fixture",
        video.uri, video.displayName, video.durationUs, 100_000, 1_100_000, 1, 1)
    private fun waitFor(predicate: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
        while (!predicate() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(10)
        assertTrue("Audition state deadline elapsed.", predicate())
    }
    private fun id(): String = UUID.randomUUID().toString()
}
