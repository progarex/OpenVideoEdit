package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class FourAudioUiDraftTest {
    @Test fun secondLaneEditsAndRemovalKeepPrimaryAndPipSoundWithoutPromotion() {
        val project = project()
        val token = EditorWidgetToken(project.id, 9, project.sequence.clips.single().id)
        val raw = EditorAudioDraft.from(token, project, 1)
        assertEquals(1, raw.musicSlot)
        assertEquals(project.sequence.secondMusicTrack!!.id, raw.trackId)
        val edited = raw.copy(numbers = raw.numbers + mapOf(
            AudioNumber.START to "100000", AudioNumber.END to "1300000",
            AudioNumber.PLACEMENT to "200000", AudioNumber.MUSIC_GAIN to "-18",
            AudioNumber.FADE_IN to "100000", AudioNumber.FADE_OUT to "100000"))
        val change = edited.change(musicOnly = true)
        assertEquals(MusicEdit.Keep, change.music)
        assertNull(change.overlayAudio)
        assertTrue(change.clips.isEmpty())
        val saved = project.withAudio(change)
        assertEquals(project.sequence.musicTrack, saved.sequence.musicTrack)
        assertEquals(project.sequence.videoOverlay, saved.sequence.videoOverlay)
        assertEquals(project.sequence.clips, saved.sequence.clips)
        assertEquals(-18_000, saved.sequence.secondMusicTrack!!.gainMilliDb)
        assertEquals(200_000L, saved.sequence.secondMusicTrack!!.projectStartUs)
        val removed = saved.withAudio(edited.copy(removeMusic = true).change(true))
        assertNull(removed.sequence.secondMusicTrack)
        assertEquals(project.sequence.musicTrack, removed.sequence.musicTrack)
        val withoutPrimary = project.withAudio(AudioChange(music = MusicEdit.Remove))
        assertNull(withoutPrimary.sequence.musicTrack)
        assertEquals(project.sequence.secondMusicTrack, withoutPrimary.sequence.secondMusicTrack)
    }

    @Test fun emptySecondLaneAddKeepsItsStableIdentityAndUnselectedContent() {
        val project = project().withAudio(AudioChange(secondMusic = MusicEdit.Remove))
        val token = EditorWidgetToken(project.id, 4, project.sequence.clips.single().id, 3)
        val source = ProjectSource(id(), "content://four-audio/new", "second.m4a", 1_500_000)
        val track = id()
        val raw = EditorAudioDraft.from(token, project, 1).withMusic(source, track, project.outputDurationUs)
        val changed = raw.change(true)
        assertEquals(MusicEdit.Keep, changed.music)
        assertEquals(track, (changed.secondMusic as MusicEdit.Put).track.id)
        assertEquals(token, raw.token)
        assertEquals(1, raw.musicSlot)
        assertNull(project.sequence.secondMusicTrack)
        assertEquals(project.sequence.musicTrack, project.withAudio(changed).sequence.musicTrack)
        assertFalse(raw.sameContent(raw.copy(musicSlot = 0)))
        assertThrows(IllegalArgumentException::class.java) { raw.copy(musicSlot = 2) }
    }

    @Test fun secondLaneRetryBindsSlotTrackRevisionAndOperation() {
        val project = project()
        val raw = EditorAudioDraft.from(EditorWidgetToken(project.id, 7, project.sequence.clips.single().id), project, 1)
        val proposal = SequenceMusicDraft(raw, id(), submitted = true)
        fun receipt(change: AudioChange = proposal.change(), revision: Long = 7, operation: String = proposal.operationId) =
            AudioReview(project.id, revision, operation, change, project, null, null, emptyList(),
                true, false, false, "Saved", true)
        assertTrue(proposal.matches(receipt()))
        assertFalse(proposal.matches(receipt(raw.copy(musicSlot = 0).change(true))))
        assertFalse(proposal.matches(receipt(revision = 8)))
        assertFalse(proposal.matches(receipt(operation = id())))
        val invalid = raw.copy(numbers = raw.numbers + (AudioNumber.MUSIC_GAIN to "-"))
        assertEquals("-", invalid.numbers[AudioNumber.MUSIC_GAIN])
        assertTrue(runCatching { invalid.change(true) }.isFailure)
    }

    @Test fun pipSoundSurvivesGeometryRangeVisibilityAndSourceDraftCopies() {
        val project = project()
        val overlay = project.sequence.videoOverlay!!
        val draft = VideoOverlayDraft(project.id, 3, id(), overlay.id, overlay.sourceId,
            sourceStartUs = overlay.sourceStartUs, sourceEndUs = overlay.sourceEndUs,
            audio = overlay.audio)
        val token = EditorWidgetToken(project.id, 3, overlay.id)
        val edited = draft.withRange(TrimRangeCandidate(token, 100_000, 1_300_000, TrimEndpoint.END))
            .copy(projectStartUs = 200_000, centerX = .5, centerY = .5, sizeFraction = .25,
                visible = false, sourceId = id())
        assertEquals(ClipAudio(false, -12_000), edited.change(null).overlay!!.audio)
        assertEquals("-12", edited.rawAudioGainText)
        assertEquals(overlay.audio, draft.audio)
        assertEquals(ClipAudio(muted = true),
            VideoOverlayDraft(project.id, 0, id(), id(), id(), sourceEndUs = 1_000_000).change(null).overlay!!.audio)
        val invalid = edited.copy(rawAudioGainText = "-")
        assertEquals("-", invalid.rawAudioGainText)
        assertTrue(runCatching { invalid.change(null) }.isFailure)
    }

    private fun project(): EditProject {
        val base = ProjectSource(id(), "content://four-audio/base", "base.mp4", 2_000_000)
        val pip = ProjectSource(id(), "content://four-audio/pip", "pip.mp4", 2_000_000)
        val first = ProjectSource(id(), "content://four-audio/first", "first.m4a", 1_500_000)
        val second = ProjectSource(id(), "content://four-audio/second", "second.m4a", 1_500_000)
        return EditProject(id(), "Four audio UI", EditSequence(id(), listOf(base, pip, first, second),
            listOf(SequenceClip(id(), base.id, 0, 1_700_000, 0)), CanvasVisual(),
            musicTrack = MusicTrack(id(), first.id, 0, 1_400_000, 0, gainMilliDb = -15_000),
            videoOverlay = VideoOverlay(id(), pip.id, 0, 1_400_000, 0, audio = ClipAudio(false, -12_000)),
            secondMusicTrack = MusicTrack(id(), second.id, 0, 1_400_000, 0, gainMilliDb = -16_000)), 1)
    }

    private fun id() = UUID.randomUUID().toString()
}
