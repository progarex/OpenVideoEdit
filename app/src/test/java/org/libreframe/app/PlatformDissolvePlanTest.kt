package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class PlatformDissolvePlanTest {
    @Test fun silentNeutralAbaUsesTwoSourceInstancesAndExactSourceProofPts() {
        val (project, proofs) = fixture()
        validatePlatformDissolveProfile(project, proofs)
        val mapping = mapping(project, proofs)
        validatePlatformDissolveSourceOrder(mapping)
        assertEquals(51, mapping.frameCount)
        assertEquals(1_700_000L, mapping.durationUs)
        assertEquals(listOf(700_000L, 200_000L), mapping.frame(18).inputs.map { it.sourceTimeUs })
        assertEquals(project.sequence.clips[0].sourceId, project.sequence.clips[2].sourceId)
        val explicit = project.copy(sequence = sequence(project, canvas = CanvasVisual()))
        validatePlatformDissolveProfile(explicit, proofs)
    }

    @Test fun rejectsMissingExtraUnusedOrReorderedSourceProofs() {
        val (project, proofs) = fixture()
        for (invalid in listOf(proofs.take(1), proofs.reversed(), proofs + proofs.first())) {
            assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(project, invalid) }
        }
        val unused = project.copy(sequence = EditSequence(project.sequence.id, project.sources,
            listOf(project.sequence.clips[0])))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(unused, proofs) }
        val other = project.sources[0].copy(uri = "content://fixture/changed")
        val changed = project.copy(sequence = EditSequence(project.sequence.id,
            listOf(other, project.sources[1]), project.sequence.clips))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(changed, proofs) }
    }

    @Test fun rejectsSourceAudioAndNon720pOrRotatedInputBeforeNativeWork() {
        val (project, proofs) = fixture()
        for (bad in listOf(
            proof(project.sources[0], channels = 1),
            proof(project.sources[0], channels = 2),
            proof(project.sources[0], width = 640, height = 360),
            proof(project.sources[0], rotation = 90),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                validatePlatformDissolveProfile(project, listOf(bad, proofs[1]))
            }
        }
    }

    @Test fun rejectsCanvasVisualAudioAndSpeedStateRatherThanOmittingIt() {
        val (project, proofs) = fixture()
        for (canvas in listOf(CanvasVisual(CanvasAspect.SQUARE), CanvasVisual(rgb = 0x123456))) {
            val changed = project.copy(sequence = sequence(project, canvas = canvas))
            assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(changed, proofs) }
        }
        for (clip in listOf(
            project.sequence.clips[0].copy(visual = ClipVisual(exposureEv = .5)),
            project.sequence.clips[0].copy(audio = ClipAudio(muted = true)),
            project.sequence.clips[0].copy(audio = ClipAudio(gainMilliDb = -1000)),
        )) {
            val changed = project.copy(sequence = sequence(project,
                clips = listOf(clip) + project.sequence.clips.drop(1), canvas = CanvasVisual()))
            assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(changed, proofs) }
        }
        val fast = project.sequence.clips[0].copy(speed = ClipSpeed.DOUBLE)
        val retimed = project.copy(sequence = sequence(project, clips = listOf(fast) +
            project.sequence.clips.drop(1).map { it.copy(projectStartUs = it.projectStartUs - 300_000) }))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(retimed, proofs) }
    }

    @Test fun rejectsTitlesCaptionsMusicAndEvenHiddenTransparentGraphics() {
        val (project, proofs) = fixture()
        val title = project.copy(sequence = sequence(project, canvas = CanvasVisual(),
            title = StaticTitle(id(), "Manual", 0, 100_000)))
        val captions = project.copy(sequence = sequence(project, canvas = CanvasVisual(),
            captions = CaptionTrack(id(), listOf(CaptionCue(id(), "Manual", 0, 100_000)))))
        val asset = GraphicAsset(id(), "content://fixture/graphic", "graphic.png", 1, 1, 100, "a".repeat(64))
        val graphics = project.copy(sequence = sequence(project, assets = listOf(asset),
            overlays = listOf(GraphicOverlay(id(), asset.id, 0, 100_000, opacity = 0.0, visible = false))))
        val musicSource = ProjectSource(id(), "content://fixture/music", "music.m4a", 1_000_000)
        val music = project.copy(sequence = EditSequence(project.sequence.id, project.sources + musicSource,
            project.sequence.clips, musicTrack = MusicTrack(id(), musicSource.id, 0, 100_000, 0)))
        for (changed in listOf(title, captions, graphics, music)) {
            assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(changed, proofs) }
        }
    }

    @Test fun rejectsBackwardReuseWithoutSeekingRestartingOrClampingTheSource() {
        val (project, proofs) = fixture()
        val clips = project.sequence.clips.dropLast(1) +
            project.sequence.clips.last().copy(sourceStartUs = 100_000, sourceEndUs = 500_000)
        val changed = project.copy(sequence = sequence(project, clips = clips))
        validatePlatformDissolveProfile(changed, proofs)
        assertThrows(IllegalArgumentException::class.java) {
            validatePlatformDissolveSourceOrder(mapping(changed, proofs))
        }
        assertEquals(100_000L, changed.sequence.clips.last().sourceStartUs)
    }

    @Test fun versionedFingerprintBindsBothIndependentPlans() {
        val base = "a".repeat(64)
        val mapping = "b".repeat(64)
        val fingerprint = platformDissolveFingerprint(base, mapping)
        assertEquals(64, fingerprint.length)
        assertEquals(fingerprint, platformDissolveFingerprint(base, mapping))
        assertNotEquals(fingerprint, platformDissolveFingerprint("c".repeat(64), mapping))
        assertNotEquals(fingerprint, platformDissolveFingerprint(base, "d".repeat(64)))
        assertNotEquals(base, fingerprint)
        assertTrue(PlatformDissolvePlan.PROFILE.contains("silent"))
        assertTrue(PlatformDissolvePlan.PROFILE.contains("linear-bt709"))
    }

    @Test fun resourceLedgerRequiresAcknowledgedReleaseAndNeverRestartsASource() {
        val ledger = PlatformDissolveResources()
        ledger.decoderCreated("A")
        ledger.decoderCreated("B")
        ledger.encoderCreated()
        assertEquals(2, ledger.snapshot().activeDecoders)
        assertEquals(2, ledger.snapshot().peakDecoders)
        assertEquals(1, ledger.snapshot().activeEncoders)
        assertFalse(ledger.snapshot().allResourcesReleased)
        assertThrows(IllegalStateException::class.java) { ledger.decoderCreated("C") }
        assertThrows(IllegalStateException::class.java) { ledger.finish() }
        ledger.decoderReleased()
        assertThrows(IllegalStateException::class.java) { ledger.decoderCreated("A") }
        ledger.decoderReleased()
        ledger.encoderReleased()
        ledger.finish()
        val closed = ledger.snapshot()
        assertEquals(0, closed.activeDecoders)
        assertEquals(0, closed.activeEncoders)
        assertEquals(2, closed.peakDecoders)
        assertEquals(1, closed.peakEncoders)
        assertEquals(mapOf("A" to 1, "B" to 1), closed.decoderInitializations)
        assertTrue(closed.allResourcesReleased)
        assertThrows(UnsupportedOperationException::class.java) {
            (closed.decoderInitializations as MutableMap)["C"] = 1
        }
    }

    @Test fun explicitHardCutPolicyAdmitsMatchedMonoStereoButNeverWidensTheSilentProfile() {
        val (project, silent) = fixture()
        for (channels in 1..2) {
            val audio = project.sources.map { proof(it, channels = channels) }
            validatePlatformDissolveProfile(project, audio, allowHardCutAudio = true)
            assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveProfile(project, audio) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePlatformDissolveProfile(project, silent, allowHardCutAudio = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePlatformDissolveProfile(project, listOf(proof(project.sources[0], channels = 1),
                proof(project.sources[1], channels = 2)), allowHardCutAudio = true)
        }
    }

    @Test fun sharedUnityMixerHashesExactlyTheBaselineAudioRangesWithoutVisualHandles() {
        val (project, _) = fixture()
        for (channels in 1..2) {
            val sources = project.sources.map { proof(it, channels = channels) }
            val decoded = project.sources.mapIndexed { source, item ->
                item.id to DecodedSequencePcm(channels, ShortArray(192_000 * channels) {
                    ((it / channels + source * 1000 + it % channels * 300) % 20_000 - 10_000).toShort()
                })
            }.toMap()
            val expected = ByteBuffer.allocate(81_600 * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            for ((sourceId, range) in listOf(
                project.sources[0].id to (4_800 until 33_600),
                project.sources[1].id to (9_600 until 43_200),
                project.sources[0].id to (52_800 until 72_000),
            )) for (frame in range) for (channel in 0 until channels) {
                expected.putShort(decoded.getValue(sourceId).samples[frame * channels + channel])
            }
            val mixed = SequencePcmMix.mix(project, sources, decoded)
            assertEquals(81_600L, mixed.analysis.frameCount)
            assertEquals(channels, mixed.analysis.outputChannels)
            assertFalse(mixed.analysis.hasClipping)
            assertEquals(renderHash(expected.array()), mixed.analysis.pcmSha256)
            assertEquals(listOf(700_000L, 200_000L), mapping(project, sources).frame(18).inputs.map { it.sourceTimeUs })
            decoded.values.forEach { it.close() }
        }
    }

    @Test fun hardCutProofAndPlanFingerprintBindPcmSourceFormatAndClockPolicy() {
        val analysis = AudioMixAnalysis(48_000, 1, 81_600,
            listOf(AudioChannelPeak(0, .5, 0, 0, null)), "a".repeat(64))
        fun nativeProof(hash: String) = SequenceAudioRenderProof("b".repeat(64),
            listOf("c".repeat(64) + ":" + "d".repeat(64)),
            analysis.copy(pcmSha256 = hash), "e".repeat(64), listOf("native"),
            sdkInt = 36, buildFingerprint = "host-fixture")
        val baseline = "f".repeat(64)
        val mapping = "1".repeat(64)
        val proof = PlatformDissolveAudioProof(baseline, mapping, nativeProof("a".repeat(64)))
        val changed = PlatformDissolveAudioProof(baseline, mapping, nativeProof("2".repeat(64)))
        assertEquals(1, proof.outputChannels)
        assertEquals(81_600L, proof.frameCount)
        assertEquals("a".repeat(64), proof.pcmSha256)
        assertNotEquals(proof.fingerprint, changed.fingerprint)
        assertNotEquals(platformDissolveFingerprint(baseline, mapping),
            platformDissolveFingerprint(baseline, mapping, proof.fingerprint))
        assertNotEquals(platformDissolveFingerprint(baseline, mapping, proof.fingerprint),
            platformDissolveFingerprint(baseline, mapping, changed.fingerprint))
        assertTrue(proof.profile.contains("baseline-hard-cut"))
    }

    @Test fun codecBudgetStagesKeepVideoMetricsSeparateAndExcludeConcurrentAudioCodecs() {
        val ledger = PlatformDissolveResources()
        ledger.audioExtractorCreated()
        ledger.audioDecoderCreated("A")
        assertThrows(IllegalStateException::class.java) { ledger.decoderCreated("A") }
        assertThrows(IllegalStateException::class.java) { ledger.audioEncoderCreated() }
        ledger.audioDecoderReleased()
        ledger.audioExtractorReleased()
        ledger.audioDecoderCreated("B")
        ledger.audioDecoderReleased()
        ledger.decoderCreated("A")
        ledger.decoderCreated("B")
        ledger.encoderCreated()
        assertThrows(IllegalStateException::class.java) { ledger.audioEncoderCreated() }
        ledger.decoderReleased()
        ledger.decoderReleased()
        ledger.encoderReleased()
        ledger.audioEncoderCreated()
        ledger.audioEncoderReleased()
        ledger.finish()
        val snapshot = ledger.snapshot()
        assertEquals(2, snapshot.peakDecoders)
        assertEquals(1, snapshot.peakEncoders)
        assertEquals(1, snapshot.peakAudioDecoders)
        assertEquals(1, snapshot.peakAudioEncoders)
        assertEquals(2, snapshot.peakTotalDecoders)
        assertEquals(1, snapshot.peakTotalEncoders)
        assertEquals(mapOf("A" to 1, "B" to 1), snapshot.decoderInitializations)
        assertEquals(mapOf("A" to 1, "B" to 1), snapshot.audioDecoderInitializations)
        assertTrue(snapshot.allResourcesReleased)
    }

    @Test fun declaredPrimingNormalizationRetainsRealTailAndLeavesOwnedPaddingOutsideTheProject() {
        val durationUs = 1_700_000L
        val realFrames = 81_600L
        val primingFrames = 2048
        val rawPts = (0 until 84).map { it * 1024_000_000L / 48_000 }
        val muxPts = rawPts.map { platformDissolveAacMuxTimeUs(it, primingFrames, 48_000) }
        assertEquals(-42_666L, muxPts.first())
        assertEquals(1_685_334L, platformDissolveAacMuxTimeUs(1_728_000, primingFrames, 48_000))
        assertEquals(1_728_000L, platformDissolveAacMuxTimeUs(1_770_666, primingFrames, 48_000))
        assertTrue(muxPts.zipWithNext().all { (a, b) -> b > a })
        assertTrue(muxPts.all { it >= -64_000 && it < durationUs + 64_000 })
        val retained = muxPts.count { it < durationUs }
        assertEquals(82, retained)
        assertTrue(retained * 1024L - primingFrames >= realFrames)
        assertEquals(320L, retained * 1024L - primingFrames - realFrames)
        assertTrue(rawPts.count { it < durationUs } * 1024L - primingFrames < realFrames)
        assertEquals(2, muxPts.count { it >= durationUs })
    }

    @Test fun primingNormalizationRejectsMissingOrUnqualifiedClockReceiptsWithoutFallback() {
        assertThrows(IllegalArgumentException::class.java) { platformDissolveAacMuxTimeUs(0, 0, 48_000) }
        assertThrows(IllegalArgumentException::class.java) { platformDissolveAacMuxTimeUs(0, 3073, 48_000) }
        assertThrows(IllegalArgumentException::class.java) { platformDissolveAacMuxTimeUs(0, 2048, 44_100) }
        assertThrows(ArithmeticException::class.java) { platformDissolveAacMuxTimeUs(Long.MIN_VALUE, 2048, 48_000) }
    }

    @Test fun editingProfileAdmitsExistingVisualTextGraphicAndSourceMusicStateWithoutGraphRewriting() {
        val (original, _) = fixture()
        val musicSource = ProjectSource(id(), "content://fixture/music", "music.m4a", 4_000_000)
        val music = SequenceMusicSourceSnapshot(musicSource.id, musicSource.uri, musicSource.durationUs, 1024,
            "c".repeat(64), "d".repeat(64), 2, 48_000)
        val assets = (0 until 3).map {
            GraphicAsset(id(), "content://fixture/graphic-$it", "$it.png", 1, 1, 100, "e".repeat(64))
        }
        val clips = original.sequence.clips.mapIndexed { index, clip ->
            clip.copy(visual = ClipVisual(rotationDegrees = 90, scale = .8, exposureEv = .5,
                contrast = 1.1, saturation = .8), audio = when (index) {
                0 -> ClipAudio(gainMilliDb = -6000)
                1 -> ClipAudio(muted = true)
                else -> ClipAudio(gainMilliDb = -12_000)
            })
        }
        val project = original.copy(sequence = EditSequence(original.sequence.id,
            original.sources + musicSource, clips, CanvasVisual(rgb = 0x123456),
            StaticTitle(id(), "Manual title", 0, 1_700_000),
            MusicTrack(id(), musicSource.id, 200_000, 1_550_000, 150_000,
                gainMilliDb = -18_000, fadeInUs = 100_000, fadeOutUs = 100_000),
            assets, assets.mapIndexed { index, asset ->
                GraphicOverlay(id(), asset.id, 0, 1_700_000, opacity = if (index == 2) 0.0 else .5,
                    visible = index != 1)
            }, CaptionTrack(id(), listOf(CaptionCue(id(), "Manual caption", 0, 1_700_000)))))
        val proofs = original.sources.map { proof(it, channels = 1) }
        validatePlatformDissolveEditingProfile(project, proofs, music)
        assertEquals(2, SequencePcmMix.outputChannels(project, proofs))
        assertEquals(3, project.sequence.graphicAssets.size)
        assertEquals(0.0, project.sequence.graphicOverlays[2].opacity, 0.0)
        assertEquals(-6000, project.sequence.clips[0].audio.gainMilliDb)
        assertTrue(project.sequence.clips[1].audio.muted)
        assertEquals(-12_000, project.sequence.clips[2].audio.gainMilliDb)
        assertThrows(IllegalArgumentException::class.java) {
            validatePlatformDissolveProfile(project, proofs, allowHardCutAudio = true)
        }
        assertEquals(ClipAudio(), original.sequence.clips[0].audio)
        assertEquals(ClipVisual(), original.sequence.clips[0].visual)
        assertNull(original.sequence.musicTrack)
    }

    @Test fun editingProfileKeepsUprightLandscapeNormalAndCompleteMusicProofGates() {
        val (project, proofs) = fixture()
        val portrait = project.copy(sequence = sequence(project, canvas = CanvasVisual(CanvasAspect.PORTRAIT)))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveEditingProfile(portrait, proofs) }
        assertThrows(IllegalArgumentException::class.java) {
            validatePlatformDissolveEditingProfile(project, listOf(proof(project.sources[0], rotation = 90), proofs[1]))
        }
        val musicSource = ProjectSource(id(), "content://fixture/music", "music.m4a", 4_000_000)
        val music = project.copy(sequence = EditSequence(project.sequence.id, project.sources + musicSource,
            project.sequence.clips, musicTrack = MusicTrack(id(), musicSource.id, 0, 100_000, 0)))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveEditingProfile(music, proofs) }
        val fast = project.sequence.clips[0].copy(speed = ClipSpeed.DOUBLE)
        val retimed = project.copy(sequence = sequence(project, clips = listOf(fast) +
            project.sequence.clips.drop(1).map { it.copy(projectStartUs = it.projectStartUs - 300_000) }))
        assertThrows(IllegalArgumentException::class.java) { validatePlatformDissolveEditingProfile(retimed, proofs) }
        val tooMany = (0 until 4).map {
            GraphicAsset(id(), "content://fixture/$it", "$it.png", 1, 1, 100, "a".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            sequence(project, assets = tooMany, overlays = tooMany.map { GraphicOverlay(id(), it.id, 0, 100_000) })
        }
    }

    @Test fun silentVideoWithMusicUsesExistingStereoMusicClockAndNeverRequiresSourceAudio() {
        val (original, proofs) = fixture()
        val source = ProjectSource(id(), "content://fixture/music", "music.m4a", 4_000_000)
        val music = SequenceMusicSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "c".repeat(64), "d".repeat(64), 1, 48_000)
        val project = original.copy(sequence = EditSequence(original.sequence.id, original.sources + source,
            original.sequence.clips, musicTrack = MusicTrack(id(), source.id, 200_000, 1_550_000, 150_000,
                gainMilliDb = -18_000, fadeInUs = 100_000, fadeOutUs = 100_000)))
        validatePlatformDissolveEditingProfile(project, proofs, music)
        val pcm = DecodedSequencePcm(1, ShortArray(192_000) { 10_000 })
        var frames = 0L
        var nonzero = false
        val mixed = SequencePcmMix.mix(project, proofs, mapOf(source.id to pcm)) { block ->
            val samples = block.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            while (samples.hasRemaining()) {
                val left = samples.short
                val right = samples.short
                assertEquals(left, right)
                if (frames < 7200 || frames >= 72_000) assertEquals(0.toShort(), left)
                if (left != 0.toShort()) nonzero = true
                frames++
            }
        }
        assertEquals(81_600L, mixed.analysis.frameCount)
        assertEquals(2, mixed.analysis.outputChannels)
        assertFalse(mixed.analysis.hasClipping)
        assertTrue(nonzero)
        assertNotNull(mixed.analysis.pcmSha256)
        pcm.close()
    }

    @Test fun explicitlyMutedEditingGraphRetainsZeroAudioRatherThanInventingAnAacTrack() {
        val (original, _) = fixture()
        val project = original.copy(sequence = sequence(original,
            clips = original.sequence.clips.map { it.copy(audio = ClipAudio(muted = true)) }))
        val proofs = project.sources.map { proof(it, channels = 1) }
        validatePlatformDissolveEditingProfile(project, proofs)
        val mixed = SequencePcmMix.mix(project, proofs, emptyMap())
        assertEquals(0, mixed.analysis.outputChannels)
        assertEquals(81_600L, mixed.analysis.frameCount)
        assertNull(mixed.analysis.pcmSha256)
        assertTrue(project.sequence.clips.all { it.audio.muted })
    }

    @Test fun editingProfileFingerprintCannotAliasEitherEarlierProfile() {
        val baseline = "a".repeat(64)
        val mapping = "b".repeat(64)
        val audio = "c".repeat(64)
        val editing = platformDissolveFingerprint(baseline, mapping, audio, editingGraph = true)
        assertNotEquals(platformDissolveFingerprint(baseline, mapping, audio), editing)
        assertNotEquals(platformDissolveFingerprint(baseline, mapping), editing)
        assertNotEquals(editing, platformDissolveFingerprint(baseline, mapping, editingGraph = true))
        assertTrue(PlatformDissolvePlan.EDITING_GRAPH_PROFILE.contains("v3"))
    }

    private fun fixture(): Pair<EditProject, List<SequenceSourceSnapshot>> {
        val a = ProjectSource(id(), "content://fixture/a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(), "content://fixture/b", "b.mp4", 4_000_000)
        return EditProject(id(), "Native dissolve", EditSequence(id(), listOf(a, b), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000),
        )), 1, 1) to listOf(proof(a), proof(b))
    }

    private fun sequence(
        project: EditProject,
        clips: List<SequenceClip> = project.sequence.clips,
        canvas: CanvasVisual? = null,
        title: StaticTitle? = null,
        captions: CaptionTrack? = null,
        assets: List<GraphicAsset> = emptyList(),
        overlays: List<GraphicOverlay> = emptyList(),
    ) = EditSequence(project.sequence.id, project.sources, clips, canvas, title,
        graphicAssets = assets, graphicOverlays = overlays, captionTrack = captions)

    private fun mapping(project: EditProject, proofs: List<SequenceSourceSnapshot>) =
        CrossDissolveMapping(project, proofs, project.sequence.clips[0].id, project.sequence.clips[1].id)

    private fun proof(
        source: ProjectSource, channels: Int = 0, width: Int = 1280, height: Int = 720, rotation: Int = 0,
    ) = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64),
        width, height, rotation, (0 until 120).map(::renderFrameTimeUs), channels, if (channels == 0) 0 else 48_000)

    private fun id(): String = UUID.randomUUID().toString()
}
