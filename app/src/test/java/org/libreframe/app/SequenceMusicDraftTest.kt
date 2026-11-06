package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceMusicDraftTest {
    @Test fun musicOnlyChangeIgnoresSelectedSourceAudioEvenWithInvalidHiddenRawGain() {
        val edit = edit()
        val raw = raw(edit).copy(muted = false,
            numbers = raw(edit).numbers + (AudioNumber.SOURCE_GAIN to "-"))
        assertTrue(raw.change(musicOnly = true).clips.isEmpty())
        assertTrue(runCatching { raw.change() }.isFailure)
        val saved = EditCommands.apply(edit, 0, "music", EditAction.SetAudio(raw.change(musicOnly = true)))
        assertEquals(edit.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(edit.selectedClipId, saved.selectedClipId)
    }

    @Test fun oneProjectClockTrackSpansRetimedSegmentsAndPreservesTitlePngPicturesAndSelection() {
        val before = edit()
        val change = raw(before).change(musicOnly = true)
        val saved = EditCommands.apply(before, 0, "music", EditAction.SetAudio(change))
        val music = (change.music as MusicEdit.Put).track
        assertEquals(100_001L, music.sourceStartUs)
        assertEquals(600_001L, music.sourceEndUs)
        assertEquals(150_001L, music.projectStartUs)
        assertEquals(50_001L, music.fadeInUs)
        assertEquals(60_001L, music.fadeOutUs)
        assertEquals(-12_345, music.gainMilliDb)
        assertEquals(before.project.sequence.clips, saved.project.sequence.clips)
        assertEquals(before.project.sequence.canvas, saved.project.sequence.canvas)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.graphicAssets, saved.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
        assertEquals(before.project.name, saved.project.name)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(EditKind.AUDIO, saved.history.single().kind)
        assertSame(saved, EditCommands.apply(saved, 0, "music", EditAction.SetAudio(change)))
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(saved.project, EditCommands.apply(undo, 2, "redo", EditAction.Redo).project)
    }

    @Test fun editReplaceAndRemoveRetainTrackIdentityAndNeverChangeSourceSoundOrProjectDuration() {
        val before = edit()
        val added = EditCommands.apply(before, 0, "add", EditAction.SetAudio(raw(before).change(true)))
        val token = EditorWidgetToken(added.project.id, 1, added.selectedClipId)
        val replacement = ProjectSource(id(), "content://music/replacement", "replacement.m4a", 900_000)
        val editedRaw = EditorAudioDraft.from(token, added.project)
            .withMusic(replacement, added.project.sequence.musicTrack!!.id, added.project.outputDurationUs)
        val replaced = EditCommands.apply(added, 1, "replace", EditAction.SetAudio(editedRaw.change(true)))
        assertEquals(added.project.sequence.musicTrack!!.id, replaced.project.sequence.musicTrack!!.id)
        assertEquals(raw(before).numbers, editedRaw.numbers)
        val removed = EditCommands.apply(replaced, 2, "remove", EditAction.SetAudio(editedRaw.copy(removeMusic = true).change(true)))
        assertNull(removed.project.sequence.musicTrack)
        assertEquals(before.project, removed.project)
        assertEquals(before.project.outputDurationUs, removed.project.outputDurationUs)
        assertEquals(replaced.project, EditCommands.apply(removed, 3, "undo-remove", EditAction.Undo).project)
    }

    @Test fun rawIncompleteTimesDbAndCompositionAreNotClampedOrTurnedIntoValidMusic() {
        val before = edit()
        val base = raw(before)
        for ((field, value) in listOf(AudioNumber.END to "", AudioNumber.PLACEMENT to "-",
            AudioNumber.MUSIC_GAIN to "-", AudioNumber.FADE_IN to "9999999")) {
            val invalid = base.copy(numbers = base.numbers + (field to value))
            assertEquals(value, invalid.numbers[field])
            assertTrue(runCatching { invalid.change(true) }.isFailure)
        }
        val composed = base.copy(selections = mapOf(AudioNumber.MUSIC_GAIN to TitleSelectionState(0, 1, 0, 1)))
        assertTrue(composed.isComposing)
        assertTrue(base.sameContent(composed))
        val shorter = base.withMusic(base.musicSource!!.copy(durationUs = 200_000), base.trackId!!,
            before.project.outputDurationUs)
        assertEquals(base.numbers, shorter.numbers)
        assertTrue(runCatching { shorter.change(true) }.isFailure)
    }

    @Test fun exactRetryIdentityIncludesOriginalRevisionOperationSelectedIdAndMusicContent() {
        val edit = edit()
        val proposal = SequenceMusicDraft(raw(edit), "music", submitted = true)
        fun receipt(revision: Long = 0, operation: String = "music", change: AudioChange = proposal.change()) =
            AudioReview(edit.project.id, revision, operation, change, edit.project,
                null, null, emptyList(), true, false, false, "Saved", true)
        assertTrue(proposal.matches(receipt()))
        assertFalse(proposal.matches(receipt(revision = 1)))
        assertFalse(proposal.matches(receipt(operation = "different")))
        assertFalse(proposal.matches(receipt(change = AudioChange(music = MusicEdit.Remove))))
        assertFalse(proposal.matches(receipt(change = AudioChange(
            mapOf(edit.selectedClipId!! to ClipAudio()), proposal.change().music))))
        assertTrue(proposal.isStale(EditCommands.apply(edit, 0, "select",
            EditAction.SelectClip(edit.project.sequence.clips.first().id))))
        assertEquals(edit.selectedClipId, proposal.raw.token.selectedClipId)
    }

    private fun raw(edit: ProjectEditState): EditorAudioDraft {
        val source = ProjectSource("00000000-0000-4000-8000-000000000001", "content://music/local", "music.m4a", 900_000)
        return EditorAudioDraft.from(EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 8), edit.project)
            .withMusic(source, "00000000-0000-4000-8000-000000000002", edit.project.outputDurationUs)
            .let { it.copy(numbers = it.numbers + mapOf(
                AudioNumber.START to "100001", AudioNumber.END to "600001",
                AudioNumber.PLACEMENT to "150001", AudioNumber.MUSIC_GAIN to "-12.345",
                AudioNumber.FADE_IN to "50001", AudioNumber.FADE_OUT to "60001")) }
    }
    private fun edit(): ProjectEditState {
        val video = ProjectSource(id(), "content://music/video", "video.mp4", 2_000_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 100_003, 300_003, 0, audio = ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_007, 600_007, 200_000, ClipVisual(rotationDegrees = 90),
                ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_011, 900_011, 600_000, ClipVisual(mirrorX = true)),
        )
        val asset = GraphicAsset(id(), "content://music/png", "overlay.png", 4, 4, 100, "a".repeat(64))
        return ProjectEditState(EditProject(id(), "Project music", EditSequence(id(), listOf(video), clips,
            CanvasVisual(), StaticTitle(id(), "H\u0301H", 100_001, 699_999),
            graphicAssets = listOf(asset), graphicOverlays = listOf(GraphicOverlay(id(), asset.id, 50_001, 700_001))),
            1), selectedClipId = clips[1].id)
    }
    private fun id() = UUID.randomUUID().toString()
}
