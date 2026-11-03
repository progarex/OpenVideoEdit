package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AudioCommandsTest {
    @Test fun audioCommandsRoundTripUndoRedoRetryAndSplitWithoutChangingVisuals() {
        val before = project()
        val source = ProjectSource(id(), "content://music/a", "a.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 100_001, 900_001, 200_001, -6000, 100_000, 100_000)
        val change = AudioChange(mapOf(before.sequence.clips.single().id to ClipAudio(false, -3000)), MusicEdit.Put(source, track))
        val initial = ProjectEditState(before)
        val saved = EditCommands.apply(initial, 0, "music", EditAction.SetAudio(change))
        assertEquals(1, saved.history.size); assertEquals(1L, saved.revision)
        assertEquals(saved, EditCommands.apply(saved, 0, "music", EditAction.SetAudio(change)))
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(before, undo.project)
        val redo = EditCommands.apply(undo, 2, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        val split = EditCommands.apply(redo, 3, "split", EditAction.SplitClip(before.sequence.clips.single().id, 500_000, id()))
        assertEquals(track, split.project.sequence.musicTrack)
        assertTrue(split.project.sequence.clips.all { it.audio == ClipAudio(false, -3000) })
        assertEquals(before.sequence.canvas, split.project.sequence.canvas)
        assertEquals(before.sequence.staticTitle, split.project.sequence.staticTitle)
    }

    @Test fun catalogContainsMusicButSingleVideoGuardNeverFlattensAdditionalVideoCatalogs() {
        val before = project()
        val source = ProjectSource(id(), "content://music/a", "a.m4a", 2_000_000)
        val withMusic = before.withAudio(AudioChange(music = MusicEdit.Put(source, MusicTrack(id(), source.id, 0, 500_000, 0))))
        assertEquals(2, withMusic.sources.size)
        assertTrue(withMusic.supportsSingleClipWorkflow)
        assertEquals(before.sourceUri, withMusic.sourceUri)
        assertTrue(withMusic.requiresRenderedExport); assertFalse(withMusic.hasVisualEdits)
        val extra = ProjectSource(id(), "content://video/extra", "extra.mp4", 2_000_000)
        val guarded = withMusic.copy(sequence = EditSequence(withMusic.sequence.id, withMusic.sources + extra,
            withMusic.sequence.clips, musicTrack = withMusic.sequence.musicTrack))
        assertFalse(guarded.supportsSingleClipWorkflow)
        assertThrows(IllegalArgumentException::class.java) { guarded.withTrim(0, 200_000) }
    }

    @Test fun videoTrimRelinkAndVisualTitleChangesRetainMusicOrRejectInvalidNewDuration() {
        val before = project()
        val source = ProjectSource(id(), "content://music/a", "a.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 0, 800_000, 100_000)
        val withMusic = before.withAudio(AudioChange(music = MusicEdit.Put(source, track)))
        val trimmed = withMusic.withTrim(100_000, 1_900_000)
        assertEquals(track, trimmed.sequence.musicTrack)
        assertThrows(IllegalArgumentException::class.java) { withMusic.withTrim(0, 500_000) }
        val relinked = withMusic.withSource("content://new-video", "new.mp4", 2_000_000)
        assertEquals(source, relinked.sources.single { it.id == track.sourceId })
        assertEquals(track, relinked.sequence.musicTrack)
        val visual = withMusic.withVisuals(VisualChange(CanvasVisual(), emptyMap()))
        assertEquals(track, visual.sequence.musicTrack)
    }

    @Test fun replaceUsesFreshSourceButRelinkAndParameterEditsRetainTrackIdentity() {
        val before = project()
        val source = ProjectSource(id(), "content://music/a", "a.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 0, 500_000, 0)
        val a = before.withAudio(AudioChange(music = MusicEdit.Put(source, track)))
        val replacement = source.copy(id = id(), uri = "content://music/b")
        val b = a.withAudio(AudioChange(music = MusicEdit.Put(replacement, track.copy(sourceId = replacement.id))))
        assertFalse(b.sources.any { it.id == source.id })
        assertEquals(track.id, b.sequence.musicTrack!!.id)
        val removed = b.withAudio(AudioChange(music = MusicEdit.Remove))
        assertEquals(before, removed)
        assertThrows(IllegalArgumentException::class.java) {
            a.withAudio(AudioChange(music = MusicEdit.Put(source, track.copy(id = id()))))
        }
    }

    @Test fun sourceMappingsAndGainValidationKeepExactLongFields() {
        val track = MusicTrack(id(), id(), 123_457, 923_457, 234_569, 12_000)
        assertEquals(123_457L, track.sourceTimeUs(234_569))
        assertEquals(234_569L, track.projectTimeUs(123_457))
        assertThrows(IllegalArgumentException::class.java) { track.sourceTimeUs(track.projectEndUs) }
        assertThrows(IllegalArgumentException::class.java) { ClipAudio(false, 12_001) }
        assertThrows(IllegalArgumentException::class.java) { ClipAudio(false, -60_001) }
        assertThrows(IllegalArgumentException::class.java) { track.copy(projectStartUs = Long.MAX_VALUE) }
        val mutable = mutableMapOf(id() to ClipAudio(true))
        val change = AudioChange(mutable)
        mutable.clear()
        assertEquals(1, change.clips.size)
        assertThrows(UnsupportedOperationException::class.java) { (change.clips as MutableMap).clear() }
    }

    private fun project(): EditProject = EditProject.singleSource(id(), "Audio", "content://video/a", "a.mp4", 2_000_000,
        createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    private fun id(): String = UUID.randomUUID().toString()
}
