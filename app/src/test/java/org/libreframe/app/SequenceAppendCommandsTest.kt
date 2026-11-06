package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceAppendCommandsTest {
    @Test fun wholeSourceAppendKeepsExistingGraphAndSelectsNeutralNormalUnmutedClip() {
        val before = rich()
        val source = incoming()
        val clipId = id()
        val saved = append(before, source, clipId)
        val sequence = saved.project.sequence
        assertEquals(before.project.sequence.clips, sequence.clips.dropLast(1))
        assertEquals(before.project.sources + source, sequence.sources)
        assertEquals(SequenceClip(clipId, source.id, 0, source.durationUs, before.project.outputDurationUs), sequence.clips.last())
        assertEquals(before.project.sequence.canvas, sequence.canvas)
        assertEquals(before.project.sequence.staticTitle, sequence.staticTitle)
        assertEquals(before.project.sequence.musicTrack, sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, sequence.graphicOverlays)
        assertEquals(before.project.copy(sequence = sequence), saved.project)
        assertEquals(clipId, saved.selectedClipId)
        assertEquals(EditKind.APPEND_VIDEO, saved.history.single().kind)
    }

    @Test fun undoRedoRestoreExactGraphOldSelectionAndRetainBothSourceReferences() {
        val before = rich()
        val source = incoming()
        val saved = append(before, source)
        val undo = apply(saved, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        assertTrue(undo.referencedMedia.any { it.id == source.id && it.uri == source.uri })
        val redo = apply(undo, EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(saved.history, redo.history)
    }

    @Test fun exactRetryPrecedesRevisionSourceCollisionAndChangedPayloadRejects() {
        val before = rich()
        val action = EditAction.AppendVideo(incoming(), id())
        val saved = EditCommands.apply(before, 0, "append", action)
        assertSame(saved, EditCommands.apply(saved, 0, "append", action))
        invalid { EditCommands.apply(saved, 1, "append", action) }
        invalid { EditCommands.apply(saved, 0, "append", action.copy(clipId = id())) }
        invalid { EditCommands.apply(saved, 0, "append", action.copy(source = action.source.copy(displayName = "changed.mp4"))) }
    }

    @Test fun sameUriAndCollidingSourceOrClipIdentityRejectWithoutAliasCreation() {
        val before = rich()
        val source = incoming()
        invalid { append(before, source.copy(uri = before.project.videoSources.single().uri)) }
        invalid { append(before, source.copy(uri = before.project.sequence.graphicAssets.single().uri)) }
        invalid { append(before, source.copy(id = before.project.sources.first().id)) }
        invalid { append(before, source, before.project.sequence.clips.first().id) }
        invalid { append(before, source, source.id) }
        invalid { append(before, source.copy(uri = "file:///unqualified.mp4")) }
    }

    @Test fun historicalIdentityCannotBeReusedAfterUndoWhileCurrentSourceGateIgnoresMusic() {
        val before = rich()
        assertEquals(2, before.project.sources.size)
        assertEquals(1, before.project.videoSources.size)
        val source = incoming()
        val clip = id()
        val saved = append(before, source, clip)
        assertEquals(3, saved.project.sources.size)
        assertEquals(2, saved.project.videoSources.size)
        val undo = apply(saved, EditAction.Undo)
        invalid { append(undo, incoming(), clip) }
        invalid { append(undo, source, id()) }
        val replacement = append(undo, incoming())
        assertEquals(1, replacement.history.size)
        assertEquals(2, replacement.project.videoSources.size)
    }

    @Test fun twoVideoSourcesTenClipsAndWholeSourceProjectDurationCapsRejectWithoutTrimming() {
        val before = rich()
        invalid { append(append(before, incoming()), incoming()) }
        val seq = before.project.sequence
        val tenClips = (0 until 10).map {
            SequenceClip(id(), seq.clips.first().sourceId, 0, 100_000, it * 100_000L)
        }
        val ten = ProjectEditState(before.project.copy(sequence = EditSequence(seq.id, seq.sources, tenClips,
            seq.canvas, seq.staticTitle, seq.musicTrack, seq.graphicAssets, seq.graphicOverlays)))
        invalid { append(ten, incoming()) }
        invalid { append(before, incoming().copy(durationUs = 10_000_001)) }
        invalid { append(before, incoming().copy(durationUs = 9_700_000)) }
        val source = incoming().copy(durationUs = 10_000_000 - before.project.outputDurationUs)
        assertEquals(10_000_000L, append(before, source).project.outputDurationUs)
    }

    @Test fun preservedSpeedUsesOutputEndAndFrameScheduleMapsRotatedIncomingSourceWithoutRetime() {
        val before = plain()
        val old = before.project.videoSources.single()
        val source = incoming()
        val saved = append(before, source)
        val proofs = listOf(proof(old), proof(source, 90))
        val schedule = SequenceFrameSchedule(saved.project, proofs)
        assertEquals(36, schedule.frameCount)
        assertEquals(200_000L, saved.project.sequence.clips.last().projectStartUs)
        assertEquals(saved.selectedClipId, schedule.frame(6).clipId)
        assertEquals(0L, schedule.frame(6).sourceTimeUs)
        assertEquals(966_667L, schedule.frame(35).sourceTimeUs)
        val rich = rich()
        assertEquals(rich.project.outputDurationUs, append(rich, incoming()).project.sequence.clips.last().projectStartUs)
    }

    @Test fun forgedHistoryChangesReceiptSelectionOrExistingPropertiesRejects() {
        val before = rich()
        val source = incoming()
        val saved = append(before, source)
        invalid { ProjectEditState(saved.project, 1, saved.history, 1, before.selectedClipId, saved.lastOperation) }
        val entry = saved.history.single()
        invalid { ProjectEditState(saved.project, 1, listOf(entry.copy(beforeSelection = id())), 1, saved.selectedClipId, saved.lastOperation) }
        invalid { ProjectEditState(saved.project, 1, saved.history, 1, saved.selectedClipId,
            saved.lastOperation!!.copy(action = EditAction.AppendVideo(source.copy(durationUs = 500_000), saved.selectedClipId!!))) }
        invalid { apply(before, EditAction.ReplaceProject(saved.project, EditKind.APPEND_VIDEO)) }
    }

    private fun plain(): ProjectEditState {
        val source = ProjectSource(id(), "content://append/a", "a.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000))
        return ProjectEditState(EditProject(id(), "Append", EditSequence(id(), listOf(source), clips)), selectedClipId = clips.last().id)
    }
    private fun rich(): ProjectEditState {
        val before = plain()
        val sequence = before.project.sequence
        val music = ProjectSource(id(), "content://append/music", "music.m4a", 1_000_000)
        val clips = sequence.clips.mapIndexed { index, clip ->
            clip.copy(projectStartUs = index * 200_000L, speed = ClipSpeed.HALF,
                visual = ClipVisual(mirrorX = true), audio = ClipAudio(gainMilliDb = -1000))
        }
        val asset = GraphicAsset(id(), "content://append/png", "g.png", 4, 4, 100, "a".repeat(64))
        return ProjectEditState(before.project.copy(sequence = EditSequence(sequence.id, sequence.sources + music, clips,
            CanvasVisual(), StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 100_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 100_000)))), selectedClipId = clips.last().id)
    }
    private fun proof(source: ProjectSource, rotation: Int = 0) = SequenceSourceSnapshot(source.id, source.uri, source.durationUs,
        1024, "a".repeat(64), "b".repeat(64), 320, 180, rotation, (0 until 30).map(::renderFrameTimeUs), 0, 0)
    private fun incoming() = ProjectSource(id(), "content://append/${id()}", "incoming.mp4", 1_000_000)
    private fun append(before: ProjectEditState, source: ProjectSource, clip: String = id()) =
        apply(before, EditAction.AppendVideo(source, clip))
    private fun apply(before: ProjectEditState, action: EditAction) = EditCommands.apply(before, before.revision, id(), action)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
