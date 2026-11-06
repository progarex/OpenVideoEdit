package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class FourAudioModelTest {
    @Test fun oldDefaultsAndSecondOnlySlotNeverPromoteMusic() {
        val base = project()
        val source = source("second")
        val track = track(source)
        val secondOnly = base.withAudio(AudioChange(secondMusic = MusicEdit.Put(source, track)))
        assertNull(base.sequence.secondMusicTrack)
        assertNull(secondOnly.sequence.musicTrack)
        assertEquals(listOf(track), secondOnly.sequence.musicTracks)
        assertEquals(listOf(base.sources.single()), secondOnly.videoSources)
        assertTrue(secondOnly.supportsSingleClipWorkflow)
        assertTrue(secondOnly.requiresRenderedExport)
        assertEquals(secondOnly, secondOnly.withAudio(AudioChange(music = MusicEdit.Remove)))
        assertEquals(base, secondOnly.withAudio(AudioChange(secondMusic = MusicEdit.Remove)))
    }

    @Test fun audioChangeOwnsImmutableValuesAndEqualityIncludesEveryLane() {
        val clips = mutableMapOf(id() to ClipAudio(true, -2000))
        val change = AudioChange(clips, overlayAudio = ClipAudio(false, -3000), secondMusic = MusicEdit.Remove)
        clips.clear()
        assertEquals(1, change.clips.size)
        assertThrows(UnsupportedOperationException::class.java) { (change.clips as MutableMap).clear() }
        assertEquals(change, AudioChange(change.clips, overlayAudio = change.overlayAudio, secondMusic = MusicEdit.Remove))
        assertNotEquals(change, AudioChange(change.clips, secondMusic = MusicEdit.Remove))
        assertNotEquals(change, AudioChange(change.clips, overlayAudio = change.overlayAudio))
    }

    @Test fun piPAudioReceiptReportsActualMuteAndExactMilliDbGainWithoutAlwaysMutedClaim() {
        assertEquals("PiP source sound is muted; retained gain 0 dB.", videoOverlayAudioReceipt(ClipAudio(muted = true)))
        assertEquals("PiP source sound is muted; retained gain -3.125 dB.", videoOverlayAudioReceipt(ClipAudio(true, -3125)))
        assertEquals("PiP source sound is enabled at -3.125 dB.", videoOverlayAudioReceipt(ClipAudio(false, -3125)))
        assertEquals("PiP source sound is enabled at 12 dB.", videoOverlayAudioReceipt(ClipAudio(false, 12_000)))
    }

    @Test fun fourAudioChangePreservesEveryVideoClockAndGeometryField() {
        val before = pip(project())
        val first = source("first")
        val second = source("second")
        val clip = before.sequence.clips.single()
        val after = before.withAudio(AudioChange(mapOf(clip.id to ClipAudio(true, -6000)),
            MusicEdit.Put(first, track(first)), ClipAudio(false, -4000), MusicEdit.Put(second, track(second))))
        assertEquals(before.sequence.videoOverlay!!.copy(audio = ClipAudio(false, -4000)), after.sequence.videoOverlay)
        assertEquals(clip.copy(audio = ClipAudio(true, -6000)), after.sequence.clips.single())
        assertEquals(before.outputDurationUs, after.outputDurationUs)
        assertEquals(before.sequence.canvas, after.sequence.canvas)
        assertEquals(2, after.sequence.musicTracks.size)
        assertTrue(validateAudioReplacement(before, after))
        assertEquals(after, after.withAudio(AudioChange()))
        assertEquals(ClipAudio(muted = true), before.sequence.videoOverlay!!.audio)
        assertThrows(IllegalArgumentException::class.java) { project().withAudio(AudioChange(overlayAudio = ClipAudio())) }
    }

    @Test fun removingOneSlotRetainsOtherAndOnlyPrunesItsUnreferencedCatalogEntry() {
        val base = pip(project())
        val first = source("first")
        val second = source("second")
        val firstTrack = track(first)
        val secondTrack = track(second)
        val both = base.withAudio(AudioChange(music = MusicEdit.Put(first, firstTrack),
            secondMusic = MusicEdit.Put(second, secondTrack)))
        val remaining = both.withAudio(AudioChange(music = MusicEdit.Remove))
        assertNull(remaining.sequence.musicTrack)
        assertEquals(secondTrack, remaining.sequence.secondMusicTrack)
        assertEquals(base.sources + second, remaining.sources)
        assertEquals(both.sequence.videoOverlay, remaining.sequence.videoOverlay)
        val primary = both.withAudio(AudioChange(secondMusic = MusicEdit.Remove))
        assertEquals(firstTrack, primary.sequence.musicTrack)
        assertNull(primary.sequence.secondMusicTrack)
        assertEquals(base.sources + first, primary.sources)
    }

    @Test fun sharedMusicIdentityOwnsOneGrantUntilBothSlotsReleaseIt() {
        val base = project()
        val source = source("shared")
        val first = track(source)
        val second = track(source).copy(projectStartUs = 200_000)
        val both = base.withAudio(AudioChange(music = MusicEdit.Put(source, first),
            secondMusic = MusicEdit.Put(source, second)))
        assertEquals(2, both.sources.size)
        val retained = both.withAudio(AudioChange(music = MusicEdit.Remove))
        assertEquals(source, retained.sources.last())
        assertEquals(second, retained.sequence.secondMusicTrack)
        assertEquals(base, retained.withAudio(AudioChange(secondMusic = MusicEdit.Remove)))
        assertThrows(IllegalArgumentException::class.java) {
            both.withAudio(AudioChange(music = MusicEdit.Put(source.copy(uri = "content://changed"), first)))
        }
    }

    @Test fun musicCannotOverwriteVideoOrUnrelatedCatalogOrInventSameUriIdentity() {
        val base = pip(project())
        for (video in base.sources) {
            assertThrows(IllegalArgumentException::class.java) {
                base.withAudio(AudioChange(secondMusic = MusicEdit.Put(video, track(video))))
            }
        }
        val unrelated = source("unused")
        val s = base.sequence
        val catalog = base.copy(sequence = EditSequence(s.id, s.sources + unrelated, s.clips, s.canvas, videoOverlay = s.videoOverlay))
        assertThrows(IllegalArgumentException::class.java) {
            catalog.withAudio(AudioChange(secondMusic = MusicEdit.Put(unrelated, track(unrelated))))
        }
        val music = source("music")
        val current = base.withAudio(AudioChange(music = MusicEdit.Put(music, track(music))))
        val alias = music.copy(id = id())
        assertThrows(IllegalArgumentException::class.java) {
            current.withAudio(AudioChange(secondMusic = MusicEdit.Put(alias, track(alias))))
        }
        val otherAlias = music.copy(id = id())
        assertThrows(IllegalArgumentException::class.java) {
            base.withAudio(AudioChange(music = MusicEdit.Put(music, track(music)),
                secondMusic = MusicEdit.Put(otherAlias, track(otherAlias))))
        }
    }

    @Test fun receiptUndoRedoAndHistoryKeepBothSlotSourcesAndPiPAudio() {
        val initial = ProjectEditState(pip(project()))
        val music = source("second")
        val change = AudioChange(overlayAudio = ClipAudio(false, -2500),
            secondMusic = MusicEdit.Put(music, track(music)))
        val action = EditAction.SetAudio(change)
        val saved = EditCommands.apply(initial, 0, "audio", action)
        assertSame(saved, EditCommands.apply(saved, 0, "audio", action))
        assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(saved, 0, "audio", EditAction.SetAudio(AudioChange(secondMusic = change.secondMusic)))
        }
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(initial.project, undo.project)
        assertTrue(undo.referencedMedia.any { it.uri == music.uri })
        val redo = EditCommands.apply(undo, 2, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        val removed = EditCommands.apply(redo, 3, "remove", EditAction.SetAudio(AudioChange(secondMusic = MusicEdit.Remove)))
        assertNull(removed.project.sequence.secondMusicTrack)
        assertEquals(change.overlayAudio, removed.project.sequence.videoOverlay!!.audio)
        assertTrue(removed.referencedMedia.any { it.uri == music.uri })
    }

    @Test fun audioHistoryCannotChangePiPGeometryTimingSourceOrDropUnrelatedNodes() {
        val before = pip(project())
        val after = before.withAudio(AudioChange(overlayAudio = ClipAudio(false, -1000)))
        val s = after.sequence
        val overlay = requireNotNull(s.videoOverlay)
        for (node in listOf(overlay.copy(centerX = .65),
            overlay.copy(sourceStartUs = 100_000), overlay.copy(projectStartUs = 100_000))) {
            val forged = after.copy(sequence = EditSequence(s.id, s.sources, s.clips, s.canvas, videoOverlay = node))
            assertThrows(IllegalArgumentException::class.java) { validateAudioReplacement(before, forged) }
        }
        val forged = after.copy(sequence = EditSequence(s.id, s.sources, s.clips, s.canvas))
        assertThrows(IllegalArgumentException::class.java) { validateAudioReplacement(before, forged) }
        val extra = source("unrelated")
        val unrelated = after.copy(sequence = EditSequence(s.id, s.sources + extra, s.clips, s.canvas, videoOverlay = s.videoOverlay))
        assertThrows(IllegalArgumentException::class.java) { validateAudioReplacement(before, unrelated) }
    }

    @Test fun graphHelpersRetainSecondSlotAndPiPSoundDuringVisualAndTimingEdits() {
        val source = source("second")
        val before = pip(project()).withAudio(AudioChange(overlayAudio = ClipAudio(false, -1000),
            secondMusic = MusicEdit.Put(source, track(source))))
        val s = before.sequence
        val clip = s.clips.single()
        listOf(
            before.withVisuals(VisualChange(clips = mapOf(clip.id to clip.visual.copy(exposureEv = .5)))),
            before.withTitle(TitleChange(StaticTitle(id(), "User title", 0, 100_000))),
            before.withCaptions(CaptionChange(CaptionTrack(id(), listOf(CaptionCue(id(), "User caption", 0, 100_000))))),
            before.withGraphics(GraphicChange(emptyList(), emptyList())),
            trimClipProject(before, clip.id, 0, 1_900_000),
            before.withVideoOverlay(VideoOverlayChange(s.videoOverlay!!.copy(centerX = .65))),
        ).forEach {
            assertEquals(s.secondMusicTrack, it.sequence.secondMusicTrack)
            assertEquals(s.videoOverlay!!.audio, it.sequence.videoOverlay!!.audio)
        }
        val noPip = before.withVideoOverlay(VideoOverlayChange(null))
        assertEquals(s.secondMusicTrack, noPip.withTrim(0, 1_900_000).sequence.secondMusicTrack)
        assertEquals(s.secondMusicTrack, noPip.withSource("content://new", "new.mp4", 2_000_000).sequence.secondMusicTrack)
        assertEquals(s.secondMusicTrack, duplicateProject(noPip, clip.id, id()).sequence.secondMusicTrack)
    }

    @Test fun invalidSecondRangeOrSlotIdentityNeverSilentlyClampsOrAliases() {
        val base = project()
        val source = source("second")
        val second = track(source).copy(sourceEndUs = 1_900_000)
        val current = base.withAudio(AudioChange(secondMusic = MusicEdit.Put(source, second)))
        assertThrows(IllegalArgumentException::class.java) { current.withTrim(0, 1_000_000) }
        assertThrows(IllegalArgumentException::class.java) {
            current.withAudio(AudioChange(secondMusic = MusicEdit.Put(source, second.copy(id = id()))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            base.withAudio(AudioChange(music = MusicEdit.Put(source, second),
                secondMusic = MusicEdit.Put(source, second)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            base.withAudio(AudioChange(clips = mapOf(id() to ClipAudio(true))))
        }
    }

    private fun project() = EditProject.singleSource(id(), "Four audio", "content://four/base", "base.mp4", 2_000_000,
        createdAtEpochMillis = 1, updatedAtEpochMillis = 1).withVisuals(VisualChange(CanvasVisual()))
    private fun pip(project: EditProject): EditProject {
        val source = source("pip")
        return project.withVideoOverlay(VideoOverlayChange(VideoOverlay(id(), source.id, 0, 1_000_000, 200_000), source))
    }
    private fun source(name: String) = ProjectSource(id(), "content://four/$name", "$name.m4a", 2_000_000)
    private fun track(source: ProjectSource) = MusicTrack(id(), source.id, 0, 500_000, 0, -3000, 100_000, 100_000)
    private fun id() = UUID.randomUUID().toString()
}
