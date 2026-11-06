package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedSoundDraftTest {
    @Test fun exactGainParsingPreservesMilliDbAndRejectsInvalidOrOutOfRangeInput() {
        assertEquals(-60_000, selectedSoundGain("-60"))
        assertEquals(12_000, selectedSoundGain("12.000"))
        assertEquals(-6_125, selectedSoundGain(" -6.125 "))
        assertEquals(1, selectedSoundGain("0.001"))
        for (raw in listOf("", "-", ".", "NaN", "Infinity", "-60.001", "12.001", "0.0001", "1e999999999")) {
            assertNull(raw, selectedSoundGain(raw))
        }
        assertEquals("-6.1", selectedSoundDb(-6_125))
        assertEquals("0.0", selectedSoundDb(1))
    }

    @Test fun invalidRawAndSubmittedRetryKeepOriginalIdentityAndCandidate() {
        val edit = edit()
        val token = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, 17)
        val draft = SelectedSoundDraft(token, ClipAudio(true, -6_125), id(), "-", submitted = true)
        val changed = EditCommands.apply(edit, edit.revision, id(),
            EditAction.SelectClip(edit.project.sequence.clips.first().id))
        assertTrue(draft.isStale(changed))
        assertFalse(draft.hasValidRawValue)
        assertEquals("-", draft.rawGain)
        assertEquals(17L, draft.token.generation)
        assertEquals(edit.revision, draft.token.revision)
        assertEquals(edit.selectedClipId, draft.token.selectedClipId)
        assertEquals(draft, draft.copy())
    }

    @Test fun rawGainMustMatchCandidateAndCanBeCorrectedWithoutSourceGeometry() {
        val edit = edit()
        val draft = SelectedSoundDraft(EditorWidgetToken(edit.project.id, 0, edit.selectedClipId),
            ClipAudio(gainMilliDb = -6_125), id(), "-")
        assertFalse(draft.hasValidRawValue)
        assertTrue(draft.copy(rawGain = " -6.1250 ").hasValidRawValue)
        assertTrue(draft.copy(rawGain = null).hasValidRawValue)
        assertFalse(draft.copy(rawGain = "-6.1").hasValidRawValue)
        assertFalse(draft.copy(rawGain = "NaN").hasValidRawValue)
    }

    @Test fun receiptMatchesOnlyOneSelectedSourceWithNoGlobalMusicMutation() {
        val edit = edit()
        val selected = requireNotNull(edit.selectedClipId)
        val draft = SelectedSoundDraft(EditorWidgetToken(edit.project.id, 0, selected, 9),
            ClipAudio(true, -6_000), id(), submitted = true)
        val saved = EditCommands.apply(edit, 0, draft.operationId,
            EditAction.SetAudio(AudioChange(mapOf(selected to draft.audio))))
        fun receipt(revision: Long = 0, operation: String = draft.operationId,
            change: AudioChange = AudioChange(mapOf(selected to draft.audio))) =
            AudioReview(edit.project.id, revision, operation, change, saved.project, null, null,
                emptyList(), true, false, false, "Saved", alreadyAccepted = true)
        assertTrue(draft.matches(receipt()))
        assertFalse(draft.matches(receipt(revision = 1)))
        assertFalse(draft.matches(receipt(operation = id())))
        assertFalse(draft.matches(receipt(change = AudioChange(mapOf(selected to ClipAudio())))))
        assertFalse(draft.matches(receipt(change = AudioChange(mapOf(selected to draft.audio), MusicEdit.Remove))))
        assertFalse(draft.matches(receipt(change = AudioChange(edit.project.sequence.clips.associate { it.id to draft.audio }))))
        assertTrue(draft.isStale(saved))
        assertNull(receipt().plan)
    }

    @Test fun sourceSoundChangePreservesOtherSegmentsSpeedVisualsAndMusic() {
        val before = edit()
        val clip = before.project.sequence.clips.last()
        val audio = ClipAudio(true, -12_345)
        val saved = EditCommands.apply(before, before.revision, id(),
            EditAction.SetAudio(AudioChange(mapOf(clip.id to audio))))
        assertEquals(before.project.sequence.clips.first(), saved.project.sequence.clips.first())
        assertEquals(clip.copy(audio = audio), saved.project.sequence.clips.last())
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.musicTrack, saved.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        val undone = EditCommands.apply(saved, saved.revision, id(), EditAction.Undo)
        assertEquals(before.project, undone.project)
        val redone = EditCommands.apply(undone, undone.revision, id(), EditAction.Redo)
        assertEquals(saved.project, redone.project)
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/sound", "sound.mp4", 3_000_000)
        val musicSource = ProjectSource(id(), "content://fixture/music", "music.m4a", 3_000_000)
        val first = SequenceClip(id(), source.id, 0, 1_000_000, 0, audio = ClipAudio(gainMilliDb = -3_000))
        val second = SequenceClip(id(), source.id, 1_000_000, 3_000_000, 1_000_000,
            visual = ClipVisual(rotationDegrees = 90), speed = ClipSpeed.DOUBLE)
        val music = MusicTrack(id(), musicSource.id, 0, 2_000_000, 0, gainMilliDb = -12_000)
        val project = EditProject(id(), "Sound", EditSequence(id(), listOf(source, musicSource), listOf(first, second),
            CanvasVisual(), musicTrack = music))
        return ProjectEditState(project, selectedClipId = second.id)
    }

    private fun id() = UUID.randomUUID().toString()
}
