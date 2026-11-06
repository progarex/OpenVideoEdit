package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SelectedSoundCommandsTest {
    @Test fun middleRetimedSoundChangesOnlySelectedAudioAndKeepsExactMusicPicturesAndPngOrder() {
        val before = selected()
        val target = before.project.sequence.clips[1]
        assertTrue(target.sourceStartUs > 0 && target.projectStartUs > 0)
        assertEquals(ClipSpeed.HALF, target.speed)
        val audio = ClipAudio(false, -3500)
        val after = sound(before, audio)
        assertEquals(target.copy(audio = audio), after.project.sequence.clips[1])
        assertEquals(before.project.sequence.clips.first(), after.project.sequence.clips.first())
        assertEquals(before.project.sequence.clips.last(), after.project.sequence.clips.last())
        assertEquals(before.project, after.project.copy(sequence = before.project.sequence))
        assertEquals(before.project.sources, after.project.sources)
        assertEquals(before.project.sequence.id, after.project.sequence.id)
        assertEquals(before.project.sequence.canvas, after.project.sequence.canvas)
        assertNotNull(before.project.sequence.staticTitle)
        assertEquals(before.project.sequence.staticTitle, after.project.sequence.staticTitle)
        assertNotNull(before.project.sequence.musicTrack)
        assertEquals(before.project.sequence.musicTrack, after.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, after.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, after.project.sequence.graphicOverlays)
        assertEquals(before.project.renderSourceUris, after.project.renderSourceUris)
        assertEquals(before.project.outputDurationUs, after.project.outputDurationUs)
        assertEquals(before.selectedClipId, after.selectedClipId)
        assertEquals(before.revision + 1, after.revision)
        assertEquals(before.history.size + 1, after.history.size)
        assertEquals(EditKind.AUDIO, after.history.last().kind)
        assertEquals(before.project, after.history.last().before)
        assertEquals(after.project, after.history.last().after)
        val action = after.lastOperation!!.action as EditAction.SetAudio
        assertEquals(mapOf(target.id to audio), action.change.clips)
        assertEquals(MusicEdit.Keep, action.change.music)
    }

    @Test fun muteAndGainAreIndependentAtBothExistingRangeEndpoints() {
        val before = selected()
        for (muted in listOf(false, true)) {
            for (gain in listOf(-60_000, 0, 12_000)) {
                val audio = ClipAudio(muted, gain)
                val after = sound(before, audio)
                assertEquals(audio, after.project.sequence.clips[1].audio)
                assertEquals(before.project.sequence.clips.map { it.visual }, after.project.sequence.clips.map { it.visual })
            }
        }
        invalid { ClipAudio(false, -60_001) }
        invalid { ClipAudio(true, -60_001) }
        invalid { ClipAudio(false, 12_001) }
        invalid { ClipAudio(true, 12_001) }
        assertEquals(ClipAudio(true, -1000), before.project.sequence.clips[1].audio)
    }

    @Test fun selectedOnlyUndoRedoRestoreExactGraphAndSelectionAfterNavigation() {
        val before = selected()
        val saved = sound(before)
        val navigation = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.last().id))
        assertEquals(saved.history, navigation.history)
        val undone = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undone.project)
        assertEquals(before.selectedClipId, undone.selectedClipId)
        assertEquals(before.cursor, undone.cursor)
        val redone = apply(undone, EditAction.Redo)
        assertEquals(saved.project, redone.project)
        assertEquals(saved.selectedClipId, redone.selectedClipId)
        assertEquals(saved.history, redone.history)
    }

    @Test fun noOpDoesNotCreateReceiptHistoryOrPruneRedo() {
        val before = selected()
        assertSame(before, sound(before, before.project.sequence.clips[1].audio, "no-op"))
        val saved = sound(before)
        val undone = apply(saved, EditAction.Undo)
        val unchanged = sound(undone, undone.project.sequence.clips[1].audio, "no-op-with-redo")
        assertSame(undone, unchanged)
        assertNotEquals("no-op-with-redo", unchanged.lastOperation!!.operationId)
        assertEquals(saved.project, apply(unchanged, EditAction.Redo).project)
    }

    @Test fun exactReceiptRetryBindsRevisionTargetMuteAndGainBeforeNewChecks() {
        val before = selected()
        val target = before.selectedClipId!!
        val audio = ClipAudio(false, -3500)
        val saved = sound(before, audio, "accepted-sound")
        assertSame(saved, EditCommands.applySelectedSound(saved, before.revision, "accepted-sound", target, audio))
        invalid { EditCommands.applySelectedSound(saved, saved.revision, "accepted-sound", target, audio) }
        invalid { EditCommands.applySelectedSound(saved, before.revision, "accepted-sound", saved.project.sequence.clips.first().id, audio) }
        invalid { EditCommands.applySelectedSound(saved, before.revision, "accepted-sound", target, audio.copy(muted = true)) }
        invalid { EditCommands.applySelectedSound(saved, before.revision, "accepted-sound", target, audio.copy(gainMilliDb = -3501)) }
        assertSame(saved, EditCommands.apply(saved, before.revision, "accepted-sound", saved.lastOperation!!.action))
    }

    @Test fun wrongMissingMalformedAndStaleTargetsCannotChangeSavedSelectionOrGraph() {
        val before = selected()
        val target = before.selectedClipId!!
        invalid { EditCommands.applySelectedSound(before, before.revision, "wrong", before.project.sequence.clips.first().id, ClipAudio()) }
        invalid { EditCommands.applySelectedSound(before, before.revision, "missing", id(999), ClipAudio()) }
        invalid { EditCommands.applySelectedSound(before, before.revision, "malformed", "bad", ClipAudio()) }
        val navigation = apply(before, EditAction.SelectClip(before.project.sequence.clips.last().id))
        invalid { EditCommands.applySelectedSound(navigation, before.revision, "stale", target, ClipAudio()) }
        invalid { EditCommands.applySelectedSound(navigation, navigation.revision, "wrong-current", target, ClipAudio()) }
        assertSame(before.project, navigation.project)
        assertEquals(before.history, navigation.history)
    }

    @Test fun legacyNullCanvasIsRetainedWithoutAdoptionAndGenericAudioCommandStillWorks() {
        val project = EditProject.create("Legacy", "content://sound/legacy", "legacy.mp4", 1_000_000)
        val before = ProjectEditState(project)
        val audio = ClipAudio(true, 12_000)
        val saved = sound(before, audio)
        assertNull(saved.project.sequence.canvas)
        assertEquals(EditCommands.apply(before, 0, "sound",
            EditAction.SetAudio(AudioChange(mapOf(before.selectedClipId!! to audio)))), saved)
        assertEquals(project, apply(saved, EditAction.Undo).project)
    }

    private fun selected(): ProjectEditState {
        val video = ProjectSource(id(1), "content://sound/video", "video.mp4", 2_000_000)
        val secondVideo = ProjectSource(id(2), "content://sound/second-video", "second.mp4", 2_000_000)
        val music = ProjectSource(id(3), "content://sound/music", "music.m4a", 2_000_000)
        val clips = listOf(
            SequenceClip(id(4), video.id, 100_003, 300_003, 0, ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(5), secondVideo.id, 400_007, 600_007, 200_000,
                ClipVisual(rotationDegrees = 90, scale = 1.5, exposureEv = .5), ClipAudio(true, -1000), ClipSpeed.HALF),
            SequenceClip(id(6), video.id, 700_011, 900_011, 600_000, ClipVisual(rotationDegrees = 270), ClipAudio(gainMilliDb = 500)),
        )
        val assets = listOf(
            GraphicAsset(id(7), "content://sound/hidden", "hidden.png", 4, 4, 100, "a".repeat(64)),
            GraphicAsset(id(8), "content://sound/transparent", "transparent.png", 4, 4, 100, "b".repeat(64)),
        )
        val overlays = listOf(
            GraphicOverlay(id(9), assets[1].id, 3, 799_999, visible = false),
            GraphicOverlay(id(10), assets[0].id, 11, 700_003, opacity = 0.0),
        )
        val project = EditProject(id(11), "Selected sound",
            EditSequence(id(12), listOf(video, secondVideo, music), clips, CanvasVisual(CanvasAspect.PORTRAIT, 0x234567),
                StaticTitle(id(13), "Exact title\nالعربية", 17, 799_997),
                MusicTrack(id(14), music.id, 100_019, 600_019, 100_001, -2500, 20_003, 30_007),
                assets, overlays), 23, 31)
        return apply(ProjectEditState(project), EditAction.SelectClip(clips[1].id))
    }

    private fun sound(state: ProjectEditState, audio: ClipAudio = ClipAudio(false, -3500), operationId: String = "sound") =
        EditCommands.applySelectedSound(state, state.revision, operationId, state.selectedClipId!!, audio)
    private fun apply(state: ProjectEditState, action: EditAction) =
        EditCommands.apply(state, state.revision, UUID.randomUUID().toString(), action)
    private fun id(value: Long) = UUID(0, value).toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
