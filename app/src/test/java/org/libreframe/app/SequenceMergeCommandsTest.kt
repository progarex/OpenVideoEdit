package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceMergeCommandsTest {
    @Test fun compatibleMergeRetainsLeftIdentitySettingsAndEveryOtherStartAndLayer() {
        val before = rich()
        val saved = merge(before)
        val old = before.project.sequence
        val sequence = saved.project.sequence
        assertEquals(listOf(old.clips[0].copy(sourceEndUs = old.clips[1].sourceEndUs), old.clips[2]), sequence.clips)
        assertEquals(before.selectedClipId, saved.selectedClipId)
        assertEquals(before.project.outputDurationUs, saved.project.outputDurationUs)
        assertEquals(before.project.sources, saved.project.sources)
        assertEquals(old.canvas, sequence.canvas)
        assertEquals(old.staticTitle, sequence.staticTitle)
        assertEquals(old.musicTrack, sequence.musicTrack)
        assertEquals(old.graphicAssets, sequence.graphicAssets)
        assertEquals(old.graphicOverlays, sequence.graphicOverlays)
        assertEquals(before.project.copy(sequence = sequence), saved.project)
        assertEquals(before.referencedMedia, saved.referencedMedia)
        assertEquals(EditKind.MERGE, saved.history.single().kind)
        assertEquals(EditAction.MergeNextClip(old.clips[0].id, old.clips[1].id), saved.lastOperation!!.action)
    }

    @Test fun nineFramePureScheduleKeepsOrdinalsZeroThroughFiveThenFifteenThroughSeventeen() {
        val before = rich()
        val source = before.project.videoSources.single()
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 1, 48_000)
        val saved = merge(before)
        val original = SequenceFrameSchedule(before.project, listOf(proof))
        val schedule = SequenceFrameSchedule(saved.project, listOf(proof))
        assertEquals(9, schedule.frameCount)
        assertEquals(300_000L, schedule.durationUs)
        val expected = (0..5).toList() + (15..17).toList()
        expected.forEachIndexed { index, ordinal ->
            assertEquals(renderFrameTimeUs(ordinal), schedule.frame(index).sourceTimeUs)
            assertEquals(original.frame(index).sourceTimeUs, schedule.frame(index).sourceTimeUs)
            assertEquals(original.frame(index).projectTimeUs, schedule.frame(index).projectTimeUs)
            assertEquals(if (index < 6) saved.selectedClipId else before.project.sequence.clips.last().id,
                schedule.frame(index).clipId)
        }
    }

    @Test fun noncontiguousMixedSourcesAndUnequalSoundOrPictureAreRejected() {
        val before = rich()
        val source = ProjectSource(id(), "content://merge/other", "other.mp4", 1_000_000)
        invalid { merge(changeRight(before) { it.copy(sourceStartUs = 200_000, sourceEndUs = 300_000) }) }
        invalid { merge(changeRight(before, listOf(source)) { it.copy(sourceId = source.id) }) }
        invalid { merge(changeRight(before) { it.copy(audio = it.audio.copy(muted = !it.audio.muted)) }) }
        invalid { merge(changeRight(before) { it.copy(audio = it.audio.copy(gainMilliDb = -2000)) }) }
        invalid { merge(changeRight(before) { it.copy(visual = it.visual.copy(mirrorX = !it.visual.mirrorX)) }) }
        assertTrue(before.history.isEmpty())
    }

    @Test fun evenEqualRetimedSpeedsRejectWithoutPromisingAudioTrimEdgeEquivalence() {
        val source = ProjectSource(id(), "content://merge/retime", "retime.mp4", 1_000_000)
        for (leftSpeed in ClipSpeed.entries) for (rightSpeed in ClipSpeed.entries) {
            if (leftSpeed == ClipSpeed.NORMAL && rightSpeed == ClipSpeed.NORMAL) continue
            val left = SequenceClip(id(), source.id, 0, 100_000, 0, speed = leftSpeed)
            val right = SequenceClip(id(), source.id, 100_000, 200_000, left.projectEndUs, speed = rightSpeed)
            val before = ProjectEditState(EditProject(id(), "Retimed", EditSequence(id(), listOf(source), listOf(left, right))))
            invalid { merge(before) }
        }
    }

    @Test fun lastMissingWrongSelectionWrongRightStaleAndNoOpReject() {
        val before = rich()
        val clips = before.project.sequence.clips
        invalid { apply(before, EditAction.MergeNextClip(clips[1].id, clips[2].id)) }
        invalid { apply(before, EditAction.MergeNextClip(clips[0].id, clips[2].id)) }
        invalid { mergeNextProject(before.project, clips[2].id, clips[0].id) }
        invalid { mergeNextProject(before.project, id(), clips[1].id) }
        invalid { mergeNextProject(before.project, clips[0].id, clips[0].id) }
        invalid { merge(ProjectEditState(before.project, selectedClipId = null)) }
        invalid { EditCommands.apply(before, 1, "stale", EditAction.MergeNextClip(clips[0].id, clips[1].id)) }
    }

    @Test fun acceptedExactReceiptPrecedesRemovedRightStaleRevisionAndChangedPayloadRejects() {
        val before = rich()
        val clips = before.project.sequence.clips
        val action = EditAction.MergeNextClip(clips[0].id, clips[1].id)
        val saved = EditCommands.apply(before, 0, "merge", action)
        assertSame(saved, EditCommands.apply(saved, 0, "merge", action))
        assertTrue(saved.project.sequence.clips.none { it.id == action.rightClipId })
        invalid { EditCommands.apply(saved, 1, "merge", action) }
        invalid { EditCommands.apply(saved, 0, "merge", action.copy(rightClipId = clips[2].id)) }
        invalid { EditCommands.apply(saved, 0, "merge", action.copy(clipId = clips[2].id)) }
        invalid { EditCommands.apply(saved, 0, "different", action) }
    }

    @Test fun undoRedoRestoreExactHistoricalGraphAndSelectionAfterNavigation() {
        val before = rich()
        val saved = merge(before)
        val navigation = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.last().id))
        val undo = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val redo = apply(apply(undo, EditAction.SelectClip(before.project.sequence.clips[1].id)), EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(saved.history, redo.history)
        assertEquals(before.referencedMedia, apply(redo, EditAction.ResetHistory).referencedMedia)
    }

    @Test fun forgedHistoryReceiptPropertiesSourcesGlobalLayersOrSelectionFailClosed() {
        val before = rich()
        val saved = merge(before)
        val entry = saved.history.single()
        val clips = before.project.sequence.clips
        val changedSound = saved.project.withAudio(AudioChange(mapOf(clips[0].id to ClipAudio(true))))
        for (changed in listOf(
            entry.copy(beforeSelection = clips[1].id),
            entry.copy(afterSelection = clips[2].id),
            entry.copy(after = changedSound),
            entry.copy(after = saved.project.copy(name = "Forged")),
            entry.copy(after = saved.project.withTitle(TitleChange(saved.project.sequence.staticTitle!!.copy(startUs = 1)))),
            entry.copy(kind = EditKind.DELETE),
        )) invalid { ProjectEditState(changed.after, 1, listOf(changed), selectedClipId = changed.afterSelection) }
        invalid { ProjectEditState(saved.project, 1, saved.history, selectedClipId = saved.selectedClipId,
            lastOperation = saved.lastOperation!!.copy(action = EditAction.MergeNextClip(clips[0].id, clips[2].id))) }
        invalid { apply(before, EditAction.ReplaceProject(saved.project, EditKind.MERGE)) }
    }

    private fun rich(): ProjectEditState {
        val video = ProjectSource(id(), "content://merge/video", "v.mp4", 1_000_000)
        val music = ProjectSource(id(), "content://merge/music", "m.m4a", 1_000_000)
        val visual = ClipVisual(mirrorX = true)
        val audio = ClipAudio(gainMilliDb = -1000)
        val clips = listOf(SequenceClip(id(), video.id, 0, 100_000, 0, visual, audio),
            SequenceClip(id(), video.id, 100_000, 200_000, 100_000, visual, audio),
            SequenceClip(id(), video.id, 500_000, 600_000, 200_000))
        val asset = GraphicAsset(id(), "content://merge/png", "g.png", 4, 4, 100, "a".repeat(64))
        return ProjectEditState(EditProject(id(), "Merge", EditSequence(id(), listOf(video, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 300_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 300_000))), 7, 11))
    }

    private fun changeRight(
        before: ProjectEditState, sources: List<ProjectSource> = emptyList(), change: (SequenceClip) -> SequenceClip,
    ): ProjectEditState {
        val sequence = before.project.sequence
        return ProjectEditState(before.project.copy(sequence = EditSequence(sequence.id, sequence.sources + sources,
            sequence.clips.mapIndexed { index, clip -> if (index == 1) change(clip) else clip },
            sequence.canvas, sequence.staticTitle, sequence.musicTrack, sequence.graphicAssets, sequence.graphicOverlays)))
    }
    private fun merge(before: ProjectEditState): ProjectEditState = apply(before,
        EditAction.MergeNextClip(before.selectedClipId ?: id(), before.project.sequence.clips[1].id))
    private fun apply(before: ProjectEditState, action: EditAction) = EditCommands.apply(before, before.revision, id(), action)
    private fun invalid(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java, block) }
    private fun id() = UUID.randomUUID().toString()
}
